package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The stall catcher against the real drive of Dec 16 2026 (5:22 PM, 39 minutes): the last ten minutes of its log,
 * engine speed and road speed only, one row a second as the dash wrote them (an empty field = no reading then).
 * Dan's account of the three stops: 5:54 PM restarted 24 s later (unsure), 6:00 PM a stall (restarted in 4 s),
 * 6:01 PM the key turned off at the end of the drive.
 */
public class EngineStopTest {
    /** time_ms,rpm,mph; rows separated by ; */
    private static final String LOG = """
            1854389,689,0.0;1855423,703,0.0;1856449,719,0.0;1857469,737,0.0;1858492,738,0.0;1859528,716,0.0
            1860566,677,0.0;1861592,724,0.0;1862613,693,0.0;1863634,685,0.0;1864677,682,0.0;1865705,668,0.0
            1866726,702,0.0;1867747,682,0.0;1868780,714,0.0;1869802,696,0.0;1870824,708,0.0;1871853,708,0.0
            1872880,708,0.0;1873902,709,0.0;1874923,762,0.0;1875947,832,0.0;1876969,726,0.0;1877990,726,0.0
            1879029,689,0.0;1880060,699,0.0;1881083,1033,0.0;1882104,1033,0.0;1883136,876,1.4;1884165,707,3.4
            1885186,704,3.1;1886207,730,2.4;1887232,724,0.0;1888257,823,0.0;1889279,713,0.8;1890313,824,1.3
            1891362,707,1.4;1892390,705,0.1;1893413,694,0.1;1894437,735,0.0;1895474,730,0.0;1896497,715,0.0
            1897520,706,0.0;1898543,673,0.0;1899588,676,0.0;1900616,714,0.0;1901637,699,0.0;1902658,716,0.0
            1903682,693,0.0;1904704,708,0.0;1905725,721,0.0;1906762,721,0.0;1907807,682,0.0;1908832,700,0.0
            1909853,700,0.0;1910876,713,0.0;1911919,713,0.0;1912964,691,0.0;1913991,716,0.0;1915013,703,0.0
            1916036,702,0.0;1917079,697,0.0;1918121,696,0.0;1919149,720,0.0;1920170,725,0.0;1921193,709,0.0
            1922231,704,0.0;1923255,704,0.0;1924277,701,0.0;1925300,713,0.0;1926341,714,0.0;1927367,714,0.0
            1928389,704,0.0;1929411,711,0.0;1930443,706,0.0;1931465,718,0.0;1932486,684,0.0;1933507,710,0.0
            1934535,129,0.0;1935560,0,0.0;1936584,0,0.0;1937624,0,0.0;1938647,,0.0;1939723,,
            1940753,,;1941779,,;1942804,,;1943829,,;1944857,,;1945877,,
            1946903,,;1947938,,;1948965,,;1949989,,;1951012,,;1952044,,
            1953063,,;1954084,,;1955108,0,;1956157,0,0.0;1957179,0,0.0;1958201,0,0.0
            1959223,1316,0.0;1960243,1097,0.0;1961272,672,0.0;1962310,770,0.5;1963374,992,2.7;1964503,644,4.1
            1965524,712,4.3;1966564,690,3.5;1967592,736,2.8;1968614,723,2.6;1969637,737,2.7;1970660,691,2.4
            1971717,712,0.0;1972736,693,0.0;1973763,706,0.0;1974784,706,0.0;1975805,697,0.0;1976836,697,0.0
            1977870,678,0.0;1978889,723,0.0;1979911,718,0.0;1980931,700,0.0;1981961,700,0.0;1982981,705,0.0
            1984004,693,0.0;1985031,702,0.0;1986063,702,0.0;1987084,702,0.0;1988105,694,0.0;1989130,675,0.0
            1990155,708,0.0;1991175,708,0.0;1992195,730,0.0;1993224,695,0.0;1994241,700,0.0;1995261,674,0.0
            1996289,704,0.0;1997313,671,0.0;1998334,704,0.0;1999361,702,0.0;2000407,715,0.0;2001434,695,0.0
            2002455,712,0.0;2003476,735,0.0;2004518,735,0.0;2005563,727,0.0;2006606,704,0.0;2007651,697,0.0
            2008701,703,0.0;2009730,704,0.0;2010752,709,0.0;2011773,702,0.0;2012809,698,0.0;2013852,698,0.0
            2014894,716,0.0;2015930,711,0.0;2016966,716,0.0;2017986,682,0.0;2019005,708,0.0;2020037,709,0.0
            2021084,710,0.0;2022117,723,0.0;2023132,727,0.0;2024147,724,0.0;2025166,699,0.0;2026183,727,0.0
            2027225,713,0.0;2028255,713,0.0;2029271,709,0.0;2030292,691,0.0;2031322,725,0.0;2032357,706,0.0
            2033402,712,0.0;2034434,712,0.0;2035455,696,0.0;2036475,718,0.0;2037508,701,0.0;2038543,693,0.0
            2039569,680,0.0;2040589,722,0.0;2041611,701,0.0;2042637,672,0.1;2043677,672,0.1;2044715,721,0.0
            2045757,721,0.0;2046794,708,0.0;2047828,721,0.0;2048838,694,0.0;2049853,735,0.0;2050868,714,0.0
            2051899,699,0.0;2052942,744,0.0;2053986,719,0.0;2055005,719,0.0;2056017,710,0.0;2057032,704,0.0
            2058058,713,0.0;2059097,698,0.0;2060130,703,0.0;2061176,711,0.0;2062211,1048,0.8;2063243,716,2.0
            2064287,707,3.6;2065334,731,3.8;2066372,714,3.4;2067419,726,2.7;2068466,679,0.0;2069504,691,0.0
            2070526,746,0.0;2071547,667,0.0;2072575,724,0.0;2073622,679,0.0;2074664,707,0.0;2075704,718,0.0
            2076750,718,0.0;2077791,732,0.0;2078833,726,0.0;2079872,720,0.0;2080917,728,0.0;2081963,728,0.0
            2082991,689,0.0;2084013,723,0.0;2085035,707,0.0;2086074,710,0.7;2087119,691,1.9;2088143,716,2.6
            2089163,730,2.9;2090184,698,2.6;2091225,699,0.0;2092269,707,0.0;2093311,708,0.0;2094352,714,0.0
            2095398,714,0.0;2096434,672,0.6;2097456,679,1.2;2098478,715,1.2;2099507,732,1.5;2100551,704,2.1
            2101597,720,2.2;2102632,701,1.8;2103653,709,1.8;2104674,713,0.0;2105705,690,0.3;2106750,708,1.3
            2107796,690,2.5;2108833,703,3.4;2109870,672,3.2;2110892,661,2.4;2111913,950,0.2;2112946,1008,3.3
            2114074,1143,6.3;2115116,1271,7.6;2116168,1700,10.0;2117377,1582,13.5;2118698,1635,18.5;2119804,1618,20.0
            2120841,1405,20.9;2121934,1412,21.9;2122992,1320,22.8;2124069,1225,23.4;2125121,1215,23.8;2126161,1245,24.1
            2127218,1249,24.3;2128253,1213,24.5;2129280,1176,24.7;2130344,1319,25.2;2131378,1170,25.4;2132435,1241,25.9
            2133482,1258,25.8;2134548,911,26.1;2135585,867,25.8;2136607,901,25.7;2137631,866,25.6;2138657,849,25.4
            2139680,832,25.0;2140723,840,24.6;2141755,841,24.0;2142826,834,23.7;2143935,846,23.5;2144968,805,23.4
            2146021,802,23.2;2147085,833,22.9;2148281,828,21.5;2149522,767,19.5;2150856,738,15.0;2151943,861,12.1
            2153044,698,9.3;2154074,734,7.3;2155119,1107,5.5;2156159,1119,6.4;2157204,1278,7.9;2158248,1666,10.7
            2159488,1811,14.3;2160576,1569,16.9;2161654,1472,18.8;2162697,971,19.5;2163743,942,19.4;2164790,901,19.3
            2165835,892,19.4;2166879,901,19.0;2167924,876,18.6;2168952,896,18.3;2170051,745,16.5;2171189,708,11.8
            2172392,703,8.5;2173437,946,6.0;2174474,660,4.5;2175518,710,3.3;2176555,688,2.6;2177606,708,0.0
            2178622,680,0.0;2179648,701,0.0;2180695,698,0.0;2181722,739,0.0;2182744,724,0.0;2183766,706,0.0
            2184811,704,0.0;2185841,714,0.0;2186863,698,0.0;2187883,705,0.0;2188921,692,0.0;2189946,712,0.0
            2190967,689,0.0;2191998,724,0.0;2193035,723,0.0;2194057,680,0.0;2195081,718,0.0;2196112,718,0.0
            2197139,685,0.0;2198165,694,0.0;2199187,707,0.0;2200226,698,0.0;2201255,719,0.0;2202277,711,0.0
            2203301,721,0.0;2204324,732,0.0;2205346,678,0.0;2206368,714,0.0;2207401,691,0.0;2208427,702,0.0
            2209449,686,0.0;2210471,723,0.0;2211513,681,0.0;2212541,722,0.0;2213563,704,0.0;2214585,698,0.0
            2215627,698,0.0;2216652,695,0.0;2217674,732,0.0;2218697,720,0.0;2219735,714,0.0;2220780,702,0.0
            2221807,702,0.0;2222829,702,0.0;2223852,736,0.0;2224873,680,0.0;2225898,706,0.0;2226920,708,0.0
            2227965,708,0.0;2228992,698,0.4;2230013,1031,2.4;2231072,1384,6.6;2232164,1640,11.4;2233310,1965,15.6
            2234385,1053,17.1;2235483,771,15.4;2236623,720,13.6;2237730,1298,11.0;2238763,1298,10.5;2239794,865,11.5
            2240821,754,11.9;2241842,754,12.1;2242862,752,11.9;2243909,741,10.1;2244933,763,7.7;2245955,757,5.8
            2246977,758,4.5;2248007,701,3.3;2249029,714,2.3;2250105,694,0.0;2251149,727,0.0;2252175,713,0.0
            2253197,698,0.0;2254220,724,0.0;2255258,670,0.0;2256283,700,0.0;2257306,691,0.0;2258332,723,0.0
            2259368,108,0.0;2260393,108,0.0;2261415,0,0.0;2262439,0,0.0;2263524,2186,0.0;2264543,1951,0.0
            2265605,633,0.0;2266647,1142,3.2;2267712,1220,7.3;2268732,958,8.0;2269757,864,7.6;2270804,1107,8.0
            2271834,1283,9.5;2272864,1498,11.1;2273929,1338,12.9;2275120,1440,15.1;2276155,1294,16.2;2277231,1017,17.0
            2278259,828,17.2;2279290,1077,17.4;2280314,1120,17.7;2281429,884,18.0;2282466,814,18.0;2283491,814,16.2
            2284513,754,14.1;2285533,757,14.1;2286565,757,12.7;2287585,755,12.7;2288606,736,12.8;2289795,722,12.1
            2290823,1416,12.1;2291847,1416,14.0;2292868,1402,17.2;2293888,1454,17.2;2294908,1470,20.3;2295930,1408,20.3
            2296950,1206,21.8;2297988,1206,22.2;2299016,1209,22.4;2300036,973,22.4;2301057,973,22.2;2302093,974,22.0
            2303113,944,19.7;2304134,825,17.3;2305161,762,14.1;2306334,697,11.3;2307395,626,9.1;2308416,909,8.3
            2309438,1094,8.2;2310466,1125,8.5;2311488,1157,8.8;2312509,966,8.4;2313536,924,7.6;2314561,920,7.6
            2315584,1008,6.8;2316613,987,7.9;2317642,836,7.9;2318669,887,7.5;2319693,800,7.1;2320734,751,6.5
            2321917,694,5.6;2322934,694,4.9;2323955,664,3.5;2324987,713,3.0;2326013,678,2.5;2327034,703,2.1
            2328088,716,0.2;2329115,722,0.0;2330136,711,0.0;2331157,753,0.0;2332181,781,0.0;2333202,752,0.0
            2334223,774,0.0;2335249,749,0.0;2336272,735,0.0;2337292,728,0.0;2338313,727,0.0;2339338,700,0.0
            2340359,736,0.0;2341380,230,0.0;2342411,77,0.0;2343441,0,0.0;2344461,0,0.0;2345482,0,0.0
            2346505,,0.0;2347562,,;2348584,,;2349613,,;2350718,,;2351728,,
            2352753,,;2353769,,;2354793,,;2355836,,;2356861,,;2357892,,
            2358923,,;2359953,,;2360981,,;2362012,,;2363044,,;2364071,,
            2365101,,;2366130,,;2367159,,;2368190,,;2369221,,;2370247,,
            2371281,,;2372313,,;2373342,,
            """;

    static List<EngineStop.Event> replay(String log, EngineStop j) {
        List<EngineStop.Event> out = new ArrayList<>();
        LiveValues v = new LiveValues();
        for (String row : log.trim().split("[;\\s]+")) {
            String[] f = row.split(",", -1);
            long t = Long.parseLong(f[0]);
            if (!f[1].isEmpty()) v.put("rpm", Double.parseDouble(f[1]), t);
            if (!f[2].isEmpty()) v.put("speed", Double.parseDouble(f[2]), t);
            EngineStop.Event e = j.step(v, t, 1_000_000_000L + t);
            if (e != null) out.add(e);
        }
        EngineStop.Event e = j.finish();
        if (e != null) out.add(e);
        return out;
    }

    public static void theDec16DriveHasOneUnclearStopOneStallAndOneKeyOff() {
        List<EngineStop.Event> all = replay(LOG, new EngineStop());
        T.eq(3, all.size(), "three stops");
        EngineStop.Event a = all.get(0), b = all.get(1), c = all.get(2);
        T.eq(EngineStop.Kind.UNCLEAR, a.kind, "5:54 PM: the computer went quiet, then a restart");
        T.ok(a.computerQuiet && Math.abs(a.restartS - 25) < 1.5, "restarted about 24 s later: " + a.restartS);
        T.eq("Unclear: key was cycled, restarted in 25 s", a.words(), "words");
        T.eq(EngineStop.Kind.STALL, b.kind, "6:00 PM: the stall");
        T.ok(!b.computerQuiet && Math.abs(b.restartS - 4) < 1, "restarted in 4 s with the computer on: " + b.restartS);
        T.eq("Stall: restarted in 4 s, engine computer stayed on", b.words(), "words");
        T.ok(b.rpmBefore > 650 && b.rpmBefore < 800, "from idle: " + b.rpmBefore);
        T.eq(EngineStop.Kind.KEY_OFF, c.kind, "6:01 PM: key off");
        T.ok(c.computerQuiet && Double.isNaN(c.restartS), "quiet and not restarted");
        T.eq("stall", b.reason(), "capture names");
        T.eq("key-off", c.reason(), "capture names");
        T.eq("engine-stopped", a.reason(), "capture names");
    }

    public static void theDriveReportCountsOnlyTheStall() {
        JeepDriveReport.Recorder rec = new JeepDriveReport.Recorder();
        LiveValues v = new LiveValues();
        for (String row : LOG.trim().split("[;\\s]+")) {
            String[] f = row.split(",", -1);
            long t = Long.parseLong(f[0]);
            if (!f[1].isEmpty()) v.put("rpm", Double.parseDouble(f[1]), t);
            if (!f[2].isEmpty()) v.put("speed", Double.parseDouble(f[2]), t);
            rec.tick(1_000_000_000L + t, t, v);
        }
        JeepDriveReport r = rec.finish();
        T.ok(r != null, "a drive");
        T.eq(1, r.stalls, "one stall; the key-off and the unclear stop are not counted");
    }

    public static void oneBadReadIsNotAStop() {
        EngineStop j = new EngineStop();
        T.eq(null, j.step(0, 0, 700.0, false, 0.0), "running");
        T.eq(null, j.step(1000, 0, 0.0, false, 0.0), "one zero");
        T.ok(j.justStopped(), "seen as a stop at first");
        T.eq(null, j.step(2000, 0, 710.0, false, 0.0), "running again a second later: dropped");
        T.ok(!j.pending(), "nothing pending");
    }

    public static void stoppingWhileMovingIsAStall() {
        EngineStop j = new EngineStop();
        j.step(0, 0, 1500.0, false, 30.0);
        j.step(1000, 0, 0.0, false, 28.0);
        j.step(2000, 0, 0.0, false, 25.0);
        EngineStop.Event e = null;
        for (long t = 3000; e == null && t < 40000; t += 1000) e = j.step(t, 0, null, true, null);
        T.eq(EngineStop.Kind.STALL, e.kind, "nobody turns the key off at 30 mph");
        T.eq("Stall: stopped at 30 mph, not restarted", e.words(), "words");
    }

    public static void stoppingWhileStillRollingAsksInsteadOfCallingItAKeyOff() {
        // Dec 17 2026 4:01 PM: 732 to 103 rpm at 2.9 mph coming to a stop, computer quiet after, never restarted
        EngineStop.Event e = replay("0,842,8 1400,689,7.1 2600,732,4.3 4000,103,2.9 4600,0,2.9 7600,0,0 12000,, 33000,,", new EngineStop()).get(0);
        T.eq(EngineStop.Kind.UNCLEAR, e.kind, "either");
        T.eq("Unclear: still rolling at 4 mph, not restarted", e.words(), "words");
    }

    public static void stopsAreStoredNewestFirstAndTheDriverCanAnswerAnUnclearOne() {
        List<EngineStop.Event> all = replay(LOG, new EngineStop());
        String s = "";
        for (EngineStop.Event e : all) s = EngineStop.add(s, e);
        List<EngineStop.Event> back = EngineStop.parseAll(s);
        T.eq(3, back.size(), "three kept");
        T.eq(EngineStop.Kind.KEY_OFF, back.get(0).kind, "newest first");
        T.eq(all.get(1).words(), back.get(1).words(), "same words back");
        s = EngineStop.answer(s, all.get(0).wallMs, true);
        back = EngineStop.parseAll(s);
        T.eq(EngineStop.Kind.STALL, back.get(2).kind, "the driver said it stalled");
        T.eq("Stall: restarted in 25 s, your answer", back.get(2).words(), "words");
        T.eq(2, EngineStop.count(back, EngineStop.Kind.STALL), "two stalls now");
        T.eq(1, EngineStop.between(back, all.get(1).wallMs, all.get(1).wallMs).size(), "by time");
        T.eq(null, EngineStop.Event.parse("junk"), "junk");
    }

    private static EngineStop.Event ev(long wall, EngineStop.Kind k, double restart, boolean quiet) {
        return new EngineStop.Event(0, wall, k, 700, 0, restart, quiet, false);
    }

    public static void theKindleBoardShowsTheNewestStallNotAKeyOff() {
        long now = 100_000_000L;
        List<EngineStop.Event> l = new ArrayList<>();
        l.add(ev(now - 60_000, EngineStop.Kind.KEY_OFF, Double.NaN, true));
        l.add(ev(now - 3_600_000, EngineStop.Kind.STALL, 4, false));
        List<String> a = EngineStop.boardAlert(l, now, ms -> "6:00 PM");
        T.ok(a != null && a.get(0).equals("Stalled at 6:00 PM") && a.get(1).contains("restarted in 4 s"), "stall shown: " + a);
        T.ok(EngineStop.boardAlert(l, now + EngineStop.ALERT_MS, ms -> "x") == null, "gone after 12 hours");
        l.remove(1);
        T.ok(EngineStop.boardAlert(l, now, ms -> "x") == null, "a key-off alone shows nothing");
    }

    public static void theCaptureOfAStopIsFoundByNameAndTime() {
        long wall = 50_000_000L;
        List<CenterLogs.Entry> files = new ArrayList<>();
        files.add(new CenterLogs.Entry("Jeep Wed Dec 16 5.22pm, end stall 6.00pm.csv", "a", 10, wall + 33_000));
        files.add(new CenterLogs.Entry("Jeep Wed Dec 16 5.22pm, end key off 6.01pm.csv", "b", 10, wall + 33_000));
        files.add(new CenterLogs.Entry("Jeep Wed Dec 16 5.22pm, end stall 5.10pm.csv", "c", 10, wall - 3_600_000));
        CenterLogs.Entry f = EngineStop.captureFor(files, ev(wall, EngineStop.Kind.STALL, 4, false));
        T.ok(f != null && f.where.equals("a"), "the stall capture written 33 s after, not the key-off or the older one");
        T.ok(EngineStop.captureFor(files, ev(wall + 9_000_000L, EngineStop.Kind.STALL, 4, false)) == null, "none for a stop with no file");
    }
}
