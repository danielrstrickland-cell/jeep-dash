package com.strickland.jeepdash.scene;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.google.android.filament.ColorGrading;
import com.google.android.filament.Engine;
import com.google.android.filament.EntityManager;
import com.google.android.filament.LightManager;
import com.google.android.filament.ToneMapper;
import com.strickland.jeepdash.core.HoloFraming;
import com.strickland.jeepdash.core.QualityMode;
import com.strickland.jeepdash.core.SpringDamper;
import com.strickland.jeepdash.core.TruckPose;

import java.nio.ByteBuffer;

/**
 * The Holo face's 3D scene: the truck on its platform under a dark studio light with a cyan rim from behind,
 * moving with the motion model (TruckMotion via MotionFeed). Or the Drive scene: the same truck in a painted garage
 * while parked and in a rolling shot on a painted highway once it moves (Backdrop, DriveScene), or, with Map ground on,
 * on the real ground where the Jeep is (MapGround, core GroundPatch). Tap: it spins round once and settles. Hold: the hood
 * (or else the liftgate) opens, and closes on the next hold or once the truck drives off.
 */
public final class HoloStage implements Stage {
    /** Default brightness of the studio light; the owner's Lighting setting moves the camera's exposure from here. */
    static final float IBL_LUX = 40_000, KEY_LUX = 70_000, RIM_LUMENS = 2_400_000;

    public interface Listener {
        /** The model loaded (summary of what moves) or failed (message). */
        void onModel(String summary, String error);
    }

    private final Context context;
    private final MotionFeed feed;
    private final HoloState state;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SpringDamper spin = new SpringDamper(0.45, 0.62), hood = new SpringDamper(0.8, 0.85);
    private SceneHost host;
    private Ibl ibl;
    private ColorGrading grading;
    private int key, rimLeft, rimRight;
    private TruckModel truck;
    private ShadowFloor floor;
    private String kind = QualityMode.STAND_IN, mode = QualityMode.HIGH;
    private boolean loading, attached, shadow;
    private int loadSerial;
    private double lastAlong;
    private double wheel, lastYaw = Double.NaN, lastPitch = Double.NaN, lastZoom = 1;
    private final com.strickland.jeepdash.core.OrbitView orbit = new com.strickland.jeepdash.core.OrbitView();
    // the Drive scene (the owner's approved mockups): parked in the garage, a rolling shot on the highway once moving
    private boolean drive;
    private Backdrop backdrop;
    private final com.strickland.jeepdash.core.DriveScene world = new com.strickland.jeepdash.core.DriveScene();
    private Ibl garageIbl, highwayIbl;
    private ColorGrading plain;
    private int place;
    private float lastLight = -1;
    // Map ground (Holo settings): in the Drive scene, the truck on the real ground where the Jeep is, when the GPS
    // has a fix and the map's imagery for the spot is on the tablet. Otherwise the garage and highway as before.
    private GroundSource groundSource;
    private MapGround ground;
    /** A third place beside DriveArt.GARAGE and HIGHWAY. */
    private static final int MAP = 4;
    /** The chase camera: behind the truck, about 11 m back and 3.5 m up through a wider lens, the horizon a quarter of the way down. */
    static final double MAP_FOV_DEG = 45, MAP_ZOOM = 0.62, MAP_PITCH_DEG = 0;
    /** After dark (by the clock) the ground and sky are shown this bright and the truck's light is turned down to match. */
    static final float MAP_NIGHT = 0.3f;
    private android.graphics.Bitmap pendingTv;
    /** The truck's turn in the Drive scene: its front and driver's side toward the camera. The scenery lies along it. */
    static final double DRIVE_YAW_DEG = -45;
    /** The Drive scene's lens (wider than the projector room's, so the camera rides closer), zoom and lower camera. */
    static final double DRIVE_FOV_DEG = 38, DRIVE_ZOOM = 0.8, DRIVE_PITCH_DEG = -7;
    static final float GARAGE_IBL_LUX = 35_000, GARAGE_KEY_LUX = 15_000;
    /** The garage floor's reflection is gone by this far (degrees) from the camera it was painted for. */
    static final double GLOSS_FADE_DEG = 14;
    private int width = 1, height = 1;
    private float exposureEv;

    public HoloStage(Context c, MotionFeed feed, HoloState state, Listener listener) {
        this.context = c.getApplicationContext();
        this.feed = feed;
        this.state = state;
        this.listener = listener;
    }

    @Override
    public void attach(SceneHost h) {
        host = h;
        attached = true;
        Engine e = h.engine;
        Trail.step("Holo attach: IBL");
        try {
            ibl = Ibl.load(e, ModelStore.asset(context, "scene/holo_ibl.ktx"), IBL_LUX);
        } catch (java.io.IOException ex) {
            ibl = null;
        }
        if (ibl != null) h.scene.setIndirectLight(ibl.light);
        Trail.step("lights");
        key = EntityManager.get().create();
        new LightManager.Builder(LightManager.Type.DIRECTIONAL)
                .color(0.96f, 0.98f, 1.0f)
                .intensity(KEY_LUX)
                .direction(0.45f, -0.75f, -0.5f)
                .castShadows(false)
                .build(e, key);
        h.scene.addEntity(key);
        rimLeft = rim(e, -3.2f);
        rimRight = rim(e, 3.2f);
        h.scene.addEntity(rimLeft);
        h.scene.addEntity(rimRight);
        Trail.step("color grading");
        // a touch of the hologram's cyan over the whole truck
        grading = new ColorGrading.Builder()
                .toneMapper(new ToneMapper.Filmic())
                .slopeOffsetPower(new float[]{0.95f, 1.0f, 1.05f}, new float[]{0f, 0.002f, 0.004f}, new float[]{1f, 1f, 1f})
                .build(e);
        h.filamentView.setColorGrading(grading);
        setExposure(exposureEv);
        if (drive) enterDrive();
        Trail.step("shadow " + shadow);
        applyShadow();
        Trail.step("load model " + ModelStore.pick(context, mode));
        reload();
    }

    /** The projector room, or the Drive scene (garage and highway). */
    public void setDrive(boolean on) {
        if (on == drive) return;
        drive = on;
        if (!attached) return;
        if (on) enterDrive();
        else leaveDrive();
        lastYaw = Double.NaN;
        orbit.reset();
        host.requestFrame();
    }

    public boolean drive() { return drive; }

    /** The Drive scene's older look (no reflections, one time of day) or the new one: the scene is made again with its own files. */
    public void setClassic(boolean on) {
        if (on == classic) return;
        classic = on;
        if (!attached || !drive) return;
        leaveDrive();
        enterDrive();
        lastYaw = Double.NaN;
        host.requestFrame();
    }

    private boolean classic;

    /** The wall TV's picture in the garage (DriveArt.TV_W by TV_H), drawn by the dash. */
    public void setTv(android.graphics.Bitmap b) {
        pendingTv = b;
        if (backdrop != null && b != null) {
            backdrop.setTv(b);
            host.requestFrame();
        }
    }

    /**
     * Map ground on (a source of position and pictures) or off (null). It only shows in the Drive scene, and only
     * while the source has a GPS fix and stored imagery for the spot.
     */
    public void setMapGround(GroundSource source) {
        if (source == groundSource) return;
        groundSource = source;
        if (!attached || !drive) return;
        if (source == null) dropGround();
        else makeGround();
        host.requestFrame();
    }

    /** True while the truck is standing on the Map ground (not the garage or highway). */
    public boolean onMapGround() { return drive && place == MAP; }

    private void makeGround() {
        if (ground != null || groundSource == null || host == null) return;
        try {
            ground = new MapGround(context, host.engine, host.scene);
            final SceneHost h = host;
            ground.onChange(h::requestFrame);
        } catch (java.io.IOException | RuntimeException ex) {
            ground = null;
            groundSource.note("Map ground: the 3D view could not make it");
        }
    }

    private void dropGround() {
        if (ground == null) return;
        if (place == MAP) place = 0;            // the next frame puts the garage or highway back
        ground.destroy();
        ground = null;
        lastYaw = Double.NaN;
    }

    private Ibl light(String asset, float lux) {
        try {
            Ibl l = Ibl.load(host.engine, ModelStore.asset(context, asset), lux);
            // the painted sun and light bars sit where the scenery has them
            if (l != null) l.light.setRotation(turn3(Math.toRadians(DRIVE_YAW_DEG)));
            return l;
        } catch (java.io.IOException | RuntimeException ex) {
            return null;
        }
    }

    /** A turn about the up axis as the 3x3 Filament's light takes (column-major). */
    private static float[] turn3(double rad) {
        float c = (float) Math.cos(rad), n = (float) Math.sin(rad);
        return new float[]{c, 0, -n, 0, 1, 0, n, 0, c};
    }

    private void enterDrive() {
        Engine e = host.engine;
        Trail.step("drive scene: enter");
        try {
            if (backdrop == null) backdrop = new Backdrop(context, e, host.scene, Math.toRadians(DRIVE_YAW_DEG), classic);
        } catch (java.io.IOException | RuntimeException ex) {
            backdrop = null;
        }
        garageIbl = light(classic ? "scene/garage_classic_ibl.ktx" : "scene/garage_ibl.ktx", GARAGE_IBL_LUX);
        highwayIbl = null;                      // the time of day's map loads when the highway first shows (place)
        iblLook = -1;
        lookWant = pickLook(0);
        // no hologram cyan here: the film curve alone
        plain = new ColorGrading.Builder().toneMapper(new ToneMapper.Filmic()).build(e);
        host.filamentView.setColorGrading(plain);
        LightManager lm = e.getLightManager();
        for (int rim : new int[]{rimLeft, rimRight}) {
            int ri = lm.getInstance(rim);
            if (ri != 0) lm.setIntensity(ri, 0f);
        }
        host.setSky(new float[]{0f, 0f, 0f, 1f});
        if (backdrop != null && pendingTv != null) backdrop.setTv(pendingTv);
        place = 0;
        lastLight = -1;
        makeGround();
        Trail.step("drive scene: in");
    }

    private void leaveDrive() {
        if (host == null) return;
        Engine e = host.engine;
        dropGround();
        if (backdrop != null) backdrop.destroy();
        backdrop = null;
        host.scene.setIndirectLight(ibl == null ? null : ibl.light);
        if (garageIbl != null) garageIbl.destroy(e);
        if (highwayIbl != null) highwayIbl.destroy(e);
        garageIbl = highwayIbl = null;
        host.filamentView.setColorGrading(grading);
        if (plain != null) e.destroyColorGrading(plain);
        plain = null;
        LightManager lm = e.getLightManager();
        int k = lm.getInstance(key);
        if (k != 0) {
            lm.setIntensity(k, KEY_LUX);
            lm.setColor(k, 0.96f, 0.98f, 1.0f);
            lm.setDirection(k, 0.45f, -0.75f, -0.5f);
        }
        for (int rim : new int[]{rimLeft, rimRight}) {
            int ri = lm.getInstance(rim);
            if (ri != 0) lm.setIntensity(ri, RIM_LUMENS);
        }
        if (ibl != null) ibl.light.setIntensity(IBL_LUX);
        host.setSky(null);
        place = 0;
    }

    /** The highway's time of day (DayLight): what the clock and place say, or the Holo setting's choice. */
    private int pickLook(long nowMs) {
        if (classic) return com.strickland.jeepdash.core.DayLight.DUSK;       // the one it was painted under
        double lat = com.strickland.jeepdash.core.DayLight.HOME_LAT, lon = com.strickland.jeepdash.core.DayLight.HOME_LON;
        if (groundSource != null && nowMs != 0 && groundSource.fix(nowMs, lookFix)) {
            lat = lookFix.lat;
            lon = lookFix.lon;
        }
        return com.strickland.jeepdash.core.DayLight.chosen(state.timeChoice, lat, lon, System.currentTimeMillis());
    }

    private final GroundSource.Fix lookFix = new GroundSource.Fix();
    /** The look in force on the highway, the one the clock now asks for (taken up at the next dip to black), the one the loaded map is for. */
    private int lookNow = com.strickland.jeepdash.core.DayLight.DUSK, lookWant = lookNow, iblLook = -1, lastChoice;

    /** Swaps the scenery and the truck's light to the garage, the highway or the Map ground (lit like the highway). */
    private void place(int where) {
        place = where;
        boolean road = where != com.strickland.jeepdash.core.DriveArt.GARAGE;
        if (road) {
            // the Map ground has its own night (MAP_NIGHT): it keeps the light it always had
            lookNow = where == MAP ? com.strickland.jeepdash.core.DayLight.DUSK : lookWant;
            if (backdrop != null) backdrop.setLook(com.strickland.jeepdash.core.DayLight.look(lookNow));
        }
        if (backdrop != null) backdrop.show(where == MAP ? 0 : where);
        if (ground != null) ground.show(where == MAP);
        lastYaw = Double.NaN;                   // the camera differs between the places
        if (road && iblLook != lookNow) {
            // the map for this time of day: loaded, set, and only then the old one let go
            Ibl old = highwayIbl;
            highwayIbl = light("scene/highway_" + (classic ? "classic" : com.strickland.jeepdash.core.DayLight.NAMES[lookNow]) + "_ibl.ktx",
                    (float) com.strickland.jeepdash.core.DayLight.look(lookNow).iblLux);
            iblLook = lookNow;
            if (highwayIbl != null) host.scene.setIndirectLight(highwayIbl.light);
            if (old != null) {
                host.scene.setIndirectLight(highwayIbl == null ? null : highwayIbl.light);
                old.destroy(host.engine);
            }
        }
        Ibl l = road ? highwayIbl : garageIbl;
        if (l == null) l = ibl;
        host.scene.setIndirectLight(l == null ? null : l.light);
        LightManager lm = host.engine.getLightManager();
        int k = lm.getInstance(key);
        if (k != 0) {
            if (road) {
                // the low sun the road was painted under: from ahead and to the Jeep's left
                com.strickland.jeepdash.core.DayLight.Look look = com.strickland.jeepdash.core.DayLight.look(lookNow);
                double yaw = Math.toRadians(DRIVE_YAW_DEG), x = look.sunDir[0], y = look.sunDir[1], z = look.sunDir[2],
                        n = Math.sqrt(x * x + y * y + z * z);
                lm.setColor(k, (float) look.sunColor[0], (float) look.sunColor[1], (float) look.sunColor[2]);
                lm.setDirection(k, (float) ((x * Math.cos(yaw) + z * Math.sin(yaw)) / n), (float) (y / n),
                        (float) ((-x * Math.sin(yaw) + z * Math.cos(yaw)) / n));
            } else {
                lm.setColor(k, 0.95f, 0.97f, 1.0f);
                lm.setDirection(k, 0.15f, -0.97f, -0.2f);
            }
        }
        lastLight = -1;
    }

    /** The truck's light through a dip to black (0..1). */
    private void dim(float light) {
        boolean road = place != com.strickland.jeepdash.core.DriveArt.GARAGE;
        LightManager lm = host.engine.getLightManager();
        int k = lm.getInstance(key);
        com.strickland.jeepdash.core.DayLight.Look look = com.strickland.jeepdash.core.DayLight.look(lookNow);
        if (k != 0) lm.setIntensity(k, (road ? (float) look.sunLux : GARAGE_KEY_LUX) * light);
        if (road && highwayIbl != null) highwayIbl.light.setIntensity((float) look.iblLux * light);
        else if (!road && garageIbl != null) garageIbl.light.setIntensity(GARAGE_IBL_LUX * light);
        else if (ibl != null) ibl.light.setIntensity(IBL_LUX * light);
    }

    /** The Quality mode in force: picks the truck file for it and Ultra's shadow. */
    public void setMode(QualityMode q) {
        mode = q.name;
        shadow = q.shadow;
        if (!attached) return;
        applyShadow();
        if (!ModelStore.pick(context, mode).equals(kind)) reload();
    }

    private void applyShadow() {
        if (host == null) return;
        LightManager lm = host.engine.getLightManager();
        int li = lm.getInstance(key);
        if (li != 0) lm.setShadowCaster(li, shadow);
        if (shadow && floor == null) {
            try {
                Trail.step("shadow floor");
                floor = new ShadowFloor(host.engine, host.scene, ModelStore.asset(context, "scene/shadow_catcher.filamat"), 4f);
            } catch (java.io.IOException | RuntimeException e) {
                floor = null;                     // no shadow, everything else as Ultra
            }
        } else if (!shadow && floor != null) {
            floor.destroy(host.engine, host.scene);
            floor = null;
        }
        if (truck != null) truck.setCastShadows(shadow);
        host.requestFrame();
    }

    /** A cyan spot behind the truck, aimed at it: its light grazes the edges as a rim. */
    private static int rim(Engine e, float x) {
        int ent = EntityManager.get().create();
        float px = x, py = 2.6f, pz = -4.2f, tx = 0, ty = 0.9f, tz = 0;
        float dx = tx - px, dy = ty - py, dz = tz - pz, l = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        new LightManager.Builder(LightManager.Type.SPOT)
                .color(0.25f, 0.85f, 1.0f)
                .intensity(RIM_LUMENS)
                .position(px, py, pz)
                .direction(dx / l, dy / l, dz / l)
                .falloff(14f)
                .spotLightCone((float) Math.toRadians(16), (float) Math.toRadians(32))
                .castShadows(false)
                .build(e, ent);
        return ent;
    }

    /** -2..+2: the owner's Lighting setting. */
    public void setExposure(float ev) {
        exposureEv = Math.max(-2, Math.min(2, ev));
        if (host != null) host.camera.setExposure(16f, 1f / 125f, (float) (100 * Math.pow(2, exposureEv)));
        if (host != null) host.requestFrame();
    }

    /** The model on show (a ModelStore slot, QualityMode.TWO_K or STAND_IN). */
    public String modelKind() { return kind; }

    /** True once the model on show has finished loading, textures included. */
    public boolean modelReady() { return !loading && truck != null && truck.loaded(); }

    /** Load the model this mode shows again, e.g. after a new one was picked or ModelStore.setActive. */
    public void reload() { load(ModelStore.pick(context, mode)); }

    private void load(String which) {
        kind = which;
        if (!attached) return;
        final int serial = ++loadSerial;
        final String k = which;
        loading = true;
        new Thread(() -> {
            ByteBuffer data = null;
            String error = null;
            try {
                data = ModelStore.read(context, k);
                if (!QualityMode.STAND_IN.equals(k)) ModelStore.noteTriangles(context, k, ModelStore.countTriangles(data));
            } catch (java.io.IOException | OutOfMemoryError ex) {
                error = "Could not read the model file.";
            }
            final ByteBuffer d = data;
            final String err = error;
            main.post(() -> install(serial, d, err));
        }, "truck-model").start();
    }

    private void install(int serial, ByteBuffer data, String error) {
        if (!attached || serial != loadSerial) return;
        loading = false;
        if (truck != null) {
            truck.destroy();
            truck = null;
        }
        if (data != null) {
            try {
                Trail.step("install model " + kind + " " + data.remaining() + " bytes");
                truck = TruckModel.load(host.engine, host.scene, data);
                Trail.step("model installed");
            } catch (RuntimeException ex) {
                error = ex.getMessage() == null ? "The 3D view could not read that model." : ex.getMessage();
            }
        }
        if (truck == null && !QualityMode.STAND_IN.equals(kind)) {
            // the owner's model failed: show the stand-in rather than nothing
            listener.onModel(null, error);
            load(QualityMode.STAND_IN);
            return;
        }
        if (truck != null) truck.setCastShadows(shadow);
        if (truck != null) {
            double s = TruckModel.LENGTH / Math.max(1e-6, truck.rig.length);
            state.truckWidth = truck.rig.width * s;
            state.truckHeight = truck.rig.height * s;
            state.canOpen = truck.rig.hood.length > 0 || truck.rig.gate.length > 0;
            listener.onModel(truck.rig.summary(), null);
        } else {
            listener.onModel(null, error);
        }
        lastYaw = Double.NaN;
        host.requestFrame();
    }

    /** Drag on the truck: swing the view round it (dp moved). */
    public void drag(float dxDp, float dyDp) {
        orbit.drag(dxDp, dyDp);
        if (host != null) host.requestFrame();
    }

    /** Pinch on the truck: the fingers' spread now over before. */
    public void pinch(float ratio) {
        orbit.pinch(ratio);
        if (host != null) host.requestFrame();
    }

    /** Double tap: the view and the truck back where they started. */
    public void resetView() {
        orbit.reset();
        spin.setTarget(360 * Math.round(spin.value() / 360));
        if (host != null) host.requestFrame();
    }

    /** Tap: one turn round, then back where it was. */
    public void spin() {
        spin.setTarget(spin.target() + 360);
        if (host != null) host.requestFrame();
    }

    /** Hold: open or close the hood (or the liftgate). False when the model has neither. */
    public boolean toggleOpen() {
        if (truck == null || truck.rig.hood.length == 0 && truck.rig.gate.length == 0) return false;
        double open = truck.rig.hood.length > 0 ? TruckPose.HOOD_OPEN_DEG : TruckPose.GATE_OPEN_DEG;
        hood.setTarget(hood.target() > 0 ? 0 : open);
        if (host != null) host.requestFrame();
        return true;
    }

    /** Brake lamps from the speed falling; running lights and headlamps by the clock (7 pm to 7 am) while rolling. */
    private final com.strickland.jeepdash.core.LampLogic lamps = new com.strickland.jeepdash.core.LampLogic();
    private boolean night;
    private long nightCheckedMs, lookCheckedMs;

    @Override
    public void resize(int w, int h) {
        width = Math.max(1, w);
        height = Math.max(1, h);
        lastYaw = Double.NaN;
    }

    @Override
    public boolean frame(long nowMs, double dt) {
        feed.step(nowMs);
        boolean busy = loading;
        if (truck != null) busy |= truck.update();
        spin.step(dt);
        hood.step(dt);
        if (spin.settled(0.2, 1) && spin.target() >= 360) spin.shift(-360 * Math.floor(spin.target() / 360));
        // the highway demo: the scene, the wheels and the lamps run as if rolling; the gauges keep the real readings
        double speed = com.strickland.jeepdash.core.DriveScene.shown(feed.motion.speedMps(), drive && state.roadDemo);
        if (speed > 1.5 && hood.target() > 0) hood.setTarget(0);      // driving off closes it
        if (nowMs - nightCheckedMs > 60_000 || nightCheckedMs == 0) {
            nightCheckedMs = nowMs;
            night = com.strickland.jeepdash.core.NightHours.dark(com.strickland.jeepdash.core.NightHours.AUTO,
                    java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY));
        }
        // the highway's time of day: the clock's look is taken up at the next dip to black; a change in Holo settings at once
        if (drive) {
            boolean chosen = state.timeChoice != lastChoice;
            if (chosen || nowMs - lookCheckedMs > 30_000) {
                lookCheckedMs = nowMs;
                lastChoice = state.timeChoice;
                lookWant = pickLook(nowMs);
                if (chosen && lookWant != lookNow && place == com.strickland.jeepdash.core.DriveArt.HIGHWAY) {
                    place(place);
                    lastLight = -1;
                }
            }
        }
        // Map ground: only with a real position and stored imagery for it; the highway demo keeps the painted highway
        boolean map = drive && ground != null && groundSource != null && !state.roadDemo && ground.frame(nowMs, dt, groundSource);
        if (drive) {
            world.step(dt, speed);
            int where = map ? MAP : world.highway() ? com.strickland.jeepdash.core.DriveArt.HIGHWAY : com.strickland.jeepdash.core.DriveArt.GARAGE;
            if (where != place) place(where);
            // no dip to black on the Map ground: the truck is where it is
            float light = map ? (night ? MAP_NIGHT : 1f) : (float) world.light();
            if (backdrop != null && !map) {
                // the floor's reflection was painted for the usual camera: it fades as the view swings away from it
                double away = Math.hypot(feed.parallax.yawDeg() + orbit.yawDeg(), orbit.pitchWith(feed.parallax.pitchDeg()));
                float glossFade = (float) Math.max(0, 1 - away / GLOSS_FADE_DEG);
                float tail = (float) (0.35 + 0.65 * lamps.brake());
                backdrop.update(world, light * (float) Math.pow(2, exposureEv), Math.toRadians(DRIVE_YAW_DEG) + Math.toRadians(spin.value()),
                        glossFade, tail);
            }
            if (light != lastLight) {
                dim(light);
                lastLight = light;
            }
            state.highway = map || world.highway();
            state.sceneLight = map ? 1f : light;
            busy |= world.moving() || state.roadDemo && !world.highway() || map && ground.moving(nowMs);
        }
        // the pull out of the garage and the backing in turn the wheels too (the catch-up on the highway is the road's speed already)
        double along = drive && !map ? world.offset() : 0;
        double rolled = drive && !map && !world.highway() ? along - lastAlong : speed * dt;
        lastAlong = along;
        wheel = (wheel + rolled / com.strickland.jeepdash.core.TruckMotion.TIRE_RADIUS_M) % (2 * Math.PI);
        lamps.step(dt, speed);
        busy |= lamps.changing();

        // the camera, swung a little by the parallax
        // on the Map ground it sits behind the truck (a chase camera): the world is north up, the camera turns with the bearing
        double py = feed.parallax.yawDeg() + orbit.yawDeg() - (map ? ground.bearingDeg() : 0);
        double pp = orbit.pitchWith(feed.parallax.pitchDeg() + (map ? MAP_PITCH_DEG : drive ? DRIVE_PITCH_DEG : 0));
        double zoom = orbit.zoom() * (map ? MAP_ZOOM : drive ? DRIVE_ZOOM : 1);
        state.parallaxYaw = py;
        state.parallaxPitch = pp;
        state.hudYaw = feed.parallax.yawDeg();
        state.hudPitch = feed.parallax.pitchDeg();
        // under a twentieth of a degree is less than a pixel: the sensor's jitter alone must not keep the GPU drawing
        boolean camMoved = Double.isNaN(lastYaw) || Math.abs(py - lastYaw) > 0.05 || Math.abs(pp - lastPitch) > 0.05
                || zoom != lastZoom;
        if (camMoved) {
            lastYaw = py;
            lastPitch = pp;
            lastZoom = zoom;
            HoloFraming f = HoloFraming.fit(width / (double) height, TruckModel.LENGTH, state.truckWidth, state.truckHeight, py, pp, zoom,
                    map ? MAP_FOV_DEG : drive ? DRIVE_FOV_DEG : HoloFraming.FOV_DEG);
            state.framing = f;
            // the ground runs right under the camera: a near plane close in (the far one only matters for culling, and nothing here is culled)
            host.camera.setProjection(f.fovDeg, f.aspect, map ? Math.min(f.near, 0.5) : f.near, f.far, com.google.android.filament.Camera.Fov.VERTICAL);
            host.camera.lookAt(f.eye[0], f.eye[1], f.eye[2], f.target[0], f.target[1], f.target[2], 0, 1, 0);
        }
        // on the Map ground the truck points the way the Jeep is heading and lies on the slope under it
        double mapYaw = map ? ground.yaw() + Math.toRadians(spin.value()) : 0;
        double[] onGround = map ? ground.tilt(mapYaw) : null;
        if (map) ground.place(mapYaw, onGround, lastLight * (float) Math.pow(2, exposureEv));
        if (truck != null) {
            double yaw = map ? mapYaw : Math.toRadians((drive ? DRIVE_YAW_DEG : BASE_YAW_DEG) + spin.value());
            double open = Math.toRadians(hood.value());
            boolean hoodPart = truck.rig.hood.length > 0;
            boolean lightsOn = (drive && !classic && !map ? com.strickland.jeepdash.core.DayLight.look(lookNow).lamps : night) && speed > 0.5;
            truck.setLamps(com.strickland.jeepdash.core.LampLogic.tail(lamps.brake(), lightsOn), com.strickland.jeepdash.core.LampLogic.head(lightsOn));
            truck.pose(yaw, feed.motion.rollDeg(), feed.motion.pitchDeg(), Math.toRadians(feed.motion.steerDeg()), wheel,
                    hoodPart ? open : 0, hoodPart ? 0 : open, along * com.strickland.jeepdash.core.DriveScene.UNIT, onGround);
        }
        return busy || camMoved || feed.motion.moving() || !spin.settled(0.05, 0.5) || !hood.settled(0.05, 0.5);
    }

    /** The truck faces the viewer's lower left, like the mockup: its front and its driver's side show. */
    static final double BASE_YAW_DEG = -55;

    @Override
    public void detach(SceneHost h) {
        if (drive) leaveDrive();
        attached = false;
        loadSerial++;
        if (truck != null) truck.destroy();
        truck = null;
        Engine e = h.engine;
        if (floor != null) floor.destroy(e, h.scene);
        floor = null;
        h.scene.setIndirectLight(null);
        if (ibl != null) ibl.destroy(e);
        ibl = null;
        for (int ent : new int[]{key, rimLeft, rimRight}) {
            h.scene.removeEntity(ent);
            e.getLightManager().destroy(ent);
            EntityManager.get().destroy(ent);
        }
        h.filamentView.setColorGrading(null);
        if (grading != null) e.destroyColorGrading(grading);
        grading = null;
        host = null;
    }
}
