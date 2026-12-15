package com.strickland.jeepdash;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.Editable;
import android.text.style.BackgroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.strickland.jeepdash.core.CharmCrawl;
import com.strickland.jeepdash.core.CharmTopics;
import com.strickland.jeepdash.core.CombinedSearch;
import com.strickland.jeepdash.core.DownloadPolicy;
import com.strickland.jeepdash.core.Json;
import com.strickland.jeepdash.core.ManualSearch;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The Manual tab: search across the owner's PDFs and the charm.li topics and pages, a page viewer (PdfRenderer,
 * pinch zoom, highlights) and an in-app charm.li page. Everything stays in the app's private storage.
 */
final class ManualPane {
    static final int REQ_IMPORT = 61;
    private static final int MAX_HITS = 60;

    private final Activity act;
    private final ManualStore store;
    private final OfflineStore offline;
    private final Runnable changed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService render = Executors.newSingleThreadExecutor(), work = Executors.newSingleThreadExecutor();

    private FrameLayout root;
    private LinearLayout searchRoot, results, chips, charmBox, bookmarkBox;
    private ManualContentsView contents;
    private boolean contentsOn = true, fromContents;   // the Manual tab opens on Contents
    private TextView backBtn;
    private EditText query;
    private TextView status;
    private FrameLayout body;
    private TextView placeholder, title, prev, next, bookmark;
    private ZoomPageView pageView;
    private WebView web;
    private View webWrap;

    private String only;                   // null = all, a manual id, or "charm"
    private String shownId;                // manual open in the viewer; null when none
    private int shownPage, pageCount;
    private boolean webMode;
    private List<String> words = new ArrayList<>();
    private PdfRenderer renderer;
    private String rendererId;
    private ParcelFileDescriptor rendererFd;
    private int req;                       // the newest render request; older answers are dropped
    private Runnable pendingSearch;

    ManualPane(Activity a, Runnable changed) {
        act = a;
        store = ManualStore.get(a);
        offline = OfflineStore.get(a);
        this.changed = changed;
    }

    // ---------------- the header chip text ----------------

    String summary() {
        int n = store.list().size();
        return n + (n == 1 ? " PDF" : " PDFs") + " + charm.li · kept on this tablet only";
    }

    void close() {
        DownloadService.removeListener(tick);          // the screen goes; the download service does not
        ticking = false;
        closeRenderer();
        if (contents != null) contents.close();
        store.closeDoc();
        if (web != null) { web.destroy(); web = null; }
    }

    // ---------------- layout ----------------

    View view() {
        if (root != null) return root;
        searchRoot = new LinearLayout(act);
        searchRoot.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout left = new LinearLayout(act);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setPadding(Ui.dp(act, 16), Ui.dp(act, 16), Ui.dp(act, 16), Ui.dp(act, 16));

        query = Ui.field(act, "Search the manuals", "", Ui.TEXT);
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { scheduleSearch(); }
        });
        left.addView(query, new LinearLayout.LayoutParams(-1, -2));

        HorizontalScrollView hs = new HorizontalScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        chips = new LinearLayout(act);
        hs.addView(chips);
        left.addView(hs, Ui.lp(-1, -2, 0, 12, 0, 0, act));

        charmBox = new LinearLayout(act);
        charmBox.setOrientation(LinearLayout.VERTICAL);
        left.addView(charmBox, Ui.lp(-1, -2, 0, 8, 0, 0, act));

        status = Ui.text(act, "", 13, Ui.T2);
        left.addView(status, Ui.lp(-1, -2, 0, 12, 0, 4, act));

        results = new LinearLayout(act);
        results.setOrientation(LinearLayout.VERTICAL);
        bookmarkBox = new LinearLayout(act);
        bookmarkBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(results, new LinearLayout.LayoutParams(-1, -2));
        col.addView(bookmarkBox, Ui.lp(-1, -2, 0, 16, 0, 0, act));
        left.addView(Ui.scroll(act, col), new LinearLayout.LayoutParams(-1, 0, 1));
        searchRoot.addView(left, new LinearLayout.LayoutParams(0, -1, 4f));

        View edge = new View(act);
        edge.setBackgroundColor(Ui.EDGE);
        searchRoot.addView(edge, new LinearLayout.LayoutParams(1, -1));

        LinearLayout right = new LinearLayout(act);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(Ui.dp(act, 16), Ui.dp(act, 16), Ui.dp(act, 16), Ui.dp(act, 16));
        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        backBtn = Ui.button(act, "Back to results", false, v -> backToResults());
        bar.addView(backBtn);
        title = Ui.text(act, "", 14, Ui.T2);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        ((LinearLayout.LayoutParams) title.getLayoutParams()).setMargins(Ui.dp(act, 12), 0, Ui.dp(act, 12), 0);
        bookmark = Ui.button(act, "Bookmark", false, v -> addBookmark());
        prev = Ui.button(act, "Prev", false, v -> step(-1));
        next = Ui.button(act, "Next", false, v -> step(1));
        bar.addView(bookmark);
        bar.addView(prev, Ui.lp(-2, -2, 8, 0, 0, 0, act));
        bar.addView(next, Ui.lp(-2, -2, 8, 0, 0, 0, act));
        right.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        body = new FrameLayout(act);
        pageView = new ZoomPageView(act);
        placeholder = Ui.text(act, "Search, then tap a result to open the page here", 15, Ui.T3);
        placeholder.setGravity(Gravity.CENTER);
        body.addView(pageView, new FrameLayout.LayoutParams(-1, -1));
        body.addView(placeholder, new FrameLayout.LayoutParams(-1, -1));
        right.addView(body, Ui.lp(-1, 0, 0, 12, 0, 0, act));
        ((LinearLayout.LayoutParams) body.getLayoutParams()).weight = 1;
        searchRoot.addView(right, new LinearLayout.LayoutParams(0, -1, 6f));
        showViewer(false);
        rebuildChips();
        rebuildBookmarks();
        contents = new ManualContentsView(act, store, offline, new ManualContentsView.Opener() {
            @Override public void charm(String url) { fromContents = true; setContents(false); openCharm(url); }
            @Override public void pdf(String id, int page) { fromContents = true; setContents(false); openPdf(id, page, new ArrayList<>()); }
        });
        root = new FrameLayout(act);
        root.addView(searchRoot, new FrameLayout.LayoutParams(-1, -1));
        root.addView(contents.view(), new FrameLayout.LayoutParams(-1, -1));
        applyMode();
        return root;
    }

    private boolean viewerOn;

    /** Android Back: closes the open page, else goes up a folder in Contents. False when there is nothing to undo. */
    boolean onBack() {
        if (root == null) return false;
        if (viewerOn) { backToResults(); return true; }
        return contentsOn && contents != null && contents.up();
    }

    private void showViewer(boolean on) {
        viewerOn = on;
        pageView.setVisibility(on && !webMode ? View.VISIBLE : View.GONE);
        if (webWrap != null) webWrap.setVisibility(on && webMode ? View.VISIBLE : View.GONE);
        placeholder.setVisibility(on ? View.GONE : View.VISIBLE);
        bookmark.setVisibility(on && !webMode ? View.VISIBLE : View.GONE);
        prev.setVisibility(on ? View.VISIBLE : View.GONE);
        next.setVisibility(on && !webMode ? View.VISIBLE : View.GONE);
        prev.setText(webMode ? "Page back" : "Prev");
        if (!on) title.setText("");
    }

    // ---------------- Search / Contents switch ----------------

    /** The pill at the top right: Search (today's view) and Contents (chapters and topics). */
    View modeSwitch() {
        LinearLayout pill = new LinearLayout(act);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(Ui.shape(act, Ui.BTN, 18, Ui.EDGE));
        pill.setPadding(Ui.dp(act, 4), 0, Ui.dp(act, 4), 0);
        pill.addView(modeLabel("Search", !contentsOn));
        pill.addView(Ui.text(act, "\u00b7", 14, Ui.T3));
        pill.addView(modeLabel("Contents", contentsOn));
        return pill;
    }

    private TextView modeLabel(String label, boolean on) {
        TextView t = Ui.text(act, label, 14, on ? Ui.T1 : Ui.T2);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(act, 36));
        t.setPadding(Ui.dp(act, 12), 0, Ui.dp(act, 12), 0);
        if (on) t.setTypeface(Ui.bold());
        t.setOnClickListener(v -> { fromContents = false; setContents(label.equals("Contents")); });
        return t;
    }

    boolean contentsShown() { return contentsOn; }

    private void setContents(boolean on) {
        boolean flip = contentsOn != on;
        contentsOn = on;
        applyMode();
        if (flip) changed.run();
    }

    private void applyMode() {
        if (root == null) return;
        searchRoot.setVisibility(contentsOn ? View.GONE : View.VISIBLE);
        contents.view().setVisibility(contentsOn ? View.VISIBLE : View.GONE);
        if (contentsOn) contents.refresh();
        if (backBtn != null) backBtn.setText(fromContents ? "Back to contents" : "Back to results");
    }

    private void backToResults() {
        if (fromContents) { fromContents = false; shownId = null; webMode = false; closeRenderer(); showViewer(false); setContents(true); return; }
        shownId = null;
        webMode = false;
        closeRenderer();
        showViewer(false);
    }

    // ---------------- chips, bookmarks ----------------

    void rebuildChips() {
        if (chips == null) return;
        chips.removeAllViews();
        List<ManualStore.Manual> ms = store.list();
        chips.addView(Ui.chip(act, "All manuals", only == null, Ui.BTN, Ui.T1, v -> pick(null)), Ui.lp(-2, -2, 0, 0, 8, 0, act));
        ((TextView) chips.getChildAt(0)).setBackground(Ui.shape(act, only == null ? Ui.PANEL : Ui.BTN, 18, only == null ? Ui.T2 : Ui.EDGE));
        for (ManualStore.Manual m : ms) {
            TextView c = Ui.chip(act, m.name, false, Ui.BTN, Ui.T1, v -> pick(m.id));
            if (m.id.equals(only)) c.setBackground(Ui.shape(act, Ui.PANEL, 18, Ui.T2));
            c.setOnLongClickListener(v -> { askRemove(m); return true; });
            chips.addView(c, Ui.lp(-2, -2, 0, 0, 8, 0, act));
        }
        TextView ch = Ui.chip(act, "charm.li", false, Ui.BTN, Ui.GREEN, v -> pick("charm"));
        if ("charm".equals(only)) ch.setBackground(Ui.shape(act, Ui.PANEL, 18, Ui.GREEN));
        chips.addView(ch, Ui.lp(-2, -2, 0, 0, 8, 0, act));
        chips.addView(Ui.chip(act, "+ Import PDF or saved page", false, Ui.BTN, Ui.T1, v -> importPdf()));
        rebuildCharmBox();
        if (contentsOn && contents != null) contents.refresh();
        changed.run();
    }

    /** A tap on a manual opens its index (Contents) straight away; "All manuals" goes back to searching all. */
    private void pick(String id) {
        only = id;
        rebuildChips();
        runSearch();
        if (id == null) return;
        fromContents = false;
        setContents(true);
        if (contents != null) contents.showSource(id);
    }

    private void askRemove(ManualStore.Manual m) {
        new AlertDialog.Builder(act).setTitle("Remove " + m.name + "?")
                .setMessage("Deletes the copy and its search index from this tablet. Your original file is not touched.")
                .setPositiveButton("Remove", (d, w) -> {
                    if (m.id.equals(shownId)) backToResults();
                    store.remove(m.id);
                    if (m.id.equals(only)) only = null;
                    rebuildChips();
                    rebuildBookmarks();
                    runSearch();
                })
                .setNegativeButton("Cancel", null).show();
    }

    void rebuildBookmarks() {
        if (bookmarkBox == null) return;
        bookmarkBox.removeAllViews();
        List<ManualStore.Bookmark> bs = store.bookmarks();
        if (bs.isEmpty()) return;
        bookmarkBox.addView(Ui.text(act, "Bookmarks", 13, Ui.T2), Ui.lp(-2, -2, 0, 0, 0, 8, act));
        HorizontalScrollView hs = new HorizontalScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(act);
        hs.addView(row);
        for (ManualStore.Bookmark b : bs) {
            TextView c = Ui.chip(act, b.label, false, Ui.BTN, Ui.T1, v -> openPdf(b.manualId, b.page, new ArrayList<>()));
            c.setOnLongClickListener(v -> {
                new AlertDialog.Builder(act).setTitle("Remove bookmark " + b.label + "?")
                        .setPositiveButton("Remove", (d, w) -> { store.removeBookmark(b); rebuildBookmarks(); })
                        .setNegativeButton("Cancel", null).show();
                return true;
            });
            row.addView(c, Ui.lp(-2, -2, 0, 0, 8, 0, act));
        }
        bookmarkBox.addView(hs);
        bookmarkBox.addView(Ui.text(act, "Hold a chip to remove it", 12, Ui.T3), Ui.lp(-2, -2, 0, 4, 0, 0, act));
    }

    private void addBookmark() {
        if (shownId == null) return;
        String name = "";
        for (ManualStore.Manual m : store.list()) if (m.id.equals(shownId)) name = m.name;
        String fallback = name + " p. " + shownPage;
        final String id = shownId;
        final int page = shownPage;
        Ui.form(act, "Bookmark page " + page, new String[]{"Label"}, new String[]{fallback}, null, new int[]{Ui.TEXT}, "Save",
                v -> {
                    store.addBookmark(id, page, v[0].isEmpty() ? fallback : v[0]);
                    rebuildBookmarks();
                }, null, null);
    }

    // ---------------- import ----------------

    private void importPdf() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf", "multipart/related", "message/rfc822",
                "application/x-mimearchive", "text/html", "application/octet-stream"});
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        act.startActivityForResult(i, REQ_IMPORT);
    }

    void onImported(Intent data) {
        if (data == null) return;
        List<android.net.Uri> uris = new ArrayList<>();
        if (data.getClipData() != null)
            for (int k = 0; k < data.getClipData().getItemCount(); k++) uris.add(data.getClipData().getItemAt(k).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        if (uris.isEmpty()) return;
        work.execute(() -> {
            List<String> notes = new ArrayList<>();
            for (android.net.Uri u : uris) {
                if (!store.isPdf(u)) {
                    notes.add(store.importWebPage(u));
                    continue;
                }
                String err = store.importPdf(u, (name, done, total) -> main.post(() -> status.setText(total == 0
                        ? "Copying " + name
                        : String.format(Locale.US, "Indexing %s: page %,d of %,d", name, done, total))));
                if (err != null) notes.add(err);
                else {
                    List<ManualStore.Manual> all = store.list();
                    ManualStore.Manual m = all.get(all.size() - 1);
                    if (m.noText) notes.add(m.name + ": no text found in this PDF (scanned pages); search won't find it");
                }
            }
            main.post(() -> {
                rebuildChips();
                runSearch();
                status.setText(notes.isEmpty() ? "Imported. Search now covers it." : String.join("\n", notes));
            });
        });
    }

    // ---------------- charm.li box ----------------

    private TextView progressText;
    private boolean ticking;
    // runs on the main thread whenever the download service reports progress (DownloadService listener), so the box is live without polling
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!"charm".equals(only) || root == null || !root.isAttachedToWindow()) { ticking = false; DownloadService.removeListener(this); return; }
            boolean wasActive = shownActive;
            if (progressText != null) progressText.setText(downloadLine());
            if (wasActive != CharmJobs.active()) rebuildCharmBox();
        }
    };
    private boolean shownActive;

    private String idleLine;                // saved-state line, computed once per rebuild (it reads files)

    private boolean pagesComplete() {
        DownloadService.State st = CharmJobs.state();
        if (CharmJobs.mode() == CharmJobs.Mode.PAGES && st == DownloadService.State.DONE) return true;
        if (CharmJobs.mode() == CharmJobs.Mode.PAGES && CharmJobs.active()) return false;
        int total = offline.plan().size();
        return total > 0 && offline.done().size() >= total;
    }

    private String downloadLine() {
        DownloadService.State st = CharmJobs.state();
        boolean noCounts = CharmJobs.doneCount == 0 && CharmJobs.totalCount == 0 && CharmJobs.imgTotal == 0;
        if (st == DownloadService.State.IDLE || (noCounts && (st == DownloadService.State.PAUSED || st == DownloadService.State.QUEUED))) {   // nothing counted yet this run (the app was restarted): read the saved state
            if (idleLine == null) {
                int done = offline.done().size(), total = offline.plan().size();
                StringBuilder b = new StringBuilder();
                if (total > 0 && done >= total) b.append(String.format(Locale.US, "Downloaded %,d pages \u00b7 %s", done, CharmJobs.size(offline.bytes())));
                else if (total > 0) b.append(String.format(Locale.US, "Paused: %,d of %,d found so far \u00b7 %s", done, total, CharmJobs.size(offline.bytes())));
                int imgs = offline.imageCount();
                if (imgs > 0) {
                    int have = imgs - offline.missingImages().size();
                    if (b.length() > 0) b.append('\n');
                    b.append(String.format(Locale.US, "Diagrams: %,d of %,d \u00b7 %s", have, imgs, CharmJobs.size(offline.imageBytes())));
                }
                idleLine = b.toString();
            }
            return idleLine;
        }
        if (st == DownloadService.State.DONE && CharmJobs.mode() == CharmJobs.Mode.IMAGES)
            return String.format(Locale.US, "Diagrams: all %,d downloaded \u00b7 %s", CharmJobs.imgTotal, CharmJobs.size(CharmJobs.imgBytes));
        return CharmJobs.statusLine();
    }

    private void rebuildCharmBox() {
        charmBox.removeAllViews();
        progressText = null;
        idleLine = null;
        if (!"charm".equals(only)) return;
        int topics = store.topics().size(), saved = store.charmSaved() + offline.count();
        shownActive = CharmJobs.active();
        if (topics == 0) {
            charmBox.addView(Ui.text(act, "Get the topic list once (one page from charm.li) to search topic names. "
                    + "Pages you open are saved on this tablet so they open offline and can be searched.", 13, Ui.T2));
            charmBox.addView(Ui.button(act, "Get topic list", false, v -> fetchTopics()), Ui.lp(-2, -2, 0, 8, 0, 0, act));
        } else {
            charmBox.addView(Ui.text(act, String.format(Locale.US, "%,d topics \u00b7 %,d pages saved for offline", topics, saved), 13, Ui.T2));
            LinearLayout row = new LinearLayout(act);
            row.addView(Ui.button(act, "Update topic list", false, v -> fetchTopics()));
            row.addView(Ui.button(act, "Open charm.li", false, v -> openCharm(CharmTopics.LIST_URL)), Ui.lp(-2, -2, 8, 0, 0, 0, act));
            charmBox.addView(row, Ui.lp(-2, -2, 0, 8, 0, 0, act));
        }
        // the full offline copy
        String line = downloadLine();
        boolean running = CharmJobs.active();
        boolean partial = !line.isEmpty() && CharmJobs.state() != DownloadService.State.DONE;
        if (!line.isEmpty()) {
            progressText = Ui.text(act, line, 13, Ui.T1);
            charmBox.addView(progressText, Ui.lp(-1, -2, 0, 12, 0, 0, act));
        }
        LinearLayout row2 = new LinearLayout(act);
        boolean pagesDone = pagesComplete();
        boolean imagesMode = CharmJobs.mode() == CharmJobs.Mode.IMAGES && CharmJobs.state() != DownloadService.State.IDLE;
        if (running) {
            row2.addView(Ui.button(act, "Pause", false, v -> { CharmJobs.pause(act); main.postDelayed(this::rebuildCharmBox, 400); }));
        } else {
            if (!pagesDone && !imagesMode && partial) {
                row2.addView(Ui.button(act, "Resume", true, v -> startDownload()));
            } else if (!pagesDone && !imagesMode) {
                TextView b = Ui.button(act, "Download full manual (text only, roughly 100 to 300 MB, an hour or two on Wi-Fi)", true, v -> startDownload());
                b.setSingleLine(false);
                row2.addView(b, new LinearLayout.LayoutParams(-2, -2));
            } else if (!pagesDone && partial) {
                row2.addView(Ui.button(act, "Resume pages", true, v -> startDownload()));
            }
            int imgs = offline.imageCount();
            if (imgs > 0 && !offline.missingImages().isEmpty()) {
                boolean resumeImages = imagesMode && CharmJobs.state() != DownloadService.State.DONE;
                row2.addView(Ui.button(act, resumeImages ? "Resume diagrams" : "Get all diagrams", false, v -> startImages()),
                        Ui.lp(-2, -2, row2.getChildCount() > 0 ? 8 : 0, 0, 0, 0, act));
            }
        }
        if (running || DownloadService.isQueued(CharmJobs.PAGES_ID) || DownloadService.isQueued(CharmJobs.IMAGES_ID))
            row2.addView(Ui.button(act, "Downloads", false, v -> DownloadsActivity.open(act)), Ui.lp(-2, -2, row2.getChildCount() > 0 ? 8 : 0, 0, 0, 0, act));
        if (offline.count() > 0 || !line.isEmpty())
            row2.addView(Ui.button(act, "Delete offline copy", false, v -> askDeleteOffline()), Ui.lp(-2, -2, row2.getChildCount() > 0 ? 8 : 0, 0, 0, 0, act));
        charmBox.addView(row2, Ui.lp(-2, -2, 0, 8, 0, 0, act));
        if (!running && !pagesDone && line.isEmpty())
            charmBox.addView(Ui.text(act, "Pages come first, engine and computer chapters before the rest. Diagrams load when you open a page online, "
                    + "or all at once with Get all diagrams (roughly 1 to 2 GB more, Wi-Fi only).", 13, Ui.T2), Ui.lp(-1, -2, 0, 8, 0, 0, act));
        if (DownloadService.batteryTipDue(act)) {
            LinearLayout tip = new LinearLayout(act);
            tip.setOrientation(LinearLayout.VERTICAL);
            tip.addView(Ui.text(act, DownloadPolicy.BATTERY_TIP, 13, Ui.T2));
            LinearLayout tipRow = new LinearLayout(act);
            tipRow.addView(Ui.button(act, "Allow", false, v -> { DownloadService.askBatteryExemption(act); rebuildCharmBox(); }));
            tipRow.addView(Ui.button(act, "Not now", false, v -> { DownloadService.dismissBatteryTip(act); rebuildCharmBox(); }), Ui.lp(-2, -2, 8, 0, 0, 0, act));
            tip.addView(tipRow, Ui.lp(-2, -2, 0, 6, 0, 0, act));
            charmBox.addView(tip, Ui.lp(-1, -2, 0, 12, 0, 0, act));
        }
        if (!ticking && (running || progressText != null)) { ticking = true; DownloadService.addListener(tick); }
    }

    private void startImages() {
        CharmJobs.start(act, CharmJobs.Mode.IMAGES);
        status.setText("Getting diagrams on Wi-Fi only, up to two at a time. You can leave the app; it keeps going and shows progress in a notification.");
        main.postDelayed(this::rebuildCharmBox, 600);
    }

    private void startDownload() {
        CharmJobs.start(act);
        status.setText("Downloading text on Wi-Fi only, up to two pages at a time. You can leave the app; it keeps going and shows progress in a notification.");
        main.postDelayed(this::rebuildCharmBox, 600);
    }

    private void askDeleteOffline() {
        new AlertDialog.Builder(act).setTitle("Delete the offline copy?")
                .setMessage("Removes the downloaded charm.li pages and images from this tablet. Your PDFs and topic list stay.")
                .setPositiveButton("Delete", (d, w) -> work.execute(() -> {
                    CharmJobs.reset(act);                // stops the downloads and forgets their counts
                    try { Thread.sleep(800); } catch (InterruptedException e) { /* go on */ }
                    offline.deleteAll();
                    main.post(() -> { rebuildCharmBox(); runSearch(); status.setText("Offline copy deleted."); });
                }))
                .setNegativeButton("Cancel", null).show();
    }

    private void fetchTopics() {
        status.setText("Getting the topic list from charm.li");
        work.execute(() -> {
            String err = store.fetchTopics();
            main.post(() -> {
                status.setText(err == null ? "Topic list saved." : err);
                rebuildCharmBox();
                runSearch();
            });
        });
    }

    // ---------------- search ----------------

    private void scheduleSearch() {
        if (pendingSearch != null) main.removeCallbacks(pendingSearch);
        pendingSearch = this::runSearch;
        main.postDelayed(pendingSearch, 250);
    }

    private void runSearch() {
        final String q = query == null ? "" : query.getText().toString();
        words = ManualSearch.words(q);
        if (words.isEmpty()) {
            results.removeAllViews();
            status.setText(store.list().isEmpty() && store.topics().isEmpty() ? "No manuals yet. Import a PDF or get the charm.li topic list." : "");
            return;
        }
        final String scope = only;
        work.execute(() -> {
            boolean charmAlso = scope == null || "charm".equals(scope);
            List<ManualSearch.Hit> hits = ManualSearch.search(q, store.sources(scope, charmAlso), 200);
            for (ManualSearch.Hit h : hits) {
                if (h.charm && h.ref != null) {
                    h.label = CharmCrawl.fullLabel(h.ref);
                    String full = offline.originalText(h.ref);
                    if (full != null) ManualSearch.snippet(h, full, ManualSearch.words(q));
                } else h.label = h.sourceName + " \u00b7 p. " + h.page;
            }
            List<CharmTopics.Topic> topics = charmAlso ? CharmTopics.search(q, store.topics(), 200) : new ArrayList<>();
            List<ManualSearch.Hit> merged = CombinedSearch.merge(q, hits, topics, null, MAX_HITS);
            main.post(() -> {
                if (query == null || !query.getText().toString().equals(q)) return;
                showResults(merged);
            });
        });
    }

    private void showResults(List<ManualSearch.Hit> hits) {
        results.removeAllViews();
        int n = hits.size();
        boolean noText = false;
        for (ManualStore.Manual m : store.list()) if (m.noText) noText = true;
        status.setText(n == 0 ? "No match. Every word must be on the page."
                + (noText ? " A scanned PDF has no text to search." : "")
                : n + (n == 1 ? " match" : " matches") + " \u00b7 best first");
        for (ManualSearch.Hit h : hits) {
            LinearLayout r = row();
            r.addView(Ui.text(act, h.title, 15, Ui.T1));
            if (!h.topicOnly) {
                SpannableString sp = new SpannableString(h.snippet);
                for (int i = 0; i + 1 < h.marks.length; i += 2)
                    sp.setSpan(new BackgroundColorSpan(Color.argb(90, 250, 204, 21)), h.marks[i], h.marks[i + 1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                r.addView(Ui.text(act, sp, 13, Ui.T2), Ui.lp(-2, -2, 0, 4, 0, 0, act));
            } else {
                boolean saved = offline.has(h.ref) || store.archiveFile(h.ref).exists();
                r.addView(Ui.text(act, saved ? "Topic title match, saved for offline" : "Topic title match, not downloaded", 13, Ui.T2), Ui.lp(-2, -2, 0, 4, 0, 0, act));
            }
            boolean charm = h.charm;
            r.addView(Ui.text(act, h.label, 13, charm ? Ui.GREEN : Ui.T3), Ui.lp(-2, -2, 0, 4, 0, 0, act));
            r.setOnClickListener(v -> { if (charm) openCharm(h.ref); else openPdf(h.sourceId, h.page, words); });
            results.addView(r, Ui.lp(-1, -2, 0, 0, 0, 8, act));
        }
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(act);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setBackground(Ui.shape(act, Ui.PANEL, 8, Ui.EDGE));
        r.setPadding(Ui.dp(act, 16), Ui.dp(act, 12), Ui.dp(act, 16), Ui.dp(act, 12));
        r.setMinimumHeight(Ui.dp(act, 72));
        return r;
    }

    // ---------------- links from the due list ----------------

    /** A how-to link: a charm.li address, or "pdf:manual name#page". */
    void openLink(String link) {
        if (link == null || link.isEmpty()) return;
        if (link.startsWith("pdf:")) {
            String s = link.substring(4);
            int hash = s.lastIndexOf('#');
            int page = 1;
            String name = s;
            if (hash >= 0) { name = s.substring(0, hash); try { page = Integer.parseInt(s.substring(hash + 1).trim()); } catch (NumberFormatException e) { page = 1; } }
            for (ManualStore.Manual m : store.list())
                if (m.id.equals(name.trim()) || m.name.toLowerCase(Locale.ROOT).contains(name.trim().toLowerCase(Locale.ROOT))) {
                    openPdf(m.id, page, new ArrayList<>());
                    return;
                }
            status.setText("No imported manual matches \"" + name.trim() + "\"");
        } else openCharm(link);
    }

    // ---------------- PDF viewer ----------------

    private void closeRenderer() {
        if (renderer != null) renderer.close();
        renderer = null;
        rendererId = null;
        try { if (rendererFd != null) rendererFd.close(); } catch (IOException e) { /* closing */ }
        rendererFd = null;
    }

    private void openPdf(String id, int page, List<String> hlWords) {
        webMode = false;
        shownId = id;
        words = new ArrayList<>(hlWords);
        shownPage = Math.max(1, page);
        showViewer(true);
        draw();
    }

    private void step(int d) {
        if (webMode) { if (web != null && web.canGoBack()) web.goBack(); return; }
        if (shownId == null) return;
        int p = shownPage + d;
        if (p < 1 || (pageCount > 0 && p > pageCount)) return;
        shownPage = p;
        draw();
    }

    private void draw() {
        final int my = ++req;
        final String id = shownId;
        final int page = shownPage;
        final List<String> ws = new ArrayList<>(words);
        String name = "";
        for (ManualStore.Manual m : store.list()) if (m.id.equals(id)) name = m.name;
        title.setText(name + " · p. " + page + (pageCount > 0 ? " of " + String.format(Locale.US, "%,d", pageCount) : ""));
        pageView.say("Loading page");
        final int w = Math.max(1200, Math.min(2000, pageView.getWidth() * 2));
        render.execute(() -> {
            Bitmap bmp = null;
            String err = null;
            int count = 0;
            try {
                if (!id.equals(rendererId)) {
                    closeRenderer();
                    rendererFd = ParcelFileDescriptor.open(store.pdfFile(id), ParcelFileDescriptor.MODE_READ_ONLY);
                    renderer = new PdfRenderer(rendererFd);
                    rendererId = id;
                }
                count = renderer.getPageCount();
                int idx = Math.min(page, count) - 1;
                try (PdfRenderer.Page pg = renderer.openPage(idx)) {
                    int h = Math.max(1, Math.round(w * (pg.getHeight() / (float) pg.getWidth())));
                    bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    bmp.eraseColor(Color.WHITE);
                    pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                }
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                err = "Could not show this page: " + e.getMessage();
            }
            final Bitmap fb = bmp;
            final String fe = err;
            final int fc = count;
            main.post(() -> {
                if (my != req) return;
                pageCount = fc;
                if (fe != null || fb == null) { pageView.say(fe == null ? "Could not show this page" : fe); return; }
                title.setText(title.getText().toString().replaceFirst(" of .*$", "") + " of " + String.format(Locale.US, "%,d", fc));
                pageView.show(fb, null);
                if (!ws.isEmpty())
                    work.execute(() -> {
                        List<float[]> boxes = store.highlights(id, page, ws);
                        main.post(() -> { if (my == req) pageView.setMarks(boxes); });
                    });
            });
        });
    }

    // ---------------- charm.li in the app ----------------

    private boolean online() {
        try {
            ConnectivityManager cm = (ConnectivityManager) act.getSystemService(Activity.CONNECTIVITY_SERVICE);
            Network n = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException e) {
            return true;
        }
    }

    private void loadCharm(String url) {
        String u = CharmCrawl.normalize(url);
        File local = offline.pageFile(u);
        File saved = store.archiveFile(url);
        if (local.exists()) web.loadUrl("file://" + local.getAbsolutePath());
        else if (online()) web.loadUrl(url);
        else if (saved.exists()) web.loadUrl("file://" + saved.getAbsolutePath());
        else web.loadDataWithBaseURL(null, "<html><body style=\"font-family:sans-serif;color:#555;padding:32px\">"
                + "<p>Not downloaded yet</p></body></html>", "text/html", "UTF-8", null);
    }

    private static final String PLACEHOLDER = "<svg xmlns='http://www.w3.org/2000/svg' width='240' height='32'>"
            + "<rect width='240' height='32' fill='#f2f2f2'/><text x='8' y='20' font-family='sans-serif' font-size='12' fill='#777'>"
            + "Diagram not downloaded yet</text></svg>";

    /**
     * A page's image that is not on the tablet (the download is text first): fetched now when online (same pacing and
     * User-Agent as the download, charm.li only), saved and shown; otherwise a small muted placeholder. Runs on a WebView
     * thread, so it may block.
     */
    private WebResourceResponse missingImage(File f) {
        String remote = offline.remoteFor(f);
        if (remote != null && online() && CharmNet.pausedFor() == 0 && !offline.isGone(remote)) {
            try {
                CharmNet.Res r = CharmNet.fetch(null, remote, 8_000_000, () -> false);
                if (r.code == 200 && r.data != null && (r.type.isEmpty() || r.type.startsWith("image/"))) {
                    offline.saveImage(remote, r.data);
                    String type = r.type.isEmpty() ? "image/" + CharmCrawl.imageExt(remote).replace("jpg", "jpeg").replace("img", "png") : r.type.split(";")[0].trim();
                    return new WebResourceResponse(type, null, new java.io.ByteArrayInputStream(r.data));
                }
                if (CharmCrawl.shouldBackOff(r.code)) CharmNet.pauseAll(60_000);
                else if (CharmCrawl.isGone(r.code)) offline.markGone(remote);
            } catch (IOException | RuntimeException e) { /* offline after all: the placeholder */ }
        }
        return new WebResourceResponse("image/svg+xml", "UTF-8", new java.io.ByteArrayInputStream(PLACEHOLDER.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    /** Only the offline copy and the pages Dan opened by hand may be read from files. */
    private boolean ownFile(String fileUrl) {
        try {
            File f = new File(java.net.URI.create(fileUrl).getPath());
            return offline.inside(f) || f.getCanonicalPath().startsWith(act.getFilesDir().getCanonicalPath() + File.separator + "charm" + File.separator);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private void openCharm(String url) {
        if (!CharmTopics.isCharm(url)) return;
        webMode = true;
        shownId = null;
        if (web == null) {
            web = new WebView(act);
            WebSettings s = web.getSettings();
            s.setJavaScriptEnabled(true);
            s.setAllowFileAccess(true);                     // only this app's own saved pages are loaded from files
            s.setAllowFileAccessFromFileURLs(false);
            s.setAllowUniversalAccessFromFileURLs(false);
            s.setSupportZoom(true);
            s.setBuiltInZoomControls(true);
            s.setDisplayZoomControls(false);
            web.setBackgroundColor(Color.WHITE);
            web.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                    String u = r.getUrl().toString();
                    if (u.startsWith("file://")) return !ownFile(u);
                    if (CharmTopics.isCharm(u)) {
                        String frag = r.getUrl().getFragment();
                        if (frag != null && u.equals(v.getUrl())) return false;
                        loadCharm(u);
                        return true;
                    }
                    return true;                              // nothing outside charm.li is opened here
                }

                @Override
                public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                    String u = r.getUrl().toString();
                    if (u.startsWith("file://") && !ownFile(u))
                        return new WebResourceResponse("text/plain", "UTF-8", new java.io.ByteArrayInputStream(new byte[0]));
                    if (u.startsWith("file://")) {
                        File f = new File(java.net.URI.create(u).getPath());
                        if (offline.isImageFile(f) && !f.exists()) return missingImage(f);
                    }
                    return null;
                }

                @Override
                public void onPageFinished(WebView v, String u) { savePage(v, u); }
            });
            FrameLayout f = new FrameLayout(act);
            f.addView(web, new FrameLayout.LayoutParams(-1, -1));
            webWrap = f;
            body.addView(f, new FrameLayout.LayoutParams(-1, -1));
        }
        showViewer(true);
        title.setText("charm.li");
        loadCharm(url);
    }

    /** Keeps the page the owner opened (archive for offline, its text for search). Only pages opened by hand. */
    private void savePage(WebView v, String url) {
        if (url == null || url.startsWith("file://") || !CharmTopics.isCharm(url)) return;
        v.saveWebArchive(store.archiveFile(url).getAbsolutePath());
        v.evaluateJavascript("(function(){return document.title+'\\u0001'+document.body.innerText;})()", value -> {
            if (value == null || value.length() < 3) return;
            Object o;
            try { o = Json.parse(value); } catch (RuntimeException e) { return; }
            if (!(o instanceof String)) return;
            String[] f = ((String) o).split("\u0001", 2);
            final String t = f[0].isEmpty() ? CharmTopics.pathOf(java.net.URI.create(url).getRawPath()) : f[0];
            final String text = f.length > 1 ? f[1] : "";
            title.setText(t);
            work.execute(() -> {
                store.addCharmPage(url, t, text);
                main.post(this::rebuildCharmBox);
            });
        });
    }
}
