package com.thurea.guard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Re-applies everything after a restart or an update of Thurea. */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        ReapplyJob.schedule(context);
        MeshService.start(context);
        // Android gives a receiver seconds and the full pass can wait on the network: everything that
        // doesn't need the network happens now, the rest in the job.
        ReapplyJob.soon(context);
        PendingResult done = goAsync();
        new Thread(() -> { try { Policy.local(context); } catch (Throwable ignored) {} finally { done.finish(); } }).start();
    }
}
