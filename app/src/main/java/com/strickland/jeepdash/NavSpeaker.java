package com.strickland.jeepdash;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;

import java.util.Locale;
import java.util.Set;

/**
 * The spoken turn directions: Android's own text-to-speech, asked for a voice whose data is on the tablet so it works with no
 * connection. If the tablet has no offline English voice, {@link #note()} says so once (the banner still shows every turn).
 * Speech goes out as navigation guidance, so music ducks under it. Main thread.
 */
final class NavSpeaker {
    private final Context ctx;
    private TextToSpeech tts;
    private boolean ready, failed, offline;
    private String note = "";
    private String pending;
    private int seq;

    NavSpeaker(Context c) { ctx = c.getApplicationContext(); }

    /** What the owner should show once about the voice ("" when all is well). */
    String note() {
        if (ButlerStore.wanted(ctx) && !ButlerStore.installed(ctx)) return com.strickland.jeepdash.core.ButlerVoice.NOT_DOWNLOADED_NOTE;
        if (ButlerStore.wanted(ctx) && ButlerEngine.failed()) return ButlerEngine.error();
        return note;
    }

    /** True when the Butler voice is picked and ready: it speaks, and the sentences get butler phrasing. */
    boolean butler() { return ButlerStore.active(ctx); }

    boolean ready() { return ready; }

    /** Starts the speech engine (once); what is asked to be said before it is ready is said when it is. */
    void start() {
        if (tts != null || failed) return;
        if (butler()) return;                               // Butler needs no Android voice; it starts on the first sentence (and Standard starts if it is needed)
        try {
            tts = new TextToSpeech(ctx, status -> {
                if (status != TextToSpeech.SUCCESS || tts == null) {
                    failed = true;
                    note = "This tablet has no text-to-speech engine set up, so turns are shown but not spoken (Settings > System > Languages > Text-to-speech output).";
                    Diag.warn("MAP", "voice: text-to-speech did not start (" + status + ")");
                    return;
                }
                setUp();
            });
        } catch (RuntimeException e) {
            failed = true;
            note = "Text-to-speech could not start, so turns are shown but not spoken.";
            Diag.warn("MAP", "voice: " + e);
        }
    }

    private void setUp() {
        try {
            tts.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            int lang = tts.setLanguage(Locale.US);
            if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) lang = tts.setLanguage(Locale.ENGLISH);
            if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                failed = true;
                note = "The tablet's text-to-speech has no English voice, so turns are shown but not spoken. Install one in Settings > System > Languages > Text-to-speech output.";
                Diag.warn("MAP", "voice: no English voice (" + lang + ")");
                return;
            }
            // an English voice whose data is on the tablet: best quality first
            Voice best = null;
            Set<Voice> all = tts.getVoices();
            if (all != null) {
                for (Voice v : all) {
                    if (v == null || v.getLocale() == null || !"en".equals(v.getLocale().getLanguage())) continue;
                    if (v.isNetworkConnectionRequired()) continue;
                    Set<String> f = v.getFeatures();
                    if (f != null && f.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
                    boolean us = "US".equals(v.getLocale().getCountry());
                    boolean bestUs = best != null && "US".equals(best.getLocale().getCountry());
                    if (best == null || us && !bestUs || us == bestUs && v.getQuality() > best.getQuality()) best = v;
                }
            }
            if (best != null) {
                tts.setVoice(best);
                offline = true;
            } else {
                Voice cur = tts.getVoice();
                offline = cur != null && !cur.isNetworkConnectionRequired()
                        && (cur.getFeatures() == null || !cur.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED));
            }
            if (!offline)
                note = "The tablet has no offline English voice, so spoken turns need a connection. To speak with no connection, download a voice in Settings > System > Languages > Text-to-speech output.";
            tts.setSpeechRate(1.0f);
            ready = true;
            Diag.info("MAP", "voice ready: " + (tts.getVoice() == null ? "default voice" : tts.getVoice().getName()) + (offline ? " (on the tablet)" : " (needs a connection)"));
            if (pending != null) { String p = pending; pending = null; say(p); }
        } catch (RuntimeException e) {
            failed = true;
            note = "Text-to-speech could not be set up, so turns are shown but not spoken.";
            Diag.warn("MAP", "voice setup: " + e);
        }
    }

    /** Says a sentence now, in place of whatever was being said (a newer direction matters more than the end of an older one). */
    void say(String text) {
        if (text == null || text.isEmpty()) return;
        if (butler() && ButlerEngine.get(ctx).say(text, ButlerStore.speaker(ctx), ButlerStore.speed(ctx))) return;
        if (failed) return;
        if (!ready) { pending = text; start(); return; }
        try {
            Bundle b = new Bundle();
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, b, "nav" + (++seq));
        } catch (RuntimeException e) {
            Diag.warn("MAP", "voice: " + e);
        }
    }

    void hush() {
        pending = null;
        ButlerEngine b = ButlerEngine.peek();
        if (b != null) b.hush();
        if (tts != null && ready) try { tts.stop(); } catch (RuntimeException ignored) { }
    }

    void shutdown() {
        if (tts == null) return;
        try { tts.stop(); tts.shutdown(); } catch (RuntimeException ignored) { }
        tts = null;
        ready = false;
    }
}
