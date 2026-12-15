package com.strickland.jeepdash.core;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Address search: parsing and normalising, county address point pages, TIGER ranges (dbf, shapefile, parity, interpolation), matching, FTS text, Census geocoder. */
public class AddressTest {
    private static void same(String a, String b) {
        AddressParse.Parsed x = AddressParse.parse(a), y = AddressParse.parse(b);
        T.eq(x.toString(), y.toString(), "'" + a + "' and '" + b + "'");
    }

    public static void parsesTheOwnersAddressBothWays() {
        AddressParse.Parsed p = AddressParse.parse("910 South J Street, Lake Worth Beach");
        T.eq(910, p.num, "number");
        T.eq("s", p.pre, "pre");
        T.eq("j", p.name, "name");
        T.eq("st", p.type, "type");
        T.eq("lake worth", p.city, "city alias");
        same("910 South J Street, Lake Worth Beach", "910 S J St Lake Worth");
        same("910 S J St Lake Worth 33460", "910 SOUTH J STREET, LAKE WORTH BEACH, FL 33460");
        T.eq("33460", AddressParse.parse("910 S J St, Lake Worth, FL 33460").zip, "zip");
        T.eq("33460", AddressParse.parse("910 S J St Lake Worth FL 33460-1234").zip, "zip plus 4, no commas");
    }

    public static void directionalsTypesAndNumberedStreets() {
        T.eq("s", AddressParse.parse("5 SOUTH Main Ave").pre, "SOUTH");
        T.eq("nw", AddressParse.parse("5 NW 3rd Ave").pre, "NW");
        T.eq("e", AddressParse.parse("100 Park Ave East").post, "post directional");
        AddressParse.Parsed t = AddressParse.parse("1200 North Tenth Street");
        T.eq("10th", t.name, "tenth");
        T.eq("n", t.pre, "pre");
        T.eq("10th", AddressParse.parse("1200 N 10 St").name, "bare number before a type");
        T.eq("10th", AddressParse.parse("1200 N 10th St").name, "10th");
        T.eq("21st", AddressParse.parse("5 Twenty First St").name, "twenty first");
        T.eq("1st", AddressParse.parse("5 First Ave").name, "first");
        T.eq("n", AddressParse.parse("9 N St").name, "a street called N");
        T.eq("j", AddressParse.parse("9 Avenue J").name, "Avenue J name");
        T.eq("ave", AddressParse.parse("9 Avenue J").type, "Avenue J type");
        String[][] types = {{"Blvd", "blvd"}, {"Boulevard", "blvd"}, {"Rd", "rd"}, {"Road", "rd"}, {"Dr", "dr"}, {"Drive", "dr"}, {"Ct", "ct"}, {"Court", "ct"},
                {"Ln", "ln"}, {"Lane", "ln"}, {"Ter", "ter"}, {"Terrace", "ter"}, {"Pl", "pl"}, {"Place", "pl"}, {"Way", "way"}, {"Cir", "cir"}, {"Circle", "cir"},
                {"Hwy", "hwy"}, {"Highway", "hwy"}, {"Pkwy", "pkwy"}, {"Parkway", "pkwy"}, {"Trl", "trl"}, {"Trail", "trl"}, {"Ave", "ave"}, {"Avenue", "ave"}};
        for (String[] ty : types) T.eq(ty[1], AddressParse.parse("77 Palm " + ty[0]).type, ty[0]);
        T.eq("us 1", AddressParse.parse("1 US Highway 1").name, "US Highway 1");
        T.eq("sr 80", AddressParse.parse("1 State Road 80").name, "State Road 80");
        T.eq("st lucie", AddressParse.parse("1 Saint Lucie Blvd").name, "Saint Lucie");
        T.eq("2nd", AddressParse.parse("1 Second Ave").name, "second");
    }

    public static void cityAliases() {
        T.eq("lake worth", AddressParse.canonCity("Lake Worth Beach"), "LWB");
        T.eq("lake worth", AddressParse.canonCity("LAKE WORTH"), "LW");
        T.eq("west palm beach", AddressParse.canonCity("WPB"), "WPB");
        T.eq("west palm beach", AddressParse.canonCity("W Palm Beach"), "W Palm Beach");
        T.eq("palm beach gardens", AddressParse.canonCity("Palm Beach Gardens"), "PBG");
        T.eq("port st lucie", AddressParse.canonCity("Port Saint Lucie"), "Port Saint Lucie");
        T.eq("port st lucie", AddressParse.canonCity("Port St. Lucie"), "Port St. Lucie");
        T.eq("port st lucie", AddressParse.canonCity("PSL"), "PSL");
        T.eq("port st lucie", AddressParse.parse("12 SE Walton Rd, Port Saint Lucie, FL").city, "city in parse");
        T.eq("port st lucie", AddressParse.parse("12 SE Walton Rd PSL").city, "city without a comma");
        T.eq("walton", AddressParse.parse("12 SE Walton Rd PSL").name, "street kept when the city was cut");
        AddressParse.Parsed noCity = AddressParse.parse("910 Lake Worth Rd");
        T.eq("", noCity.city, "Lake Worth Rd is a street");
        T.eq("lake worth", noCity.name, "street name");
    }

    public static void unitsAndWeirdInput() {
        AddressParse.Parsed p = AddressParse.parse("910 S J St Apt 4, Lake Worth");
        T.eq("4", p.unit, "apt");
        T.eq("j", p.name, "name");
        T.eq("12b", AddressParse.parse("5 Main St #12B").unit, "#12B");
        T.eq(-1, AddressParse.parse("Main Street").num, "no number");
        T.eq(-1, AddressParse.parse("").num, "empty");
        T.eq(-1, AddressParse.parse(null).num, "null");
        T.ok(AddressParse.looksLikeAddress("910 S J"), "address-like");
        T.ok(!AddressParse.looksLikeAddress("3rd street"), "3rd is a street");
        T.ok(!AddressParse.looksLikeAddress("main st"), "no number");
        T.ok(!AddressParse.looksLikeAddress("910"), "number only");
        T.eq("910 S J St, Lake Worth, FL 33460", AddressParse.label(AddressParse.parse("910 south j street lake worth beach 33460")), "label");
    }

    // ---------------- a small in-memory index ----------------

    static final class Mem implements AddressSearch.Index {
        final List<AddressSearch.Point> pts = new ArrayList<>();
        final List<AddressSearch.Range> rngs = new ArrayList<>();

        Mem point(String addr, double lat, double lon) {
            AddressParse.Parsed p = AddressParse.parse(addr);
            pts.add(new AddressSearch.Point(p.number, p.num, p.unit, p.pre, p.name, p.type, p.post, p.city, p.zip, lat, lon));
            return this;
        }

        public List<String> streetNames() {
            Set<String> s = new LinkedHashSet<>();
            for (AddressSearch.Point p : pts) s.add(p.name);
            for (AddressSearch.Range r : rngs) s.add(r.name);
            return new ArrayList<>(s);
        }

        public List<String> namesWithPrefix(String prefix) {
            List<String> o = new ArrayList<>();
            for (String n : streetNames()) if (n.startsWith(prefix)) o.add(n);
            return o;
        }

        public List<AddressSearch.Point> points(String name, int num) {
            List<AddressSearch.Point> o = new ArrayList<>();
            for (AddressSearch.Point p : pts) if (p.name.equals(name) && p.num == num) o.add(p);
            return o;
        }

        public List<AddressSearch.Range> ranges(String name) {
            List<AddressSearch.Range> o = new ArrayList<>();
            for (AddressSearch.Range r : rngs) if (r.name.equals(name)) o.add(r);
            return o;
        }
    }

    private static Mem lakeWorth() {
        return new Mem()
                .point("910 S J St, Lake Worth, FL 33460", 26.6120, -80.0580)
                .point("910 N J St, Lake Worth, FL 33460", 26.6240, -80.0580)
                .point("910 S K St, Lake Worth, FL 33460", 26.6120, -80.0560)
                .point("910 Federal Hwy, Boynton Beach, FL 33435", 26.5300, -80.0700)
                .point("912 S J St, Lake Worth, FL 33460", 26.6119, -80.0580);
    }

    public static void bothSpellingsOfTheOwnersAddressHit() {
        for (String q : new String[]{"910 South J Street, Lake Worth Beach", "910 S J St Lake Worth"}) {
            List<AddressSearch.Hit> h = AddressSearch.search(lakeWorth(), AddressParse.parse(q), 26.7, -80.05, 10);
            T.ok(!h.isEmpty(), q);
            T.eq("910 S J St, Lake Worth, FL 33460", h.get(0).label, q + " first");
            T.eq(AddressSearch.SRC_POINT, h.get(0).source, "source");
            T.eq(2, h.get(0).tier(), "exact tier");
        }
    }

    public static void toleratesMissingCityTypeAndOneTypo() {
        Mem m = lakeWorth();
        List<AddressSearch.Hit> noCity = AddressSearch.search(m, AddressParse.parse("910 S J St"), 26.6, -80.05, 10);
        T.eq("910 S J St, Lake Worth, FL 33460", noCity.get(0).label, "no city");
        List<AddressSearch.Hit> noType = AddressSearch.search(m, AddressParse.parse("910 S J, Lake Worth"), 26.6, -80.05, 10);
        T.eq("910 S J St, Lake Worth, FL 33460", noType.get(0).label, "no type");
        m.point("77 Ocean Dr, Jupiter, FL 33477", 26.9, -80.07);
        List<AddressSearch.Hit> typo = AddressSearch.search(m, AddressParse.parse("77 Ocaen Dr Jupiter"), 26.9, -80.07, 10);
        T.eq("77 Ocean Dr, Jupiter, FL 33477", typo.get(0).label, "swapped letters");
        List<AddressSearch.Hit> typo2 = AddressSearch.search(m, AddressParse.parse("77 Ocan Dr Jupiter"), 26.9, -80.07, 10);
        T.eq("77 Ocean Dr, Jupiter, FL 33477", typo2.get(0).label, "missing letter");
        T.eq(0, typo.get(0).tier(), "a typo is not exact");
        T.ok(AddressSearch.search(m, AddressParse.parse("77 Zzzzz Dr"), 26.9, -80.07, 10).isEmpty(), "nonsense street");
        T.ok(AddressSearch.search(m, AddressParse.parse("910 K St Lake Worth"), 26.6, -80.05, 10).get(0).label.contains("S K St"), "K, not J: single letters are not fuzzy");
        List<AddressSearch.Hit> prefix = AddressSearch.search(m, AddressParse.parse("77 Oce"), 26.9, -80.07, 10);
        T.eq("77 Ocean Dr, Jupiter, FL 33477", prefix.get(0).label, "a start of the name");
    }

    public static void directionalDecidesBetweenSameNumberAndStreet() {
        List<AddressSearch.Hit> h = AddressSearch.search(lakeWorth(), AddressParse.parse("910 N J St"), 26.6, -80.05, 10);
        T.eq("910 N J St, Lake Worth, FL 33460", h.get(0).label, "north one first even though the south one is nearer");
        List<AddressSearch.Hit> none = AddressSearch.search(lakeWorth(), AddressParse.parse("910 J St"), 26.6, -80.05, 10);
        T.eq(2, none.size(), "without a directional both show");
        T.eq("910 S J St, Lake Worth, FL 33460", none.get(0).label, "nearest first within a tier");
        List<AddressSearch.Hit> wrongCity = AddressSearch.search(lakeWorth(), AddressParse.parse("910 S J St, Boynton Beach"), 26.6, -80.05, 10);
        T.eq(1, wrongCity.get(0).tier(), "a different city drops a tier");
        T.eq(0, AddressSearch.search(lakeWorth(), AddressParse.parse("S J St"), 26.6, -80.05, 10).size(), "no number, no address search");
    }

    // ---------------- ranges ----------------

    private static AddressSearch.Range straight(char side, int from, int to, char parity) {
        // from west to east along latitude 26.6, 0.01 degree long
        return new AddressSearch.Range("", "main", "st", "", "33460", side, from, to, parity, new double[]{-80.10, -80.09}, new double[]{26.6, 26.6});
    }

    public static void rangeParityAndInterpolation() {
        AddressSearch.Range left = straight('L', 101, 199, 'O'), right = straight('R', 100, 198, 'E');
        T.ok(left.covers(105), "odd inside");
        T.ok(!left.covers(106), "even on the odd side");
        T.ok(!left.covers(201), "outside");
        T.ok(right.covers(106), "even on the even side");
        T.ok(!right.covers(105), "odd on the even side");
        double[] mid = left.locate(149);
        T.near(-80.095, mid[1], 0.0003, "149 of 101..199 is about halfway along");
        T.ok(mid[0] > 26.6, "left of an eastbound line is north");
        double[] r = right.locate(150);
        T.ok(r[0] < 26.6, "right of an eastbound line is south");
        T.near(26.6, left.locate(101)[0], 0.0002, "metres, not degrees, off the line");
        T.ok(left.locate(101)[1] < left.locate(199)[1], "numbers grow along the drawing direction");
        AddressSearch.Range back = new AddressSearch.Range("", "main", "st", "", "", 'R', 200, 100, 'E', new double[]{-80.10, -80.09}, new double[]{26.6, 26.6});
        T.ok(back.locate(110)[1] > back.locate(190)[1], "a range that counts down runs the other way");
        T.eq(null, left.locate(106), "no position off parity");
        AddressSearch.Range single = straight('L', 5, 5, 'O');
        T.near(-80.095, single.locate(5)[1], 0.0003, "a one-number range sits in the middle");
        // a bent line: interpolation follows the length
        double[] lon = {-80.10, -80.09, -80.09}, lat = {26.6, 26.6, 26.61};
        double[] pt = AddressSearch.along(lon, lat, 0.5, 0);
        T.near(-80.09, pt[1], 0.0003, "half the length is the corner when the legs are equal in length (lon scaled)");
        double[][] back2 = AddressSearch.decode(left.geometry());
        T.near(-80.10, back2[0][0], 1e-5, "geometry round trip lon");
        T.near(26.6, back2[1][1], 1e-5, "geometry round trip lat");
    }

    public static void searchFallsBackToRangesAndMarksThem() {
        Mem m = new Mem();
        m.rngs.add(new AddressSearch.Range("s", "j", "st", "", "33460", 'L', 901, 999, 'O', new double[]{-80.058, -80.058}, new double[]{26.61, 26.62}));
        m.rngs.add(new AddressSearch.Range("s", "j", "st", "", "33460", 'R', 900, 998, 'E', new double[]{-80.058, -80.058}, new double[]{26.61, 26.62}));
        List<AddressSearch.Hit> h = AddressSearch.search(m, AddressParse.parse("910 South J Street, Lake Worth Beach"), 26.7, -80.05, 10);
        T.eq(1, h.size(), "only the even side has 910");
        T.eq(AddressSearch.SRC_RANGE, h.get(0).source, "estimated");
        T.eq("910 S J St, Lake Worth, FL 33460", h.get(0).label, "label carries the typed city and the range's zip");
        T.near(26.611, h.get(0).lat, 0.002, "about a tenth along");
        m.point("910 S J St, Lake Worth, FL 33460", 26.6112, -80.0581);
        List<AddressSearch.Hit> both = AddressSearch.search(m, AddressParse.parse("910 S J St"), 26.7, -80.05, 10);
        T.eq(1, both.size(), "a real point replaces the guess");
        T.eq(AddressSearch.SRC_POINT, both.get(0).source, "point wins");
    }

    // ---------------- ArcGIS pages ----------------

    private static final String PAGE = "{\"exceededTransferLimit\":true,\"features\":["
            + "{\"attributes\":{\"OBJECTID\":1,\"STREET_NO\":\"910\",\"STREET_NAME\":\"S J\",\"STREET_SUFFIX\":\"ST\",\"APARTMENT\":null,\"CITY\":\"LAKE WORTH\",\"ZIP_CITY\":\"LAKE WORTH\",\"ZIP_CODE\":\"33460\"},\"geometry\":{\"x\":-80.058,\"y\":26.612}},"
            + "{\"attributes\":{\"OBJECTID\":2,\"STREET_NO\":\"12\",\"STREET_NAME\":\"MAIN\",\"STREET_SUFFIX\":\"AVE\",\"APARTMENT\":\"B\",\"CITY\":null,\"ZIP_CITY\":\"JUPITER\",\"ZIP_CODE\":\"33477\"},\"geometry\":{\"x\":-80.07,\"y\":26.9}},"
            + "{\"attributes\":{\"OBJECTID\":3,\"STREET_NO\":null,\"STREET_NAME\":\"NOWHERE\",\"STREET_SUFFIX\":\"ST\"},\"geometry\":{\"x\":-80.0,\"y\":26.0}},"
            + "{\"attributes\":{\"OBJECTID\":4,\"STREET_NO\":\"5\",\"STREET_NAME\":\"NOGEO\",\"STREET_SUFFIX\":\"ST\"}}]}";

    public static void arcGisPagesAndPaging() {
        AddressSources.County pbc = AddressSources.county("12099");
        AddressSources.Page p = AddressSources.parsePage(PAGE, pbc.fields);
        T.eq(4, p.features, "features seen");
        T.eq(2, p.points.size(), "only usable ones kept");
        T.ok(p.exceeded, "more to come");
        AddressSearch.Point a = p.points.get(0);
        T.eq(910, a.num, "number");
        T.eq("s", a.pre, "directional taken out of the street name column");
        T.eq("j", a.name, "name");
        T.eq("st", a.type, "type");
        T.eq("lake worth", a.city, "city");
        T.near(26.612, a.lat, 1e-9, "lat from y");
        T.near(-80.058, a.lon, 1e-9, "lon from x");
        T.eq("jupiter", p.points.get(1).city, "zip city when the city is empty");
        T.eq("b", p.points.get(1).unit, "unit");
        T.eq("service said 400 (Invalid query)", AddressSources.parsePage("{\"error\":{\"code\":400,\"message\":\"Invalid query\"}}", pbc.fields).error, "service error");
        T.eq(-1, AddressSources.nextOffset(0, 0, false), "empty page ends");
        T.eq(-1, AddressSources.nextOffset(2000, 500, false), "short page ends");
        T.eq(1000, AddressSources.nextOffset(0, 1000, true), "full page continues");
        T.eq(1000, AddressSources.nextOffset(0, 1000, false), "full page continues without the flag");
        T.eq(2500, AddressSources.nextOffset(2000, 500, true), "flag continues");
        T.eq(123456L, AddressSources.countIn("{\"count\":123456}"), "count");
        String u = AddressSources.pointsUrl(pbc, pbc.pointServices[0], 3000);
        T.ok(u.startsWith(pbc.pointServices[0] + "/query?"), "layer query");
        T.ok(u.contains("resultOffset=3000") && u.contains("resultRecordCount=1000"), "paging");
        T.ok(u.contains("outSR=4326") && u.contains("inSR=4326") && u.contains("f=json") && u.contains("orderByFields=OBJECTID"), "wgs84, json, stable order");
        T.ok(u.contains("outFields=STREET_NO,STREET_NAME,STREET_SUFFIX,APARTMENT,CITY,ZIP_CITY,ZIP_CODE"), "out fields: " + u);
        T.ok(AddressSources.countUrl(pbc, pbc.pointServices[0]).contains("returnCountOnly=true"), "count query");
    }

    public static void countiesAndSources() {
        T.eq(2, AddressSources.COUNTIES.size(), "two counties");
        T.eq("Address pack: Palm Beach County", AddressSources.county("12099").title(), "title");
        T.eq("addr:12111", AddressSources.county("12111").id, "job id");
        T.eq(1, AddressSources.touching(26.42, -80.32, 26.98, -80.03).size(), "Delray to Jupiter is Palm Beach");
        T.eq("St. Lucie County", AddressSources.touching(27.24, -80.38, 27.30, -80.31).get(0).name, "Port St. Lucie");
        T.eq(0, AddressSources.touching(25.0, -81.0, 25.5, -80.5).size(), "Miami-Dade is neither");
        T.eq(1, AddressSources.touching(26.78, -80.53, 26.95, -80.27).size(), "Corbett is Palm Beach");
        T.eq("https://www2.census.gov/geo/tiger/TIGER2024/ADDRFEAT/tl_2024_12099_addrfeat.zip", AddressSources.tigerUrl(AddressSources.county("12099"), 2024), "tiger url");
    }

    // ---------------- TIGER files built in memory ----------------

    private static byte[] dbf(List<String[]> rows, String[] names, int[] lens) {
        int recLen = 1;
        for (int l : lens) recLen += l;
        int headerLen = 32 + 32 * names.length + 1;
        ByteBuffer b = ByteBuffer.allocate(headerLen + recLen * rows.size() + 1).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 3).put(new byte[3]).putInt(rows.size()).putShort((short) headerLen).putShort((short) recLen);
        b.position(32);
        for (int i = 0; i < names.length; i++) {
            byte[] nm = new byte[11];
            byte[] raw = names[i].getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(raw, 0, nm, 0, raw.length);
            b.put(nm).put((byte) 'C').putInt(0).put((byte) lens[i]).put((byte) 0).put(new byte[14]);
        }
        b.put((byte) 0x0D);
        for (String[] r : rows) {
            b.put((byte) ' ');
            for (int i = 0; i < names.length; i++) {
                byte[] v = new byte[lens[i]];
                Arrays.fill(v, (byte) ' ');
                byte[] raw = r[i].getBytes(StandardCharsets.US_ASCII);
                System.arraycopy(raw, 0, v, 0, raw.length);
                b.put(v);
            }
        }
        b.put((byte) 0x1A);
        return b.array();
    }

    private static byte[] shp(double[][][] lines) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int total = 100;
        List<byte[]> recs = new ArrayList<>();
        int no = 1;
        for (double[][] ln : lines) {
            int pts = ln[0].length;
            int len = 44 + 4 + pts * 16;
            ByteBuffer r = ByteBuffer.allocate(8 + len);
            r.order(ByteOrder.BIG_ENDIAN).putInt(no++).putInt(len / 2);
            r.order(ByteOrder.LITTLE_ENDIAN).putInt(3);
            r.putDouble(0).putDouble(0).putDouble(0).putDouble(0).putInt(1).putInt(pts).putInt(0);
            for (int i = 0; i < pts; i++) r.putDouble(ln[0][i]).putDouble(ln[1][i]);
            recs.add(r.array());
            total += r.array().length;
        }
        ByteBuffer h = ByteBuffer.allocate(100);
        h.order(ByteOrder.BIG_ENDIAN).putInt(9994).put(new byte[20]).putInt(total / 2);
        h.order(ByteOrder.LITTLE_ENDIAN).putInt(1000).putInt(3);
        o.write(h.array(), 0, 100);
        for (byte[] r : recs) o.write(r, 0, r.length);
        return o.toByteArray();
    }

    private static byte[] zip(byte[] dbf, byte[] shp) throws java.io.IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(o)) {
            z.putNextEntry(new ZipEntry("tl_2024_12099_addrfeat.shp"));
            z.write(shp);
            z.closeEntry();
            z.putNextEntry(new ZipEntry("tl_2024_12099_addrfeat.dbf"));
            z.write(dbf);
            z.closeEntry();
        }
        return o.toByteArray();
    }

    public static void tigerZipReadsRangesBothSides() throws Exception {
        String[] names = {"TLID", "FULLNAME", "LFROMHN", "LTOHN", "RFROMHN", "RTOHN", "ZIPL", "ZIPR", "PARITYL", "PARITYR"};
        int[] lens = {10, 40, 12, 12, 12, 12, 5, 5, 1, 1};
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"1", "S J St", "901", "999", "900", "998", "33460", "33460", "O", "E"});
        rows.add(new String[]{"2", "Federal Hwy", "", "", "1", "99", "", "33435", "Z", "O"});
        rows.add(new String[]{"3", "N 10th Ave", "2", "40", "1", "39", "33460", "33461", "E", "O"});
        double[][][] lines = {{{-80.058, -80.058}, {26.61, 26.62}}, {{-80.07, -80.07}, {26.53, 26.54}}, {{-80.06, -80.05}, {26.63, 26.63}}};
        List<AddressSearch.Range> r = TigerAddr.ranges(zip(dbf(rows, names, lens), shp(lines)));
        T.eq(5, r.size(), "two sides of two roads, one side of the highway (the empty side is dropped)");
        T.eq('L', r.get(0).side, "first left");
        T.eq('O', r.get(0).parity, "left odd");
        T.eq("s", r.get(0).pre, "pre parsed out of the full name");
        T.eq("j", r.get(0).name, "name");
        T.eq("st", r.get(0).type, "type");
        T.eq(901, r.get(0).from, "from");
        T.eq(999, r.get(0).to, "to");
        T.eq("federal", r.get(2).name, "highway name");
        T.eq("hwy", r.get(2).type, "highway type");
        T.eq("33435", r.get(2).zip, "zip of its side");
        T.eq("10th", r.get(3).name, "numbered avenue");
        T.eq("33461", r.get(4).zip, "right side has its own zip");
        T.near(-80.058, r.get(0).lon[0], 1e-9, "geometry from the shapefile");
        // end to end through the matcher with the ranges
        Mem m = new Mem();
        m.rngs.addAll(r);
        List<AddressSearch.Hit> h = AddressSearch.search(m, AddressParse.parse("910 S J St, Lake Worth"), 26.7, -80.05, 5);
        T.eq(1, h.size(), "910 is even: right side only");
        T.ok(h.get(0).lon > -80.058, "right side of a north-bound line is east (larger lon)");
        h = AddressSearch.search(m, AddressParse.parse("911 S J St, Lake Worth"), 26.7, -80.05, 5);
        T.ok(h.get(0).lon < -80.0579, "left of a north-bound line is west");
        T.eq(0, AddressSearch.search(m, AddressParse.parse("1001 S J St"), 26.7, -80.05, 5).size(), "outside every range");
    }

    public static void badTigerFilesAreRefused() {
        boolean threw = false;
        try { TigerAddr.ranges(new byte[]{1, 2, 3}); } catch (java.io.IOException e) { threw = true; }
        T.ok(threw, "not a zip");
        threw = false;
        try { TigerAddr.readLines(new byte[200]); } catch (java.io.IOException e) { threw = true; }
        T.ok(threw, "not a shapefile");
    }

    // ---------------- FTS and Census ----------------

    public static void ftsQueryText() {
        T.eq("j*", AddressSearch.ftsQuery("j"), "one word");
        T.eq("federal* hwy*", AddressSearch.ftsQuery("Federal, Hwy!"), "marks dropped, every word a prefix");
        T.eq(null, AddressSearch.ftsQuery("  "), "nothing");
        T.eq("ocean*", AddressSearch.ftsQuery("ocean"), "name");
    }

    public static void censusGeocoder() {
        String u = AddressSources.censusUrl("910 S J St, Lake Worth, FL");
        T.eq("https://geocoding.geo.census.gov/geocoder/locations/onelineaddress?address=910+S+J+St%2C+Lake+Worth%2C+FL&benchmark=Public_AR_Current&format=json", u, "url");
        String json = "{\"result\":{\"input\":{},\"addressMatches\":[{\"matchedAddress\":\"910 S J ST, LAKE WORTH BEACH, FL, 33460\",\"coordinates\":{\"x\":-80.0581,\"y\":26.6118}}]}}";
        List<AddressSearch.Hit> h = AddressSources.parseCensus(json);
        T.eq(1, h.size(), "one match");
        T.eq("910 S J ST, LAKE WORTH BEACH, FL, 33460", h.get(0).label, "label");
        T.eq("online (US Census)", h.get(0).source, "source label");
        T.near(26.6118, h.get(0).lat, 1e-9, "lat is y");
        T.near(-80.0581, h.get(0).lon, 1e-9, "lon is x");
        T.eq(0, AddressSources.parseCensus("{\"result\":{\"addressMatches\":[]}}").size(), "no match");
        T.eq(0, AddressSources.parseCensus("not json").size(), "garbage");
    }

    public static void addressLayerAndLane() {
        T.eq("Address search (county)", MapDl.Layer.ADDRESS.label, "label");
        T.eq(MapDl.Layer.ADDRESS, MapDl.Layer.byKey("address"), "key");
        List<MapDl.Layer> with = MapDl.plan(false, false, false, false, false, false, false, false, false, true);
        T.eq(MapDl.Layer.ADDRESS, with.get(with.size() - 2), "before the search index");
        T.ok(!MapDl.plan(false, false, false, false, false, false, false, false, false, false).contains(MapDl.Layer.ADDRESS), "off by default in the plain plan");
        T.eq(DownloadQueue.LANE_ADDRESS, DownloadQueue.laneOf("addr", "addr:12099"), "its own lane");
        T.eq("Address data", DownloadQueue.laneLabel(DownloadQueue.LANE_ADDRESS), "lane label");
    }

    public static void editDistance() {
        T.eq(0, AddressParse.distance("ocean", "ocean", 1), "same");
        T.eq(1, AddressParse.distance("ocean", "ocaen", 1), "swap");
        T.eq(1, AddressParse.distance("ocean", "ocan", 1), "delete");
        T.eq(1, AddressParse.distance("ocean", "oceans", 1), "insert");
        T.ok(AddressParse.distance("ocean", "ocxxn", 1) > 1, "two off");
    }
}
