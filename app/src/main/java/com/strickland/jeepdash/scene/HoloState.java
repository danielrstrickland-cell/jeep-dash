package com.strickland.jeepdash.scene;

import com.strickland.jeepdash.core.HoloEffects;
import com.strickland.jeepdash.core.HoloFraming;
import com.strickland.jeepdash.core.QualityMode;

/**
 * What the Holo look's 2D layers and its 3D truck share each frame: the Quality mode and hologram effects in force,
 * the parallax, and the camera framing (so the platform rings drawn in 2D sit under the 3D truck). Main thread only.
 */
public final class HoloState {
    public QualityMode mode = QualityMode.of(QualityMode.HIGH);
    public HoloEffects fx = HoloEffects.of(mode, true, false);
    /** The 3D camera's swing round the truck: the tilt parallax plus the owner's own drag (degrees). */
    public double parallaxYaw, parallaxPitch;
    /**
     * The tilt parallax alone (a few degrees): what the flat gauge layers slide with. The owner's drag and pinch
     * move only the truck and its platform, so the gauges stay put like a head-up display.
     */
    public double hudYaw, hudPitch;
    /** The truck view's framing, or null before there is one. */
    public HoloFraming framing;
    /** The truck in the scene (TruckModel.LENGTH long). */
    public double truckWidth = 1.55, truckHeight = 1.8;
    /** False when the 3D view is not running (not available here, paused for heat); note says why. */
    public boolean sceneOk = true;
    public String sceneNote = "";
    /** The Drive scene (garage and highway) instead of the projector room (Holo settings). */
    public boolean drive;
    /** In the Drive scene: on the highway (else the garage), and the picture's brightness through a dip to black. */
    public boolean highway;
    public float sceneLight = 1;
    /** The Drive scene's highway gauges look like a dash camera's (else like a film's titles). */
    public boolean dashCam;
    /** In the Drive scene: show the highway as if rolling at DriveScene.DEMO_MPS even while parked (Holo settings). */
    public boolean roadDemo;
    /** The highway's time of day: 0 by the clock and place, else 1..4 dawn, day, dusk, night (DayLight.CHOICES). */
    public int timeChoice;
    /** Hood, liftgate or neither can open on this model. */
    public boolean canOpen;
}
