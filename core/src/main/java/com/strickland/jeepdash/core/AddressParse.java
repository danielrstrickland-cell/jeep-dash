package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Street addresses as typed or as stored by a county: house number, unit, pre and post directionals, street name, street type, city and
 * zip, all normalised the same way ("910 South J Street, Lake Worth Beach" and "910 S J St Lake Worth" give the same parts). Pure Java.
 * Street types and directionals follow USPS Publication 28 (the common ones). City names go through alias groups so "Lake Worth Beach"
 * equals "Lake Worth", "WPB" equals "West Palm Beach", "Port Saint Lucie" equals "Port St. Lucie".
 */
public final class AddressParse {
    private AddressParse() { }

    /** The parts of one address. Everything is lower case and normalised; empty string when absent (number is -1 when absent). */
    public static final class Parsed {
        public String number = "", unit = "", pre = "", name = "", type = "", post = "", city = "", zip = "";
        /** The leading digits of the number, or -1. */
        public int num = -1;

        public boolean hasStreet() { return !name.isEmpty(); }

        /** Normalised street, e.g. "s j st". */
        public String street() { return join(pre, name, type, post); }

        @Override public String toString() { return number + (unit.isEmpty() ? "" : " #" + unit) + " | " + pre + " | " + name + " | " + type + " | " + post + " | " + city + " | " + zip; }
    }

    // ---------------- tables ----------------

    private static final Map<String, String> DIRS = new HashMap<>();
    private static final Map<String, String> TYPES = new HashMap<>();
    private static final Set<String> TYPE_CANON = new HashSet<>();
    private static final Set<String> UNIT_WORDS = new HashSet<>(Arrays.asList("apt", "apartment", "unit", "ste", "suite", "bldg", "building", "lot", "rm", "room", "trlr", "spc", "space", "no"));
    private static final Map<String, Integer> ORD_UNITS = new HashMap<>(), ORD_TENS = new HashMap<>(), CARD_TENS = new HashMap<>();
    private static final Map<String, String> CITY_OF = new HashMap<>();       // alias (normalised words) -> canonical city
    private static final List<String> CITY_ALIASES_LONGEST_FIRST = new ArrayList<>();

    private static void dir(String abbr, String... words) {
        DIRS.put(abbr.toLowerCase(Locale.ROOT), abbr.toLowerCase(Locale.ROOT));
        for (String w : words) DIRS.put(w, abbr.toLowerCase(Locale.ROOT));
    }

    private static void type(String abbr, String... words) {
        String a = abbr.toLowerCase(Locale.ROOT);
        TYPES.put(a, a);
        TYPE_CANON.add(a);
        for (String w : words) TYPES.put(w, a);
    }

    private static void city(String canon, String... aliases) {
        CITY_OF.put(canon, canon);
        for (String a : aliases) CITY_OF.put(a, canon);
    }

    static {
        dir("n", "north"); dir("s", "south"); dir("e", "east"); dir("w", "west");
        dir("ne", "northeast"); dir("nw", "northwest"); dir("se", "southeast"); dir("sw", "southwest");
        type("aly", "alley", "allee", "ally"); type("arc", "arcade"); type("ave", "av", "aven", "avenu", "avenue", "avn", "avnue");
        type("blvd", "boulevard", "boul", "boulv"); type("bnd", "bend"); type("br", "branch"); type("brg", "bridge", "bridges");
        type("byp", "bypass", "bypas"); type("cir", "circle", "circ", "circl", "crcl", "crcle"); type("clb", "club"); type("ct", "court");
        type("ctr", "center", "centre", "cntr"); type("cv", "cove"); type("cres", "crescent", "crsent"); type("xing", "crossing", "crssng");
        type("dr", "drive", "driv", "drv"); type("expy", "expressway", "expr", "express", "expw"); type("ext", "extension", "extn");
        type("fwy", "freeway", "freewy", "frway"); type("gdns", "gardens", "gdn", "garden"); type("gln", "glen"); type("grn", "green");
        type("grv", "grove", "grov"); type("hts", "heights", "ht"); type("hwy", "highway", "highwy", "hiway", "hiwy", "hway");
        type("hl", "hill"); type("holw", "hollow", "hollows"); type("is", "island", "islnd"); type("isle", "isles"); type("jct", "junction", "jction", "junctn");
        type("ln", "lane"); type("lk", "lake"); type("lndg", "landing", "lndng"); type("loop", "loops"); type("mnr", "manor");
        type("mdw", "meadow", "meadows", "mdws"); type("park", "parks"); type("pkwy", "parkway", "parkwy", "pkway", "pky", "parkways", "pkwys");
        type("pass"); type("path", "paths"); type("pike", "pikes"); type("pl", "place"); type("plz", "plaza", "plza"); type("pt", "point");
        type("rd", "road"); type("rte", "route"); type("row"); type("run"); type("shrs", "shores", "shore", "shr"); type("sq", "square", "sqr", "sqre");
        type("st", "street", "str", "strt", "streets"); type("ter", "terrace", "terr"); type("trce", "trace", "traces"); type("trl", "trail", "trails", "trls");
        type("tpke", "turnpike", "turnpk", "trnpk"); type("vw", "view", "vw"); type("vlg", "village", "vill", "villag", "villg", "vlg"); type("walk", "walks");
        type("way", "wy"); type("rdg", "ridge"); type("cswy", "causeway", "causwa"); type("cyn", "canyon"); type("cmn", "common");
        type("est", "estate", "estates", "ests"); type("trak", "track", "tracks", "trk"); type("pr", "prairie"); type("spg", "spring", "springs", "spgs");
        type("xrd", "crossroad"); type("crk", "creek"); type("psge", "passage"); type("ovlk", "overlook");

        String[] ou = {"first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth", "eleventh", "twelfth", "thirteenth",
                "fourteenth", "fifteenth", "sixteenth", "seventeenth", "eighteenth", "nineteenth"};
        for (int i = 0; i < ou.length; i++) ORD_UNITS.put(ou[i], i + 1);
        String[] ot = {"twentieth", "thirtieth", "fortieth", "fiftieth", "sixtieth", "seventieth", "eightieth", "ninetieth"};
        for (int i = 0; i < ot.length; i++) ORD_TENS.put(ot[i], (i + 2) * 10);
        String[] ct = {"twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"};
        for (int i = 0; i < ct.length; i++) CARD_TENS.put(ct[i], (i + 2) * 10);

        city("lake worth", "lake worth beach", "lake worth bch", "lw", "lkwth");
        city("west palm beach", "west palm bch", "w palm beach", "w palm bch", "wpb", "west palm");
        city("palm beach gardens", "pb gardens", "pbg", "palm bch gardens");
        city("port st lucie", "port saint lucie", "psl", "port st. lucie", "pt st lucie", "port saint lucie fl");
        city("boca raton", "boca"); city("boynton beach", "boynton", "boynton bch"); city("delray beach", "delray", "delray bch");
        city("jupiter", "jupiter fl"); city("juno beach"); city("lantana"); city("greenacres", "green acres"); city("royal palm beach", "rpb", "royal palm bch");
        city("wellington"); city("riviera beach", "riviera bch"); city("north palm beach", "n palm beach", "npb", "north palm bch");
        city("palm springs"); city("palm beach shores", "palm bch shores"); city("tequesta"); city("loxahatchee", "loxahatchee groves");
        city("lake park"); city("haverhill"); city("belle glade"); city("pahokee"); city("south bay"); city("atlantis"); city("hypoluxo");
        city("manalapan"); city("ocean ridge"); city("gulf stream"); city("highland beach", "highland bch"); city("lake clarke shores");
        city("mangonia park"); city("cloud lake"); city("glen ridge"); city("golf"); city("briny breezes"); city("jupiter inlet colony");
        city("westlake"); city("palm beach", "palm bch"); city("fort pierce", "ft pierce", "fort st lucie"); city("st lucie village", "saint lucie village");
        city("jupiter island"); city("hobe sound"); city("stuart"); city("sewalls point"); city("ocean breeze");
        city("royal palm beach"); city("wellington");
        city("south palm beach"); city("lake worth"); city("canal point"); city("indiantown"); city("white city"); city("fellsmere");
        CITY_ALIASES_LONGEST_FIRST.addAll(CITY_OF.keySet());
        CITY_ALIASES_LONGEST_FIRST.sort((a, b) -> b.length() != a.length() ? b.length() - a.length() : a.compareTo(b));
    }

    // ---------------- small helpers ----------------

    static String join(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) if (p != null && !p.isEmpty()) { if (b.length() > 0) b.append(' '); b.append(p); }
        return b.toString();
    }

    /** Lower case words of a text: letters and digits only; "#" is kept as its own word; "St." and "O'Brien" lose their marks. */
    static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        String t = text.toLowerCase(Locale.ROOT).replace("'", "").replace("’", "");
        for (int i = 0; i <= t.length(); i++) {
            char c = i < t.length() ? t.charAt(i) : ' ';
            if (Character.isLetterOrDigit(c)) cur.append(c);
            else {
                if (cur.length() > 0) { out.add(cur.toString()); cur.setLength(0); }
                if (c == '#') out.add("#");
            }
        }
        return out;
    }

    private static boolean isNum(String s) { return !s.isEmpty() && s.chars().allMatch(Character::isDigit); }

    public static String ordinalSuffix(int n) {
        int m100 = n % 100;
        if (m100 >= 11 && m100 <= 13) return "th";
        switch (n % 10) { case 1: return "st"; case 2: return "nd"; case 3: return "rd"; default: return "th"; }
    }

    /** "tenth" to "10th", "twenty first" to "21st", "10" stays; words not numeric are returned unchanged. Works on a token list of a street name. */
    static List<String> numbered(List<String> toks) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < toks.size(); i++) {
            String t = toks.get(i);
            Integer u = ORD_UNITS.get(t);
            if (u != null) { out.add(u + ordinalSuffix(u)); continue; }
            Integer ot = ORD_TENS.get(t);
            if (ot != null) { out.add(ot + ordinalSuffix(ot)); continue; }
            Integer ct = CARD_TENS.get(t);
            if (ct != null) {
                if (i + 1 < toks.size() && ORD_UNITS.containsKey(toks.get(i + 1)) && ORD_UNITS.get(toks.get(i + 1)) < 10) {
                    int n = ct + ORD_UNITS.get(toks.get(i + 1));
                    out.add(n + ordinalSuffix(n));
                    i++;
                    continue;
                }
            }
            out.add(t);
        }
        return out;
    }

    /** The canonical directional (n s e w ne nw se sw) for a word, or null. */
    public static String direction(String w) { return DIRS.get(w); }

    /** The USPS abbreviation (lower case) for a street type word, or null when it is not a street type. */
    public static String streetType(String w) { return TYPES.get(w); }

    /** The street type as printed ("St", "Ave"); null when not a type. */
    public static String typeLabel(String canon) {
        if (canon == null || canon.isEmpty()) return "";
        return Character.toUpperCase(canon.charAt(0)) + canon.substring(1);
    }

    /** Canonical city for typed or stored text ("Lake Worth Beach" gives "lake worth"), or the cleaned text when unknown. */
    public static String canonCity(String text) {
        if (text == null) return "";
        String w = join(words(text).toArray(new String[0]));
        String c = CITY_OF.get(w);
        if (c != null) return c;
        w = w.replace(" saint ", " st ").replaceFirst("^saint ", "st ");
        c = CITY_OF.get(w);
        return c != null ? c : w;
    }

    private static boolean isState(String w) { return w.equals("fl") || w.equals("florida") || w.equals("usa"); }

    // ---------------- street part ----------------

    /**
     * Splits street words (no number, no city) into pre directional, name, type and post directional.
     * Numbered names come out as "10th"; "Avenue J" comes out as name "j", type "ave".
     */
    private static void street(List<String> toks, Parsed p) {
        List<String> t = new ArrayList<>(toks);
        if (t.isEmpty()) return;
        // highway forms: "US Highway 1", "US-1", "State Road 80", "County Road 880", "SR 80"
        t = highway(t);
        if (t.size() >= 2 && DIRS.containsKey(t.get(0)) && !(t.size() == 2 && TYPES.containsKey(t.get(1)))) {
            p.pre = DIRS.get(t.get(0));
            t.remove(0);
        }
        boolean avePrefix = t.size() == 2 && (t.get(0).equals("avenue") || t.get(0).equals("ave") || t.get(0).equals("av")) && t.get(1).length() <= 2;
        if (avePrefix) {                        // "Avenue J" is stored as name "j", type "ave"
            p.type = "ave";
            t.remove(0);
        }
        if (!avePrefix && t.size() >= 2 && DIRS.containsKey(t.get(t.size() - 1))) {
            p.post = DIRS.get(t.get(t.size() - 1));
            t.remove(t.size() - 1);
        }
        if (!avePrefix && t.size() >= 2 && TYPES.containsKey(t.get(t.size() - 1))) {
            p.type = TYPES.get(t.get(t.size() - 1));
            t.remove(t.size() - 1);
        }
        t = numbered(t);
        for (int i = 0; i < t.size(); i++) {
            String w = t.get(i);
            if (w.equals("saint")) t.set(i, "st");
            else if (w.equals("mount")) t.set(i, "mt");
        }
        // a lone number before a street type is an ordinal street: "910 S 10 Street" -> "10th"
        if (t.size() == 1 && isNum(t.get(0)) && !p.type.isEmpty() && !p.type.equals("hwy") && t.get(0).length() <= 3) {
            int n = Integer.parseInt(t.get(0));
            if (n > 0) t.set(0, n + ordinalSuffix(n));
        }
        p.name = join(t.toArray(new String[0]));
    }

    private static List<String> highway(List<String> t) {
        List<String> o = new ArrayList<>(t);
        // "us highway 1" / "us hwy 1" / "us 1" -> "us 1"; "state road 80" / "state rd 80" / "sr 80" -> "sr 80"; "county road 880" / "co rd 880" -> "cr 880"
        for (int i = 0; i + 1 < o.size(); i++) {
            String a = o.get(i), b = o.get(i + 1);
            boolean road = b.equals("road") || b.equals("rd") || b.equals("highway") || b.equals("hwy") || b.equals("route") || b.equals("rte");
            if (a.equals("us") && road) { o.remove(i + 1); }
            else if (a.equals("state") && road) { o.set(i, "sr"); o.remove(i + 1); }
            else if ((a.equals("county") || a.equals("co")) && road) { o.set(i, "cr"); o.remove(i + 1); }
        }
        // "us-1" arrives as "us","1" already; make the state form SR / CR / US stay as the name's first word and no type
        if (o.size() >= 2 && (o.get(0).equals("sr") || o.get(0).equals("cr") || o.get(0).equals("us") || o.get(0).equals("i")) && isNum(o.get(1))) {
            // keep name "sr 80"; a following type word ("us 1 hwy") is dropped as redundant
            List<String> r = new ArrayList<>(o.subList(0, 2));
            if (o.size() > 2) r.addAll(o.subList(2, o.size()));
            return r;
        }
        return o;
    }

    /** Builds a Parsed from the separate columns a county keeps (any may be empty), through the same normalising as typed text. */
    public static Parsed fromColumns(String number, String unit, String preDir, String name, String type, String postDir, String city, String zip) {
        Parsed p = new Parsed();
        setNumber(p, number == null ? "" : number.trim());
        p.unit = unit == null ? "" : join(words(unit).toArray(new String[0]));
        List<String> toks = new ArrayList<>();
        if (preDir != null) toks.addAll(words(preDir));
        if (name != null) toks.addAll(words(name));
        if (type != null) toks.addAll(words(type));
        if (postDir != null) toks.addAll(words(postDir));
        street(toks, p);
        p.city = canonCity(city);
        p.zip = zip == null ? "" : zipOf(zip);
        return p;
    }

    /** Parses a street name as a county or TIGER keeps it ("S J St", "Federal Hwy", "N Military Trl"). */
    public static Parsed parseStreet(String fullName) {
        Parsed p = new Parsed();
        street(words(fullName == null ? "" : fullName), p);
        return p;
    }

    private static void setNumber(Parsed p, String raw) {
        if (raw.isEmpty()) return;
        int i = 0;
        while (i < raw.length() && Character.isDigit(raw.charAt(i))) i++;
        if (i == 0) return;
        try { p.num = Integer.parseInt(raw.substring(0, Math.min(i, 9))); } catch (NumberFormatException e) { return; }
        p.number = raw.toLowerCase(Locale.ROOT).replace(" ", "");
    }

    private static String zipOf(String s) {
        StringBuilder d = new StringBuilder();
        for (char c : s.toCharArray()) { if (Character.isDigit(c)) d.append(c); else if (d.length() >= 5) break; else d.setLength(0); }
        return d.length() >= 5 ? d.substring(0, 5) : "";
    }

    // ---------------- typed text ----------------

    /** Parses a typed address. Never throws; a text without a leading house number gives num = -1. */
    public static Parsed parse(String text) {
        Parsed p = new Parsed();
        if (text == null) return p;
        String[] parts = text.split(",");
        List<String> first = words(parts[0]);
        List<String> rest = new ArrayList<>();
        for (int i = 1; i < parts.length; i++) rest.addAll(words(parts[i]));
        boolean commas = parts.length > 1;
        // zip and state at the end of the tail (or of the whole text when there are no commas)
        List<String> tail = commas ? rest : first;
        while (!tail.isEmpty() && (isState(tail.get(tail.size() - 1)) )) tail.remove(tail.size() - 1);
        if (!tail.isEmpty() && isNum(tail.get(tail.size() - 1)) && tail.get(tail.size() - 1).length() == 5) { p.zip = tail.get(tail.size() - 1); tail.remove(tail.size() - 1); }
        else if (tail.size() >= 2 && isNum(tail.get(tail.size() - 1)) && tail.get(tail.size() - 1).length() == 4 && tail.get(tail.size() - 2).length() == 5 && isNum(tail.get(tail.size() - 2))) {
            p.zip = tail.get(tail.size() - 2);
            tail.remove(tail.size() - 1);
            tail.remove(tail.size() - 1);
        }
        while (!tail.isEmpty() && isState(tail.get(tail.size() - 1))) tail.remove(tail.size() - 1);
        // house number
        if (first.isEmpty()) return p;
        int start = 0;
        if (isNum(first.get(0)) || first.get(0).matches("\\d+[a-z]?")) {
            setNumber(p, first.get(0));
            start = 1;
        }
        List<String> street = new ArrayList<>(first.subList(start, first.size()));
        // city
        if (commas) {
            if (!rest.isEmpty()) p.city = canonCity(join(rest.toArray(new String[0])));
        } else {
            // city words at the end of the street part when they are a known city and enough street is left
            String[] arr = street.toArray(new String[0]);
            for (String alias : CITY_ALIASES_LONGEST_FIRST) {
                List<String> aw = words(alias);
                if (street.size() - aw.size() >= 2 && endsWith(street, aw)) {
                    p.city = CITY_OF.get(alias);
                    street = new ArrayList<>(street.subList(0, street.size() - aw.size()));
                    break;
                }
            }
            if (arr.length == 0) street.clear();
        }
        // unit
        for (int i = 0; i < street.size(); i++) {
            String w = street.get(i);
            if (w.equals("#") && i + 1 < street.size()) { p.unit = street.get(i + 1); street.subList(i, i + 2).clear(); break; }
            if (UNIT_WORDS.contains(w) && i >= 1 && i + 1 < street.size()) { p.unit = street.get(i + 1); street.subList(i, i + 2).clear(); break; }
        }
        street.removeIf(w -> w.equals("#"));
        street(street, p);
        return p;
    }

    private static boolean endsWith(List<String> list, List<String> suffix) {
        if (suffix.isEmpty() || suffix.size() > list.size()) return false;
        for (int i = 0; i < suffix.size(); i++) if (!list.get(list.size() - suffix.size() + i).equals(suffix.get(i))) return false;
        return true;
    }

    /** True when the typed text looks like an address search: it starts with a house number and has something after it. */
    public static boolean looksLikeAddress(String typed) {
        if (typed == null) return false;
        String t = typed.trim();
        int i = 0;
        while (i < t.length() && Character.isDigit(t.charAt(i))) i++;
        if (i == 0 || i > 6) return false;
        if (i < t.length() && Character.isLetter(t.charAt(i)) && i + 1 < t.length() && Character.isLetter(t.charAt(i + 1))) return false;      // "3rd Street" is a street, not a number
        String after = t.substring(i).trim();
        return !after.isEmpty();
    }

    // ---------------- printing ----------------

    /** "J", "10th", "Federal", "O'brien" style capitals for a normalised name. */
    public static String title(String lower) {
        if (lower == null || lower.isEmpty()) return "";
        StringBuilder b = new StringBuilder();
        for (String w : lower.split(" ")) {
            if (b.length() > 0) b.append(' ');
            if (w.equals("sr") || w.equals("cr") || w.equals("us") || w.equals("i") || w.equals("nw") || w.equals("ne") || w.equals("sw") || w.equals("se")) b.append(w.toUpperCase(Locale.ROOT));
            else if (!w.isEmpty() && Character.isDigit(w.charAt(0))) b.append(w);
            else if (!w.isEmpty()) b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return b.toString();
    }

    /** The full address as shown: "910 S J St, Lake Worth, FL 33460" (city and zip only when known). */
    public static String label(Parsed p) {
        StringBuilder b = new StringBuilder();
        if (!p.number.isEmpty()) b.append(p.number.toUpperCase(Locale.ROOT)).append(' ');
        if (!p.pre.isEmpty()) b.append(p.pre.toUpperCase(Locale.ROOT)).append(' ');
        b.append(title(p.name));
        if (!p.type.isEmpty()) b.append(' ').append(typeLabel(p.type));
        if (!p.post.isEmpty()) b.append(' ').append(p.post.toUpperCase(Locale.ROOT));
        if (!p.unit.isEmpty()) b.append(" #").append(p.unit.toUpperCase(Locale.ROOT));
        if (!p.city.isEmpty() || !p.zip.isEmpty()) {
            b.append(',');
            if (!p.city.isEmpty()) b.append(' ').append(title(p.city));
            b.append(", FL");
            if (!p.zip.isEmpty()) b.append(' ').append(p.zip);
        }
        return b.toString().trim();
    }

    /** Optimal string alignment distance (insert, delete, replace, swap of two neighbours), stopping early above max. */
    public static int distance(String a, String b, int max) {
        if (Math.abs(a.length() - b.length()) > max) return max + 1;
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) d[i][0] = i;
        for (int j = 0; j <= b.length(); j++) d[0][j] = j;
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int c = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                int v = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + c);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) v = Math.min(v, d[i - 2][j - 2] + 1);
                d[i][j] = v;
            }
        }
        return d[a.length()][b.length()];
    }

    /** Distinct canonical city names this code knows (for tests and the tick-by-default list). */
    public static List<String> knownCities() { return new ArrayList<>(new LinkedHashMap<String, String>() {{ for (String v : CITY_OF.values()) put(v, v); }}.keySet()); }
}
