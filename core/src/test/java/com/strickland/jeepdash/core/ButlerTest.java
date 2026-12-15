package com.strickland.jeepdash.core;

/** The Butler voice: number words, distances, the sentences, the speaker list and settings helpers. */
public class ButlerTest {
    private static void eq(Object a, Object b, String what) { if (!a.equals(b)) throw new AssertionError(what + ": got \"" + a + "\" wanted \"" + b + "\""); }
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    private static NavRoute.Step step(NavRoute.Turn t, int exit, String street) {
        NavRoute.Step s = new NavRoute.Step(0, t, exit, 0);
        s.street = street;
        return s;
    }

    public static void numberWords() {
        eq(ButlerPhrases.words(0), "zero", "0");
        eq(ButlerPhrases.words(13), "thirteen", "13");
        eq(ButlerPhrases.words(21), "twenty-one", "21");
        eq(ButlerPhrases.words(500), "five hundred", "500");
        eq(ButlerPhrases.words(250), "two hundred and fifty", "250");
        eq(ButlerPhrases.words(1200), "one thousand two hundred", "1200");
        eq(ButlerPhrases.words(1005), "one thousand and five", "1005");
    }

    public static void distancesAreSpokenNaturally() {
        eq(ButlerPhrases.distance(152.4), "five hundred feet", "500 ft");
        eq(ButlerPhrases.distance(402), "a quarter mile", "quarter");
        eq(ButlerPhrases.distance(804.7), "half a mile", "half");
        eq(ButlerPhrases.distance(1609), "one mile", "one mile");
        eq(ButlerPhrases.distance(3218), "two miles", "two miles");
        eq(ButlerPhrases.distance(4023), "two and a half miles", "2.5");
        eq(ButlerPhrases.distance(20000), "twelve miles", "12");
        eq(ButlerPhrases.distance(15), "fifty feet", "min feet");
        eq(ButlerPhrases.distance(76), "two hundred and fifty feet", "250 ft");
        check(!ButlerPhrases.distance(152.4).matches(".*\\d.*"), "no digits in a distance");
    }

    public static void turnSentences() {
        NavRoute.Step right = step(NavRoute.Turn.RIGHT, 0, "Okeechobee Boulevard");
        eq(ButlerPhrases.phrase(NavVoice.NEAR, right, 152.4, null, 0), "Right turn in five hundred feet, sir. Onto Okeechobee Boulevard.", "near");
        eq(ButlerPhrases.phrase(NavVoice.FAR, right, 804.7, null, 0), "Right turn in half a mile, sir. Onto Okeechobee Boulevard.", "far");
        eq(ButlerPhrases.phrase(NavVoice.NOW, right, 10, null, 0), "Right turn now, sir. Onto Okeechobee Boulevard.", "now");
        NavRoute.Step left = step(NavRoute.Turn.LEFT, 0, null);
        eq(ButlerPhrases.phrase(NavVoice.NEAR, left, 152.4, null, 0), "Left turn in five hundred feet, sir.", "no street");
        eq(ButlerPhrases.phrase(NavVoice.NOW, right, 10, left, 100), "Right turn now, sir. Onto Okeechobee Boulevard. Then a left turn.", "then");
        eq(ButlerPhrases.phrase(NavVoice.NOW, right, 10, left, 500), "Right turn now, sir. Onto Okeechobee Boulevard.", "far apart: no then");
        eq(ButlerPhrases.phrase(NavVoice.NOW, right, 10, step(NavRoute.Turn.ARRIVE, 0, null), 50), "Right turn now, sir. Onto Okeechobee Boulevard. Then you will have arrived.", "then arrive");
        eq(ButlerPhrases.phrase(NavVoice.NEAR, step(NavRoute.Turn.ROUNDABOUT, 2, null), 152.4, null, 0), "Roundabout, taking the second exit in five hundred feet, sir.", "roundabout");
        eq(ButlerPhrases.phrase(NavVoice.NEAR, step(NavRoute.Turn.KEEP_LEFT, 0, "I-95"), 152.4, null, 0), "Keep left in five hundred feet, sir. On I-95.", "keep");
    }

    public static void arrival() {
        NavRoute.Step a = step(NavRoute.Turn.ARRIVE, 0, null);
        eq(ButlerPhrases.phrase(NavVoice.NOW, a, 0, null, 0), "You have arrived, sir. Shall I save this spot?", "arrived");
        a.street = "Publix";
        eq(ButlerPhrases.phrase(NavVoice.NOW, a, 0, null, 0), "You have arrived at Publix, sir. Shall I save this spot?", "arrived at");
        eq(ButlerPhrases.phrase(NavVoice.NEAR, a, 402, null, 0), "Publix is in a quarter mile, sir.", "arrive near");
    }

    public static void otherLines() {
        eq(ButlerPhrases.OFF_ROUTE, "Recalculating, sir.", "recalculating");
        eq(ButlerPhrases.coolant(220, false), "Coolant is at 220 degrees, sir. I would suggest easing off.", "coolant");
        check(ButlerPhrases.coolant(214.4, true).contains("214 degrees"), "climbing");
        eq(ButlerPhrases.duration(660), "eleven minutes", "11 min");
        eq(ButlerPhrases.duration(3900), "one hour and five minutes", "65 min");
    }

    public static void speakersAndSettings() {
        check(ButlerVoice.SPEAKERS.length == 4, "four speakers");
        int[] ids = {95, 60, 76, 57};
        for (int i = 0; i < 4; i++) {
            check(ButlerVoice.SPEAKERS[i].id == ids[i], "speaker id " + i);
            eq(ButlerVoice.SPEAKERS[i].label, "Butler " + (i + 1), "label " + i);
        }
        check(ButlerVoice.DEFAULT_SPEAKER == 95, "default 95");
        check(ButlerVoice.speakerOrDefault(7) == 95 && ButlerVoice.speakerOrDefault(60) == 60, "unknown speaker falls back");
        check(ButlerVoice.clampSpeed(5) == ButlerVoice.MAX_SPEED && ButlerVoice.clampSpeed(0.1) == ButlerVoice.MIN_SPEED && ButlerVoice.clampSpeed(Double.NaN) == 1.0, "speed clamp");
        eq(ButlerVoice.modeOrStandard(null), ButlerVoice.STANDARD, "default mode");
        eq(ButlerVoice.modeOrStandard("butler"), ButlerVoice.BUTLER, "butler mode");
        check(ButlerVoice.CREDIT.contains("CC BY 4.0") && ButlerVoice.CREDIT.contains("University of Edinburgh"), "credit");
        check(ButlerVoice.MODEL_URL.contains("en_GB-vctk-medium") && !ButlerVoice.MODEL_URL.contains("alan"), "model url");
    }
}
