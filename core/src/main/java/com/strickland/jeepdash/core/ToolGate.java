package com.strickland.jeepdash.core;

import java.util.Locale;

/**
 * The lock on the engine tools. It opens only when "Check computer matches backup" matched every byte, and is voided at
 * key-off or when the link goes away, so the tools can only be used in the key cycle in which the backup was checked. The
 * time of the pass is kept (wall clock) for the screen and the log.
 */
public final class ToolGate {
    private long passedAtMs = -1;
    private String voided = "The backup check has not passed yet.";

    public synchronized void pass(long wallMs) { passedAtMs = wallMs; voided = null; }

    /** Closes the gate for the given plain reason. */
    public synchronized void close(String why) {
        if (passedAtMs >= 0 || voided == null) voided = why;
        passedAtMs = -1;
    }

    public synchronized boolean open() { return passedAtMs >= 0; }

    /** Wall-clock time of the pass, or -1. */
    public synchronized long passedAt() { return passedAtMs; }

    /** Why it is shut, or null when open. */
    public synchronized String why() { return passedAtMs >= 0 ? null : voided; }

    public synchronized String text() {
        return open() ? String.format(Locale.US, "Backup check passed at %tT this key-on", passedAtMs) : why();
    }
}
