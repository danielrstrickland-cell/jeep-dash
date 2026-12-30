package com.strickland.jeepdash.theme;

import android.graphics.Canvas;
import android.graphics.RectF;

import com.strickland.jeepdash.LinkService;
import com.strickland.jeepdash.core.GaugeSpec;
import com.strickland.jeepdash.core.Param;

/** One look of the dash. All sizes are in dp; DashView scales the canvas. */
public interface Theme {

    /** What the bar and buttons around the gauges (and the music window) need to know. */
    final class Chrome {
        public LinkService.Status status = LinkService.Status.SEARCHING;
        public String detail = "";
        public String notice = "";         // a learning alert (see NormalReadings); shown when there is no detail
        public int readsPerSec;
        public String tab = "gauges";      // gauges | viz
        public boolean canEdit;
        public boolean editing;
        public boolean snap = true;
        public String nextLook;            // label of the "switch look" button, where the look shows one
        public boolean music;              // the music button is on (Music button setting)
        public boolean musicOpen;          // its window is open
        public String musicTitle = "", musicArtist = "";     // the window's two lines (see NowPlaying)
        public boolean musicPlaying;
        /** The music app's own buttons' icons (shuffle, repeat, save); empty when it offers none. */
        public android.graphics.drawable.Drawable[] musicExtras = new android.graphics.drawable.Drawable[0];
        public boolean recording;          // a drive log is being written (the Silverado strip's REC)
        public boolean tiles;              // the Silverado's Grid and List: swipe sideways switches, hold on a tile swaps it
    }

    /** "xp" or "jeep": also the key the layout is saved under. */
    String id();

    void drawBackground(Canvas c, float w, float h);

    /**
     * @param value the true reading (null = no fresh reading: draw a dash)
     * @param shown the smoothed reading for needles and bars (null with value)
     */
    void drawGauge(Canvas c, GaugeSpec g, Param p, Double value, Double shown, boolean flashOn, boolean editing);

    /** A message in place of the gauges (e.g. the Visualizer tab before it exists). */
    void drawPanel(Canvas c, float w, float h, String title, String message);

    void drawChrome(Canvas c, float w, float h, Chrome s);

    /**
     * Which button is at this point, from the last drawChrome: menu, tab:gauges, tab:viz, logs, switch,
     * status, edit, add, snap, done. Null when none.
     */
    String hit(float x, float y);

    /** Where a button was drawn by the last drawChrome (dp), or null; the music window opens beside "music". */
    default RectF buttonRect(String action) { return null; }

    /** A second reading this look draws on the same gauge (the watch's volts and intake air), or null. */
    default String partnerOf(String paramId) { return null; }

    /** The partner's reading, set just before drawGauge for a gauge that has one. */
    default void partner(Double value) { }

    /** True while the look moves by itself (the watch's movement): DashView keeps drawing at frameDelayMs. */
    default boolean animating() { return false; }

    default long frameDelayMs() { return 33; }

    /** How long the whole dash took to draw, for looks that pick their own detail level. */
    default void frameDrawn(long drawNs) { }

    /** How this look dresses the music window: its own colours and lettering on the shared layout. */
    default MusicPainter.Dress musicDress() { return MusicPainter.plain(); }
}
