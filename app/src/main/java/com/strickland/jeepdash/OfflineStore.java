package com.strickland.jeepdash;

import android.content.Context;

import com.strickland.jeepdash.core.CharmCrawl;
import com.strickland.jeepdash.core.CharmTopics;
import com.strickland.jeepdash.core.ManualSearch;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The offline copy of charm.li (filesDir/charm/offline, app-private, never in the repo or the APK):
 * pages/(hash).html (images pointed at ../img/), pages/(hash).txt (plain text for snippets), img/(hash).(ext),
 * text.log (append-only: address, title, lower-case text; loaded once for search), plan.txt (every known page in priority
 * order) and done.txt (append-only list of pages finished or skipped). The download fetches pages only: images.txt keeps the
 * remote address of every image a page holds (the saved page points at img/ whether or not the file is there yet) and
 * imggone.txt the ones charm.li does not have. All writes go through synchronized methods, so two download threads and the
 * viewer can share the store.
 */
final class OfflineStore {
    private static OfflineStore inst;
    private final File root, pages, imgs, log, planFile, doneFile, foundFile, scannedFile, imgListFile, imgGoneFile;

    // search index, loaded lazily (lower-case text, one entry per page)
    private boolean loaded;
    private final List<String> urls = new ArrayList<>(), titles = new ArrayList<>(), lows = new ArrayList<>();
    private final Map<String, Integer> at = new HashMap<>();

    private OfflineStore(Context c) {
        root = new File(c.getApplicationContext().getFilesDir(), "charm/offline");
        pages = new File(root, "pages");
        imgs = new File(root, "img");
        pages.mkdirs();
        imgs.mkdirs();
        log = new File(root, "text.log");
        planFile = new File(root, "plan.txt");
        doneFile = new File(root, "done.txt");
        foundFile = new File(root, "found.txt");
        scannedFile = new File(root, "scanned.txt");
        imgListFile = new File(root, "images.txt");
        imgGoneFile = new File(root, "imggone.txt");
    }

    static synchronized OfflineStore get(Context c) {
        if (inst == null) inst = new OfflineStore(c);
        return inst;
    }

    File root() { return root; }

    File pageFile(String url) { return new File(pages, CharmCrawl.key(url) + ".html"); }

    File imageFile(String imageUrl) { return new File(imgs, CharmCrawl.imageFile(imageUrl)); }

    boolean has(String url) { return pageFile(url).exists(); }

    boolean inside(File f) {
        try { return f.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator); } catch (IOException e) { return false; }
    }

    // ---------------- small helpers ----------------

    private static String esc(String s) { return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", ""); }

    private static String unesc(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) { char n = s.charAt(++i); b.append(n == 't' ? '\t' : n == 'n' ? '\n' : n); }
            else b.append(c);
        }
        return b.toString();
    }

    private static void writeAtomic(File f, byte[] data) throws IOException {
        File tmp = new File(f.getPath() + "." + Thread.currentThread().getId() + "." + System.nanoTime() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(data); }
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static void append(File f, String line) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f, true)) { o.write((line + "\n").getBytes(StandardCharsets.UTF_8)); }
    }

    private static List<String> lines(File f) {
        List<String> out = new ArrayList<>();
        if (!f.exists()) return out;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8), 1 << 16)) {
            for (String l = r.readLine(); l != null; l = r.readLine()) if (!l.isEmpty()) out.add(l);
        } catch (IOException | RuntimeException e) { /* what was read */ }
        return out;
    }

    // ---------------- queue ----------------

    synchronized List<String> plan() { return lines(planFile); }

    synchronized void savePlan(List<String> plan) throws IOException { writeAtomic(planFile, String.join("\n", plan).getBytes(StandardCharsets.UTF_8)); }

    synchronized Set<String> done() { return new HashSet<>(lines(doneFile)); }

    synchronized void markDone(String url) throws IOException { append(doneFile, url); }

    // ---------------- images (fetched later, on demand or all at once) ----------------

    private Set<String> imgSet, goneSet;
    private Map<String, String> imgByFile;

    private void loadImages() {
        if (imgSet != null) return;
        imgSet = new java.util.LinkedHashSet<>(lines(imgListFile));
        goneSet = new HashSet<>(lines(imgGoneFile));
        imgByFile = new HashMap<>();
        for (String u : imgSet) imgByFile.put(CharmCrawl.imageFile(u), u);
    }

    /** Remembers the remote address of images a saved page points at (new ones only). */
    synchronized void addImages(List<String> urls) throws IOException {
        loadImages();
        for (String u : urls) if (imgSet.add(u)) { imgByFile.put(CharmCrawl.imageFile(u), u); append(imgListFile, u); }
    }

    /** The remote address for a file in img/, or null when no page asked for it. */
    synchronized String remoteFor(File f) {
        loadImages();
        return imgByFile.get(f.getName());
    }

    boolean isImageFile(File f) { return f.getParentFile() != null && f.getParentFile().equals(imgs); }

    synchronized void markGone(String url) throws IOException {
        loadImages();
        if (goneSet.add(url)) append(imgGoneFile, url);
    }

    synchronized boolean isGone(String url) { loadImages(); return goneSet.contains(url); }

    synchronized int imageCount() { loadImages(); return imgSet.size(); }

    /** Images no page can show yet: not on the tablet and not known to be missing at charm.li, in the order pages were saved. */
    synchronized List<String> missingImages() {
        loadImages();
        List<String> out = new ArrayList<>();
        for (String u : imgSet) if (!goneSet.contains(u) && !imageFile(u).exists()) out.add(u);
        return out;
    }

    /** Keeps one downloaded image; returns its size. */
    synchronized long saveImage(String url, byte[] data) throws IOException {
        writeAtomic(imageFile(url), data);
        return data.length;
    }

    // ---------------- sub-pages found inside downloaded pages ----------------

    private Set<String> foundSet;

    /** Sub-pages the download discovered (address, title), kept so the queue survives a restart and Contents can show them. */
    synchronized List<CharmTopics.Topic> found() {
        List<CharmTopics.Topic> out = new ArrayList<>();
        for (String l : lines(foundFile)) {
            String[] f = l.split("\t", -1);
            if (f.length == 2) out.add(CharmTopics.Topic.of(unesc(f[1]), unesc(f[0])));
        }
        return out;
    }

    /** Appends the topics not kept yet; returns the ones that were new. */
    synchronized List<CharmTopics.Topic> addFound(List<CharmTopics.Topic> ts) throws IOException {
        if (foundSet == null) { foundSet = new HashSet<>(); for (CharmTopics.Topic t : found()) foundSet.add(t.url); }
        List<CharmTopics.Topic> fresh = new ArrayList<>();
        for (CharmTopics.Topic t : ts) if (foundSet.add(t.url)) { fresh.add(t); append(foundFile, esc(t.url) + "\t" + esc(t.title)); }
        return fresh;
    }

    synchronized int foundCount() { return found().size(); }

    /** Pages whose links were already looked at. */
    synchronized Set<String> scanned() { return new HashSet<>(lines(scannedFile)); }

    synchronized void markScanned(String url) throws IOException { append(scannedFile, url); }

    /** The saved local HTML of a page (links already absolute), or null. */
    String savedHtml(String url) {
        try { return new String(Files.readAllBytes(pageFile(url).toPath()), StandardCharsets.UTF_8); }
        catch (IOException | RuntimeException e) { return null; }
    }

    // ---------------- pages ----------------

    /** Keeps one finished page: its local HTML, its text, its line in the search log, then marks it done. */
    synchronized void savePage(String url, String title, String html, String text) throws IOException {
        String key = CharmCrawl.key(url);
        String flat = text.replaceAll("\\s+", " ").trim();
        writeAtomic(new File(pages, key + ".html"), html.getBytes(StandardCharsets.UTF_8));
        writeAtomic(new File(pages, key + ".txt"), flat.getBytes(StandardCharsets.UTF_8));
        String low = (title + " " + flat).toLowerCase(Locale.ROOT);
        append(log, esc(url) + "\t" + esc(title) + "\t" + esc(low));
        if (loaded) put(url, title, low);
        append(doneFile, url);
    }

    private void put(String url, String title, String low) {
        Integer i = at.get(url);
        if (i != null) { titles.set(i, title); lows.set(i, low); return; }
        at.put(url, urls.size());
        urls.add(url);
        titles.add(title);
        lows.add(low);
    }

    synchronized void ensureLoaded() {
        if (loaded) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(log), StandardCharsets.UTF_8), 1 << 16)) {
            for (String l = r.readLine(); l != null; l = r.readLine()) {
                String[] f = l.split("\t", -1);
                if (f.length == 3) put(unesc(f[0]), unesc(f[1]), unesc(f[2]));
            }
        } catch (IOException | RuntimeException e) { /* an empty or short log */ }
        loaded = true;
    }

    /** Pages with full text, for search (snapshot of the lists; text is lower case). */
    synchronized ManualSearch.Source source() {
        ensureLoaded();
        if (urls.isEmpty()) return null;
        return new ManualSearch.Source("charm", "charm.li", true, new ArrayList<>(lows), new ArrayList<>(urls), new ArrayList<>(titles), true);
    }

    synchronized Set<String> savedUrls() { ensureLoaded(); return new HashSet<>(urls); }

    synchronized int count() { ensureLoaded(); return urls.size(); }

    /** The page's text in its own case, for result snippets; null when not kept. */
    String originalText(String url) {
        try { return new String(Files.readAllBytes(new File(pages, CharmCrawl.key(url) + ".txt").toPath()), StandardCharsets.UTF_8); }
        catch (IOException | RuntimeException e) { return null; }
    }

    long imageBytes() {
        long n = 0;
        File[] fs = imgs.listFiles();
        if (fs != null) for (File f : fs) n += f.length();
        return n;
    }

    long bytes() {
        long n = 0;
        for (File d : new File[]{pages, imgs}) {
            File[] fs = d.listFiles();
            if (fs != null) for (File f : fs) n += f.length();
        }
        return n + log.length();
    }

    synchronized void deleteAll() {
        for (File d : new File[]{pages, imgs}) {
            File[] fs = d.listFiles();
            if (fs != null) for (File f : fs) f.delete();
        }
        log.delete();
        planFile.delete();
        doneFile.delete();
        foundFile.delete();
        scannedFile.delete();
        imgListFile.delete();
        imgGoneFile.delete();
        imgSet = null;
        goneSet = null;
        imgByFile = null;
        foundSet = null;
        urls.clear();
        titles.clear();
        lows.clear();
        at.clear();
        loaded = true;
    }
}
