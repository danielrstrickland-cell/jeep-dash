package com.strickland.jeepdash;

import android.content.Context;

import com.strickland.jeepdash.core.AddressSearch;
import com.strickland.jeepdash.core.AddressSources;
import com.strickland.jeepdash.core.MapLimits;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * The one online address lookup: the US Census Geocoder (public domain, no key), asked only when the map search had no offline match for a
 * typed street address and the tablet has a connection. The only thing sent is the typed address text (and the app's user agent); no
 * position, no other service. Call from a background thread.
 */
final class CensusNet {
    private CensusNet() { }

    static List<AddressSearch.Hit> lookup(Context c, String typed) {
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(AddressSources.censusUrl(typed)).openConnection();
            h.setConnectTimeout(8000);
            h.setReadTimeout(12000);
            h.setRequestProperty("User-Agent", MapLimits.userAgent(MapKit.versionName(c)));
            h.setRequestProperty("Accept", "application/json");
            int code = h.getResponseCode();
            if (code != 200) {
                Diag.warn("MAP", "Census geocoder said " + code);
                return new ArrayList<>();
            }
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int r;
                while ((r = in.read(b)) > 0 && o.size() < 1_000_000) o.write(b, 0, r);
                List<AddressSearch.Hit> hits = AddressSources.parseCensus(o.toString("UTF-8"));
                Diag.info("MAP", "Census geocoder: " + hits.size() + " match(es)");
                return hits;
            }
        } catch (java.io.IOException | RuntimeException e) {
            Diag.warn("MAP", "Census geocoder failed: " + e);
            return new ArrayList<>();
        } finally {
            if (h != null) h.disconnect();
        }
    }
}
