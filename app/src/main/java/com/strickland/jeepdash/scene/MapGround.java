package com.strickland.jeepdash.scene;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import com.google.android.filament.Box;
import com.google.android.filament.Engine;
import com.google.android.filament.EntityManager;
import com.google.android.filament.IndexBuffer;
import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;
import com.google.android.filament.RenderableManager;
import com.google.android.filament.Scene;
import com.google.android.filament.Texture;
import com.google.android.filament.TextureSampler;
import com.google.android.filament.TransformManager;
import com.google.android.filament.VertexBuffer;
import com.google.android.filament.android.TextureHelper;
import com.strickland.jeepdash.Diag;
import com.strickland.jeepdash.core.DiagLog;
import com.strickland.jeepdash.core.DriveScene;
import com.strickland.jeepdash.core.GroundFollow;
import com.strickland.jeepdash.core.GroundPatch;
import com.strickland.jeepdash.core.Mat4;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The Drive scene's Map ground in the 3D view: the real ground where the Jeep is, as one picture on one mesh
 * (core GroundPatch), a painted sky round it and the truck's soft shadow. Sized for a weak graphics chip: the
 * picture and the mesh are made on a background thread and handed over only when the square moves (or its lines
 * change); a frame costs one matrix. Nothing is lit: it uses the scenery's material, like the garage and highway.
 * The square fades into the sky's horizon colour before its edge, so the edge is never seen.
 */
final class MapGround {
    /** The horizon's colour and the sky's overhead (linear). */
    private static final float[] HAZE = {0.60f, 0.70f, 0.82f}, ZENITH = {0.15f, 0.34f, 0.70f};
    /** The sky: a ring of walls this far out, from below the horizon to high overhead (scene units). */
    private static final float SKY_R = 700, SKY_LOW = -200, SKY_TOP = 2500;
    private static final int SKY_SIDES = 8;
    /** The shadow's sheet (metres, as on the highway: see DriveArt "blob"), a little over the ground. */
    private static final float SHADOW_HALF_W = 1.3f, SHADOW_HALF_L = 2.95f, SHADOW_LIFT = 0.05f;
    /** A ZJ's wheelbase and track, metres: the slope is read under its wheels. */
    private static final double WHEELBASE_M = 2.69, TRACK_M = 1.47;
    /** After a square could not be made (nothing stored there): try again after this long or this far. */
    private static final long RETRY_MS = 20_000;
    private static final double RETRY_M = 60;
    /** A square can be driven this far from its middle (a new one is late or could not be made) before it is taken down. */
    private static final double USABLE_M = 150;

    private final Context context;
    private final Engine engine;
    private final Scene scene;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "map-ground");
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });
    private final Material solid, seeThrough;
    private final MaterialInstance groundMi, skyMi, shadowMi;
    private final VertexBuffer groundVb, skyVb, shadowVb;
    private final IndexBuffer groundIb, skyIb, shadowIb;
    private final TextureSampler groundSampler, plainSampler;
    private final Texture blank, skyTex;
    private Texture shadowTex;
    private final Map<Integer, Texture> pictures = new HashMap<>();
    private final int groundEnt, skyEnt, shadowEnt;
    private final GroundFollow follow = new GroundFollow();
    private final GroundSource.Fix fix = new GroundSource.Fix();
    private GroundSource.Result current, spare;
    private boolean building, inScene, destroyed;
    private long retryAtMs, lastFixMs = -1;
    private double failLat = Double.NaN, failLon;
    private static final String NO_IMAGERY = "Map ground: no offline imagery here";
    private String note = "", okNote = "Map ground: on", failNote = NO_IMAGERY;
    private float lastGain = -1;
    private double east, north, height;
    private Runnable onChange;

    MapGround(Context c, Engine e, Scene s) throws IOException {
        context = c;
        engine = e;
        scene = s;
        Trail.step("map ground: make");
        solid = material("scene/scenery_classic.filamat");      // the plain scenery: no lamps are used here
        seeThrough = material("scene/scenery_blend_classic.filamat");
        Bitmap one = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        one.eraseColor(0xff000000);
        blank = texture(1, 1, false);
        TextureHelper.setBitmap(e, blank, 0, one);
        groundSampler = new TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR,
                TextureSampler.WrapMode.CLAMP_TO_EDGE, TextureSampler.WrapMode.CLAMP_TO_EDGE, TextureSampler.WrapMode.CLAMP_TO_EDGE);
        // seen at a shallow angle from the chase camera: without this the picture smears a few metres ahead of the truck
        groundSampler.setAnisotropy(4f);
        plainSampler = new TextureSampler(TextureSampler.MinFilter.LINEAR, TextureSampler.MagFilter.LINEAR,
                TextureSampler.WrapMode.CLAMP_TO_EDGE, TextureSampler.WrapMode.CLAMP_TO_EDGE, TextureSampler.WrapMode.CLAMP_TO_EDGE);

        // ---- the ground: one mesh, its corners rewritten when the square moves ----
        groundVb = vertexBuffer(GroundPatch.VERTS);
        groundVb.setBufferAt(e, 0, floats(new GroundPatch(0, 0, GroundPatch.SIZE_M, GroundPatch.TEX_FAST).flat().vertices()));
        short[] tri = GroundPatch.indices();
        groundIb = indexBuffer(tri);
        groundMi = instance(solid, blank, plainSampler);
        float from = (float) (GroundPatch.HAZE_FROM_M * DriveScene.UNIT), over = (float) (GroundPatch.HAZE_OVER_M * DriveScene.UNIT);
        groundMi.setParameter("haze", HAZE[0], HAZE[1], HAZE[2], 1f);
        groundMi.setParameter("hazeRange", from, over);
        groundEnt = renderable(groundVb, groundIb, groundMi, 5);

        // ---- the sky: eight walls round the scene, a small painted gradient ----
        Bitmap sky = Bitmap.createBitmap(4, 64, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < 64; y++) {
            // rows from three quarters down are the horizon's colour (the walls' lower band); above, it deepens quickly then slowly
            float up = Math.max(0f, 1f - y / 48f), t = (float) Math.pow(up, 0.6);
            int rgb = 0xff000000 | srgb(HAZE[0] + (ZENITH[0] - HAZE[0]) * t) << 16 | srgb(HAZE[1] + (ZENITH[1] - HAZE[1]) * t) << 8
                    | srgb(HAZE[2] + (ZENITH[2] - HAZE[2]) * t);
            for (int x = 0; x < 4; x++) sky.setPixel(x, y, rgb);
        }
        skyTex = texture(4, 64, false);
        TextureHelper.setBitmap(e, skyTex, 0, sky);
        int cols = SKY_SIDES + 1;
        float[] sv = new float[cols * 3 * 5];
        float[] ys = {SKY_LOW, 0, SKY_TOP}, vs = {1f, 0.75f, 0f};
        int k = 0;
        for (int ring = 0; ring < 3; ring++) {
            for (int i = 0; i < cols; i++) {
                double a = 2 * Math.PI * i / SKY_SIDES;
                sv[k++] = (float) (Math.sin(a) * SKY_R);
                sv[k++] = ys[ring];
                sv[k++] = (float) (Math.cos(a) * SKY_R);
                sv[k++] = 0.5f;
                sv[k++] = vs[ring];
            }
        }
        skyVb = vertexBuffer(cols * 3);
        skyVb.setBufferAt(e, 0, floats(sv));
        short[] si = new short[SKY_SIDES * 2 * 6];
        k = 0;
        for (int ring = 0; ring < 2; ring++) {
            for (int i = 0; i < SKY_SIDES; i++) {
                int a = ring * cols + i, b = a + 1, cc = a + cols, d = cc + 1;
                si[k++] = (short) a; si[k++] = (short) b; si[k++] = (short) cc;
                si[k++] = (short) b; si[k++] = (short) d; si[k++] = (short) cc;
            }
        }
        skyIb = indexBuffer(si);
        skyMi = instance(solid, skyTex, plainSampler);
        skyEnt = renderable(skyVb, skyIb, skyMi, 6);

        // ---- the truck's shadow: the highway's soft blob, laid on the slope under it ----
        float[] sh = {
                -SHADOW_HALF_W, SHADOW_LIFT, -SHADOW_HALF_L, 0, 1,
                SHADOW_HALF_W, SHADOW_LIFT, -SHADOW_HALF_L, 1, 1,
                SHADOW_HALF_W, SHADOW_LIFT, SHADOW_HALF_L, 1, 0,
                -SHADOW_HALF_W, SHADOW_LIFT, SHADOW_HALF_L, 0, 0};
        shadowVb = vertexBuffer(4);
        shadowVb.setBufferAt(e, 0, floats(sh));
        shadowIb = indexBuffer(new short[]{0, 1, 2, 0, 2, 3});
        Bitmap blob = null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        o.inPremultiplied = false;              // the material multiplies colour by see-through itself
        try (InputStream in = c.getAssets().open("scene/drive/blob.webp")) {
            blob = BitmapFactory.decodeStream(in, null, o);
        } catch (IOException | OutOfMemoryError ex) {
            blob = null;
        }
        if (blob != null && (blob.getConfig() != Bitmap.Config.ARGB_8888 || blob.getWidth() < 1 || blob.getWidth() > 2048
                || blob.getHeight() < 1 || blob.getHeight() > 2048)) blob = null;
        if (blob != null) {
            // a one-pixel picture has no smaller copies: asking for them without the usage flag would abort
            boolean smaller = Math.max(blob.getWidth(), blob.getHeight()) > 1;
            shadowTex = texture(blob.getWidth(), blob.getHeight(), smaller);
            TextureHelper.setBitmap(e, shadowTex, 0, blob);
            if (smaller) shadowTex.generateMipmaps(e);
        }
        shadowMi = instance(seeThrough, blank, plainSampler);
        if (shadowTex != null) {
            TextureSampler ss = new TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR,
                    TextureSampler.WrapMode.CLAMP_TO_EDGE, TextureSampler.WrapMode.CLAMP_TO_EDGE, TextureSampler.WrapMode.CLAMP_TO_EDGE);
            shadowMi.setParameter("near", shadowTex, ss);
            shadowMi.setParameter("far", shadowTex, ss);
        } else {
            shadowMi.setParameter("tint", 0f, 0f, 0f, 0f);       // no picture: no shadow rather than a black sheet
        }
        shadowEnt = renderable(shadowVb, shadowIb, shadowMi, 3);
        Trail.step("map ground: made");
    }

    /** Called (main thread) when a new square went in, so the view draws a frame. */
    void onChange(Runnable r) { onChange = r; }

    private static int srgb(float linear) {
        double c = Math.max(0, Math.min(1, linear));
        double v = c <= 0.0031308 ? 12.92 * c : 1.055 * Math.pow(c, 1 / 2.4) - 0.055;
        return (int) Math.round(v * 255);
    }

    private Material material(String asset) throws IOException {
        byte[] data = ModelStore.asset(context, asset);
        ByteBuffer b = ByteBuffer.allocateDirect(data.length);
        b.put(data);
        b.flip();
        return new Material.Builder().payload(b, data.length).build(engine);
    }

    /**
     * An empty texture for a bitmap of this size, with room for its smaller copies when asked. More than one level
     * means generateMipmaps will be called, and this Filament aborts the app there unless the usage says GEN_MIPMAPPABLE.
     */
    private Texture texture(int w, int h, boolean smaller) {
        int levels = smaller ? 1 + (int) Math.floor(Math.log(Math.max(w, h)) / Math.log(2)) : 1;
        return new Texture.Builder()
                .width(w)
                .height(h)
                .levels(levels)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(Texture.InternalFormat.SRGB8_A8)
                .usage(levels > 1 ? Texture.Usage.DEFAULT | Texture.Usage.GEN_MIPMAPPABLE : Texture.Usage.DEFAULT)
                .build(engine);
    }

    private static ByteBuffer floats(float[] v) {
        ByteBuffer b = ByteBuffer.allocateDirect(v.length * 4).order(ByteOrder.nativeOrder());
        b.asFloatBuffer().put(v);
        b.limit(v.length * 4);
        b.position(0);
        return b;
    }

    /** Position and picture place per corner: 20 bytes, a multiple of 4. */
    private VertexBuffer vertexBuffer(int count) {
        return new VertexBuffer.Builder()
                .bufferCount(1)
                .vertexCount(count)
                .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 20)
                .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 12, 20)
                .build(engine);
    }

    private IndexBuffer indexBuffer(short[] idx) {
        ByteBuffer ib = ByteBuffer.allocateDirect(idx.length * 2).order(ByteOrder.nativeOrder());
        for (short i : idx) ib.putShort(i);
        ib.flip();
        IndexBuffer b = new IndexBuffer.Builder().indexCount(idx.length).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine);
        b.setBuffer(engine, ib);
        return b;
    }

    private static MaterialInstance instance(Material m, Texture t, TextureSampler s) {
        MaterialInstance mi = m.createInstance();
        mi.setCullingMode(Material.CullingMode.NONE);
        mi.setParameter("near", t, s);
        mi.setParameter("far", t, s);
        mi.setParameter("blend", 0f);
        mi.setParameter("uvOffset", 0f, 0f);
        mi.setParameter("tint", 1f, 1f, 1f, 1f);
        mi.setParameter("haze", 0f, 0f, 0f, 0f);
        mi.setParameter("hazeRange", 1f, 1f);
        return mi;
    }

    /** Drawn after the truck (priority 4) so what it hides is not painted twice; the sky last of all. */
    private int renderable(VertexBuffer vb, IndexBuffer ib, MaterialInstance mi, int priority) {
        int ent = EntityManager.get().create();
        new RenderableManager.Builder(1)
                .boundingBox(new Box(0, 0, 0, 400, 400, 400))
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vb, ib)
                .material(0, mi)
                .culling(false)
                .castShadows(false)
                .receiveShadows(false)
                .priority(priority)
                .build(engine, ent);
        TransformManager tm = engine.getTransformManager();
        if (!tm.hasComponent(ent)) tm.create(ent);
        return ent;
    }

    private void note(GroundSource src, String text) {
        if (text.equals(note)) return;
        note = text;
        src.note(text);
    }

    /**
     * One frame: follows the GPS, asks for a new square when the Jeep has left the middle of this one (or its lines
     * changed), and slides the ground under the truck. True when there is ground to show for where the Jeep is.
     */
    boolean frame(long nowMs, double dt, GroundSource src) {
        if (destroyed) return false;
        if (src.fix(nowMs, fix) && fix.atMs != lastFixMs) {
            lastFixMs = fix.atMs;
            follow.fix(fix.lat, fix.lon, fix.bearingDeg, fix.speedMps, fix.atMs);
        }
        follow.step(nowMs, dt);
        if (!follow.shown() || !follow.hasFix(nowMs)) {
            note(src, "Map ground: waiting for GPS");
            return false;
        }
        double lat = follow.lat(), lon = follow.lon();
        GroundPatch patch = current == null ? null : current.surface.patch;
        if (!building) {
            if (GroundPatch.needsShift(patch, lat, lon)) {
                boolean retry = Double.isNaN(failLat) || nowMs >= retryAtMs
                        || com.strickland.jeepdash.core.TrailLog.metres(failLat, failLon, lat, lon) > RETRY_M;
                if (retry) request(src, GroundPatch.around(lat, lon, follow.bearingDeg(), follow.speedMps()), null);
            } else if (nowMs - current.builtMs >= GroundPatch.REBAKE_MS && (src.routeVersion() != current.routeVersion
                    || Math.abs(src.trailM() - current.trailM) >= GroundPatch.REBAKE_M)) {
                request(src, patch, current);
            }
        }
        if (patch == null || patch.distanceM(lat, lon) > USABLE_M) {
            note(src, building ? "Map ground: reading the offline map" : failNote);
            return false;
        }
        note(src, okNote);
        double[] l = patch.toLocal(lat, lon);
        east = l[0];
        north = l[1];
        height = current.surface.heightAt(east, north) - current.surface.ref;
        // the truck stands on the origin: the ground is slid under it (metres to scene units; north is -Z)
        TransformManager tm = engine.getTransformManager();
        tm.setTransform(tm.getInstance(groundEnt), Mat4.toFloat(Mat4.mul(Mat4.scale(DriveScene.UNIT), Mat4.translate(-east, -height, north))));
        return true;
    }

    private void request(GroundSource src, GroundPatch patch, GroundSource.Result same) {
        building = true;
        final Object lines = src.lines();
        final GroundSource.Result reuse = spare;
        spare = null;
        final long started = android.os.SystemClock.elapsedRealtime();
        worker.execute(() -> {
            GroundSource.Result r;
            try {
                r = src.build(patch, lines, same, reuse);
            } catch (RuntimeException | OutOfMemoryError ex) {
                r = new GroundSource.Result();
                r.failure = "Map ground: could not be made (" + ex + ")";
            }
            final GroundSource.Result done = r;
            main.post(() -> arrived(src, done, started));
        });
    }

    private void arrived(GroundSource src, GroundSource.Result r, long startedMs) {
        building = false;
        if (destroyed) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (r == null || r.failure != null || r.surface == null || !usable(r.picture, r.surface.patch.tex)) {
            failLat = follow.lat();
            failLon = follow.lon();
            retryAtMs = now + RETRY_MS;
            failNote = r == null || r.failure == null ? NO_IMAGERY : r.failure;
            return;
        }
        failLat = Double.NaN;
        boolean moved = current == null || r.surface != current.surface;
        Trail.step("map ground: install " + r.picture.getWidth() + " px" + (moved ? " and mesh" : ""));
        Texture t = pictures.get(r.picture.getWidth());
        if (t == null) {
            t = texture(r.picture.getWidth(), r.picture.getHeight(), true);
            pictures.put(r.picture.getWidth(), t);
        }
        TextureHelper.setBitmap(engine, t, 0, r.picture);
        t.generateMipmaps(engine);
        groundMi.setParameter("near", t, groundSampler);
        groundMi.setParameter("far", t, groundSampler);
        if (moved && r.vertices != null && r.vertices.remaining() == GroundPatch.VERTS * GroundPatch.VERTEX_FLOATS * 4)
            groundVb.setBufferAt(engine, 0, r.vertices);
        Trail.step("map ground: installed");
        r.builtMs = now;
        // the one before is free to be painted over next time (the graphics chip took its pixels long ago)
        spare = current;
        current = r;
        okNote = "Map ground: on, " + r.detail;
        Diag.info(DiagLog.GFX, "map ground: " + r.detail + ", ready " + (now - startedMs) + " ms after it was asked for");
        if (onChange != null) onChange.run();
    }

    /** Only a picture Filament will take whole: anything else would abort the app, not throw. */
    private static boolean usable(Bitmap b, int tex) {
        return b != null && !b.isRecycled() && b.getConfig() == Bitmap.Config.ARGB_8888 && b.getWidth() == tex && b.getHeight() == tex
                && (tex == GroundPatch.TEX_SHARP || tex == GroundPatch.TEX_FAST);
    }

    /** The truck's turn (radians, TruckPose's frame) for the way the Jeep is heading. */
    double yaw() { return GroundPatch.yawFor(follow.bearingDeg()); }

    /** Compass degrees the Jeep is heading: the chase camera sits behind this. */
    double bearingDeg() { return follow.bearingDeg(); }

    /** How the ground tilts a truck turned to yawRad where the Jeep stands (see GroundPatch.tilt). */
    double[] tilt(double yawRad) {
        if (current == null) return Mat4.identity();
        double bearing = Math.toDegrees(Math.PI - yawRad);
        double[] s = current.surface.slope(east, north, bearing, WHEELBASE_M, TRACK_M);
        return GroundPatch.tilt(yawRad, s[0], s[1]);
    }

    /** Lays the shadow under the truck (its turn and the ground's tilt) and sets how bright everything is (1 as painted). */
    void place(double yawRad, double[] tilt, float gain) {
        if (destroyed) return;
        TransformManager tm = engine.getTransformManager();
        tm.setTransform(tm.getInstance(shadowEnt), Mat4.toFloat(Mat4.mul(tilt,
                Mat4.mul(Mat4.rotate(new double[]{0, 1, 0}, yawRad), Mat4.scale(DriveScene.UNIT)))));
        if (gain != lastGain) {
            lastGain = gain;
            groundMi.setParameter("tint", gain, gain, gain, 1f);
            groundMi.setParameter("haze", HAZE[0] * gain, HAZE[1] * gain, HAZE[2] * gain, 1f);
            skyMi.setParameter("tint", gain, gain, gain, 1f);
        }
    }

    /** True while the shown position is still catching up with the GPS, or a square is on its way. */
    boolean moving(long nowMs) { return follow.moving(nowMs); }

    void show(boolean on) {
        if (on == inScene || destroyed) return;
        inScene = on;
        for (int ent : new int[]{skyEnt, groundEnt, shadowEnt}) {
            if (on) scene.addEntity(ent);
            else scene.removeEntity(ent);
        }
    }

    void destroy() {
        if (destroyed) return;
        show(false);
        destroyed = true;
        worker.shutdown();              // a square being made finishes and is dropped
        Trail.step("map ground: destroy");
        for (int ent : new int[]{skyEnt, groundEnt, shadowEnt}) {
            engine.destroyEntity(ent);
            EntityManager.get().destroy(ent);
        }
        for (VertexBuffer v : new VertexBuffer[]{groundVb, skyVb, shadowVb}) engine.destroyVertexBuffer(v);
        for (IndexBuffer i : new IndexBuffer[]{groundIb, skyIb, shadowIb}) engine.destroyIndexBuffer(i);
        // instances before their materials, and only once nothing draws with them
        for (MaterialInstance mi : new MaterialInstance[]{groundMi, skyMi, shadowMi}) engine.destroyMaterialInstance(mi);
        for (Texture t : pictures.values()) engine.destroyTexture(t);
        pictures.clear();
        engine.destroyTexture(skyTex);
        if (shadowTex != null) engine.destroyTexture(shadowTex);
        engine.destroyTexture(blank);
        engine.destroyMaterial(solid);
        engine.destroyMaterial(seeThrough);
        current = spare = null;
        Trail.step("map ground: destroyed");
    }
}
