package com.strickland.jeepdash.core;

/**
 * The optional "Butler" navigation voice: a calm British male voice that runs offline on the tablet (sherpa-onnx running a Piper VITS
 * model, CPU only). This holds the fixed facts: which model and speakers, where the model comes from, the names of the saved settings
 * and the credit that must stay on screen. The speech itself is app/ButlerEngine; the words are {@link ButlerPhrases}.
 */
public final class ButlerVoice {
    private ButlerVoice() { }

    /** The two voices the owner can pick in the Map tab. */
    public static final String STANDARD = "standard", BUTLER = "butler";

    /** One of the four male VCTK speakers of the model. */
    public static final class Speaker {
        public final int id;
        public final String label, corpusId;
        Speaker(int id, String label, String corpusId) { this.id = id; this.label = label; this.corpusId = corpusId; }
    }

    /** "Butler 1" to "Butler 4": Piper speaker ids 95 (p226), 60 (p232), 76 (p254), 57 (p258). */
    public static final Speaker[] SPEAKERS = {
            new Speaker(95, "Butler 1", "p226"), new Speaker(60, "Butler 2", "p232"),
            new Speaker(76, "Butler 3", "p254"), new Speaker(57, "Butler 4", "p258")};
    public static final int DEFAULT_SPEAKER = 95;

    public static final double MIN_SPEED = 0.7, MAX_SPEED = 1.4, DEFAULT_SPEED = 1.0;
    /** CPU threads for the speech model (the GPU is not used, to keep the heat down). */
    public static final int THREADS = 2;

    /** The model: Piper en_GB-vctk-medium (VCTK corpus, CC BY 4.0), as packaged by sherpa-onnx. */
    public static final String MODEL_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_GB-vctk-medium.tar.bz2";
    public static final long MODEL_BYTES = 80_488_085L;
    public static final String MODEL_SHA256 = "abafd35bdab0a72a3c6b947228ae3cccdf3624db83313c77d1abb5cbc75e1f64";
    /** The folder inside the archive, and the files the engine needs from it. */
    public static final String ARCHIVE_DIR = "vits-piper-en_GB-vctk-medium";
    public static final String MODEL_FILE = "en_GB-vctk-medium.onnx", TOKENS_FILE = "tokens.txt", ESPEAK_DIR = "espeak-ng-data";
    /** Room to leave free for the archive plus what it unpacks to. */
    public static final long NEED_FREE_BYTES = 400L * 1024 * 1024;

    public static final String CREDIT = "Voice: Piper en_GB-vctk (VCTK corpus, CC BY 4.0, University of Edinburgh)";
    public static final String SAMPLE_TEXT = "Good afternoon, sir. Right turn in five hundred feet, onto Okeechobee Boulevard.";

    /** Saved settings (app prefs). */
    public static final String P_MODE = "butler_mode", P_SPEAKER = "butler_speaker", P_SPEED = "butler_speed";

    /** The speaker id to use for a saved value: unknown ids fall back to the default. */
    public static int speakerOrDefault(int id) {
        for (Speaker s : SPEAKERS) if (s.id == id) return id;
        return DEFAULT_SPEAKER;
    }

    public static String label(int id) {
        for (Speaker s : SPEAKERS) if (s.id == id) return s.label;
        return SPEAKERS[0].label;
    }

    public static double clampSpeed(double v) {
        if (Double.isNaN(v)) return DEFAULT_SPEED;
        return Math.max(MIN_SPEED, Math.min(MAX_SPEED, v));
    }

    /** "1.0x" style text for the speed. */
    public static String speedText(double v) { return String.format(java.util.Locale.US, "%.1fx", clampSpeed(v)); }

    /** The mode to use for a saved value (anything unknown is Standard). */
    public static String modeOrStandard(String m) { return BUTLER.equals(m) ? BUTLER : STANDARD; }

    /** What to say once when Butler is picked but the model is not on the tablet yet. */
    public static final String NOT_DOWNLOADED_NOTE = "The Butler voice is not downloaded yet, so the Standard voice is speaking for now. Download it in Voice settings (Wi-Fi only).";
}
