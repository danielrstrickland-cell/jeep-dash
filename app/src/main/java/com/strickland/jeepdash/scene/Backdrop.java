package com.strickland.jeepdash.scene;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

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
import com.strickland.jeepdash.core.DayLight;
import com.strickland.jeepdash.core.DriveArt;
import com.strickland.jeepdash.core.DriveScene;
import com.strickland.jeepdash.core.Mat4;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Drive scene's painted scenery in the 3D view: every sheet of DriveArt as a flat rectangle wearing its
 * picture (assets scene/drive, painted by tools/scene). Nothing here is lit or shadowed by the GPU: the light is
 * in the paint, so a whole garage or highway costs about as much as drawing a few photos. The highway's sheets
 * slide and swap between smear lengths as the road goes by.
 */
final class Backdrop {
    /** Where the haze the far road fades into starts and how far it takes (scene units); its colour is the look's. */
    private static final float HAZE_FROM = (float) (90 * DriveScene.UNIT), HAZE_OVER = (float) (420 * DriveScene.UNIT);

    private static final class Piece {
        DriveArt.Sheet sheet;
        int entity;
        MaterialInstance instance;
        VertexBuffer vertices;
        TextureSampler sampler;
        int level = -1;
        boolean inScene;
    }

    private final Context context;
    private final Engine engine;
    private final Scene scene;
    private final Material solid, seeThrough;
    private final IndexBuffer indices;
    private final List<Piece> pieces = new ArrayList<>();
    private final Map<String, Texture> pictures = new HashMap<>();
    private final Texture blank;
    /** The look from before the lamps, the times of day and the floor's reflection: its own materials, which have no lamp parameters. */
    private final boolean classic;
    private Piece tv;
    /** The shadows under the truck: they go where it goes. */
    private final List<Piece> shadows = new ArrayList<>();
    private final double[] placed;
    private double shadowAt;
    /** The time of day the highway is painted under (DayLight), and whether lamp light was on the road last frame. */
    private DayLight.Look look = DayLight.look(DayLight.DUSK);
    private boolean lampsLit;
    private int loaded, showing;

    Backdrop(Context c, Engine e, Scene s, double yawRad, boolean classic) throws IOException {
        context = c;
        engine = e;
        scene = s;
        this.classic = classic;
        solid = material(classic ? "scene/scenery_classic.filamat" : "scene/scenery.filamat");
        seeThrough = material(classic ? "scene/scenery_blend_classic.filamat" : "scene/scenery_blend.filamat");
        ByteBuffer ib = ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder());
        for (short i : new short[]{0, 1, 2, 0, 2, 3}) ib.putShort(i);
        ib.flip();
        indices = new IndexBuffer.Builder().indexCount(6).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(e);
        indices.setBuffer(e, ib);
        Bitmap one = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        one.eraseColor(0xff000000);
        blank = texture(one);
        // metres to scene units, then turned to face the way the truck does
        placed = Mat4.mul(Mat4.rotate(new double[]{0, 1, 0}, yawRad), Mat4.scale(DriveScene.UNIT));
        float[] place = Mat4.toFloat(placed);
        TransformManager tm = e.getTransformManager();
        for (DriveArt.Sheet sheet : DriveArt.sheets()) {
            if (classic && "g_gloss".equals(sheet.name)) continue;
            Piece p = new Piece();
            p.sheet = sheet;
            double[] xyz = sheet.corners(), uv = sheet.uvs();
            ByteBuffer vb = ByteBuffer.allocateDirect(4 * 5 * 4).order(ByteOrder.nativeOrder());
            for (int i = 0; i < 4; i++) {
                vb.putFloat((float) xyz[i * 3]).putFloat((float) xyz[i * 3 + 1]).putFloat((float) xyz[i * 3 + 2]);
                vb.putFloat((float) uv[i * 2]).putFloat((float) uv[i * 2 + 1]);
            }
            vb.flip();
            p.vertices = new VertexBuffer.Builder()
                    .bufferCount(1)
                    .vertexCount(4)
                    .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, 20)
                    .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 12, 20)
                    .build(e);
            p.vertices.setBufferAt(e, 0, vb);
            p.instance = (sheet.blend ? seeThrough : solid).createInstance();
            p.instance.setCullingMode(sheet.oneSided ? Material.CullingMode.BACK : Material.CullingMode.NONE);
            p.sampler = new TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR,
                    sheet.repeatU ? TextureSampler.WrapMode.REPEAT : TextureSampler.WrapMode.CLAMP_TO_EDGE,
                    sheet.repeatV ? TextureSampler.WrapMode.REPEAT : TextureSampler.WrapMode.CLAMP_TO_EDGE,
                    TextureSampler.WrapMode.CLAMP_TO_EDGE);
            // the road is seen at a shallow angle: without this its lines smear into the tarmac a few metres out
            if (sheet.hazy) p.sampler.setAnisotropy(8f);
            p.instance.setParameter("near", blank, p.sampler);
            p.instance.setParameter("far", blank, p.sampler);
            p.instance.setParameter("blend", 0f);
            p.instance.setParameter("uvOffset", 0f, 0f);
            p.instance.setParameter("tint", 1f, 1f, 1f, 1f);
            setHaze(p);
            p.instance.setParameter("hazeRange", HAZE_FROM, HAZE_OVER);
            if (!classic) {                     // setting a parameter a material lacks aborts the app
                p.instance.setParameter("lampPos", 0f, 0f, 0f, 0f);
                p.instance.setParameter("lampDir", 0f, 1f, 0f, (float) (1 / DriveScene.UNIT));
            }
            p.entity = EntityManager.get().create();
            new RenderableManager.Builder(1)
                    .boundingBox(new Box(0, 0, 0, 400, 400, 400))
                    .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, p.vertices, indices)
                    .material(0, p.instance)
                    .culling(false)
                    .castShadows(false)
                    .receiveShadows(false)
                    .priority(sheet.blend ? sheet.order : 4)
                    .build(e, p.entity);
            if (!tm.hasComponent(p.entity)) tm.create(p.entity);
            tm.setTransform(tm.getInstance(p.entity), place);
            if (DriveArt.TV.equals(sheet.name)) tv = p;
            if (DriveArt.isShadow(sheet.name)) shadows.add(p);
            pieces.add(p);
        }
    }

    private void setHaze(Piece p) {
        p.instance.setParameter("haze", (float) look.haze[0], (float) look.haze[1], (float) look.haze[2], p.sheet.hazy ? 1f : 0f);
    }

    private static boolean isSky(Piece p) { return "hw_sky".equals(p.sheet.picture); }

    private String pictureFor(Piece p) { return isSky(p) ? "hw_sky_" + look.name : p.sheet.picture; }

    /**
     * The highway's time of day: the scenery's tint, the haze and the sky's picture change; the painted trees and
     * road stay. Called while the picture is dark (the highway is not on screen), so nothing visibly jumps.
     */
    void setLook(DayLight.Look l) {
        if (l == look) return;
        look = l;
        for (Piece p : pieces) {
            if ((p.sheet.where & DriveArt.HIGHWAY) == 0) continue;
            setHaze(p);
            if (isSky(p) && p.level >= 0) {
                Texture t = picture(pictureFor(p));
                p.instance.setParameter("near", t, p.sampler);
                p.instance.setParameter("far", t, p.sampler);
            }
        }
    }

    private Material material(String asset) throws IOException {
        byte[] data = ModelStore.asset(context, asset);
        ByteBuffer b = ByteBuffer.allocateDirect(data.length);
        b.put(data);
        b.flip();
        return new Material.Builder().payload(b, data.length).build(engine);
    }

    /**
     * A texture wearing a bitmap, with its smaller copies. The usage has to say GEN_MIPMAPPABLE: this Filament
     * aborts the whole app in generateMipmaps without it (dash-166 died here on the first garage picture; the
     * builder only adds it by itself in Google's own relaxed builds, not in the Maven one).
     */
    private Texture texture(Bitmap b) {
        int levels = 1 + (int) Math.floor(Math.log(Math.max(b.getWidth(), b.getHeight())) / Math.log(2));
        Texture t = new Texture.Builder()
                .width(b.getWidth())
                .height(b.getHeight())
                .levels(levels)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(Texture.InternalFormat.SRGB8_A8)
                .usage(levels > 1 ? Texture.Usage.DEFAULT | Texture.Usage.GEN_MIPMAPPABLE : Texture.Usage.DEFAULT)
                .build(engine);
        TextureHelper.setBitmap(engine, t, 0, b);
        if (levels > 1) t.generateMipmaps(engine);
        return t;
    }

    /** A picture from the assets, read once. Missing: the blank one (the sheet shows black, nothing else breaks). */
    private Texture picture(String name) {
        Texture t = pictures.get(name);
        if (t != null) return t;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        o.inPremultiplied = false;          // the material multiplies colour by see-through itself
        Bitmap b = null;
        try (InputStream in = context.getAssets().open("scene/drive/" + name + ".webp")) {
            b = BitmapFactory.decodeStream(in, null, o);
        } catch (IOException | OutOfMemoryError e) {
            b = null;
        }
        // anything Filament would abort on (it cannot be caught) shows the blank one instead
        if (b != null && b.getConfig() != Bitmap.Config.ARGB_8888) b = b.copy(Bitmap.Config.ARGB_8888, false);
        if (b != null && (b.getWidth() < 1 || b.getHeight() < 1 || b.getWidth() > 4096 || b.getHeight() > 4096)) b = null;
        Trail.step("picture " + name + (b == null ? " missing" : " " + b.getWidth() + "x" + b.getHeight()));
        try {
            t = b == null ? blank : texture(b);
        } catch (RuntimeException e) {
            t = blank;
        }
        // not recycled here: Filament reads the pixels a moment later on its own thread, then lets go of them
        pictures.put(name, t);
        return t;
    }

    /** Reads a place's pictures the first time it is shown (the highway's load hides in the dip to black). */
    private void load(int where) {
        if ((loaded & where) == where) return;
        Trail.step("drive scene: load pictures " + where);
        for (Piece p : pieces) {
            if ((p.sheet.where & where) == 0 || p.level >= 0 || p == tv) continue;
            if (p.sheet.smeared) {
                for (int i = 0; i < DriveScene.LEVELS.length; i++) picture(p.sheet.picture + "_" + i);
                p.level = -2;                   // set by the first update
            } else {
                Texture t = picture(pictureFor(p));
                p.instance.setParameter("near", t, p.sampler);
                p.instance.setParameter("far", t, p.sampler);
                p.level = 0;
            }
        }
        loaded |= where;
        Trail.step("drive scene: pictures in");
    }

    /** Shows the garage (DriveArt.GARAGE), the highway (HIGHWAY) or nothing (0). */
    void show(int where) {
        if (where != 0) load(where);
        showing = where;
        for (Piece p : pieces) {
            boolean in = (p.sheet.where & where) != 0;
            if (in == p.inScene) continue;
            if (in) scene.addEntity(p.entity);
            else scene.removeEntity(p.entity);
            p.inScene = in;
        }
    }

    /** One frame: the road slid along and smeared for its speed; every sheet as bright as the picture is (0..1 and up). */
    void update(DriveScene d, float gain, double truckYawRad, float glossFade, float tail) {
        double at = d.offset();
        if (at != shadowAt) {
            shadowAt = at;
            TransformManager tm = engine.getTransformManager();
            float[] m = Mat4.toFloat(Mat4.mul(placed, Mat4.translate(0, 0, at)));
            for (Piece p : shadows) tm.setTransform(tm.getInstance(p.entity), m);
        }
        double blur = d.blur();
        int level = DriveScene.level(blur);
        float blend = (float) DriveScene.blend(blur);
        // the truck's lamps on the road (the highway at night): where it is, which way it faces, how bright
        boolean lamps = !classic && look.lamps && showing == DriveArt.HIGHWAY;
        float nx = (float) Math.sin(truckYawRad), nz = (float) Math.cos(truckYawRad);
        float head = lamps ? (float) (DayLight.HEAD_GAIN * look.lampGain) * gain : 0f,
                back = lamps ? (float) (DayLight.TAIL_GAIN * look.lampGain) * gain * tail : 0f;
        double ahead = DayLight.HEAD_Z * DriveScene.UNIT + at * DriveScene.UNIT;
        boolean setLamps = lamps || lampsLit;
        lampsLit = lamps;
        for (Piece p : pieces) {
            if (!p.inScene) continue;
            if ((p.sheet.where & DriveArt.HIGHWAY) != 0 && !isSky(p)) {
                p.instance.setParameter("tint", gain * (float) look.tint[0], gain * (float) look.tint[1], gain * (float) look.tint[2], 1f);
                if (setLamps) {
                    p.instance.setParameter("lampPos", (float) (nx * ahead), (float) (DayLight.HEAD_Y * DriveScene.UNIT), (float) (nz * ahead), head);
                    p.instance.setParameter("lampDir", nx, nz, back, (float) (1 / DriveScene.UNIT));
                }
            } else {
                p.instance.setParameter("tint", gain, gain, gain, "g_gloss".equals(p.sheet.name) ? glossFade : 1f);
            }
            if (!p.sheet.smeared) continue;
            if (p.level != level) {
                p.instance.setParameter("near", picture(p.sheet.picture + "_" + level), p.sampler);
                p.instance.setParameter("far", picture(p.sheet.picture + "_" + (level + 1)), p.sampler);
                p.level = level;
            }
            p.instance.setParameter("blend", blend);
            double[] o = DriveArt.slide(p.sheet, d.travelled());
            p.instance.setParameter("uvOffset", (float) o[0], (float) o[1]);
        }
    }

    /** The wall TV's picture (DriveArt.TV_W by TV_H). */
    void setTv(Bitmap b) {
        if (tv == null || b == null || b.getConfig() != Bitmap.Config.ARGB_8888) return;
        Texture t = pictures.get(DriveArt.TV);
        if (t == null) {
            t = texture(b);
            pictures.put(DriveArt.TV, t);
            tv.instance.setParameter("near", t, tv.sampler);
            tv.instance.setParameter("far", t, tv.sampler);
        } else {
            TextureHelper.setBitmap(engine, t, 0, b);
            t.generateMipmaps(engine);
        }
    }

    int showing() { return showing; }

    void destroy() {
        show(0);
        for (Piece p : pieces) {
            engine.destroyEntity(p.entity);
            EntityManager.get().destroy(p.entity);
            engine.destroyVertexBuffer(p.vertices);
            engine.destroyMaterialInstance(p.instance);
        }
        pieces.clear();
        engine.destroyIndexBuffer(indices);
        for (Texture t : pictures.values()) if (t != blank) engine.destroyTexture(t);
        pictures.clear();
        engine.destroyTexture(blank);
        engine.destroyMaterial(solid);
        engine.destroyMaterial(seeThrough);
    }
}
