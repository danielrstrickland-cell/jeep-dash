package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;

/**
 * What a "panel" gauge shows: more than one number (the eight misfire bars, the switch lamps, a sparkline over the
 * last drives, a few lines of words). Built from real readings only by {@link JeepPanels}; a panel with nothing to
 * show is simply not made, and the look draws its dash. The themes draw it in their own style.
 */
public final class PanelData {
    public enum Kind { STRIP, LAMPS, TREND, TEXT, HEAT }

    /** How the look colours it: 0 plain, 1 good, 2 worth a look, 3 bad. */
    public static final int PLAIN = 0, GOOD = 1, WARN = 2, BAD = 3;

    public final Kind kind;
    /** The big line (TEXT), or the small figure beside the title (the other kinds). */
    public String head = "";
    /** Smaller lines under it. */
    public final List<String> lines = new ArrayList<>();
    /** STRIP: one bar per cylinder (NaN = no reading); TREND: one point per drive, oldest first (NaN = none). */
    public double[] series = new double[0];
    /** STRIP and LAMPS: a short name under each bar or lamp. */
    public String[] labels = new String[0];
    /** LAMPS: which are lit. */
    public boolean[] lit = new boolean[0];
    /** STRIP: the count a full bar stands for. */
    public double full = 1;
    /** HEAT: how each cell is coloured (PLAIN..BAD), and which one is in use now (-1 = none). series holds each cell's figure. */
    public int[] levels = new int[0];
    public int mark = -1;
    /** TREND: the format of the top and bottom figures, and the least span the scale shows (so a small change is not stretched). */
    public String fmt = "%.0f";
    public double minSpan = 1;
    public int level = PLAIN;

    public PanelData(Kind kind) { this.kind = kind; }

    public PanelData head(String s) { head = s; return this; }

    public PanelData line(String s) { lines.add(s); return this; }

    public PanelData level(int l) { level = l; return this; }
}
