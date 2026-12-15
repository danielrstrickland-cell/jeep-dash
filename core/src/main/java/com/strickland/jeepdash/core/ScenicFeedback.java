package com.strickland.jeepdash.core;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Dan's thumbs up and down after a drive, per saved drive and per road name, kept as plain text ("D|id|2" and "R|road name|-1" per line)
 * and used to nudge the score of the next candidates. Each key's total stays between -3 and +3 so one bad day cannot bury a road for good.
 */
public final class ScenicFeedback {
    public static final int LIMIT = 3;
    public static final double DRIVE_POINTS = 6, ROAD_POINTS = 2, ROAD_CAP = 10;

    private final Map<String, Integer> votes = new LinkedHashMap<>();

    private static String key(char kind, String name) {
        String n = name == null ? "" : name.replace('|', ' ').replace('\n', ' ').replace('\r', ' ').trim().toLowerCase(java.util.Locale.US);
        return kind + "|" + n;
    }

    public static ScenicFeedback parse(String text) {
        ScenicFeedback f = new ScenicFeedback();
        if (text == null) return f;
        for (String line : text.split("\n")) {
            String[] p = line.split("\\|");
            if (p.length != 3 || p[0].length() != 1 || (p[0].charAt(0) != 'D' && p[0].charAt(0) != 'R') || p[1].isEmpty()) continue;
            try {
                f.votes.put(p[0] + "|" + p[1], Math.max(-LIMIT, Math.min(LIMIT, Integer.parseInt(p[2].trim()))));
            } catch (NumberFormatException ignored) {
                // skip a damaged line
            }
        }
        return f;
    }

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : votes.entrySet()) if (e.getValue() != 0) sb.append(e.getKey()).append('|').append(e.getValue()).append('\n');
        return sb.toString();
    }

    private void add(String k, int dir) {
        if (k.length() <= 2) return;
        int v = Math.max(-LIMIT, Math.min(LIMIT, votes.getOrDefault(k, 0) + dir));
        votes.put(k, v);
    }

    /** dir is +1 for thumbs up, -1 for thumbs down. */
    public void voteDrive(String driveId, int dir) { add(key('D', driveId), Integer.signum(dir)); }
    public void voteRoad(String name, int dir) { add(key('R', name), Integer.signum(dir)); }

    public int driveVote(String driveId) { return votes.getOrDefault(key('D', driveId), 0); }
    public int roadVote(String name) { return votes.getOrDefault(key('R', name), 0); }

    /** Score nudge for a candidate that uses these saved drives and drives on these roads. */
    public double nudge(Collection<String> driveIds, Collection<String> roadNames) {
        double s = 0;
        if (driveIds != null) for (String d : driveIds) s += driveVote(d) * DRIVE_POINTS;
        double r = 0;
        if (roadNames != null) for (String n : roadNames) r += roadVote(n) * ROAD_POINTS;
        return s + Math.max(-ROAD_CAP, Math.min(ROAD_CAP, r));
    }

    public boolean isEmpty() { return votes.isEmpty(); }
}
