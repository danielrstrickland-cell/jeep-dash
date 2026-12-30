package com.strickland.jeepdash;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import com.strickland.jeepdash.core.CharmTopics;
import com.strickland.jeepdash.core.ManualContents;
import com.strickland.jeepdash.core.ManualSearch;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.PDPage;
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.text.TextPosition;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The owner's manuals, kept only in the app's private storage (filesDir/manuals): each PDF copied in, plus a
 * per-page text index made at import. Also holds the charm.li topic list and the pages Dan opened there
 * (filesDir/charm), and bookmarks. Nothing here is ever written to public storage or the repo.
 */
final class ManualStore {
    static final class Manual {
        final String id, name;
        final int pages;
        final boolean noText;
        Manual(String id, String name, int pages, boolean noText) { this.id = id; this.name = name; this.pages = pages; this.noText = noText; }
    }

    static final class Bookmark {
        final String manualId, label;
        final int page;
        Bookmark(String manualId, int page, String label) { this.manualId = manualId; this.page = page; this.label = label; }
    }

    interface Progress { void on(String name, int done, int total); }

    private static ManualStore inst;
    private final Context ctx;
    private final File dir, charmDir;
    private final Map<String, List<String>> textCache = new HashMap<>();
    private PDDocument openDoc;
    private String openDocId;

    private ManualStore(Context c) {
        ctx = c.getApplicationContext();
        dir = new File(ctx.getFilesDir(), "manuals");
        charmDir = new File(ctx.getFilesDir(), "charm");
        dir.mkdirs();
        charmDir.mkdirs();
    }

    static synchronized ManualStore get(Context c) {
        if (inst == null) inst = new ManualStore(c);
        return inst;
    }

    // ---------------- small file helpers ----------------

    private static String read(File f) {
        try { return f.exists() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : ""; }
        catch (IOException | RuntimeException e) { return ""; }
    }

    private static void write(File f, String s) {
        try { Files.write(f.toPath(), s.getBytes(StandardCharsets.UTF_8)); } catch (IOException | RuntimeException e) { /* kept as it was */ }
    }

    private static String esc(String s) { return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n"); }

    private static String unesc(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) { char n = s.charAt(++i); b.append(n == 't' ? '\t' : n == 'n' ? '\n' : n); }
            else b.append(c);
        }
        return b.toString();
    }

    // ---------------- manuals ----------------

    synchronized List<Manual> list() {
        List<Manual> out = new ArrayList<>();
        for (String line : read(new File(dir, "manuals.txt")).split("\n")) {
            String[] f = line.split("\t");
            if (f.length < 4) continue;
            try { out.add(new Manual(f[0], unesc(f[1]), Integer.parseInt(f[2]), "1".equals(f[3]))); } catch (NumberFormatException e) { /* skip */ }
        }
        return out;
    }

    private void saveList(List<Manual> ms) {
        StringBuilder b = new StringBuilder();
        for (Manual m : ms) b.append(m.id).append('\t').append(esc(m.name)).append('\t').append(m.pages).append('\t').append(m.noText ? 1 : 0).append('\n');
        write(new File(dir, "manuals.txt"), b.toString());
    }

    File pdfFile(String id) { return new File(dir, id + ".pdf"); }

    private static String displayName(Context c, Uri u) {
        try (Cursor q = c.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (q != null && q.moveToFirst() && q.getString(0) != null) return q.getString(0).replaceFirst("(?i)\\.pdf$", "");
        } catch (RuntimeException e) { /* fall through */ }
        return "Manual";
    }

    /** True when the file starts like a PDF ("%PDF"). */
    boolean isPdf(Uri uri) {
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            byte[] b = new byte[4];
            return in != null && in.read(b) == 4 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F';
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * A page saved from a browser (.mhtml or .html), such as charm.li's topic list for the Jeep: its charm.li links join
     * the topic list and its text joins search. Kept in app storage only. Blocking; returns one line for the owner.
     */
    String importWebPage(Uri uri) {
        String name = displayName(ctx, uri);
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (in == null) return "Could not open " + name;
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                bytes.write(buf, 0, n);
                if (bytes.size() > 40_000_000) return name + ": too big for a saved page";
            }
        } catch (IOException | RuntimeException e) {
            return "Could not read " + name + ": " + e.getMessage();
        }
        CharmTopics.SavedPage page = CharmTopics.readSaved(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        if (page == null) return name + ": not a PDF or a saved web page";
        String loc = page.location != null ? page.location : "https://" + CharmTopics.HOST + "/";
        int added = 0;
        if (CharmTopics.isCharm(loc)) {
            List<CharmTopics.Topic> old = topics();
            List<CharmTopics.Topic> found = CharmTopics.parse(page.html, loc);
            List<CharmTopics.Topic> all = CharmTopics.merge(old, found);
            added = all.size() - old.size();
            saveTopics(all);
            if (found.size() >= 60) noteTopicList(loc);
            // a topic list's text is only its link titles (already searchable); a single procedure page's text is kept
            if (found.size() < 60) addCharmPage(loc, name, CharmTopics.pageText(page.html));
        } else {
            return name + ": only charm.li pages can be imported as saved pages for now";
        }
        return String.format(Locale.US, "%s: %,d charm.li topics added", name, added);
    }

    /** Copies the PDF in and indexes its text, page by page. Blocking: call from a background thread. Returns an error line or null. */
    String importPdf(Uri uri, Progress progress) {
        String name = displayName(ctx, uri);
        String id = "m" + System.currentTimeMillis();
        File pdf = pdfFile(id);
        progress.on(name, 0, 0);
        try (InputStream in = ctx.getContentResolver().openInputStream(uri); OutputStream out = new FileOutputStream(pdf)) {
            if (in == null) return "Could not open " + name;
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (IOException | RuntimeException e) {
            pdf.delete();
            return "Could not copy " + name + ": " + e.getMessage();
        }
        return indexPdf(id, name, pdf, progress);
    }

    /** Adds a PDF file already on the tablet (the FWC brochure) as a manual with this name, indexed like any other. Blocking. Returns an error line or null. */
    String importPdfFile(File src, String name, Progress progress) {
        String id = "m" + System.currentTimeMillis();
        File pdf = pdfFile(id);
        try (InputStream in = new java.io.FileInputStream(src); OutputStream out = new FileOutputStream(pdf)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (IOException | RuntimeException e) {
            pdf.delete();
            return "Could not copy " + name + ": " + e.getMessage();
        }
        return indexPdf(id, name, pdf, progress);
    }

    private String indexPdf(String id, String name, File pdf, Progress progress) {
        List<String> pages = new ArrayList<>();
        int total;
        try {
            PDFBoxResourceLoader.init(ctx);
            try (PDDocument doc = PDDocument.load(pdf, MemoryUsageSetting.setupTempFileOnly())) {
                total = doc.getNumberOfPages();
                PDFTextStripper st = new PDFTextStripper();
                for (int p = 1; p <= total; p++) {
                    st.setStartPage(p);
                    st.setEndPage(p);
                    String t;
                    try { t = st.getText(doc); } catch (IOException | RuntimeException e) { t = ""; }
                    pages.add(t == null ? "" : t.trim());
                    if (p % 5 == 0 || p == total) progress.on(name, p, total);
                }
            }
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            pdf.delete();
            return "Could not read " + name + ": " + e.getMessage();
        }
        write(new File(dir, id + ".txt"), ManualSearch.encode(pages));
        synchronized (this) {
            List<Manual> ms = list();
            ms.add(new Manual(id, name, total, ManualSearch.noText(pages)));
            saveList(ms);
            textCache.put(id, pages);
        }
        return null;
    }

    synchronized void remove(String id) {
        List<Manual> ms = list();
        ms.removeIf(m -> m.id.equals(id));
        saveList(ms);
        pdfFile(id).delete();
        new File(dir, id + ".txt").delete();
        new File(dir, id + ".outline").delete();
        File[] th = thumbDir().listFiles((d, n) -> n.startsWith(id + "_"));
        if (th != null) for (File t : th) t.delete();
        textCache.remove(id);
        if (id.equals(openDocId)) closeDoc();
        List<Bookmark> bs = bookmarks();
        bs.removeIf(b -> b.manualId.equals(id));
        saveBookmarks(bs);
    }

    synchronized List<String> pages(String id) {
        List<String> p = textCache.get(id);
        if (p == null) { p = ManualSearch.decode(read(new File(dir, id + ".txt"))); textCache.put(id, p); }
        return p;
    }

    /** What search runs over: one manual, or all manuals and the charm.li pages opened so far (onlyId null = all). */
    synchronized List<ManualSearch.Source> sources(String onlyId, boolean includeCharm) {
        List<ManualSearch.Source> out = new ArrayList<>();
        for (Manual m : list()) if (onlyId == null || onlyId.equals(m.id)) out.add(new ManualSearch.Source(m.id, m.name, false, pages(m.id), null));
        if (includeCharm && (onlyId == null || "charm".equals(onlyId))) {
            List<String> texts = new ArrayList<>(), refs = new ArrayList<>();
            for (String[] p : charmPages()) { refs.add(p[0]); texts.add(p[1] + "\n" + p[2]); }
            if (!texts.isEmpty()) out.add(new ManualSearch.Source("charm", "charm.li", true, texts, refs));
            ManualSearch.Source off = OfflineStore.get(ctx).source();
            if (off != null) out.add(off);
        }
        return out;
    }

    // ---------------- bookmarks ----------------

    synchronized List<Bookmark> bookmarks() {
        List<Bookmark> out = new ArrayList<>();
        for (String line : read(new File(dir, "bookmarks.txt")).split("\n")) {
            String[] f = line.split("\t");
            if (f.length < 3) continue;
            try { out.add(new Bookmark(f[0], Integer.parseInt(f[1]), unesc(f[2]))); } catch (NumberFormatException e) { /* skip */ }
        }
        return out;
    }

    private void saveBookmarks(List<Bookmark> bs) {
        StringBuilder b = new StringBuilder();
        for (Bookmark k : bs) b.append(k.manualId).append('\t').append(k.page).append('\t').append(esc(k.label)).append('\n');
        write(new File(dir, "bookmarks.txt"), b.toString());
    }

    synchronized void addBookmark(String manualId, int page, String label) {
        List<Bookmark> bs = bookmarks();
        bs.add(new Bookmark(manualId, page, label));
        saveBookmarks(bs);
    }

    synchronized void removeBookmark(Bookmark k) {
        List<Bookmark> bs = bookmarks();
        bs.removeIf(b -> b.manualId.equals(k.manualId) && b.page == k.page && b.label.equals(k.label));
        saveBookmarks(bs);
    }

    // ---------------- outline (bookmarks) and page thumbnails, cached in app storage ----------------

    File thumbDir() {
        File d = new File(dir, "thumbs");
        d.mkdirs();
        return d;
    }

    File thumbFile(String id, int page) { return new File(thumbDir(), id + "_" + page + ".jpg"); }

    /**
     * The PDF's bookmarks as a tree (page numbers are 1-based), read once with PDFBox and then kept in
     * manuals/ID.outline. Empty when the PDF has none. Blocking: call from a background thread.
     */
    synchronized List<ManualContents.Node> outline(String id) {
        File f = new File(dir, id + ".outline");
        if (f.exists()) return decodeOutline(read(f));
        List<ManualContents.Node> out = new ArrayList<>();
        try {
            PDDocument d = doc(id);
            PDDocumentOutline o = d.getDocumentCatalog().getDocumentOutline();
            if (o != null) readOutline(d, o, out, 0, new int[1]);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            return new ArrayList<>();                        // not cached: try again next time
        }
        write(f, encodeOutline(out));
        return out;
    }

    private static void readOutline(PDDocument d, PDOutlineNode parent, List<ManualContents.Node> out, int depth, int[] count) {
        if (depth > 24) return;
        for (PDOutlineItem it : parent.children()) {
            if (++count[0] > 30000) return;
            int page = 0;
            try {
                PDPage pg = it.findDestinationPage(d);
                if (pg != null) page = d.getPages().indexOf(pg) + 1;
            } catch (IOException | RuntimeException e) { /* no page */ }
            String t = it.getTitle() == null ? "" : it.getTitle().replaceAll("\\s+", " ").trim();
            ManualContents.Node n = new ManualContents.Node(t.isEmpty() ? "Untitled" : t, Math.max(page, 0));
            readOutline(d, it, n.children, depth + 1, count);
            out.add(n);
        }
    }

    private static String encodeOutline(List<ManualContents.Node> nodes) {
        StringBuilder b = new StringBuilder("v1\n");
        encodeNodes(nodes, 0, b);
        return b.toString();
    }

    private static void encodeNodes(List<ManualContents.Node> nodes, int depth, StringBuilder b) {
        for (ManualContents.Node n : nodes) {
            b.append(depth).append('\t').append(n.page).append('\t').append(n.title.replace('\t', ' ').replace('\n', ' ')).append('\n');
            encodeNodes(n.children, depth + 1, b);
        }
    }

    private static List<ManualContents.Node> decodeOutline(String s) {
        List<ManualContents.Node> roots = new ArrayList<>();
        List<ManualContents.Node> stack = new ArrayList<>();
        for (String line : s.split("\n")) {
            String[] f = line.split("\t", 3);
            if (f.length < 3) continue;
            try {
                int depth = Integer.parseInt(f[0]);
                ManualContents.Node n = new ManualContents.Node(f[2], Integer.parseInt(f[1]));
                while (stack.size() > depth) stack.remove(stack.size() - 1);
                if (depth == 0 || stack.isEmpty()) { roots.add(n); stack.clear(); }
                else stack.get(stack.size() - 1).children.add(n);
                stack.add(n);
            } catch (NumberFormatException e) { /* skip */ }
        }
        return roots;
    }

    private List<ManualContents.Source> contentsCache;
    private String contentsKey = "";

    /**
     * What Contents shows: one source per charm.li vehicle (topic list plus the sub-pages the download found), then one
     * per PDF (outline, else runs of 25 pages). Built once and kept until the topics, the found pages or the PDFs change.
     */
    synchronized List<ManualContents.Source> contents(List<CharmTopics.Topic> extra) {
        File tf = new File(charmDir, "topics.txt");
        StringBuilder k = new StringBuilder().append(tf.lastModified()).append(':').append(tf.length()).append(':').append(extra.size());
        List<Manual> ms = list();
        for (Manual m : ms) k.append(':').append(m.id);
        if (contentsCache != null && k.toString().equals(contentsKey)) return contentsCache;
        List<CharmTopics.Topic> all = CharmTopics.merge(topics(), extra);
        List<ManualContents.Source> out = new ArrayList<>(ManualContents.charm(all));
        for (Manual m : ms) {
            List<ManualContents.Node> o = outline(m.id);
            out.add(o.isEmpty() ? ManualContents.pdfPages(m.id, m.name, pages(m.id)) : ManualContents.pdfOutline(m.id, m.name, o));
        }
        contentsCache = out;
        contentsKey = k.toString();
        return out;
    }

    // ---------------- highlights (text positions from the PDF) ----------------

    private synchronized PDDocument doc(String id) throws IOException {
        if (!id.equals(openDocId)) {
            closeDoc();
            PDFBoxResourceLoader.init(ctx);
            openDoc = PDDocument.load(pdfFile(id), MemoryUsageSetting.setupTempFileOnly());
            openDocId = id;
        }
        return openDoc;
    }

    synchronized void closeDoc() {
        if (openDoc != null) try { openDoc.close(); } catch (IOException e) { /* closing */ }
        openDoc = null;
        openDocId = null;
    }

    /** Boxes (left, top, right, bottom as fractions of the page) around the words on a page; empty when it cannot tell. */
    synchronized List<float[]> highlights(String id, int page, List<String> words) {
        List<float[]> out = new ArrayList<>();
        try {
            PDDocument d = doc(id);
            PDPage pg = d.getPage(page - 1);
            if (pg.getRotation() != 0) return out;
            final float w = pg.getCropBox().getWidth(), h = pg.getCropBox().getHeight();
            if (w <= 0 || h <= 0) return out;
            PDFTextStripper st = new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> pos) {
                    if (pos == null || pos.isEmpty()) return;
                    String low = text.toLowerCase(Locale.ROOT);
                    for (String q : words) {
                        for (int i = low.indexOf(q); i >= 0; i = low.indexOf(q, i + q.length())) {
                            int a = pos.size() == text.length() ? i : 0, z = pos.size() == text.length() ? i + q.length() : pos.size();
                            float x0 = Float.MAX_VALUE, x1 = 0, y0 = Float.MAX_VALUE, y1 = 0;
                            for (int k = a; k < z && k < pos.size(); k++) {
                                TextPosition t = pos.get(k);
                                x0 = Math.min(x0, t.getXDirAdj());
                                x1 = Math.max(x1, t.getXDirAdj() + t.getWidthDirAdj());
                                y0 = Math.min(y0, t.getYDirAdj() - t.getHeightDir());
                                y1 = Math.max(y1, t.getYDirAdj());
                            }
                            if (x1 > x0 && y1 > y0) out.add(new float[]{x0 / w, y0 / h, x1 / w, y1 / h});
                            if (pos.size() != text.length()) break;
                        }
                    }
                }
            };
            st.setStartPage(page);
            st.setEndPage(page);
            st.getText(d);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            out.clear();
        }
        return out;
    }

    // ---------------- charm.li ----------------

    /** The topic list as last read or saved (thousands of lines: read once, not on every search and every redraw). */
    private List<CharmTopics.Topic> topicCache;
    private int savedCache = -1;

    synchronized List<CharmTopics.Topic> topics() {
        if (topicCache == null) topicCache = CharmTopics.decode(read(new File(charmDir, "topics.txt")));
        return new ArrayList<>(topicCache);
    }

    synchronized void saveTopics(List<CharmTopics.Topic> ts) { topicCache = null; write(new File(charmDir, "topics.txt"), CharmTopics.encode(ts)); }

    /** Topic-list pages already in the store (imported or fetched), so the full download does not fetch them again. */
    synchronized java.util.Set<String> topicLists() {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String l : read(new File(charmDir, "lists.txt")).split("\n")) if (!l.isEmpty()) out.add(l);
        return out;
    }

    synchronized void noteTopicList(String url) {
        String u = com.strickland.jeepdash.core.CharmCrawl.normalize(url);
        if (topicLists().contains(u)) return;
        try (FileOutputStream o = new FileOutputStream(new File(charmDir, "lists.txt"), true)) { o.write((u + "\n").getBytes(StandardCharsets.UTF_8)); }
        catch (IOException | RuntimeException e) { /* fetched again next time */ }
    }

    /** Fetches the ONE topic-list page, on the owner's tap. Blocking; returns an error line or null. */
    String fetchTopics() {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(CharmTopics.LIST_URL).openConnection();
            c.setRequestProperty("User-Agent", CharmTopics.USER_AGENT);
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            if (c.getResponseCode() != 200) return "charm.li answered " + c.getResponseCode();
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0 && b.size() < 8_000_000) b.write(buf, 0, n);
            }
            List<CharmTopics.Topic> ts = CharmTopics.parse(new String(b.toByteArray(), StandardCharsets.UTF_8), CharmTopics.LIST_URL);
            if (ts.isEmpty()) return "No topic links found on the page";
            saveTopics(CharmTopics.merge(topics(), ts));
            noteTopicList(CharmTopics.LIST_URL);
            return null;
        } catch (IOException | RuntimeException e) {
            return "Could not fetch the topic list: " + e.getMessage();
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** url, title, text of each page opened so far. */
    synchronized List<String[]> charmPages() {
        List<String[]> out = new ArrayList<>();
        for (String line : read(new File(charmDir, "pages.txt")).split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length == 3) out.add(new String[]{unesc(f[0]), unesc(f[1]), unesc(f[2])});
        }
        return out;
    }

    synchronized void addCharmPage(String url, String title, String text) {
        savedCache = -1;
        List<String[]> ps = charmPages();
        ps.removeIf(p -> p[0].equals(url));
        ps.add(new String[]{url, title, text.length() > 60000 ? text.substring(0, 60000) : text});
        StringBuilder b = new StringBuilder();
        for (String[] p : ps) b.append(esc(p[0])).append('\t').append(esc(p[1])).append('\t').append(esc(p[2])).append('\n');
        write(new File(charmDir, "pages.txt"), b.toString());
    }

    File archiveFile(String url) { return new File(charmDir, Integer.toHexString(url.hashCode()) + ".mht"); }

    synchronized int charmSaved() {
        if (savedCache < 0) savedCache = charmPages().size();
        return savedCache;
    }
}
