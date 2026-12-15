package com.strickland.jeepdash.scene;

import com.google.android.filament.Box;
import com.google.android.filament.Engine;
import com.google.android.filament.EntityManager;
import com.google.android.filament.RenderableManager;
import com.google.android.filament.Scene;
import com.google.android.filament.TransformManager;
import com.google.android.filament.gltfio.AssetLoader;
import com.google.android.filament.gltfio.FilamentAsset;
import com.google.android.filament.gltfio.ResourceLoader;
import com.google.android.filament.gltfio.UbershaderProvider;
import com.strickland.jeepdash.core.Mat4;
import com.strickland.jeepdash.core.TruckPose;
import com.strickland.jeepdash.core.TruckRig;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A truck from a GLB file in a Filament scene: loaded with gltfio (textures decode in the background and parts
 * appear as they are ready), its moving parts found by TruckRig, and posed each frame by TruckPose: placed on the
 * origin, body rolled and pitched, wheels spun and steered, hood and liftgate opened. Any scene can use it.
 */
public final class TruckModel {
    /** The truck's length in the scene; the Holo look's lights and rings are sized for it. */
    public static final double LENGTH = 4.0;

    private final Engine engine;
    private final Scene scene;
    private final UbershaderProvider materials;
    private final AssetLoader loader;
    private final ResourceLoader resources;
    private final FilamentAsset asset;
    private final TransformManager tm;
    private final int[] entities, instances;
    private final double[][] world0, parentWorld0;
    private final int rootInstance;
    private final int[] ready = new int[64];
    private int updates;
    public final TruckRig rig;
    private boolean loaded, destroyed;
    /** The red tail lenses, and this model's own copies of the headlamp lens and reflector materials. */
    private final List<com.google.android.filament.MaterialInstance> tailMats = new ArrayList<>(), headMats = new ArrayList<>();
    private float tailGlow = -1, headGlow = -1;

    private TruckModel(Engine engine, Scene scene, UbershaderProvider materials, AssetLoader loader, ResourceLoader resources,
                       FilamentAsset asset) {
        this.engine = engine;
        this.scene = scene;
        this.materials = materials;
        this.loader = loader;
        this.resources = resources;
        this.asset = asset;
        tm = engine.getTransformManager();
        entities = asset.getEntities();
        instances = new int[entities.length];
        world0 = new double[entities.length][];
        parentWorld0 = new double[entities.length][];
        Map<Integer, Integer> index = new HashMap<>();
        for (int i = 0; i < entities.length; i++) index.put(entities[i], i);
        rootInstance = tm.getInstance(asset.getRoot());
        RenderableManager rm = engine.getRenderableManager();
        float[] m = new float[16];
        Box box = new Box();
        List<double[]> mins = new ArrayList<>(), maxs = new ArrayList<>();
        int[] parent = new int[entities.length];
        for (int i = 0; i < entities.length; i++) {
            int inst = tm.getInstance(entities[i]);
            instances[i] = inst;
            world0[i] = inst == 0 ? Mat4.identity() : Mat4.fromFloat(tm.getWorldTransform(inst, m));
            int pe = inst == 0 ? 0 : tm.getParent(inst);
            Integer pi = index.get(pe);
            parent[i] = pi == null ? -1 : pi;
            int pInst = pe == 0 ? 0 : tm.getInstance(pe);
            parentWorld0[i] = pInst == 0 ? Mat4.identity() : Mat4.fromFloat(tm.getWorldTransform(pInst, m));
            double[] lo = null, hi = null;
            int ri = rm.getInstance(entities[i]);
            if (ri != 0) {
                rm.getAxisAlignedBoundingBox(ri, box);
                float[] c = box.getCenter(), h = box.getHalfExtent();
                lo = new double[]{Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE};
                hi = new double[]{-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
                for (int k = 0; k < 8; k++) {
                    double[] p = Mat4.point(world0[i], new double[]{c[0] + ((k & 1) == 0 ? -h[0] : h[0]),
                            c[1] + ((k & 2) == 0 ? -h[1] : h[1]), c[2] + ((k & 4) == 0 ? -h[2] : h[2])});
                    for (int a = 0; a < 3; a++) {
                        lo[a] = Math.min(lo[a], p[a]);
                        hi[a] = Math.max(hi[a], p[a]);
                    }
                }
            }
            mins.add(lo);
            maxs.add(hi);
        }
        // a node's extent includes everything under it
        for (int i = 0; i < entities.length; i++) {
            double[] lo = mins.get(i), hi = maxs.get(i);
            if (lo == null) continue;
            for (int p = parent[i]; p >= 0; p = parent[p]) {
                double[] plo = mins.get(p), phi = maxs.get(p);
                if (plo == null) {
                    mins.set(p, lo.clone());
                    maxs.set(p, hi.clone());
                } else {
                    for (int a = 0; a < 3; a++) {
                        plo[a] = Math.min(plo[a], lo[a]);
                        phi[a] = Math.max(phi[a], hi[a]);
                    }
                }
            }
        }
        List<TruckRig.Part> parts = new ArrayList<>();
        for (int i = 0; i < entities.length; i++) {
            String name = asset.getName(entities[i]);
            double[] w = world0[i];
            parts.add(new TruckRig.Part(name == null ? "" : name, parent[i], new double[]{w[12], w[13], w[14]}, mins.get(i), maxs.get(i)));
        }
        rig = TruckRig.build(parts);
    }

    /**
     * Starts loading a GLB (a direct buffer holding the whole file) into the scene. Throws IllegalArgumentException
     * with a sentence for the owner when Filament cannot read it.
     */
    public static TruckModel load(Engine engine, Scene scene, ByteBuffer glb) {
        UbershaderProvider materials = new UbershaderProvider(engine);
        AssetLoader loader = new AssetLoader(engine, materials, EntityManager.get());
        ResourceLoader resources = new ResourceLoader(engine);
        Trail.step("gltf createAsset");
        FilamentAsset asset = loader.createAsset(glb);
        if (asset == null) {
            resources.destroy();
            loader.destroy();
            materials.destroyMaterials();
            materials.destroy();
            throw new IllegalArgumentException("The 3D view could not read that model.");
        }
        String[] uris = asset.getResourceUris();
        if (uris != null && uris.length > 0) {
            loader.destroyAsset(asset);
            resources.destroy();
            loader.destroy();
            materials.destroyMaterials();
            materials.destroy();
            throw new IllegalArgumentException("That model needs files beside it. Export it as one .glb with everything packed in.");
        }
        bothSides(asset);
        noCulling(engine, asset);
        int tinted = tintGlass(engine, asset);
        Trail.step("gltf glass tinted " + tinted);
        TruckModel t = new TruckModel(engine, scene, materials, loader, resources, asset);
        t.findLamps();                                  // before textures start loading, so the copies get them too
        Trail.step("gltf asyncBeginLoad");
        resources.asyncBeginLoad(asset);
        Trail.step("gltf releaseSourceData");
        asset.releaseSourceData();
        return t;
    }

    /**
     * Finds what glows: materials named like a red lens (all tail lamps share one), and the clear lens and reflector
     * on parts named like a headlamp. Those two are shared with other lamps, so the headlamps get copies of their own.
     */
    private void findLamps() {
        try {
            for (com.google.android.filament.MaterialInstance mi : asset.getInstance().getMaterialInstances()) {
                String n = mi.getName() == null ? "" : mi.getName().toLowerCase(java.util.Locale.ROOT);
                if (n.contains("lens_red") || n.contains("taillight") || n.contains("brake")) {
                    if (mi.getMaterial().hasParameter("emissiveFactor")) tailMats.add(mi);
                }
            }
            RenderableManager rm = engine.getRenderableManager();
            Map<com.google.android.filament.MaterialInstance, com.google.android.filament.MaterialInstance> copies = new HashMap<>();
            for (int e : asset.getRenderableEntities()) {
                String part = asset.getName(e);
                String pn = part == null ? "" : part.toLowerCase(java.util.Locale.ROOT);
                if (!pn.contains("headlamp") && !pn.contains("headlight")) continue;
                int i = rm.getInstance(e);
                if (i == 0) continue;
                for (int k = 0; k < rm.getPrimitiveCount(i); k++) {
                    com.google.android.filament.MaterialInstance mi = rm.getMaterialInstanceAt(i, k);
                    String n = mi.getName() == null ? "" : mi.getName().toLowerCase(java.util.Locale.ROOT);
                    if (!n.contains("lens_clear") && !n.contains("reflector")) continue;
                    if (!mi.getMaterial().hasParameter("emissiveFactor")) continue;
                    com.google.android.filament.MaterialInstance copy = copies.get(mi);
                    if (copy == null) {
                        copy = com.google.android.filament.MaterialInstance.duplicate(mi, mi.getName() + "_head");
                        copies.put(mi, copy);
                        headMats.add(copy);
                    }
                    rm.setMaterialInstanceAt(i, k, copy);
                }
            }
        } catch (RuntimeException e) {
            // a model whose lamps cannot be found just does not glow
        }
        Trail.step("gltf lamps tail " + tailMats.size() + " head " + headMats.size());
    }

    /** Sets how strongly the tail lenses (red) and the headlamps (warm white) glow; costs nothing to draw. */
    public void setLamps(double tail, double head) {
        if (destroyed) return;
        float t = (float) tail, h = (float) head;
        if (Math.abs(t - tailGlow) > 0.01f) {
            tailGlow = t;
            for (com.google.android.filament.MaterialInstance mi : tailMats) mi.setParameter("emissiveFactor", t, t * 0.01f, t * 0.015f);
        }
        if (Math.abs(h - headGlow) > 0.01f) {
            headGlow = h;
            for (com.google.android.filament.MaterialInstance mi : headMats) mi.setParameter("emissiveFactor", h, h * 0.93f, h * 0.8f);
        }
    }

    /**
     * Draws both faces of every surface. A panel whose faces point inward (a mirrored or flipped part in the source
     * model) was culled from some angles, so a quarter panel vanished as the truck turned. Materials built able to
     * be two-sided also light the far face properly; the others just stop culling.
     */
    private static void bothSides(FilamentAsset asset) {
        try {
            for (com.google.android.filament.MaterialInstance mi : asset.getInstance().getMaterialInstances()) {
                if (mi.getMaterial().isDoubleSided()) mi.setDoubleSided(true);
                else mi.setCullingMode(com.google.android.filament.Material.CullingMode.NONE);
            }
        } catch (RuntimeException e) {
            // a model that will not take it still shows as before
        }
    }

    /**
     * Stops Filament dropping single parts it thinks are off screen. A part's box comes from the file, and once
     * the body rolls or a door hinges that box can be wrong, so a panel could blink out at some angles. The
     * truck is small and always in view, so drawing every part costs nothing.
     */
    private static void noCulling(Engine engine, FilamentAsset asset) {
        RenderableManager rm = engine.getRenderableManager();
        for (int e : asset.getRenderableEntities()) {
            int i = rm.getInstance(e);
            if (i != 0) rm.setCulling(i, false);
        }
    }

    /** True for a material or part name that reads as glass: glass, window, windshield or glazing, but not lamp lenses or mirrors. */
    static boolean isGlassName(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.contains("lens") || n.contains("lamp") || n.contains("light") || n.contains("mirror")) return false;
        return n.contains("glass") || n.contains("window") || n.contains("windshield") || n.contains("windscreen")
                || n.contains("glazing") || n.contains("backlite");
    }

    /**
     * Tints the windows: every material named like glass, or used by a part named like glass, gets a dark smoky
     * green-grey base, low roughness and no metal. A see-through material keeps some see-through; a solid one
     * just turns dark like tinted glass from outside. Returns how many materials were tinted.
     */
    private static int tintGlass(Engine engine, FilamentAsset asset) {
        java.util.Set<com.google.android.filament.MaterialInstance> glass = new java.util.HashSet<>();
        try {
            for (com.google.android.filament.MaterialInstance mi : asset.getInstance().getMaterialInstances())
                if (isGlassName(mi.getName())) glass.add(mi);
            RenderableManager rm = engine.getRenderableManager();
            for (int e : asset.getRenderableEntities()) {
                if (!isGlassName(asset.getName(e))) continue;
                int i = rm.getInstance(e);
                if (i == 0) continue;
                for (int k = 0; k < rm.getPrimitiveCount(i); k++) glass.add(rm.getMaterialInstanceAt(i, k));
            }
            for (com.google.android.filament.MaterialInstance mi : glass) {
                com.google.android.filament.Material m = mi.getMaterial();
                boolean clear = m.getBlendingMode() != com.google.android.filament.Material.BlendingMode.OPAQUE
                        && m.getBlendingMode() != com.google.android.filament.Material.BlendingMode.MASKED;
                if (m.hasParameter("baseColorFactor"))
                    mi.setParameter("baseColorFactor", com.google.android.filament.Colors.RgbaType.LINEAR,
                            0.025f, 0.035f, 0.035f, clear ? 0.78f : 1f);
                if (m.hasParameter("roughnessFactor")) mi.setParameter("roughnessFactor", 0.05f);
                if (m.hasParameter("metallicFactor")) mi.setParameter("metallicFactor", 0f);
                if (m.hasParameter("transmissionFactor")) mi.setParameter("transmissionFactor", 0f);
            }
        } catch (RuntimeException e) {
            // a model that will not take it keeps its own glass
        }
        return glass.size();
    }

    /** Call every frame while loading: finishes textures and adds parts to the scene as they become ready. */
    public boolean update() {
        if (destroyed || loaded) return false;
        if (updates < 2) Trail.step("gltf asyncUpdateLoad " + updates++);
        resources.asyncUpdateLoad();
        int n;
        while ((n = asset.popRenderables(ready)) > 0) {
            int[] some = new int[n];
            System.arraycopy(ready, 0, some, 0, n);
            scene.addEntities(some);
        }
        if (resources.asyncGetLoadProgress() >= 1f) {
            while ((n = asset.popRenderables(ready)) > 0) {
                int[] some = new int[n];
                System.arraycopy(ready, 0, some, 0, n);
                scene.addEntities(some);
            }
            loaded = true;
            Trail.step("gltf load complete");
        }
        return true;
    }

    public boolean loaded() { return loaded; }

    /** Ultra: the truck throws its shadow on the projector base. */
    public void setCastShadows(boolean on) {
        if (destroyed) return;
        RenderableManager rm = engine.getRenderableManager();
        for (int e : asset.getRenderableEntities()) {
            int i = rm.getInstance(e);
            if (i != 0) {
                rm.setCastShadows(i, on);
                rm.setReceiveShadows(i, on);
            }
        }
    }

    /**
     * Poses the truck: turned by yaw (radians) on the origin, body roll and pitch (degrees), front wheels steered
     * (radians, positive left), all wheels turned (radians), hood and liftgate open (radians).
     */
    public void pose(double yaw, double rollDeg, double pitchDeg, double steer, double spin, double hood, double gate) {
        pose(yaw, rollDeg, pitchDeg, steer, spin, hood, gate, 0);
    }

    /** The same, moved along the way it faces by so many scene units (the Drive scene's pull out and back in). */
    public void pose(double yaw, double rollDeg, double pitchDeg, double steer, double spin, double hood, double gate, double along) {
        pose(yaw, rollDeg, pitchDeg, steer, spin, hood, gate, along, null);
    }

    /** The same, then the whole truck laid on a slope: onGround turns it about the origin (Map ground; null for level). */
    public void pose(double yaw, double rollDeg, double pitchDeg, double steer, double spin, double hood, double gate, double along,
                     double[] onGround) {
        if (destroyed) return;
        double[] root = TruckPose.root(rig, LENGTH, yaw, rollDeg, pitchDeg);
        if (along != 0) {
            double[] nose = Mat4.dir(Mat4.rotate(new double[]{0, 1, 0}, yaw), new double[]{0, 0, 1});
            root = Mat4.mul(Mat4.translate(nose[0] * along, 0, nose[2] * along), root);
        }
        if (onGround != null) root = Mat4.mul(onGround, root);
        tm.setTransform(rootInstance, Mat4.toFloat(root));
        double[] body = TruckPose.body(rig, rollDeg, pitchDeg);
        if (rig.hasWheels()) {
            for (int c = 0; c < 4; c++) {
                TruckRig.Corner corner = rig.wheels[c];
                double st = c == TruckRig.FL || c == TruckRig.FR ? steer : 0;
                for (int i : corner.parts)
                    set(i, TruckPose.wheelLocal(corner, world0[i], parentWorld0[i], body, st, spin, rig));
            }
        }
        for (int i : rig.hood) set(i, TruckPose.hinge(world0[i], parentWorld0[i], rig.hoodPivot, rig.left, -hood));
        for (int i : rig.gate) set(i, TruckPose.hinge(world0[i], parentWorld0[i], rig.gatePivot, rig.left, gate));
    }

    private void set(int i, double[] local) {
        if (instances[i] != 0) tm.setTransform(instances[i], Mat4.toFloat(local));
    }

    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        scene.removeEntities(asset.getEntities());
        scene.removeEntity(asset.getRoot());
        resources.asyncCancelLoad();
        loader.destroyAsset(asset);
        for (com.google.android.filament.MaterialInstance mi : headMats) engine.destroyMaterialInstance(mi);
        headMats.clear();
        tailMats.clear();
        resources.destroy();
        loader.destroy();
        materials.destroyMaterials();
        materials.destroy();
    }
}
