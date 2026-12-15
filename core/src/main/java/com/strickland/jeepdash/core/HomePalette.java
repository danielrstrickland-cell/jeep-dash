package com.strickland.jeepdash.core;

/**
 * Colours for the Home screen per dash look, so Home wears the same theme as the gauges while the layout stays the same
 * clean tiles. {@code tint[group]} is the tile colour for HomeTiles.Tile.group. Colours are ARGB ints.
 */
public final class HomePalette {
    public final String name;
    public final int bg, bg2, panel, edge, text, dim, accent, good, warn, bad;
    public final int[] tint;
    /** Tile corner as a share of the tile's side, and whether the labels are monospace (Terminal, Retro). */
    public final float corner;
    public final boolean mono;

    HomePalette(String name, int bg, int bg2, int panel, int edge, int text, int dim, int accent, int good, int warn, int bad,
                int[] tint, float corner, boolean mono) {
        this.name = name; this.bg = bg; this.bg2 = bg2; this.panel = panel; this.edge = edge; this.text = text; this.dim = dim;
        this.accent = accent; this.good = good; this.warn = warn; this.bad = bad; this.tint = tint; this.corner = corner; this.mono = mono;
    }

    public int tintOf(int group) { return tint[Math.floorMod(group, tint.length)]; }

    private static final int GOOD = 0xFF3DD68C, WARN = 0xFFFFB02E, BAD = 0xFFFF5A4F;

    /** The look's palette; any unknown look gets the Jeep one. Looks: xp, jeep, retro, holo, p_retro, p_gt, p_watch, s_* (Silverado). */
    public static HomePalette forLook(String look) {
        String l = look == null ? "" : look;
        if (l.equals("xp")) return XP;
        if (l.equals("retro") || l.equals("p_retro")) return RETRO;
        if (l.equals("p_gt")) return GT;
        if (l.equals("p_watch")) return WATCH;
        if (l.equals("holo")) return HOLO;
        if (l.equals("s_tgrid") || l.equals("s_tlist")) return TERMINAL;
        if (l.startsWith("s_")) return TEAL;
        return JEEP;
    }

    private static final HomePalette JEEP = new HomePalette("Jeep", 0xFF0B1118, 0xFF05080C, 0xFF131B25, 0xFF222E3B, 0xFFF2F5F8, 0xFF8C98A6, 0xFFE0A030, GOOD, WARN, BAD,
            new int[]{0xFF2F6FDB, 0xFF2E9A4A, 0xFF7B4FD0, 0xFFC8901E, 0xFFD23B34, 0xFF3C4654, 0xFF127A94, 0xFFB45A12, 0xFF414B5A}, 0.22f, false);
    private static final HomePalette XP = new HomePalette("XP", 0xFF0E1E3C, 0xFF07101F, 0xFF172B52, 0xFF2A4580, 0xFFFFFFFF, 0xFF9DB4DC, 0xFF4F9BFF, 0xFF4FD16A, 0xFFFFC53D, 0xFFFF5C4D,
            new int[]{0xFF2E6FE0, 0xFF3C9A3C, 0xFF6A5CD6, 0xFFD39A1C, 0xFFD6452F, 0xFF4A5F8A, 0xFF1D86A8, 0xFFC4661A, 0xFF4B628F}, 0.16f, false);
    private static final HomePalette RETRO = new HomePalette("Retro", 0xFF15082B, 0xFF08030F, 0xFF22103F, 0xFF4B2A7F, 0xFFFFE9FF, 0xFFB08BDD, 0xFFFF4FD8, 0xFF39FFB4, 0xFFFFC24A, 0xFFFF4D6D,
            new int[]{0xFFE23FB8, 0xFF1FD3B0, 0xFF8A5CFF, 0xFFFFA63D, 0xFFFF4D6D, 0xFF4B6BFF, 0xFF27C6E8, 0xFFFF7A2E, 0xFF6A4FA8}, 0.06f, true);
    private static final HomePalette GT = new HomePalette("GT", 0xFF120A0A, 0xFF060303, 0xFF1F1212, 0xFF3A2020, 0xFFF4EDED, 0xFF9A8888, 0xFFE02A2A, GOOD, WARN, BAD,
            new int[]{0xFFC22222, 0xFF3C3C3C, 0xFF8A2B2B, 0xFFB8860B, 0xFFE03030, 0xFF50505A, 0xFF6A6A72, 0xFFA05A1A, 0xFF454048}, 0.10f, false);
    private static final HomePalette WATCH = new HomePalette("Watch", 0xFF000000, 0xFF000000, 0xFF111114, 0xFF222226, 0xFFFFFFFF, 0xFF8E8E93, 0xFF30D158, 0xFF30D158, 0xFFFF9F0A, 0xFFFF453A,
            new int[]{0xFF0A84FF, 0xFF30D158, 0xFFBF5AF2, 0xFFFF9F0A, 0xFFFF453A, 0xFF5E5CE6, 0xFF64D2FF, 0xFFFF6A00, 0xFF3A3A3F}, 0.28f, false);
    private static final HomePalette HOLO = new HomePalette("Holo", 0xFF040B14, 0xFF01040A, 0xFF0A1826, 0xFF123A52, 0xFFDFF6FF, 0xFF6FA3BD, 0xFF35E0FF, 0xFF3DF2A0, 0xFFFFC53D, 0xFFFF5C6A,
            new int[]{0xFF0F8FB8, 0xFF12A878, 0xFF4F6FE0, 0xFFB88A18, 0xFFD03F55, 0xFF2A5A78, 0xFF0F9EA8, 0xFFB86A1C, 0xFF24506A}, 0.20f, false);
    private static final HomePalette TERMINAL = new HomePalette("Terminal", 0xFF010A04, 0xFF000000, 0xFF06150A, 0xFF0F3A1B, 0xFFB8FFC8, 0xFF4FA866, 0xFF39FF6A, 0xFF39FF6A, 0xFFE8D038, 0xFFFF5A4F,
            new int[]{0xFF13803A, 0xFF1E9E50, 0xFF2A7A5A, 0xFF7A8A1C, 0xFF9E3A2E, 0xFF1F5E3A, 0xFF17806E, 0xFF8A6A1A, 0xFF1A4A2C}, 0.04f, true);
    private static final HomePalette TEAL = new HomePalette("Teal", 0xFF061418, 0xFF020A0C, 0xFF0C242A, 0xFF164650, 0xFFE6FBFF, 0xFF78AEB8, 0xFF22D3C5, GOOD, WARN, BAD,
            new int[]{0xFF0E8E9E, 0xFF1E9E64, 0xFF4C6CC8, 0xFFB8861E, 0xFFC8454A, 0xFF2C5C68, 0xFF0F7E8A, 0xFFB0661E, 0xFF2A5058}, 0.18f, false);
}
