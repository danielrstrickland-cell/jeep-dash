package com.strickland.jeepdash;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.strickland.jeepdash.core.ManualContents;
import com.strickland.jeepdash.core.ManualSearch;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The Contents side of the Manual tab: source chips, a search box and the chapter list on the left; on the right a
 * breadcrumb row and the children of the chosen folder, one level at a time (a folder row has a count and a chevron and
 * goes one level deeper; a page row opens it). With words in the search box the right side lists every matching folder
 * or page at any depth, with its full path, grouped by chapter. A green left edge on a charm.li row means the page is
 * saved offline.
 */
final class ManualContentsView {
    interface Opener { void charm(String url); void pdf(String manualId, int page); }

    private static final int MAX_ROWS = 400, ROW_DP = 40, HIT_DP = 56, THUMB_ROW_DP = 56;
    private static final String ARROW = "\u203a";

    private final Activity act;
    private final ManualStore store;
    private final OfflineStore offline;
    private final Opener opener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService load = Executors.newSingleThreadExecutor(), thumbs = Executors.newSingleThreadExecutor();
    private final LruCache<String, Bitmap> thumbCache = new LruCache<>(120);
    private final Set<String> thumbAsked = new HashSet<>();

    private LinearLayout root, chapterBox, crumbRow;
    private HorizontalScrollView crumbScroll;
    private FlowLayout chips;
    private EditText filter;
    private ListView list;
    private TextView empty;
    private final Adapter adapter = new Adapter();

    private List<ManualContents.Source> sources = new ArrayList<>();
    private String sourceId;                         // null = all
    private String wanted;                           // a manual chosen before the trees were loaded
    private ManualContents.Entry cur;                // the folder shown (a chapter or deeper); null when nothing is chosen
    private ManualContents.Entry selChapter;         // highlighted on the left
    private String curSource;                        // to find cur again after the sources were rebuilt
    private List<String> curNames = new ArrayList<>();
    private List<ManualContents.Hits> hits = new ArrayList<>();
    private List<ManualContents.Entry> chapterRows = new ArrayList<>();
    private List<Item> items = new ArrayList<>();
    private List<String> words = new ArrayList<>();
    private boolean loading, loaded, inited;
    private int generation;

    private PdfRenderer renderer;                    // only touched on the thumbs thread
    private ParcelFileDescriptor rendererFd;
    private String rendererId;

    ManualContentsView(Activity a, ManualStore store, OfflineStore offline, Opener opener) {
        act = a;
        this.store = store;
        this.offline = offline;
        this.opener = opener;
    }

    // ---------------- layout ----------------

    View view() {
        if (root != null) return root;
        root = new LinearLayout(act);
        root.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout left = new LinearLayout(act);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setPadding(Ui.dp(act, 16), Ui.dp(act, 16), Ui.dp(act, 16), Ui.dp(act, 16));
        chips = new FlowLayout(act, Ui.dp(act, 8), Ui.dp(act, 8));
        left.addView(chips, new LinearLayout.LayoutParams(-1, -2));
        filter = Ui.field(act, "Search contents", "", Ui.TEXT);
        filter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { refilter(); }
        });
        left.addView(filter, Ui.lp(-1, -2, 0, 16, 0, 8, act));
        chapterBox = new LinearLayout(act);
        chapterBox.setOrientation(LinearLayout.VERTICAL);
        left.addView(Ui.scroll(act, chapterBox), new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(left, new LinearLayout.LayoutParams(0, -1, 4f));

        View edge = new View(act);
        edge.setBackgroundColor(Ui.EDGE);
        root.addView(edge, new LinearLayout.LayoutParams(1, -1));

        FrameLayout right = new FrameLayout(act);
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(act, 16), Ui.dp(act, 12), Ui.dp(act, 16), 0);
        crumbScroll = new HorizontalScrollView(act);
        crumbScroll.setHorizontalScrollBarEnabled(false);
        crumbRow = new LinearLayout(act);
        crumbRow.setOrientation(LinearLayout.HORIZONTAL);
        crumbRow.setGravity(Gravity.CENTER_VERTICAL);
        crumbScroll.addView(crumbRow, new FrameLayout.LayoutParams(-2, -1));
        col.addView(crumbScroll, new LinearLayout.LayoutParams(-1, Ui.dp(act, ROW_DP)));
        list = new ListView(act);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setAdapter(adapter);
        col.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        right.addView(col, new FrameLayout.LayoutParams(-1, -1));
        empty = Ui.text(act, "", 15, Ui.T3);
        empty.setGravity(Gravity.CENTER);
        right.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        root.addView(right, new LinearLayout.LayoutParams(0, -1, 6f));
        return root;
    }

    /** Called when Contents is shown or the manuals changed: gets the (cached) trees in the background. */
    void refresh() {
        if (root == null || loading) return;
        loading = true;
        final int gen = ++generation;
        load.execute(() -> {
            List<ManualContents.Source> ss;
            try {
                ss = store.contents(offline.found());
                for (ManualContents.Source x : ss) x.nodeCount();      // builds each search index off the main thread
            } catch (RuntimeException | OutOfMemoryError e) { ss = new ArrayList<>(); }
            final List<ManualContents.Source> fs = ss;
            main.post(() -> {
                loading = false;
                if (gen != generation) return;
                boolean same = fs == sources;
                sources = fs;
                loaded = true;
                boolean known = false;
                for (ManualContents.Source x : sources) if (x.id.equals(sourceId)) known = true;
                if (!inited || (sourceId != null && !known)) sourceId = firstSourceId();
                inited = true;
                if (wanted != null) { applyWanted(); cur = null; }
                if (!same) restoreCur();
                rebuildChips();
                refilter();
            });
        });
    }

    /**
     * Shows one manual's index straight away (a tap on its chip). "charm" picks the first charm.li manual; a PDF
     * is its manual id. Before the trees are loaded the choice waits for refresh().
     */
    void showSource(String id) {
        wanted = id;
        if (!loaded) return;
        applyWanted();
        cur = null;
        if (filter != null) filter.setText("");
        rebuildChips();
        refilter();
    }

    private void applyWanted() {
        if (wanted == null) return;
        for (ManualContents.Source x : sources)
            if (x.id.equals(wanted) || ("charm".equals(wanted) && x.id.startsWith("charm:"))) { sourceId = x.id; break; }
        wanted = null;
        inited = true;
    }

    private String firstSourceId() { return sources.isEmpty() ? null : sources.get(0).id; }

    void close() {
        generation++;
        thumbs.execute(this::closeRenderer);
    }

    /** Android Back: up one folder. False at a chapter (or while nothing is chosen), so the screen can leave Contents. */
    boolean up() {
        if (root == null || !words.isEmpty() || cur == null || cur.depth() <= 1) return false;
        go(cur.parent);
        return true;
    }

    // ---------------- selection ----------------

    private void restoreCur() {
        ManualContents.Entry found = null;
        if (curSource != null) for (ManualContents.Source s : sources) if (s.id.equals(curSource)) found = s.find(curNames);
        cur = found;
    }

    private void remember() {
        curNames = new ArrayList<>();
        curSource = cur == null ? null : cur.sourceId;
        if (cur != null) for (ManualContents.Entry e : cur.path()) curNames.add(e.name);
    }

    private void go(ManualContents.Entry e) {
        cur = e;
        selChapter = e == null ? null : e.chapter;
        remember();
        rebuildChapters();
        rebuildItems();
    }

    // ---------------- left side ----------------

    private void rebuildChips() {
        chips.removeAllViews();
        if (sources.size() > 1) chips.addView(chip("All", sourceId == null, null));
        for (ManualContents.Source s : sources) chips.addView(chip(s.name, s.id.equals(sourceId), s.id));
    }

    private TextView chip(String label, boolean on, String id) {
        TextView c = Ui.chip(act, label, false, Ui.BTN, on ? Ui.T1 : Ui.T2, v -> {
            sourceId = id;
            cur = null;
            rebuildChips();
            refilter();
        });
        if (on) c.setBackground(Ui.shape(act, Ui.PANEL, 18, Ui.T2));
        return c;
    }

    private void refilter() {
        if (root == null) return;
        String q = filter.getText().toString();
        words = ManualSearch.words(q);
        hits = ManualContents.search(sources, sourceId, q);
        chapterRows = new ArrayList<>();
        if (words.isEmpty()) {
            for (ManualContents.Source s : sources) if (sourceId == null || sourceId.equals(s.id)) chapterRows.addAll(s.chapters);
            boolean ok = cur != null && chapterRows.contains(cur.chapter);
            if (!ok) cur = chapterRows.isEmpty() ? null : chapterRows.get(0);
            selChapter = cur == null ? null : cur.chapter;
            remember();
        } else {
            for (ManualContents.Hits h : hits) chapterRows.add(h.chapter);
            if (selChapter == null || !chapterRows.contains(selChapter)) selChapter = chapterRows.isEmpty() ? null : chapterRows.get(0);
        }
        rebuildChapters();
        rebuildItems();
    }

    private int hitCount(ManualContents.Entry chapter) {
        for (ManualContents.Hits h : hits) if (h.chapter == chapter) return h.hits.size();
        return 0;
    }

    private void rebuildChapters() {
        chapterBox.removeAllViews();
        boolean all = sourceId == null && sources.size() > 1, query = !words.isEmpty();
        for (ManualContents.Entry c : chapterRows) {
            boolean sel = c == selChapter;
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundColor(sel ? Ui.PANEL : Color.TRANSPARENT);
            View bar = new View(act);
            bar.setBackgroundColor(sel ? Ui.ACCENT : Color.TRANSPARENT);
            row.addView(bar, new LinearLayout.LayoutParams(Ui.dp(act, 2), -1));
            TextView t = Ui.text(act, highlight(c.name), 15, Ui.T1);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            ((LinearLayout.LayoutParams) t.getLayoutParams()).setMargins(Ui.dp(act, 12), 0, Ui.dp(act, 8), 0);
            if (all) {
                TextView src = Ui.text(act, sourceName(c).replace("charm.li ", ""), 12, Ui.T3);
                src.setSingleLine(true);
                row.addView(src, Ui.lp(-2, -2, 0, 0, 12, 0, act));
            }
            TextView n = Ui.text(act, String.format(Locale.US, "%,d", query ? hitCount(c) : c.count()), 13, Ui.T3);
            n.setGravity(Gravity.END);
            n.setMinWidth(Ui.dp(act, 36));
            row.addView(n, Ui.lp(-2, -2, 0, 0, 12, 0, act));
            row.setOnClickListener(v -> {
                if (query) { selChapter = c; rebuildChapters(); scrollTo(c); }
                else go(c);
            });
            chapterBox.addView(row, new LinearLayout.LayoutParams(-1, Ui.dp(act, ROW_DP)));
        }
    }

    private String sourceName(ManualContents.Entry e) {
        for (ManualContents.Source s : sources) if (s.id.equals(e.sourceId)) return s.name;
        return "";
    }

    // ---------------- right side ----------------

    private static final class Item {
        static final int NOTE = 0, HEADER = 1, ROW = 2, OPEN = 3;
        final int type;
        final String text;
        final ManualContents.Entry e;
        final boolean hit;
        Item(int type, String text, ManualContents.Entry e, boolean hit) { this.type = type; this.text = text; this.e = e; this.hit = hit; }
    }

    private void rebuildItems() {
        items = new ArrayList<>();
        boolean query = !words.isEmpty();
        crumbScroll.setVisibility(query ? View.GONE : View.VISIBLE);
        if (query) {
            int total = 0;
            for (ManualContents.Hits h : hits) total += h.hits.size();
            if (total > 0)
                items.add(new Item(Item.NOTE, String.format(Locale.US, "%,d %s in %,d %s", total, total == 1 ? "match" : "matches",
                        hits.size(), hits.size() == 1 ? "chapter" : "chapters"), null, false));
            int built = 0;
            for (ManualContents.Hits h : hits) {
                if (built >= MAX_ROWS) break;
                items.add(new Item(Item.HEADER, h.chapter.name, h.chapter, false));
                for (ManualContents.Entry e : h.hits) {
                    if (built >= MAX_ROWS) break;
                    items.add(new Item(Item.ROW, null, e, true));
                    built++;
                }
            }
            if (built >= MAX_ROWS && total > built)
                items.add(new Item(Item.NOTE, String.format(Locale.US, "Showing the first %,d of %,d. Add a word to narrow it.", built, total), null, false));
        } else if (cur != null) {
            rebuildCrumbs();
            if (cur.openable()) items.add(new Item(Item.OPEN, "Open page", cur, false));
            int built = 0;
            for (ManualContents.Entry k : cur.kids) {
                if (built >= MAX_ROWS) break;
                items.add(new Item(Item.ROW, null, k, false));
                built++;
            }
            if (cur.kids.size() > built)
                items.add(new Item(Item.NOTE, String.format(Locale.US, "Showing the first %,d of %,d. Search to find the rest.", built, cur.kids.size()), null, false));
        }
        empty.setText(loaded ? (sources.isEmpty() ? "No manuals yet. Import a PDF, or open Search, pick charm.li and get the topic list."
                : query && hits.isEmpty() ? "No match. Every word must be in the path, and one in the name." : "") : "Loading contents");
        empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
        list.setSelection(0);
    }

    private void rebuildCrumbs() {
        crumbRow.removeAllViews();
        List<ManualContents.Entry> path = cur.path();
        for (int i = 0; i < path.size(); i++) {
            final ManualContents.Entry e = path.get(i);
            boolean last = i == path.size() - 1;
            if (i > 0) crumbRow.addView(Ui.text(act, ARROW, 15, Ui.T3), Ui.lp(-2, -2, 8, 0, 8, 0, act));
            TextView t = Ui.text(act, e.name, 15, last ? Ui.T1 : Ui.T2);
            t.setSingleLine(true);
            t.setGravity(Gravity.CENTER_VERTICAL);
            if (!last) t.setOnClickListener(v -> go(e));
            crumbRow.addView(t, new LinearLayout.LayoutParams(-2, -1));
        }
        crumbScroll.post(() -> crumbScroll.fullScroll(View.FOCUS_RIGHT));
    }

    private void scrollTo(ManualContents.Entry chapter) {
        for (int i = 0; i < items.size(); i++)
            if (items.get(i).type == Item.HEADER && items.get(i).e == chapter) { list.setSelection(i); return; }
    }

    private SpannableString highlight(String text) {
        SpannableString sp = new SpannableString(text);
        int[] m = ManualContents.marks(text, words);
        for (int i = 0; i + 1 < m.length; i += 2)
            sp.setSpan(new BackgroundColorSpan(Color.argb(90, 250, 204, 21)), m[i], m[i + 1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sp;
    }

    private void open(ManualContents.Entry e) {
        if (e.url != null) opener.charm(e.url);
        else opener.pdf(e.sourceId, Math.max(1, e.page));
    }

    /** A folder opens one level deeper; with a search showing, the box is cleared so the folder's own contents appear. */
    private void tap(ManualContents.Entry e) {
        if (e.folder()) {
            boolean query = !words.isEmpty();
            cur = e;
            selChapter = e.chapter;
            remember();
            if (query) filter.setText("");              // refilters, and keeps cur because its chapter is listed
            else { rebuildChapters(); rebuildItems(); }
        } else open(e);
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 4; }
        @Override public int getItemViewType(int i) { return items.get(i).type; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            Item it = items.get(pos);
            switch (it.type) {
                case Item.HEADER: {
                    LinearLayout v = convert instanceof LinearLayout ? (LinearLayout) convert : new LinearLayout(act);
                    v.removeAllViews();
                    v.setOrientation(LinearLayout.HORIZONTAL);
                    v.setGravity(Gravity.CENTER_VERTICAL);
                    v.setPadding(0, Ui.dp(act, pos <= 1 ? 0 : 16), 0, 0);
                    v.setMinimumHeight(Ui.dp(act, ROW_DP));
                    String label = sources.size() > 1 ? it.text + "  " + sourceName(it.e) : it.text;
                    v.addView(Ui.text(act, label, 15, Ui.T2), new LinearLayout.LayoutParams(0, -2, 1f));
                    v.addView(Ui.text(act, String.format(Locale.US, "%,d", hitCount(it.e)), 13, Ui.T3));
                    return v;
                }
                case Item.NOTE: {
                    TextView t = convert instanceof TextView ? (TextView) convert : Ui.text(act, "", 13, Ui.T2);
                    t.setText(it.text);
                    t.setPadding(0, Ui.dp(act, 8), 0, Ui.dp(act, 8));
                    return t;
                }
                case Item.OPEN: {
                    TextView t = Ui.text(act, it.text, 15, Ui.ACCENT);
                    t.setGravity(Gravity.CENTER_VERTICAL);
                    t.setOnClickListener(v -> open(it.e));
                    t.setLayoutParams(new AbsListView.LayoutParams(-1, Ui.dp(act, ROW_DP)));
                    return t;
                }
                default:
                    return row(it);
            }
        }
    }

    private View row(Item it) {
        ManualContents.Entry e = it.e;
        boolean pic = !e.folder() && e.url == null && isThumbSource(e);
        boolean saved = e.url != null && (offline.has(e.url) || store.archiveFile(e.url).exists());
        int h = it.hit ? HIT_DP : pic ? THUMB_ROW_DP : ROW_DP;
        LinearLayout r = new LinearLayout(act);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        View edge = new View(act);
        edge.setBackground(Ui.shape(act, saved ? Ui.GREEN : Color.TRANSPARENT, 1, 0));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(Ui.dp(act, 2), Ui.dp(act, 24));
        r.addView(edge, elp);
        if (pic) {
            ImageView iv = new ImageView(act);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(Ui.BTN);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(act, 28), Ui.dp(act, 40));
            lp.setMargins(Ui.dp(act, 8), 0, 0, 0);
            r.addView(iv, lp);
            setThumb(iv, e);
        }
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(act, it.hit ? highlight(e.name) : e.name, 15, Ui.T1);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(title);
        if (it.hit) {
            TextView sub = Ui.text(act, highlight(e.pathText(true)), 13, Ui.T3);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.START);
            col.addView(sub, Ui.lp(-2, -2, 0, 2, 0, 0, act));
        }
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        ((LinearLayout.LayoutParams) col.getLayoutParams()).setMargins(Ui.dp(act, 12), 0, Ui.dp(act, 8), 0);
        if (e.folder()) {
            TextView n = Ui.text(act, String.format(Locale.US, "%,d", e.count()), 13, Ui.T3);
            n.setGravity(Gravity.END);
            r.addView(n, Ui.lp(-2, -2, 0, 0, 8, 0, act));
            r.addView(Ui.text(act, ARROW, 18, Ui.T3), Ui.lp(-2, -2, 0, 0, 8, 0, act));
        }
        View line = new View(act);
        line.setBackgroundColor(Ui.EDGE);
        LinearLayout wrap = new LinearLayout(act);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(r, new LinearLayout.LayoutParams(-1, Ui.dp(act, h) - 1));
        wrap.addView(line, new LinearLayout.LayoutParams(-1, 1));
        wrap.setOnClickListener(v -> tap(e));
        wrap.setLayoutParams(new AbsListView.LayoutParams(-1, Ui.dp(act, h)));
        return wrap;
    }

    private boolean isThumbSource(ManualContents.Entry e) {
        for (ManualContents.Source s : sources) if (s.id.equals(e.sourceId)) return s.thumbs;
        return false;
    }

    // ---------------- page thumbnails ----------------

    private void setThumb(ImageView iv, ManualContents.Entry t) {
        final String k = t.sourceId + "_" + t.page;
        Bitmap b = thumbCache.get(k);
        if (b == null) {
            File f = store.thumbFile(t.sourceId, t.page);
            if (f.exists()) {
                b = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (b != null) thumbCache.put(k, b);
            }
        }
        if (b != null) { iv.setImageBitmap(b); return; }
        if (!thumbAsked.add(k)) return;
        final String id = t.sourceId;
        final int page = t.page;
        thumbs.execute(() -> {
            boolean ok = renderThumb(id, page);
            main.post(() -> {
                if (!ok) thumbAsked.remove(k);
                else adapter.notifyDataSetChanged();
            });
        });
    }

    /** A small picture of one page, kept as manuals/thumbs/ID_PAGE.jpg. Runs on the thumbs thread. */
    private boolean renderThumb(String id, int page) {
        try {
            if (!id.equals(rendererId)) {
                closeRenderer();
                rendererFd = ParcelFileDescriptor.open(store.pdfFile(id), ParcelFileDescriptor.MODE_READ_ONLY);
                renderer = new PdfRenderer(rendererFd);
                rendererId = id;
            }
            int idx = Math.min(page, renderer.getPageCount()) - 1;
            try (PdfRenderer.Page pg = renderer.openPage(idx)) {
                int w = 160, h = Math.max(1, Math.round(w * (pg.getHeight() / (float) pg.getWidth())));
                Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bmp.eraseColor(Color.WHITE);
                pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                try (FileOutputStream out = new FileOutputStream(store.thumbFile(id, page))) {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 80, out);
                }
                thumbCache.put(id + "_" + page, bmp);
            }
            return true;
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return false;
        }
    }

    private void closeRenderer() {
        if (renderer != null) renderer.close();
        renderer = null;
        rendererId = null;
        try { if (rendererFd != null) rendererFd.close(); } catch (IOException e) { /* closing */ }
        rendererFd = null;
    }

    // ---------------- a row of chips that wraps ----------------

    private static final class FlowLayout extends ViewGroup {
        private final int hgap, vgap;
        FlowLayout(Activity a, int hgap, int vgap) { super(a); this.hgap = hgap; this.vgap = vgap; }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int maxW = MeasureSpec.getSize(wSpec), x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                c.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED);
                if (x > 0 && x + c.getMeasuredWidth() > maxW) { x = 0; y += rowH + vgap; rowH = 0; }
                x += c.getMeasuredWidth() + hgap;
                rowH = Math.max(rowH, c.getMeasuredHeight());
            }
            setMeasuredDimension(maxW, y + rowH);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int maxW = r - l, x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                int w = c.getMeasuredWidth(), h = c.getMeasuredHeight();
                if (x > 0 && x + w > maxW) { x = 0; y += rowH + vgap; rowH = 0; }
                c.layout(x, y, x + w, y + h);
                x += w + hgap;
                rowH = Math.max(rowH, h);
            }
        }
    }
}
