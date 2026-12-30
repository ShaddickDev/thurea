package com.thurea.guard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;

/**
 * Notices a new or changed app, and a new network, the moment it happens. Android only tells a
 * running app about these, so the helper and the household service both start it (once per
 * process); without either, the 15-minute job catches up.
 */
final class Watch {
    private static boolean on;

    static synchronized void start(Context any) {
        if (on) return;
        Context c = any.getApplicationContext();
        IntentFilter f = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REPLACED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);      // an app can switch on another name or icon later
        f.addDataScheme("package");
        c.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) {
                String pkg = i.getData() == null ? null : i.getData().getSchemeSpecificPart();
                if (pkg == null || pkg.equals(c.getPackageName())) return;
                PendingResult done = goAsync();
                new Thread(() -> {
                    // The app itself first: the full pass can wait on the network.
                    try { Policy.checkApp(c, pkg); } catch (Throwable ignored) {}
                    finally { done.finish(); }
                    if (Intent.ACTION_PACKAGE_CHANGED.equals(i.getAction())) return;
                    // Then what a new app means for the rest (a child's new app waits for a parent).
                    ReapplyJob.soon(c);
                    try { Policy.local(c); } catch (Throwable ignored) {}
                }).start();
            }
        }, f);
        // The family DNS lock was let go on a network that blocks it: try again on the next one.
        try {
            c.getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { if (Policy.dnsUnlocked(c)) ReapplyJob.soon(c); }
            });
        } catch (Exception ignored) {}
        on = true;
    }
}
