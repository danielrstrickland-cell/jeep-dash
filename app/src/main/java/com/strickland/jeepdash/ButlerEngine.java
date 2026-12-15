package com.strickland.jeepdash;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;

import com.strickland.jeepdash.core.ButlerVoice;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The Butler voice: sherpa-onnx running the Piper en_GB-vctk-medium model on the CPU (two threads, never the GPU), on its own low-priority
 * background thread. Text goes in, audio is streamed to an AudioTrack as it is made, under audio focus that ducks the music (navigation
 * guidance usage). A newer sentence cuts off an older one. The model loads on the first sentence (a second or two), not at app start.
 * Any thread may call say/hush.
 */
final class ButlerEngine {
    private static ButlerEngine instance;
    private static volatile boolean failed;
    private static volatile String error = "";

    static synchronized ButlerEngine get(Context c) {
        if (instance == null) instance = new ButlerEngine(c.getApplicationContext());
        return instance;
    }

    static synchronized ButlerEngine peek() { return instance; }

    /** True when the model could not be loaded or spoken with: the owner is told once and the Standard voice takes over. */
    static boolean failed() { return failed; }

    static String error() { return error; }

    /** Frees the model (the voice was deleted or switched off). */
    static synchronized void release() {
        if (instance != null) { instance.close(); instance = null; }
        failed = false;
        error = "";
    }

    private final Context ctx;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "butler-voice");
        t.setPriority(Thread.NORM_PRIORITY - 2);
        return t;
    });
    private volatile long generation;
    private final java.util.concurrent.atomic.AtomicInteger queued = new java.util.concurrent.atomic.AtomicInteger();
    private volatile AudioTrack playing;
    private OfflineTts tts;                 // worker thread only
    private AudioFocusRequest focus;        // worker thread only

    private ButlerEngine(Context c) { ctx = c; }

    /**
     * Says the sentence with a speaker (a Piper speaker id) and speed, replacing whatever is being said. Returns false when the voice is
     * not usable (not downloaded, or failed): the caller then uses the Standard voice.
     */
    boolean say(String text, int speaker, double speed) {
        if (text == null || text.isEmpty() || failed || !ButlerStore.installed(ctx)) return false;
        final long g = ++generation;
        stopPlayback();
        final int sid = ButlerVoice.speakerOrDefault(speaker);
        final float sp = (float) ButlerVoice.clampSpeed(speed);
        try {
            queued.incrementAndGet();
            worker.execute(() -> { try { speak(g, text, sid, sp); } finally { queued.decrementAndGet(); } });
        } catch (RuntimeException e) {
            queued.decrementAndGet();
            return false;
        }
        return true;
    }

    /** Cuts off what is being said and anything waiting. */
    void hush() {
        generation++;
        stopPlayback();
    }

    private void stopPlayback() {
        AudioTrack t = playing;
        if (t != null) {
            try { t.pause(); t.flush(); } catch (RuntimeException ignored) { }
        }
    }

    private void close() {
        generation++;
        stopPlayback();
        worker.execute(() -> {
            if (tts != null) { try { tts.release(); } catch (RuntimeException ignored) { } tts = null; }
        });
        worker.shutdown();
    }

    private boolean load() {
        if (tts != null) return true;
        try {
            File m = ButlerStore.modelDir(ctx);
            OfflineTtsVitsModelConfig vits = new OfflineTtsVitsModelConfig();
            vits.setModel(new File(m, ButlerVoice.MODEL_FILE).getAbsolutePath());
            vits.setTokens(new File(m, ButlerVoice.TOKENS_FILE).getAbsolutePath());
            vits.setDataDir(new File(m, ButlerVoice.ESPEAK_DIR).getAbsolutePath());
            OfflineTtsModelConfig mc = new OfflineTtsModelConfig();
            mc.setVits(vits);
            mc.setNumThreads(ButlerVoice.THREADS);
            mc.setProvider("cpu");
            mc.setDebug(false);
            OfflineTtsConfig cfg = new OfflineTtsConfig();
            cfg.setModel(mc);
            long t0 = android.os.SystemClock.elapsedRealtime();
            tts = new OfflineTts(null, cfg);
            Diag.info("MAP", "butler voice loaded in " + (android.os.SystemClock.elapsedRealtime() - t0) + " ms, " + tts.numSpeakers() + " speakers, " + tts.sampleRate() + " Hz");
            return true;
        } catch (Throwable e) {                         // includes UnsatisfiedLinkError and the library's own IllegalArgument
            failed = true;
            error = "The Butler voice could not start (" + e.getClass().getSimpleName() + "), so the Standard voice is used.";
            Diag.warn("MAP", "butler: load failed: " + e);
            return false;
        }
    }

    private void speak(final long g, String text, int sid, float speed) {
        if (g != generation || !load()) return;
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        AudioTrack track = null;
        try {
            final int rate = tts.sampleRate();
            AudioAttributes attrs = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
            if (am != null) {
                focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs)
                        .setWillPauseWhenDucked(false).setOnAudioFocusChangeListener(f -> { }).build();
                am.requestAudioFocus(focus);
            }
            int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT);
            track = new AudioTrack.Builder().setAudioAttributes(attrs)
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(Math.max(min, rate * 4))     // about a second
                    .setTransferMode(AudioTrack.MODE_STREAM).build();
            playing = track;
            final AudioTrack t = track;
            final long[] frames = {0};
            t.play();
            tts.generateWithCallback(text, sid, speed, new Chunk(t, g, frames));
            if (g == generation) {
                t.stop();                                               // plays what was written, then stops
                long end = android.os.SystemClock.elapsedRealtime() + 15000 + frames[0] * 1000L / rate;
                while (g == generation && t.getPlayState() != AudioTrack.PLAYSTATE_STOPPED && t.getPlaybackHeadPosition() < frames[0]
                        && android.os.SystemClock.elapsedRealtime() < end) {
                    try { Thread.sleep(40); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
                }
            }
        } catch (Throwable e) {
            Diag.warn("MAP", "butler: speaking failed: " + e);
        } finally {
            if (track != null) {
                playing = null;
                try { track.release(); } catch (RuntimeException ignored) { }
            }
            if (am != null && focus != null && queued.get() <= 1) { am.abandonAudioFocusRequest(focus); focus = null; }
        }
    }

    /**
     * Gets each piece of speech from sherpa-onnx and plays it. A named class, not a lambda: the native code looks up
     * invoke(float[]) returning Integer, which a Java lambda for kotlin Function1 does not have (it crashed the app).
     */
    private final class Chunk implements kotlin.jvm.functions.Function1<float[], Integer> {
        private final AudioTrack t;
        private final long g;
        private final long[] frames;

        Chunk(AudioTrack t, long g, long[] frames) { this.t = t; this.g = g; this.frames = frames; }

        @Override
        public Integer invoke(float[] samples) {
            if (g != generation) return 0;                          // a newer sentence (or hush): stop making this one
            int off = 0;
            while (off < samples.length) {
                int n = t.write(samples, off, samples.length - off, AudioTrack.WRITE_BLOCKING);
                if (n <= 0 || g != generation) return 0;
                off += n;
            }
            frames[0] += samples.length;
            return 1;
        }
    }
}
