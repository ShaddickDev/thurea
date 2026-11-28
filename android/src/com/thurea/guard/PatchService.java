package com.thurea.guard;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import java.io.File;

/**
 * Patching Twitch takes a few minutes: a foreground service, so Android doesn't stop it halfway.
 * (As device owner Thurea may start one from the background, e.g. from the daily check.)
 */
public class PatchService extends Service {
    /** bundle: a Twitch bundle to use, or null to fetch the version the patches support. */
    static void start(Context c, File bundle) {
        Intent i = new Intent(c, PatchService.class);
        if (bundle != null) i.putExtra("bundle", bundle.getPath());
        c.startForegroundService(i);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("patching", "Patching apps", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 60, new Intent(this, PageActivity.class).putExtra("page", PageActivity.PINS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "patching").setSmallIcon(R.drawable.thurea_small)
            .setContentTitle("Patching Twitch").setContentText("Ad-free Twitch is being made on this phone")
            .setContentIntent(open).setOngoing(true).setProgress(0, 0, true).build();
        startForeground(60, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        String b = i == null ? null : i.getStringExtra("bundle");
        Context app = getApplicationContext();
        new Thread(() -> {
            try { Patcher.runNow(app, b == null ? null : new File(b)); }
            finally { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(id); }
        }, "thurea-patcher").start();
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
