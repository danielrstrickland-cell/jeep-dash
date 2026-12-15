package com.strickland.jeepdash;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/**
 * How the Jeep's own warnings (overheat guard, transmission temperature, charging check) reach the driver: a long
 * message on the dash, and a notification as well when the dash is not in front. The core classes decide when;
 * this only shows it. Safe to call from any thread.
 */
final class JeepAlerts {
    private static final String CHANNEL = "jeepwatch";
    private static int nextId = 90;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());

    JeepAlerts(Context context) { this.context = context; }

    void raise(String message, boolean dashInFront) {
        main.post(() -> Toast.makeText(context, message, Toast.LENGTH_LONG).show());
        if (dashInFront) return;
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) return;
        try {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Jeep warnings", NotificationManager.IMPORTANCE_HIGH));
            Intent open = new Intent(context, DashActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(context, 9, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_warning)
                    .setContentTitle("Jeep Dash: warning")
                    .setContentText(message)
                    .setStyle(new Notification.BigTextStyle().bigText(message))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build();
            nm.notify(nextId = 90 + (nextId - 89) % 10, n);       // a few ids, so a second warning does not replace the first
        } catch (RuntimeException ignored) {
            // notifications not allowed
        }
    }
}
