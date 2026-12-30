package com.thurea.guard;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import java.io.File;

/**
 * Patching takes a few minutes: a foreground service, so Android doesn't stop it halfway.
 * (As device owner Thurea may start one from the background, e.g. from the daily check.)
 * Twitch (Patcher) and the YouTube apps (Morphe) take turns: one patcher runs at a time.
 */
public class PatchService extends Service {
    /** bundle: a Twitch bundle to use, or null to fetch the version the patches support. */
    static void start(Context c, File bundle) {
        Intent i = new Intent(c, PatchService.class);
        if (bundle != null) i.putExtra("bundle", bundle.getPath());
        go(c, i, "twitch");
    }

    /** apps: "youtube" and/or "music"; apk: an APK to use (one app only), or null to fetch it. */
    static void startMorphe(Context c, String[] apps, File apk) {
        Intent i = new Intent(c, PatchService.class).putExtra("morphe", apps);
        if (apk != null) i.putExtra("bundle", apk.getPath());
        go(c, i, apps);
    }

    private static void go(Context c, Intent i, String... apps) {
        Progress.queue(apps);
        try { c.startForegroundService(i); }
        catch (RuntimeException e) { Progress.unqueue(apps); throw e; }
    }

    private static final Object TURN = new Object();
    private static int jobs;        // started and not finished; the notification stays until 0

    @Override public int onStartCommand(Intent i, int flags, int id) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("patching", "Patching apps", NotificationManager.IMPORTANCE_LOW));
        startForeground(60, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        h.removeCallbacks(tick);
        h.postDelayed(tick, 1000);
        String b = i == null ? null : i.getStringExtra("bundle");
        String[] morphe = i == null ? null : i.getStringArrayExtra("morphe");
        Context app = getApplicationContext();
        synchronized (PatchService.class) { jobs++; }
        new Thread(() -> {
            try {
                synchronized (TURN) {
                    if (morphe != null) Morphe.runNow(app, morphe, b == null ? null : new File(b));
                    else Patcher.runNow(app, b == null ? null : new File(b));
                }
            }
            finally {
                Progress.unqueue(morphe != null ? morphe : new String[]{ "twitch" });
                final boolean last;
                synchronized (PatchService.class) { last = --jobs == 0; }
                // On the main thread, like tick: so it can't put the notification back after this.
                h.post(() -> {
                    if (last) { h.removeCallbacks(tick); stopForeground(STOP_FOREGROUND_REMOVE); }
                    stopSelf(id);
                });
            }
        }, "thurea-patcher").start();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() { h.removeCallbacks(tick); super.onDestroy(); }

    // ── The notification: which app, which step, how far ──

    private final Handler h = new Handler(Looper.getMainLooper());
    private String shown = "";
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            boolean working;
            synchronized (PatchService.class) { working = jobs > 0; }
            if (!working) return;
            Progress.Now p = Progress.now();
            String s = p.app + "/" + p.step + "/" + p.percent;
            if (!s.equals(shown)) { shown = s; getSystemService(NotificationManager.class).notify(60, notification()); }
            h.postDelayed(this, 1000);
        }
    };

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 60, new Intent(this, PageActivity.class).putExtra("page", PageActivity.PINS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
        Progress.Now p = Progress.now();
        String title = p.app == null ? "Updating apps" : (Builds.ours(this, p.app) ? "Updating " : "Making ad-free ") + Pins.label(p.app);
        return new Notification.Builder(this, "patching").setSmallIcon(R.drawable.thurea_small)
            .setContentTitle(title).setContentText(p.step.isEmpty() ? "Getting started" : p.step)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setProgress(100, p.percent, p.app == null || p.step.isEmpty()).build();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
