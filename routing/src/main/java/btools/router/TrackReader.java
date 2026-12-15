package btools.router;

/**
 * Reads the parts of a found track that BRouter keeps package-private: the voice hints (where, which command, which roundabout
 * exit) and the tags of the way each track point was reached by. This class sits in BRouter's package for that reason only; it is
 * Jeep Dash code, not part of BRouter, and changes nothing there.
 */
public final class TrackReader {
    private TrackReader() { }

    /** One row per voice hint, in track order: {track point index, command number as BRouter's JSON output gives it, roundabout exit}. */
    public static int[][] hints(OsmTrack t) {
        if (t == null || t.voiceHints == null) return new int[0][];
        int mode = t.voiceHints.turnInstructionMode;
        int n = t.voiceHints.list.size();
        int[][] out = new int[n][];
        for (int i = 0; i < n; i++) {
            VoiceHint h = t.voiceHints.list.get(i);
            int cmd;
            try {
                cmd = h.getJsonCommandIndex(mode);
            } catch (IllegalArgumentException e) {
                cmd = 0;                    // the end marker and anything this version does not number
            }
            out[i] = new int[]{h.indexInTrack, cmd, h.getExitNumber()};
        }
        return out;
    }

    /** The OpenStreetMap tags of the way leading to a track point ("highway=residential surface=asphalt"), or null. */
    public static String wayTags(OsmPathElement e) {
        return e == null || e.message == null ? null : e.message.wayKeyValues;
    }

    /** The tags of the junction node a track point is ("highway=traffic_signals"), or null when that node carries none the profile's tag table knows. */
    public static String nodeTags(OsmPathElement e) {
        return e == null || e.message == null ? null : e.message.nodeKeyValues;
    }
}
