package com.strickland.jeepdash;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Saved pictures of the dash faces for the face picker: when a face is left, a small copy of what it was showing is kept, so
 * the picker only ever shows images and nothing is drawn live. The picture is a third of the screen's size.
 */
final class FacePreviews {
    private FacePreviews() { }

    /** The file key of a face: dash looks are kept per vehicle, the two pages are shared. */
    static String keyFor(String face) {
        return face.startsWith("page_") ? face : com.strickland.jeepdash.core.Catalog.vehicle().key("look") + "_" + face;
    }

    private static File file(Context c, String key) {
        File dir = new File(c.getFilesDir(), "face_previews");
        dir.mkdirs();
        return new File(dir, key.replaceAll("[^A-Za-z0-9_]", "_") + ".png");
    }

    /** Keeps what the view shows now (skipped while it has no size). Never throws; a failed save just leaves the old picture. */
    static void save(Context c, String key, View v) {
        try {
            int w = v.getWidth(), h = v.getHeight();
            if (w < 90 || h < 90) return;
            float s = 1f / 3f;
            Bitmap b = Bitmap.createBitmap(Math.round(w * s), Math.round(h * s), Bitmap.Config.RGB_565);
            Canvas cv = new Canvas(b);
            cv.scale(s, s);
            v.draw(cv);
            File f = file(c, key), tmp = new File(f.getPath() + ".tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) { b.compress(Bitmap.CompressFormat.PNG, 90, o); }
            if (!tmp.renameTo(f)) tmp.delete();
            b.recycle();
        } catch (Exception | OutOfMemoryError e) {
            Diag.info("FACES", "preview not saved for " + key + ": " + e);
        }
    }

    /** The saved picture, or null when this face was never left yet. */
    static Bitmap load(Context c, String key) {
        File f = file(c, key);
        return f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
    }
}
