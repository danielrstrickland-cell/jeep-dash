package com.strickland.jeepdash;

import android.content.Context;

import com.strickland.jeepdash.core.AlertPins;
import com.strickland.jeepdash.core.OffRoad;
import com.strickland.jeepdash.core.TrailNotes;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * The owner's own off-road data, all plain text files in files/map/offroad (no network, survives restarts): the truck pin, trail difficulty notes,
 * alert pins with their report times, and the trip lines worked out from drive logs (name TAB summary). Small files, written whole.
 */
final class OffRoadStore {
    private final File dir;

    OffRoadStore(Context c) { dir = MapKit.dir(c.getApplicationContext(), "offroad"); }

    private String read(String name) {
        File f = new File(dir, name);
        if (!f.isFile()) return "";
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Diag.warn("MAP", "off-road file " + name + " not read: " + e);
            return "";
        }
    }

    private void write(String name, String text) {
        try {
            File tmp = new File(dir, name + ".tmp");
            Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), new File(dir, name).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Diag.warn("MAP", "off-road file " + name + " not saved: " + e);
        }
    }

    synchronized OffRoad.Pin truck() {
        List<OffRoad.Pin> l = OffRoad.decodePins(read("truck.txt"));
        return l.isEmpty() ? null : l.get(0);
    }

    synchronized void setTruck(OffRoad.Pin p) { write("truck.txt", p == null ? "" : OffRoad.encodePin(p) + "\n"); }

    synchronized List<TrailNotes.Note> notes() { return TrailNotes.decodeAll(read("notes.txt")); }

    synchronized void saveNotes(List<TrailNotes.Note> n) { write("notes.txt", TrailNotes.encodeAll(n)); }

    synchronized List<AlertPins.Spot> alerts() { return AlertPins.decode(read("alerts.txt")); }

    synchronized void saveAlerts(List<AlertPins.Spot> a) { write("alerts.txt", AlertPins.encode(a)); }

    /** Trip lines already worked out: log name to its saved summary text (tab separated: miles, millis, stops, gallons or empty, mpg or empty, text). */
    synchronized java.util.Map<String, String> trips() {
        java.util.Map<String, String> m = new java.util.HashMap<>();
        for (String l : read("trips.txt").split("\n")) {
            int t = l.indexOf('\t');
            if (t > 0) m.put(l.substring(0, t), l.substring(t + 1));
        }
        return m;
    }

    synchronized void putTrip(String logName, String line) {
        java.util.Map<String, String> m = trips();
        m.put(logName, line.replace('\n', ' '));
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : m.entrySet()) sb.append(e.getKey().replace('\t', ' ')).append('\t').append(e.getValue()).append('\n');
        write("trips.txt", sb.toString());
    }

    static String newId() { return Long.toString(System.currentTimeMillis(), 36) + Integer.toString((int) (Math.random() * 1296), 36); }
}
