package com.strickland.jeepdash.core;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntFunction;

/**
 * The learned fuel trim map (Jeep only, reads only). The engine computer keeps its long-term fuel trim per adaptive cell
 * and says which cell is in use right now ({@code F4 43}, "adaptive cell id"). Each time a fresh cell id and a fresh
 * long-term trim ({@code F4 2b}) arrive together with the engine running, the trim is filed under that cell: the last
 * value and a running average. The table is kept across drives (see {@link #serialize}), so the cells that only come up
 * at certain speeds and loads build a picture over time. Only readings are filed; a cell never read stays out of the map.
 * What rpm and manifold range each cell stands for is not decoded yet: {@link #rangeLabel} is the hook for it.
 */
public final class LearnedTrim {
    public static final String CELL = "learn_cell", MAP = "trim_map", TEXT = "trim_cell";
    /** The engine must be turning; the cell id and the trim must be read within this long of each other. */
    public static final double RUN_RPM = 400;
    public static final long TOGETHER_MS = 1500, MIN_GAP_MS = 1000;
    /** The average stops getting slower to move after this many readings (it follows the last few hundred). */
    public static final int AVG_WINDOW = 500;
    /** Cells kept (the id is one byte; only this many different ones are filed). */
    public static final int MAX_CELLS = 48;
    /** Trim colouring: under {@link #FINE_PCT} either way is fine, under {@link #WORTH_PCT} worth a look, above is far out. */
    public static final double FINE_PCT = 5, WORTH_PCT = 12;
    /** The scale of a full-colour cell on the strip, percent. */
    public static final double FULL_PCT = 20;

    /**
     * The adaptive-cell grid (docs/sci-decode-3.md section 4): the cell id is split by 3, row = cell / 3 (manifold pressure
     * band) and column = cell % 3 (engine speed band). The breakpoints are bytes of the stock calibration: MAP at 0x366E
     * (57 74 91 AF CC, counts of 0.412 kPa) and rpm at 0x3674 (2A 38, high byte of the engine speed, 32 rpm a count).
     */
    static final int[] MAP_BREAKS = {0x57, 0x74, 0x91, 0xAF, 0xCC};
    static final int[] RPM_BREAKS = {0x2A, 0x38};
    static final double KPA_PER_COUNT = 0.412;
    static final int RPM_PER_COUNT = 32;
    /** Rows by columns: 6 MAP bands by 3 rpm bands, 18 cells. */
    public static final int ROWS = MAP_BREAKS.length + 1, COLS = RPM_BREAKS.length + 1;

    /** The manifold band of a cell as words ("36 to 48 kPa"), or null for a cell id past the grid. */
    public static String mapBand(int cell) {
        if (cell < 0 || cell >= ROWS * COLS) return null;
        int row = cell / COLS;
        long lo = row == 0 ? -1 : Math.round(MAP_BREAKS[row - 1] * KPA_PER_COUNT), hi = row == MAP_BREAKS.length ? -1 : Math.round(MAP_BREAKS[row] * KPA_PER_COUNT);
        return lo < 0 ? "under " + hi + " kPa" : hi < 0 ? "over " + lo + " kPa" : lo + " to " + hi + " kPa";
    }

    /** The engine speed band of a cell ("under 1340 rpm", "1340 to 1790 rpm", "over 1790 rpm"); null past the grid. */
    public static String rpmBand(int cell) {
        if (cell < 0 || cell >= ROWS * COLS) return null;
        int col = cell % COLS;
        long lo = col == 0 ? -1 : Math.round(RPM_BREAKS[col - 1] * RPM_PER_COUNT / 10.0) * 10, hi = col == RPM_BREAKS.length ? -1 : Math.round(RPM_BREAKS[col] * RPM_PER_COUNT / 10.0) * 10;
        return lo < 0 ? "under " + hi + " rpm" : hi < 0 ? "over " + lo + " rpm" : lo + " to " + hi + " rpm";
    }

    /** What a cell covers: "MAP 36 to 48 kPa, under 1340 rpm"; null past the grid. */
    public static String stockRange(int cell) {
        String m = mapBand(cell), r = rpmBand(cell);
        return m == null ? null : "MAP " + m + ", " + r;
    }

    /** Hook for the rpm/MAP range a cell covers (the stock grid by default); a calibration with other breakpoints may replace it. */
    public static volatile IntFunction<String> rangeLabel = LearnedTrim::stockRange;

    public static final class Cell {
        public final int id;
        public double last, mean;
        public int n;
        Cell(int id) { this.id = id; }
    }

    private final Map<Integer, Cell> cells = new TreeMap<>();
    private long lastCellAt = Long.MIN_VALUE, lastTrimAt = Long.MIN_VALUE, lastFiledAt = Long.MIN_VALUE / 2;
    private boolean dirty;

    /** What to read: the cell id and the trim (the engine speed says it is running). */
    public static Set<String> withInputs(Set<String> ids) {
        Set<String> out = new LinkedHashSet<>(ids);
        out.add("rpm"); out.add(CELL); out.add("ltft");
        return out;
    }

    /** Call about once a second with the latest readings. Files the trim under the current cell when both are fresh. */
    public synchronized void sample(LiveValues v, long now) {
        Double rpm = v.get("rpm", now), cell = v.get(CELL, now), trim = v.get("ltft", now);
        Long cellAt = v.timeOf(CELL), trimAt = v.timeOf("ltft");
        if (rpm == null || rpm < RUN_RPM || cell == null || trim == null || cellAt == null || trimAt == null) return;
        if (Math.abs(cellAt - trimAt) > TOGETHER_MS) return;
        if (cellAt == lastCellAt && trimAt == lastTrimAt) return;          // the same pair again
        lastCellAt = cellAt;
        lastTrimAt = trimAt;
        if (Math.max(cellAt, trimAt) - lastFiledAt < MIN_GAP_MS) return;
        lastFiledAt = Math.max(cellAt, trimAt);
        file((int) Math.round(cell), trim);
    }

    synchronized void file(int id, double trim) {
        if (id < 0 || id > 255) return;
        Cell c = cells.get(id);
        if (c == null) {
            if (cells.size() >= MAX_CELLS) return;
            c = new Cell(id);
            cells.put(id, c);
        }
        c.n = Math.min(Integer.MAX_VALUE - 1, c.n + 1);
        c.mean = c.n == 1 ? trim : c.mean + (trim - c.mean) / Math.min(c.n, AVG_WINDOW);
        c.last = trim;
        dirty = true;
    }

    public synchronized Cell cell(int id) { return cells.get(id); }

    public synchronized int count() { return cells.size(); }

    /** True once after a change: the caller saves {@link #serialize}. */
    public synchronized boolean takeDirty() { boolean d = dirty; dirty = false; return d; }

    public static int level(double trimPct) {
        double a = Math.abs(trimPct);
        return a < FINE_PCT ? PanelData.GOOD : a < WORTH_PCT ? PanelData.WARN : PanelData.BAD;
    }

    // ---------------- storage: "id,n,last,mean" per cell, one a line, after a line that says the trims are on the right scale ----------------

    public synchronized String serialize() {
        if (cells.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(TrimScale.CELLS_MARK).append('\n');
        for (Cell c : cells.values())
            sb.append(c.id).append(',').append(c.n).append(',').append(String.format(Locale.US, "%.3f,%.3f", c.last, c.mean)).append('\n');
        return sb.toString();
    }

    public static LearnedTrim parse(String text) {
        LearnedTrim t = new LearnedTrim();
        if (text == null) return t;
        double fix = text.startsWith(TrimScale.CELLS_MARK + "\n") ? 1 : TrimScale.FIX;       // see TrimScale
        for (String line : text.split("\n")) {
            try {
                String[] f = line.trim().split(",");
                if (f.length != 4) continue;
                int id = Integer.parseInt(f[0]), n = Integer.parseInt(f[1]);
                double last = Double.parseDouble(f[2]) * fix, mean = Double.parseDouble(f[3]) * fix;
                if (id < 0 || id > 255 || n < 1 || t.cells.size() >= MAX_CELLS || Double.isNaN(last) || Double.isNaN(mean)) continue;
                Cell c = new Cell(id);
                c.n = n; c.last = last; c.mean = mean;
                t.cells.put(id, c);
            } catch (RuntimeException ignored) {
                // a damaged line is skipped
            }
        }
        return t;
    }

    // ---------------- the two gauges ----------------

    /** The heat strip: one square per cell seen, coloured by its average trim, the cell in use now picked out. Null with no cells. */
    public synchronized PanelData strip(LiveValues v, long now) {
        if (cells.isEmpty()) return null;
        PanelData d = new PanelData(PanelData.Kind.HEAT);
        int n = cells.size();
        d.series = new double[n];
        d.labels = new String[n];
        d.levels = new int[n];
        d.full = FULL_PCT;
        d.mark = -1;
        Double now0 = v.get(CELL, now);
        int cur = now0 == null ? -1 : (int) Math.round(now0);
        int i = 0;
        for (Cell c : cells.values()) {
            d.series[i] = c.mean;
            d.labels[i] = String.valueOf(c.id);
            d.levels[i] = level(c.mean);
            if (c.id == cur) d.mark = i;
            i++;
        }
        d.head = n + (n == 1 ? " cell" : " cells");
        Cell c = cur < 0 ? null : cells.get(cur);
        d.line(c == null ? "squares: average trim per cell (number = cell)" : String.format(Locale.US, "cell %d now: average %+.1f %%", cur, c.mean));
        d.level = PanelData.PLAIN;
        return d;
    }

    /** "Trim cell N: -9 %" and what is known about that cell; null when the cell id or the trim is not being read. */
    public synchronized PanelData text(LiveValues v, long now) {
        Double cell = v.get(CELL, now), trim = v.get("ltft", now);
        if (cell == null || trim == null) return null;
        int id = (int) Math.round(cell);
        PanelData d = new PanelData(PanelData.Kind.TEXT);
        d.head = String.format(Locale.US, "Trim cell %d: %+.0f %%", id, trim);
        d.level = level(trim);
        IntFunction<String> hook = rangeLabel;
        String range = hook == null ? null : hook.apply(id);
        if (range != null && !range.isEmpty()) d.line("cell " + id + " covers " + range);
        Cell c = cells.get(id);
        if (c == null) d.line("no earlier readings of this cell");
        else {
            d.line(String.format(Locale.US, "average here %+.1f %% over %d readings", c.mean, c.n));
            if (cells.size() > 1) {
                double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
                for (Cell o : cells.values()) { lo = Math.min(lo, o.mean); hi = Math.max(hi, o.mean); }
                d.line(String.format(Locale.US, "%d cells learned, averages %+.1f to %+.1f %%", cells.size(), lo, hi));
            }
        }
        return d;
    }
}
