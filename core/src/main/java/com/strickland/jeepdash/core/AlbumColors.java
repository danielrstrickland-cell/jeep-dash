package com.strickland.jeepdash.core;

/**
 * The visualizer's "Album" colour profile: low, middle, high and accent taken from a song's cover. Works on a
 * small copy of the picture, once per song. A cover with hardly any colour (black and white) gives null, and the
 * visualizer keeps its usual colours.
 */
public final class AlbumColors {
    private AlbumColors() { }

    private static final int BINS = 24;
    /** Below this share of colourful pixels a cover counts as black and white. */
    private static final float MIN_COLORFUL = 0.02f;

    /** @param pixels ARGB pixels of the cover, any size (a few thousand is plenty) */
    public static int[] pick(int[] pixels) {
        if (pixels == null || pixels.length == 0) return null;
        float[] weight = new float[BINS], sumSin = new float[BINS], sumCos = new float[BINS],
                sumSat = new float[BINS];
        float[] hsv = new float[3];
        int colorful = 0;
        for (int p : pixels) {
            if ((p >>> 24) < 128) continue;
            hsv(p, hsv);
            if (hsv[1] < 0.25f || hsv[2] < 0.18f) continue;              // greys and near-black have no useful hue
            colorful++;
            int b = Math.min(BINS - 1, (int) (hsv[0] / (360f / BINS)));
            float w = hsv[1] * hsv[2];
            double rad = Math.toRadians(hsv[0]);
            weight[b] += w;
            sumSin[b] += w * (float) Math.sin(rad);
            sumCos[b] += w * (float) Math.cos(rad);
            sumSat[b] += w * hsv[1];
        }
        if (colorful < pixels.length * MIN_COLORFUL) return null;

        // the strongest hue, then up to two more that are clearly different and not just specks
        int[] found = new int[3];
        int n = 0;
        while (n < 3) {
            int best = -1;
            for (int b = 0; b < BINS; b++) {
                boolean near = false;
                for (int k = 0; k < n; k++) {
                    int d = Math.abs(b - found[k]);
                    if (Math.min(d, BINS - d) < 3) near = true;          // within 45 degrees of one already taken
                }
                if (!near && weight[b] > 0 && (best < 0 || weight[b] > weight[best])) best = b;
            }
            if (best < 0 || (n > 0 && weight[best] < weight[found[0]] * 0.08f)) break;
            found[n++] = best;
        }
        float[] hue = new float[n], sat = new float[n];
        for (int k = 0; k < n; k++) {
            int b = found[k];
            hue[k] = (float) Math.toDegrees(Math.atan2(sumSin[b], sumCos[b]));
            sat[k] = sumSat[b] / weight[b];
        }

        // brightened so the bars read on black, however dark the cover is
        float h0 = hue[0], s0 = clamp(sat[0], 0.65f, 1f);
        float h1 = n > 1 ? hue[1] : h0 + 25, s1 = n > 1 ? clamp(sat[1], 0.6f, 1f) : s0 * 0.85f;
        float h2 = n > 2 ? hue[2] : h1 + 20, s2 = n > 2 ? clamp(sat[2], 0.45f, 0.9f) : 0.4f;
        return new int[]{argb(h0, s0, 0.85f), argb(h1, s1, 1f), argb(h2, s2, 1f), argb(h2, 0.15f, 1f)};
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    static void hsv(int argb, float[] out) {
        float r = ((argb >> 16) & 0xff) / 255f, g = ((argb >> 8) & 0xff) / 255f, b = (argb & 0xff) / 255f;
        float max = Math.max(r, Math.max(g, b)), d = max - Math.min(r, Math.min(g, b));
        float h = 0;
        if (d > 0) {
            if (max == r) h = 60 * ((g - b) / d);
            else if (max == g) h = 60 * ((b - r) / d + 2);
            else h = 60 * ((r - g) / d + 4);
        }
        out[0] = h < 0 ? h + 360 : h;
        out[1] = max <= 0 ? 0 : d / max;
        out[2] = max;
    }

    static int argb(float h, float s, float v) {
        h = ((h % 360) + 360) % 360;
        float c = v * s, x = c * (1 - Math.abs(h / 60 % 2 - 1)), m = v - c, r, g, b;
        switch ((int) (h / 60)) {
            case 0: r = c; g = x; b = 0; break;
            case 1: r = x; g = c; b = 0; break;
            case 2: r = 0; g = c; b = x; break;
            case 3: r = 0; g = x; b = c; break;
            case 4: r = x; g = 0; b = c; break;
            default: r = c; g = 0; b = x; break;
        }
        return 0xFF000000 | Math.round((r + m) * 255) << 16 | Math.round((g + m) * 255) << 8 | Math.round((b + m) * 255);
    }
}
