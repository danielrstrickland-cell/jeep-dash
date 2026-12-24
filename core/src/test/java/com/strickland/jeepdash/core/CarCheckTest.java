package com.strickland.jeepdash.core;

/** The whole-car check: every module in the connect list, "not read" for silence, and the compare with last time. */
public final class CarCheckTest {
    private static CableTestTest.Replay car() {
        CableTestTest.Replay r = CableTestTest.captured();
        r.answers.put("03 82 21 02", "12 82 61 02 24 4c 74 13 64 1e 25 00 00 05 0a 7e 25 00 00");
        return r;
    }

    public static void readsEveryModuleAndKeepsTheMileage() throws Exception {
        CableTestTest.Replay r = car();
        CarCheck.Check c = CarCheck.run(new CableSession(r), 1_000_000L, null);
        T.ok(c.modules.size() == CableTest.MODULES.length, "one result for every module in the list");
        for (CarCheck.ModuleResult m : c.modules) T.ok(m.read && m.codes.size() == 2, m.name + " read with 2 codes");
        T.near(195720 * 0.621371, c.miles, 0.01, "mileage from the cluster's odometer");
        for (String s : r.sent) T.ok(CableTest.allowed(CableTestTest.hexBytes(s)), "only allowed frames: " + s);
    }

    public static void aSilentModuleIsNotReadNeverNoCodes() throws Exception {
        CableTestTest.Replay r = car();
        r.answers.remove(CableTest.MODULES[2][1]);               // the Tiptronic does not answer
        CarCheck.Check c = CarCheck.run(new CableSession(r), 1L, null);
        CarCheck.ModuleResult m = c.modules.get(2);
        T.ok(!m.read, "not read");
        String rep = CarCheck.report(c, null);
        T.ok(rep.contains("NOT READ") && rep.contains("1 module not read"), "the report says so");
        T.ok(!rep.substring(rep.indexOf("Tiptronic"), rep.indexOf("Vehicle Electrical")).contains("no stored codes"), "never 'no stored codes' for it");
    }

    public static void showsWhatIsNewGoneAndSame() throws Exception {
        CarCheck.Check before = CarCheck.run(new CableSession(car()), 1000L, null);
        CableTestTest.Replay r = car();
        r.answers.put(CableTest.DTC_READ, "06 82 58 02 03 c7 2e");          // one inline: 967 (0x03c7); the next fetch gives 1494 (0x05d6)
        r.answers.put(CableTest.DTC_NEXT, "05 84 58 07 77 2a");              // 1911 instead of 1494: one gone, one new
        CarCheck.Check after = CarCheck.run(new CableSession(r), 2000L, null);
        String rep = CarCheck.report(after, before);
        T.ok(rep.contains("4 new, 4 gone, 4 unchanged"), "diff counts: " + rep.split("\n")[3]);
        T.ok(rep.contains("NEW      1911") && rep.contains("GONE     1494") && rep.contains("same     967"), "lines are tagged");
        T.ok(CarCheck.report(before, null).contains("First check"), "the first check has nothing to compare");
    }

    public static void aSavedCheckComesBackTheSame() throws Exception {
        CarCheck.Check c = CarCheck.run(new CableSession(car()), 123456789L, null);
        CarCheck.Check d = CarCheck.decode(CarCheck.encode(c));
        T.ok(d != null && d.timeMs == c.timeMs && d.modules.size() == c.modules.size(), "decoded");
        T.near(c.miles, d.miles, 0.1, "mileage kept");
        T.ok(CarCheck.encode(d).equals(CarCheck.encode(c)), "encodes the same");
        T.ok(CarCheck.decode("rubbish") == null, "rubbish is not a check");
    }

    static void checkAgainst(CableTest.Io io) throws Exception {
        CarCheck.run(new CableSession(io), 1L, null);
    }
}
