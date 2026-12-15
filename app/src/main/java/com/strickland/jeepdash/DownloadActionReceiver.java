package com.strickland.jeepdash;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * The Pause, Resume and Stop buttons of the download notification. They are broadcasts, not service starts: Pause and Stop work
 * whether or not the service is alive (a started-for-nothing service used to flash its notification and could be refused in the
 * background), the queue and every job's place are kept, and Resume starts the service from here (a notification button is one of the
 * few things Android lets start a data-sync service from the background).
 */
public final class DownloadActionReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String a = i == null ? null : i.getAction();
        if (a == null) return;
        Diag.info(DownloadService.LOG, "notification button | " + a.substring(a.lastIndexOf('.') + 1));
        if (DownloadService.ACTION_PAUSE.equals(a)) DownloadService.pause(c);
        else if (DownloadService.ACTION_STOP.equals(a)) DownloadService.stop(c);
        else if (DownloadService.ACTION_RESUME.equals(a)) DownloadService.resume(c);
    }
}
