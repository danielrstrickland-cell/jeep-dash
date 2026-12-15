package com.strickland.jeepdash;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import com.strickland.jeepdash.core.Spot;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Saved spots on the tablet: one JSON file (files/map/spots.json) plus a copy of each spot's photo (files/map/spots/). Works with no connection. Main thread. */
final class SpotStore {
    private final Context ctx;
    private final File file;
    private final List<Spot> spots = new ArrayList<>();

    SpotStore(Context c) {
        ctx = c.getApplicationContext();
        file = new File(MapKit.dir(ctx, "."), "spots.json");
        load();
    }

    List<Spot> list() { return spots; }

    Spot find(String id) {
        for (Spot s : spots) if (s.id.equals(id)) return s;
        return null;
    }

    private void load() {
        spots.clear();
        if (!file.isFile()) return;
        try (InputStream in = new java.io.FileInputStream(file)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            JSONArray a = new JSONArray(new String(o.toByteArray(), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject j = a.getJSONObject(i);
                Spot s = new Spot(j.getString("id"), j.optString("name", ""), j.getDouble("lat"), j.getDouble("lon"));
                s.note = j.optString("note", "");
                s.category = Spot.Category.of(j.optString("cat", "OTHER"));
                s.photo = j.has("photo") && !j.isNull("photo") ? j.getString("photo") : null;
                s.timeMs = j.optLong("t", 0);
                spots.add(s);
            }
        } catch (IOException | JSONException | RuntimeException e) {
            Diag.warn("MAP", "could not read the saved spots: " + e);
        }
    }

    /** Writes the file (a temp file, then a rename, so a crash cannot leave half a list). */
    boolean save() {
        try {
            JSONArray a = new JSONArray();
            for (Spot s : spots) {
                JSONObject j = new JSONObject();
                j.put("id", s.id).put("name", s.name == null ? "" : s.name).put("note", s.note == null ? "" : s.note).put("cat", s.category.name())
                        .put("lat", s.lat).put("lon", s.lon).put("t", s.timeMs);
                if (s.photo != null) j.put("photo", s.photo);
                a.put(j);
            }
            File tmp = new File(file.getPath() + ".tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) {
                o.write(a.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(file)) throw new IOException("rename failed");
            return true;
        } catch (IOException | JSONException e) {
            Diag.warn("MAP", "could not save the spots: " + e);
            return false;
        }
    }

    Spot create(double lat, double lon) {
        Spot s = new Spot("s" + System.currentTimeMillis() + "-" + spots.size(), "", lat, lon);
        s.timeMs = System.currentTimeMillis();
        return s;
    }

    /** Adds a new spot or replaces the one with the same id. */
    boolean put(Spot s) {
        for (int i = 0; i < spots.size(); i++) if (spots.get(i).id.equals(s.id)) { spots.set(i, s); return save(); }
        spots.add(s);
        return save();
    }

    boolean delete(Spot s) {
        spots.remove(s);
        if (s.photo != null) //noinspection ResultOfMethodCallIgnored
            photoFile(s.photo).delete();
        return save();
    }

    File photoFile(String name) { return new File(MapKit.dir(ctx, "spots"), name); }

    /** Copies a picked or captured photo into the app's storage (scaled to at most 1600 px a side) and returns its file name, or null. */
    String copyPhoto(Uri from, String spotId) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = ctx.getContentResolver().openInputStream(from)) {
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, o);
            }
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / sample > 3200) sample *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            Bitmap bmp;
            try (InputStream in = ctx.getContentResolver().openInputStream(from)) {
                if (in == null) return null;
                bmp = BitmapFactory.decodeStream(in, null, d);
            }
            if (bmp == null) return null;
            int big = Math.max(bmp.getWidth(), bmp.getHeight());
            if (big > 1600) {
                float f = 1600f / big;
                bmp = Bitmap.createScaledBitmap(bmp, Math.round(bmp.getWidth() * f), Math.round(bmp.getHeight() * f), true);
            }
            String name = spotId + "-" + System.currentTimeMillis() + ".jpg";
            try (FileOutputStream out = new FileOutputStream(photoFile(name))) {
                bmp.compress(Bitmap.CompressFormat.JPEG, 86, out);
            }
            return name;
        } catch (IOException | RuntimeException e) {
            Diag.warn("MAP", "could not copy the photo: " + e);
            return null;
        }
    }
}
