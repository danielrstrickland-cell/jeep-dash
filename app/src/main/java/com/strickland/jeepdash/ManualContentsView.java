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
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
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
 * The Contents side of the Manual tab: source chips, a filter box and the chapter list on the left; the chosen
 * chapter's topics (or every matching topic, grouped by chapter) as two-column tiles on the right. A green left
 * edge on a charm.li tile means the page is saved offline.
 */
final class ManualContentsView {
    interface Opener { void charm(String url); void pdf(String manualId, int page); }

    private static final int MAX_TILES = 400, CHAPTER_ROW_DP = 40, TILE_DP = 64;

    private final Activity act;
    private final ManualStore store;
    private final OfflineStore offline;
    private final Opener opener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService load = Executors.newSingleThreadExecutor(), thumbs = Executors.newSingleThreadExecutor();
    private final LruCache<String, Bitmap> thumbCache = new LruCache<>(120);
    private final Set<String> thumbAsked = new HashSet<>();

    private LinearLayout root, chapterBox;
    private FlowLayout chips;
    private EditText filter;
    private ListView list;
    private TextView empty;
    private final Adapter adapter = new Adapter();

    private List<ManualContents.Source> sources = new ArrayList<>();
    private String sourceId;                         // null = all
    private String chapterKey;                       // source id + name of the selected chapter
    private List<ManualContents.Chapter> shown = new ArrayList<>();
    private List<Item> items = new ArrayList<>();
    private List<String> words = new ArrayList<>();
    private boolean loading, loaded;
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
        right.setPadding(Ui.dp(act, 16), Ui.dp(act, 16), Ui.dp(act, 16), 0);
        list = new ListView(act);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setAdapter(adapter);
        right.addView(list, new FrameLayout.LayoutParams(-1, -1));
        empty = Ui.text(act, "", 15, Ui.T3);
        empty.setGravity(Gravity.CENTER);
        right.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        root.addView(right, new LinearLayout.LayoutParams(0, -1, 6f));
        return root;
    }

    /** Called when Contents is shown or the manuals changed: rebuilds the sources in the background. */
    void refresh() {
        if (root == null || loading) return;
        loading = true;
        final int gen = ++generation;
        load.execute(() -> {
            List<ManualContents.Source> ss;
            try { ss = store.contents(); } catch (RuntimeException | OutOfMemoryError e) { ss = new ArrayList<>(); }
            final List<ManualContents.Source> fs = ss;
            main.post(() -> {
                loading = false;
                if (gen != generation) return;
                sources = fs;
                loaded = true;
                boolean known = false;
                for (ManualContents.Source x : sources) if (x.id.equals(sourceId)) known = true;
                if (!inited || (sourceId != null && !known)) sourceId = firstSourceId();
                inited = true;
                rebuildChips();
                refilter();
            });
        });
    }

    private boolean inited;

    private String firstSourceId() { return sources.isEmpty() ? null : sources.get(0).id; }

    void close() {
        generation++;
        thumbs.execute(this::closeRenderer);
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
            chapterKey = null;
            rebuildChips();
            refilter();
        });
        if (on) c.setBackground(Ui.shape(act, Ui.PANEL, 18, Ui.T2));
        return c;
    }

    private static String key(ManualContents.Chapter c) { return c.sourceId + "\u0000" + c.name; }

    private void refilter() {
        if (root == null) return;
        String q = filter.getText().toString();
        words = ManualSearch.words(q);
        shown = ManualContents.filter(sources, sourceId, q);
        boolean has = false;
        for (ManualContents.Chapter c : shown) if (key(c).equals(chapterKey)) has = true;
        if (!has) chapterKey = shown.isEmpty() ? null : key(shown.get(0));
        rebuildChapters();
        rebuildItems(false);
    }

    private void rebuildChapters() {
        chapterBox.removeAllViews();
        boolean all = sourceId == null;
        for (ManualContents.Chapter c : shown) {
            boolean sel = key(c).equals(chapterKey);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundColor(sel ? Ui.PANEL : Color.TRANSPARENT);
            View bar = new View(act);
            bar.setBackgroundColor(sel ? Ui.ACCENT : Color.TRANSPARENT);
            row.addView(bar, new LinearLayout.LayoutParams(Ui.dp(act, 2), -1));
            SpannableString name = highlight(c.name);
            TextView t = Ui.text(act, name, 15, Ui.T1);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            ((LinearLayout.LayoutParams) t.getLayoutParams()).setMargins(Ui.dp(act, 12), 0, Ui.dp(act, 8), 0);
            if (all) {
                TextView src = Ui.text(act, c.sourceName.replace("charm.li ", ""), 12, Ui.T3);
                src.setSingleLine(true);
                row.addView(src, Ui.lp(-2, -2, 0, 0, 12, 0, act));
            }
            TextView n = Ui.text(act, String.format(Locale.US, "%,d", c.count()), 13, Ui.T3);
            n.setGravity(Gravity.END);
            n.setMinWidth(Ui.dp(act, 36));
            row.addView(n, Ui.lp(-2, -2, 0, 0, 12, 0, act));
            row.setOnClickListener(v -> {
                chapterKey = key(c);
                rebuildChapters();
                if (words.isEmpty()) rebuildItems(false);
                else scrollTo(c);
            });
            chapterBox.addView(row, new LinearLayout.LayoutParams(-1, Ui.dp(act, CHAPTER_ROW_DP)));
        }
    }

    // ---------------- right side ----------------

    private static final class Item {
        static final int CHAPTER = 0, GROUP = 1, TILES = 2, NOTE = 3;
        final int type;
        final String text, sub;
        final ManualContents.Topic a, b;
        final String chapterKey;
        Item(int type, String text, String sub, ManualContents.Topic a, ManualContents.Topic b, String chapterKey) {
            this.type = type; this.text = text; this.sub = sub; this.a = a; this.b = b; this.chapterKey = chapterKey;
        }
    }

    private void rebuildItems(boolean keepScroll) {
        items = new ArrayList<>();
        int total = 0, built = 0;
        boolean query = !words.isEmpty();
        List<ManualContents.Chapter> use = new ArrayList<>();
        if (query) use.addAll(shown);
        else for (ManualContents.Chapter c : shown) if (key(c).equals(chapterKey)) use.add(c);
        for (ManualContents.Chapter c : use) total += c.count();
        if (query && !use.isEmpty())
            items.add(new Item(Item.NOTE, String.format(Locale.US, "%,d topics in %,d %s", total, use.size(), use.size() == 1 ? "chapter" : "chapters"), null, null, null, null));
        for (ManualContents.Chapter c : use) {
            if (built >= MAX_TILES) break;
            boolean saveHint = !c.groups.isEmpty() && !c.groups.get(0).topics.isEmpty() && c.groups.get(0).topics.get(0).url != null;
            String sub = String.format(Locale.US, "%,d %s", c.count(), c.count() == 1 ? "topic" : "topics")
                    + (query && sources.size() > 1 ? " · " + c.sourceName : "")
                    + (!query && saveHint ? " · green edge means saved on the tablet" : "");
            items.add(new Item(Item.CHAPTER, c.name, sub, null, null, key(c)));
            for (ManualContents.Group g : c.groups) {
                if (built >= MAX_TILES) break;
                if (!g.name.isEmpty()) items.add(new Item(Item.GROUP, g.name, null, null, null, null));
                for (int i = 0; i < g.topics.size() && built < MAX_TILES; i += 2) {
                    ManualContents.Topic a = g.topics.get(i), b = i + 1 < g.topics.size() ? g.topics.get(i + 1) : null;
                    items.add(new Item(Item.TILES, null, null, a, b, null));
                    built += b == null ? 1 : 2;
                }
            }
        }
        if (built >= MAX_TILES && total > built)
            items.add(new Item(Item.NOTE, String.format(Locale.US, "Showing the first %,d of %,d. Add a word to narrow it.", built, total), null, null, null, null));
        empty.setText(loaded ? (sources.isEmpty() ? "No manuals yet. Import a PDF, or open Search, pick charm.li and get the topic list."
                : query && shown.isEmpty() ? "No match. Every word must be in a chapter, sub-chapter or topic title." : "") : "Loading contents");
        empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
        if (!keepScroll) list.setSelection(0);
    }

    private void scrollTo(ManualContents.Chapter c) {
        for (int i = 0; i < items.size(); i++)
            if (items.get(i).type == Item.CHAPTER && key(c).equals(items.get(i).chapterKey)) { list.setSelection(i); return; }
    }

    private SpannableString highlight(String text) {
        SpannableString sp = new SpannableString(text);
        int[] m = ManualContents.marks(text, words);
        for (int i = 0; i + 1 < m.length; i += 2)
            sp.setSpan(new BackgroundColorSpan(Color.argb(90, 250, 204, 21)), m[i], m[i + 1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return sp;
    }

    private void open(ManualContents.Topic t) {
        if (t.url != null) opener.charm(t.url);
        else opener.pdf(t.sourceId, Math.max(1, t.page));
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
                case Item.CHAPTER: {
                    LinearLayout v = convert instanceof LinearLayout ? (LinearLayout) convert : new LinearLayout(act);
                    v.removeAllViews();
                    v.setOrientation(LinearLayout.VERTICAL);
                    v.setPadding(0, Ui.dp(act, pos == 0 ? 0 : 16), 0, Ui.dp(act, 8));
                    v.addView(Ui.text(act, highlight(it.text), 22, Ui.T1));
                    v.addView(Ui.text(act, it.sub, 13, Ui.T2), Ui.lp(-2, -2, 0, 4, 0, 0, act));
                    return v;
                }
                case Item.GROUP: {
                    TextView t = convert instanceof TextView ? (TextView) convert : Ui.text(act, "", 15, Ui.T2);
                    t.setText(highlight(it.text));
                    t.setPadding(0, Ui.dp(act, 16), 0, Ui.dp(act, 8));
                    return t;
                }
                case Item.NOTE: {
                    TextView t = convert instanceof TextView ? (TextView) convert : Ui.text(act, "", 13, Ui.T2);
                    t.setText(it.text);
                    t.setPadding(0, Ui.dp(act, 8), 0, Ui.dp(act, 8));
                    return t;
                }
                default: {
                    LinearLayout row = convert instanceof LinearLayout ? (LinearLayout) convert : new LinearLayout(act);
                    row.removeAllViews();
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setPadding(0, 0, 0, Ui.dp(act, 8));
                    row.addView(tile(it.a), new LinearLayout.LayoutParams(0, Ui.dp(act, TILE_DP), 1f));
                    View second = it.b == null ? new View(act) : tile(it.b);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(act, TILE_DP), 1f);
                    lp.setMargins(Ui.dp(act, 8), 0, 0, 0);
                    row.addView(second, lp);
                    return row;
                }
            }
        }
    }

    private View tile(ManualContents.Topic t) {
        boolean saved = t.url != null && (offline.has(t.url) || store.archiveFile(t.url).exists());
        boolean pic = isThumbSource(t);
        LinearLayout tile = new LinearLayout(act);
        tile.setOrientation(LinearLayout.HORIZONTAL);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setBackground(Ui.shape(act, Ui.PANEL, 8, 0));
        View edge = new View(act);
        edge.setBackground(Ui.shape(act, saved ? Ui.GREEN : Color.TRANSPARENT, 2, 0));
        tile.addView(edge, Ui.lp(Ui.dp(act, 2), -1, 0, 0, 0, 0, act));
        ((LinearLayout.LayoutParams) edge.getLayoutParams()).setMargins(0, Ui.dp(act, 4), 0, Ui.dp(act, 4));
        if (pic) {
            ImageView iv = new ImageView(act);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(Ui.BTN);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(act, 40), Ui.dp(act, 52));
            lp.setMargins(Ui.dp(act, 8), 0, 0, 0);
            tile.addView(iv, lp);
            setThumb(iv, t);
        }
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(act, highlight(t.title), 15, Ui.T1);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(title);
        if (!t.sub.isEmpty()) {
            TextView sub = Ui.text(act, highlight(t.sub), 13, Ui.T2);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(sub, Ui.lp(-2, -2, 0, 4, 0, 0, act));
        }
        tile.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        ((LinearLayout.LayoutParams) col.getLayoutParams()).setMargins(Ui.dp(act, 12), 0, Ui.dp(act, 8), 0);
        tile.setOnClickListener(v -> open(t));
        return tile;
    }

    private boolean isThumbSource(ManualContents.Topic t) {
        if (t.url != null) return false;
        for (ManualContents.Source s : sources) if (s.id.equals(t.sourceId)) return s.thumbs;
        return false;
    }

    // ---------------- page thumbnails ----------------

    private void setThumb(ImageView iv, ManualContents.Topic t) {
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
