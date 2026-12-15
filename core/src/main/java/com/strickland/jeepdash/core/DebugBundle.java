package com.strickland.jeepdash.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The "Debug bundle": one zip with everything needed to look into a problem from afar: the link log, the trace, the last crash,
 * the performance log and the device info. Parts that are not there are left out and named in "contents.txt". Nothing about the
 * dongle's address goes in (the link log never carries it).
 */
public final class DebugBundle {
    private final Map<String, byte[]> parts = new LinkedHashMap<>();
    private final StringBuilder missing = new StringBuilder();

    public DebugBundle add(String name, String text) {
        if (text == null || text.isEmpty()) { missing.append("left out (nothing yet): ").append(name).append('\n'); return this; }
        parts.put(name, text.getBytes(StandardCharsets.UTF_8));
        return this;
    }

    public int parts() { return parts.size(); }

    public String contents() {
        StringBuilder sb = new StringBuilder("Jeep Dash debug bundle\n");
        for (Map.Entry<String, byte[]> e : parts.entrySet()) sb.append(e.getKey()).append("  ").append(e.getValue().length).append(" bytes\n");
        return sb.append(missing).toString();
    }

    public byte[] zip() throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bo)) {
            put(z, "contents.txt", contents().getBytes(StandardCharsets.UTF_8));
            for (Map.Entry<String, byte[]> e : parts.entrySet()) put(z, e.getKey(), e.getValue());
        }
        return bo.toByteArray();
    }

    private static void put(ZipOutputStream z, String name, byte[] data) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(data);
        z.closeEntry();
    }

    /** "Jeep jeepdash-debug-20261215-093000.zip". */
    public static String fileName(Vehicle v, String stamp) { return LogNames.named(v, "jeepdash-debug-" + stamp + ".zip"); }
}
