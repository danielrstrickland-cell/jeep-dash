package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A web page to plain text for offline reading, and the links on a page. Pure Java, no HTML library: it handles ordinary pages, not every corner of HTML. */
public final class HtmlText {
    private HtmlText() { }

    private static final Pattern SCRIPT = Pattern.compile("(?is)<(script|style|noscript|svg|head|nav|footer|form|iframe)\\b.*?</\\1\\s*>");
    private static final Pattern COMMENT = Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern PARA = Pattern.compile("(?i)</?(p|div|ul|ol|h[1-6]|table|section|article|header|blockquote|dl)\\b[^>]*>");
    private static final Pattern LINE = Pattern.compile("(?i)</?(br|li|tr|dd|dt)\\b[^>]*>");
    private static final Pattern RUN = Pattern.compile("[\u0001\u0002]+");
    private static final Pattern TAG = Pattern.compile("(?s)<[^>]*>");
    private static final Pattern MAIN = Pattern.compile("(?is)<main\\b.*?</main\\s*>");
    private static final Pattern TITLE = Pattern.compile("(?is)<title[^>]*>(.*?)</title>");
    private static final Pattern ANCHOR = Pattern.compile("(?is)<a\\b[^>]*?href\\s*=\\s*([\"'])(.*?)\\1[^>]*>(.*?)</a\\s*>");

    /** The page's title, or "". */
    public static String title(String html) {
        if (html == null) return "";
        Matcher m = TITLE.matcher(html);
        return m.find() ? toText(m.group(1)).replace('\n', ' ').trim() : "";
    }

    /** Readable text: the page's main part when it has one, scripts and menus dropped, one line per block, entities decoded, blank lines collapsed. */
    public static String toText(String html) {
        if (html == null) return "";
        String s = html;
        Matcher mm = MAIN.matcher(s);
        if (mm.find()) s = mm.group();
        s = COMMENT.matcher(s).replaceAll(" ");
        s = SCRIPT.matcher(s).replaceAll(" ");
        s = PARA.matcher(s).replaceAll("\u0001");
        s = LINE.matcher(s).replaceAll("\u0002");
        s = TAG.matcher(s).replaceAll("");
        Matcher run = RUN.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (run.find()) run.appendReplacement(sb, run.group().indexOf('\u0001') >= 0 ? "\n\n" : "\n");
        run.appendTail(sb);
        s = sb.toString();
        s = decode(s);
        StringBuilder out = new StringBuilder();
        int blank = 0;
        for (String line : s.split("\n")) {
            String t = line.replace('\u00a0', ' ').replaceAll("[ \\t]+", " ").trim();
            if (t.isEmpty()) { if (blank++ == 0 && out.length() > 0) out.append('\n'); continue; }
            blank = 0;
            out.append(t).append('\n');
        }
        return out.toString().trim();
    }

    /** The common entities and numeric ones. */
    public static String decode(String s) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);").matcher(s);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            String e = m.group(1), r;
            if (e.startsWith("#x")) r = cp(e.substring(2), 16, m.group());
            else if (e.startsWith("#")) r = cp(e.substring(1), 10, m.group());
            else {
                switch (e.toLowerCase(Locale.US)) {
                    case "amp": r = "&"; break;
                    case "lt": r = "<"; break;
                    case "gt": r = ">"; break;
                    case "quot": r = "\""; break;
                    case "apos": r = "'"; break;
                    case "nbsp": r = " "; break;
                    case "ndash": r = "-"; break;
                    case "mdash": r = "-"; break;
                    case "rsquo": case "lsquo": r = "'"; break;
                    case "rdquo": case "ldquo": r = "\""; break;
                    case "hellip": r = "..."; break;
                    case "bull": r = "-"; break;
                    case "copy": r = "(c)"; break;
                    default: r = m.group();
                }
            }
            m.appendReplacement(b, Matcher.quoteReplacement(r));
        }
        m.appendTail(b);
        return b.toString();
    }

    private static String cp(String digits, int radix, String whole) {
        try {
            int c = Integer.parseInt(digits, radix);
            if (c == 0xa0) return " ";
            if (c == 0x2013 || c == 0x2014) return "-";
            if (c == 0x2018 || c == 0x2019) return "'";
            if (c == 0x201c || c == 0x201d) return "\"";
            return c > 0 && c < 0x110000 ? new String(Character.toChars(c)) : whole;
        } catch (NumberFormatException e) {
            return whole;
        }
    }

    /** One link: its address made absolute against the page's own, and its text. */
    public static final class Link {
        public final String href, text;

        Link(String href, String text) { this.href = href; this.text = text; }
    }

    public static List<Link> links(String html, String base) {
        List<Link> out = new ArrayList<>();
        if (html == null) return out;
        Matcher m = ANCHOR.matcher(html);
        while (m.find()) {
            String h = decode(m.group(2)).trim();
            if (h.isEmpty() || h.startsWith("#") || h.toLowerCase(Locale.US).startsWith("javascript:") || h.toLowerCase(Locale.US).startsWith("mailto:")) continue;
            out.add(new Link(absolute(base, h), toText(m.group(3)).replace('\n', ' ').trim()));
        }
        return out;
    }

    /** A link made absolute against the page it was found on. */
    public static String absolute(String base, String href) {
        if (href.matches("(?i)^[a-z][a-z0-9+.-]*:.*")) return href;
        try {
            return new java.net.URI(base).resolve(href.replace(" ", "%20")).toString();
        } catch (java.net.URISyntaxException | IllegalArgumentException e) {
            return href;
        }
    }

    /** The first PDF link whose address or text names the word (case-insensitive), or null. */
    public static String pdfLink(String html, String base, String word) {
        String w = word.toLowerCase(Locale.US);
        Link best = null;
        for (Link l : links(html, base)) {
            String path = l.href.toLowerCase(Locale.US);
            int q = path.indexOf('?');
            if (q >= 0) path = path.substring(0, q);
            if (!path.endsWith(".pdf")) continue;
            boolean named = path.contains(w) || l.text.toLowerCase(Locale.US).contains(w);
            if (!named) continue;
            if (best == null || (l.text.toLowerCase(Locale.US).contains("brochure") && !best.text.toLowerCase(Locale.US).contains("brochure"))) best = l;
        }
        return best == null ? null : best.href;
    }
}
