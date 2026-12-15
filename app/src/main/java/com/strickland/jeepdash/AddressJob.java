package com.strickland.jeepdash;

import android.content.Context;

import com.strickland.jeepdash.core.AddressSources;
import com.strickland.jeepdash.core.AddressSources.County;
import com.strickland.jeepdash.core.DownloadJob;
import com.strickland.jeepdash.core.MapDl;

/**
 * One county's address pack (Palm Beach County or St. Lucie County) as a job of the shared download service, on its own lane ("Address
 * data"): Census TIGER/Line ranges, then the county's address points; Wi-Fi only by default; resumes from the stored page offset. Progress,
 * megabytes and a failure with its reason show in the Downloads screen, and every event goes to the MAPDL log.
 */
final class AddressJob implements DownloadJob {
    static final String KIND = "addr";

    private final Context ctx;
    private final County county;
    private final boolean wifiOnly;
    private long bytes;
    private String status = "";

    AddressJob(Context c, County county, boolean wifiOnly) { ctx = c.getApplicationContext(); this.county = county; this.wifiOnly = wifiOnly; }

    /** Teaches the download service to rebuild address jobs from its saved queue (call once from Application.onCreate). */
    static void register() {
        DownloadService.register(KIND, (c, e) -> {
            County cty = AddressSources.county(e.id);
            return cty == null ? null : new AddressJob(c.getApplicationContext(), cty, e.wifiOnly);
        });
    }

    static void enqueue(Context c, County cty, boolean wifiOnly) {
        Diag.info(MapDl.LOG_TAG, MapDl.ev(cty.name, null, "queued", "address pack, wifiOnly=" + wifiOnly));
        DownloadService.enqueue(c, KIND, cty.id, cty.title(), wifiOnly);
    }

    @Override public String id() { return county.id; }

    @Override public String title() { return county.title(); }

    @Override public boolean wifiOnly() { return wifiOnly; }

    @Override public void save() { /* the place is kept in address.db as it goes */ }

    @Override public long bytesDone() { return bytes; }

    @Override public String statusLine(Step st) { return status.isEmpty() ? null : status; }

    @Override
    public Step runStep(Control c) throws Exception {
        if (MapKit.freeBytes(ctx) < MIN_FREE) throw new Failed("Stopped: less than 1 GB free on this tablet. Delete something, then tap Resume.", true);
        AddressPack.Result r = AddressPack.step(ctx, county, wifiOnly, c::cancelled, 15_000);
        bytes = r.bytes;
        if (!r.error.isEmpty()) {
            Diag.warn(MapDl.LOG_TAG, MapDl.ev(county.name, null, "fail", r.error));
            throw new Failed(r.error);
        }
        if (r.done) {
            status = county.name + ": " + AddressPack.summary(ctx, county);
            return Step.finished(1000, 1000);
        }
        status = county.shortName + " addresses · " + r.detail;
        return Step.progress((int) Math.round(r.frac * 1000), 1000, r.detail);
    }

    private static final long MIN_FREE = com.strickland.jeepdash.core.MapLimits.MIN_FREE_BYTES;
}
