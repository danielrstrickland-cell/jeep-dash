package com.strickland.jeepdash.scene;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.view.Surface;
import android.view.TextureView;

import com.google.android.filament.Camera;
import com.google.android.filament.Engine;
import com.google.android.filament.EntityManager;
import com.google.android.filament.Filament;
import com.google.android.filament.Renderer;
import com.google.android.filament.Scene;
import com.google.android.filament.SwapChain;
import com.google.android.filament.View;
import com.google.android.filament.Viewport;
import com.google.android.filament.android.UiHelper;
import com.google.android.filament.gltfio.Gltfio;
import com.strickland.jeepdash.Diag;
import com.strickland.jeepdash.core.QualityMode;

/**
 * Google Filament on a see-through TextureView: the engine, a scene with one camera, and the quality settings of
 * the Holo look's Quality mode (render scale, MSAA, bloom, soft shadow, ambient occlusion). It draws a Stage when
 * HoloLoop says so, on the main thread; Filament does the GPU work on its own thread, so the gauges and the car
 * link do not wait on it.
 */
public final class SceneHost implements UiHelper.RendererCallback {
    private static Boolean loaded;

    /** True when Filament's native code loads on this device (once per run). */
    public static synchronized boolean available() {
        if (loaded == null) {
            try {
                Filament.init();
                Gltfio.init();
                loaded = true;
            } catch (Throwable t) {
                loaded = false;
            }
        }
        return loaded;
    }

    public final TextureView view;
    public final Engine engine;
    public final Scene scene;
    public final View filamentView;
    public final Camera camera;
    private final Renderer renderer;
    private final int cameraEntity;
    private final UiHelper ui = new UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK);
    private SwapChain swapChain;
    private Stage stage;
    private boolean destroyed, failed, moving = true, wasMoving = true;
    private QualityMode quality = QualityMode.of(QualityMode.HIGH);
    private int viewW, viewH, framesMarked;
    /** Frames still to draw though nothing moves (a new size, surface or setting); the last picture stays up otherwise. */
    private int dirtyFrames = 2;

    /** Call only when available() is true. */
    public SceneHost(Context c) {
        Trail.start(c);
        view = new TextureView(c);
        Trail.step("Engine.create");
        engine = Engine.create();
        renderer = engine.createRenderer();
        scene = engine.createScene();
        filamentView = engine.createView();
        cameraEntity = EntityManager.get().create();
        camera = engine.createCamera(cameraEntity);
        camera.setExposure(16f, 1f / 125f, 100f);
        filamentView.setScene(scene);
        filamentView.setCamera(camera);
        // see-through: the Holo backdrop shows round the truck
        filamentView.setBlendMode(View.BlendMode.TRANSLUCENT);
        Renderer.ClearOptions clear = new Renderer.ClearOptions();
        clear.clear = true;
        clear.clearColor = new float[]{0, 0, 0, 0};
        renderer.setClearOptions(clear);
        filamentView.setAntiAliasing(View.AntiAliasing.NONE);
        View.RenderQuality q = new View.RenderQuality();
        q.hdrColorBuffer = View.QualityLevel.MEDIUM;
        filamentView.setRenderQuality(q);
        view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != viewW || b - t != viewH) {
                viewW = r - l;
                viewH = b - t;
                applySize();
            }
        });
        Trail.step("view set up; attach TextureView");
        ui.setOpaque(false);
        ui.setRenderCallback(this);
        ui.attachTo(view);
        setQuality(quality);
    }

    public void setStage(Stage s) {
        if (stage != null) stage.detach(this);
        stage = s;
        if (s != null) {
            s.attach(this);
            int[] size = bufferSize();
            if (size[0] > 0) s.resize(size[0], size[1]);
        }
        requestFrame();
    }

    /** The Quality mode's settings for the 3D view. */
    public void setQuality(QualityMode q) {
        Trail.step("setQuality " + q.name + " msaa=" + q.msaa + " bloom=" + q.bloom + " shadow=" + q.shadow + " ssao=" + q.ssao + " scale=" + q.renderScale);
        quality = q;
        View.MultiSampleAntiAliasingOptions msaa = new View.MultiSampleAntiAliasingOptions();
        msaa.enabled = q.msaa;
        msaa.sampleCount = 4;
        filamentView.setMultiSampleAntiAliasingOptions(msaa);
        View.BloomOptions b = new View.BloomOptions();
        b.enabled = q.bloom;
        b.strength = 0.10f;
        // 5 levels at 384 look the same as 7 at 512 on this screen for under half the work
        b.levels = q.multiPassBloom ? 5 : 4;
        b.resolution = q.multiPassBloom ? 384 : 256;
        b.quality = q.multiPassBloom ? View.QualityLevel.HIGH : View.QualityLevel.LOW;
        filamentView.setBloomOptions(b);
        filamentView.setShadowingEnabled(q.shadow);
        // filtered (PCF) shadow: soft enough on the base, a fraction of DPCF's cost on this tablet's GPU
        if (q.shadow) filamentView.setShadowType(View.ShadowType.PCF);
        View.AmbientOcclusionOptions ao = new View.AmbientOcclusionOptions();
        ao.enabled = q.ssao;
        ao.intensity = 0.6f;
        ao.radius = 0.3f;
        ao.resolution = 0.5f;
        ao.quality = View.QualityLevel.LOW;
        filamentView.setAmbientOcclusionOptions(ao);
        // while the GPU falls behind (a spin), Filament draws a little smaller and scales up; full size when still
        View.DynamicResolutionOptions dr = new View.DynamicResolutionOptions();
        dr.enabled = true;
        dr.minScale = 0.7f;
        dr.maxScale = 1.0f;
        dr.quality = View.QualityLevel.MEDIUM;
        filamentView.setDynamicResolutionOptions(dr);
        Renderer.FrameRateOptions fr = new Renderer.FrameRateOptions();
        fr.interval = Math.max(1f, 60f / Math.max(1, q.maxFps));
        renderer.setFrameRateOptions(fr);
        applySize();
        Trail.step("setQuality done");
        requestFrame();
    }

    public QualityMode quality() { return quality; }

    /** An opaque sky colour behind the scene (rgba, 0-1), or null for see-through (the Holo backdrop shows). */
    public void setSky(float[] rgba) {
        Renderer.ClearOptions clear = new Renderer.ClearOptions();
        clear.clear = true;
        clear.clearColor = rgba == null ? new float[]{0, 0, 0, 0} : rgba;
        renderer.setClearOptions(clear);
        requestFrame();
    }

    /** The render buffer: the view's size times the mode's scale (over 1 is supersampled, under 1 cheaper). */
    private int[] bufferSize() {
        return new int[]{Math.max(1, Math.round(viewW * quality.renderScale)), Math.max(1, Math.round(viewH * quality.renderScale))};
    }

    private void applySize() {
        if (viewW <= 0 || viewH <= 0 || destroyed) return;
        int[] s = bufferSize();
        ui.setDesiredSize(s[0], s[1]);
    }

    /** Something changed (a tap, a new model): treat the scene as moving. */
    public void requestFrame() {
        moving = true;
        dirtyFrames = 2;
    }

    /** True while the stage has something moving (HoloLoop keeps the full frame rate). */
    public boolean moving() { return moving; }

    // ---- performance log: one line per 10 s into the graphics log (Diag, tag "gfx") ----
    private long perfStartMs, perfLastNs;
    private int perfFrames, perfDrawn, perfOver20, perfOver34;
    private double perfIntervalMs, perfIntervalMax, perfStageMs, perfStageMax, perfRenderMs, perfRenderMax;

    private void perf(long frameNs, long stageNs, long renderNs, boolean drawn) {
        long nowMs = SystemClock.elapsedRealtime();
        if (perfStartMs == 0) perfStartMs = nowMs;
        if (perfLastNs != 0) {
            double iv = (frameNs - perfLastNs) / 1e6;
            if (iv > 0 && iv < 2000) {
                perfFrames++;
                perfIntervalMs += iv;
                perfIntervalMax = Math.max(perfIntervalMax, iv);
                if (iv > 20) perfOver20++;
                if (iv > 34) perfOver34++;
            }
        }
        perfLastNs = frameNs;
        double st = stageNs / 1e6, rd = renderNs / 1e6;
        perfStageMs += st;
        perfStageMax = Math.max(perfStageMax, st);
        if (drawn) {
            perfDrawn++;
            perfRenderMs += rd;
            perfRenderMax = Math.max(perfRenderMax, rd);
        }
        if (nowMs - perfStartMs >= 10000 && perfFrames > 0) {
            int d = Math.max(1, perfDrawn);
            Diag.info(com.strickland.jeepdash.core.DiagLog.GFX, String.format(java.util.Locale.US,
                    "3D dash %dx%d: %d frames, %d drawn (rest idle), interval avg %.1f max %.0f ms, "
                            + ">20ms %d, >34ms %d, stage cpu avg %.2f max %.1f ms, render submit avg %.2f max %.1f ms",
                    viewW, viewH, perfFrames, perfDrawn, perfIntervalMs / perfFrames, perfIntervalMax, perfOver20,
                    perfOver34, perfStageMs / Math.max(1, perfFrames + 1), perfStageMax, perfRenderMs / d, perfRenderMax));
            perfStartMs = nowMs;
            perfFrames = perfDrawn = perfOver20 = perfOver34 = 0;
            perfIntervalMs = perfIntervalMax = perfStageMs = perfStageMax = perfRenderMs = perfRenderMax = 0;
        }
    }

    /** One paced frame: move the stage and draw it. False once the 3D view has failed. */
    public boolean frame(long frameNs, double dt) {
        if (destroyed || failed) return false;
        try {
            if (framesMarked < 3) Trail.step("frame " + framesMarked + ": stage.frame");
            long t0 = System.nanoTime();
            moving = stage == null || stage.frame(SystemClock.elapsedRealtime(), dt);
            long stageNs = System.nanoTime() - t0;
            // Nothing in the 3D view moved: the TextureView keeps showing the last picture, so a new reading
            // redraws only the 2D gauges and the GPU stays free. One more frame after motion stops settles it.
            boolean draw = moving || dirtyFrames > 0 || wasMoving;
            wasMoving = moving;
            if (!draw) {
                perf(frameNs, stageNs, 0, false);
                return true;
            }
            if (dirtyFrames > 0) dirtyFrames--;
            long r0 = System.nanoTime();
            boolean mark = framesMarked < 3;
            if (mark) Trail.step("frame " + framesMarked + ": stage moved; swapChain=" + (swapChain != null) + " ready=" + ui.isReadyToRender());
            if (swapChain != null && ui.isReadyToRender() && renderer.beginFrame(swapChain, frameNs)) {
                if (mark) Trail.step("frame " + framesMarked + ": render " + viewW + "x" + viewH);
                renderer.render(filamentView);
                renderer.endFrame();
                if (mark) Trail.step("frame " + framesMarked++ + ": done");
            }
            perf(frameNs, stageNs, System.nanoTime() - r0, true);
            return true;
        } catch (RuntimeException e) {
            // a bad model or a lost surface must not take the dash down: stop drawing the 3D view
            failed = true;
            Diag.error(com.strickland.jeepdash.core.DiagLog.GFX, "3D dash stopped after an error: " + e);
            return false;
        }
    }

    @Override
    public void onNativeWindowChanged(Surface surface) {
        if (destroyed) return;
        Trail.step("createSwapChain flags=" + ui.getSwapChainFlags());
        if (swapChain != null) engine.destroySwapChain(swapChain);
        swapChain = engine.createSwapChain(surface, ui.getSwapChainFlags());
        Trail.step("createSwapChain done");
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                surface.setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
            } catch (RuntimeException ignored) {
                // a hint only
            }
        }
        requestFrame();
    }

    @Override
    public void onDetachedFromSurface() {
        if (swapChain != null) {
            engine.destroySwapChain(swapChain);
            engine.flushAndWait();
            swapChain = null;
        }
    }

    @Override
    public void onResized(int w, int h) {
        Trail.step("resized " + w + "x" + h);
        filamentView.setViewport(new Viewport(0, 0, w, h));
        if (stage != null) stage.resize(w, h);
        requestFrame();
    }

    /** Frees the engine and everything in it. The host cannot be used after. */
    public void destroy() {
        if (destroyed) return;
        if (stage != null) stage.detach(this);
        stage = null;
        ui.detach();
        if (swapChain != null) engine.destroySwapChain(swapChain);
        swapChain = null;
        engine.destroyRenderer(renderer);
        engine.destroyView(filamentView);
        engine.destroyScene(scene);
        engine.destroyCameraComponent(cameraEntity);
        EntityManager.get().destroy(cameraEntity);
        engine.destroy();
        destroyed = true;
    }
}
