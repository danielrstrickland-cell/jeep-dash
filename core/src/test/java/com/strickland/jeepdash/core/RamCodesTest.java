package com.strickland.jeepdash.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The Ram computer's codes. The answers are the bytes its own program gave in the emulator (docs/ram-codes.md). */
public class RamCodesTest {
    private static PollRunnerTest.Rig ram(int... ids) {
        PollRunnerTest.Rig r = EngineComputerTest.rig("ram", EngineComputer.ZJ, "rpm");
        for (int i = 0; i < ids.length; i++) {
            if (i < 8) r.car.ram.put(0x8B9A + i, ids[i]);
            r.car.ram.merge(0x8B5A + ids[i] / 8, 1 << ids[i] % 8, (a, b) -> a | b);
        }
        return r;
    }

    private static int at(int id) { return RamCodes.STORED | id; }

    public static void storedCodesAreReadAndNamed() throws Exception {
        for (boolean plain : new boolean[]{false, true}) {
            PollRunnerTest.Rig r = ram(0xE1, 0xB7, 0x8E, 0xA7);
            r.car.plainShape = plain;
            List<Integer> codes = r.runner.readCodes();
            T.eq(Arrays.asList(at(0xE1), at(0xB7), at(0x8E), at(0xA7)), codes, "newest first");
            T.eq("P1687  No messages from the instrument cluster\nP1495  Leak detection pump solenoid circuit\n"
                    + "P1757  Governor pressure above 3 psi in gear at 0 mph\nP1764  Governor pressure sensor volts low", CodeText.listing(codes), "named by its own table");
            T.eq("", r.runner.codesNote(), "nothing missing");
            for (String f : r.car.sent) {
                T.ok(Protocols.allowed(Hex.bytes(f)) || Protocols.allowedFlashRead(Hex.bytes(f)) || RamCodes.allowed(Hex.bytes(f)), "reads only: " + f);
                T.ok(!f.startsWith("61 04 00 01 32"), "never its list command, which makes it write to its permanent memory");
            }
        }
    }

    public static void pendingCodesAreMarked() throws Exception {
        PollRunnerTest.Rig r = ram(0xE1);
        r.car.pending = "33 17 56 fe fe 9c";
        List<Integer> codes = r.runner.readCodes();
        T.eq("P1687  No messages from the instrument cluster\nP1756 (pending)  Governor pressure not equal to target", CodeText.listing(codes), "governor code on its first trip");
        T.eq(1, RamCodes.storedCount(codes), "one is stored");
        T.ok(RamCodes.trans(codes.get(1)) && RamCodes.note(codes.get(1)).startsWith("Transmission"), "and it is flagged");
        T.eq(Arrays.asList(0x1756, 0x1757, 0x1495, 0x1687), RamCodes.parsePending(Hex.bytes("33 17 56 17 57 14 95 16 87 fe fe 50")), "four");
        T.eq(new ArrayList<Integer>(), RamCodes.parsePending(Hex.bytes("33 fe fe 2f")), "none");
        for (String bad : new String[]{"33", "33 fe fe 30", "33 17 56 fe fe 9d", "33 17 fe fe 46", "10 fd fe 0b", "33 17 56 9c"})
            T.eq(null, RamCodes.parsePending(Hex.bytes(bad)), "not a sound list: " + bad);
    }

    public static void aMissingAnswerIsNeverNoCodes() throws Exception {
        for (int gap : new int[]{0, 3, 7}) {
            PollRunnerTest.Rig r = ram();
            r.car.ram.put(0x8B9A + gap, -1);
            T.eq(null, r.runner.readCodes(), "byte " + gap + " of the list missing");
        }
        T.ok(SciCodes.listing(null).contains("did not answer"), "and it says so");
        PollRunnerTest.Rig r = ram();
        r.car.pending = null;
        T.eq(new ArrayList<Integer>(), r.runner.readCodes(), "nothing stored");
        T.ok(r.runner.codesNote().contains("Pending codes did not come back"), "but the pending ones are not known");
        r.car.pending = "33 fe fe 2f";
        r.runner.readCodes();
        T.eq("", r.runner.codesNote(), "gone after a whole read");
        PollRunnerTest.Rig off = ram(0xA7);
        off.car.engineAnswers = false;
        T.eq(null, off.runner.readCodes(), "key off");
    }

    public static void theOldListCommandIsNotBelieved() throws Exception {
        T.eq(null, SciCodes.parse(Hex.bytes("10 fd fe 0b")), "the Ram says this with codes stored");
        PollRunnerTest.Rig r = ram(0xA7);
        r.runner.setComputer(EngineComputer.Choice.ZJ, EngineComputer.ZJ);           // set by hand to the wrong one
        T.eq(null, r.runner.readCodes(), "no codes is not claimed");
        T.ok(r.runner.codesNote().contains("Ram 5.9"), "it says what to pick");
    }

    public static void moreThanEightComeFromTheFullMap() throws Exception {
        int[] ten = {0x56, 0x95, 0x04, 0x03, 0x17, 0x16, 0xE1, 0xB7, 0x8E, 0xA7};
        PollRunnerTest.Rig r = ram(ten);
        List<Integer> codes = r.runner.readCodes();
        T.eq(10, codes.size(), "the two oldest are not lost");
        T.ok(codes.contains(at(0x8E)) && codes.contains(at(0xA7)), "the governor codes among them");
        r.car.ram.put(0x8B60, -1);
        T.eq(8, r.runner.readCodes().size(), "the list alone");
        T.ok(r.runner.codesNote().contains("More than these eight"), "and it says so");
    }

    public static void namesNotesAndNumbers() {
        T.eq("P1290  Meaning not confirmed (Ram fault number BE)", SciCodes.listing(Arrays.asList(at(0xBE))), "raw number when the meaning is open");
        T.eq("Chrysler code 07  Meaning not known", SciCodes.listing(Arrays.asList(at(0x07))), "no P number in the program");
        T.eq("P0037", SciCodes.describe(at(0x16)).pcode, "number 16 is another fault here");
        T.ok(SciCodes.describe(0x16).text.contains("Injector #3"), "and stays what it was on the 5.9");
        for (int id : new int[]{0x8D, 0x8E, 0xA7, 0xA8, 0xA9}) T.ok(RamCodes.trans(at(id)) && !RamCodes.likely(at(id)), "governor code " + id);
        for (int id : new int[]{0xB7, 0xB8, 0xA0, 0xA1, 0xF1, 0xBB, 0xE1, 0x03, 0x04, 0x16, 0x17, 0x56}) T.ok(RamCodes.likely(at(id)) && RamCodes.note(at(id)).startsWith("Likely"), "likely here " + id);
        T.eq("", RamCodes.note(0x8D), "the 5.9's codes get no Ram note");
        T.eq("P0303", MisfireCodes.first(Arrays.asList(at(0x6D)), Vehicle.JEEP), "a misfire still starts the catcher");
        T.ok(SciCodes.searchQuery(at(0x8D)).startsWith("P1756 Governor") && SciCodes.searchQuery(at(0x8D)).contains("Ram"), "search words");
        CodeHistory h = new CodeHistory();
        h.record(Arrays.asList(at(0x8D), RamCodes.PENDING | 0x1756, 0x8D), 1000);
        T.eq(h.toText(), CodeHistory.parse(h.toText()).toText(), "kept apart from the 5.9's in the history");
        T.eq(3, h.entries().size(), "three entries");
    }

    public static void nothingElseIsAllowed() {
        for (String f : new String[]{"61 04 00 01 32 01", "61 04 00 01 17 01", "61 04 00 02 23 01 01", "61 04 00 04 26 0f 8b 99 01", "61 04 00 04 26 0f 8b a2 01",
                "61 04 00 04 26 0f 8b 7a 01", "61 04 00 04 26 0e 8b 9a 01", "61 04 00 04 27 0f 8b 9a 01", "61 04 00 04 26 0f 8b 9a 00"})
            T.ok(!RamCodes.allowed(Hex.bytes(f)), "refused: " + f);
        T.ok(!Protocols.allowed(RamCodes.request(RamCodes.LIST)) && !Protocols.allowed(Hex.bytes(RamCodes.READ_PENDING)), "live data can send neither");
        EngineComputer.forget();
    }
}
