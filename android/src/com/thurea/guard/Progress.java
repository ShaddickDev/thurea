package com.thurea.guard;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * How far the patching job is, for the Pinned apps screen and the notification: which app, which
 * step, how much of it. Kept in memory only: if Thurea stops, so has the job.
 */
final class Progress {
    /** One moment of the job. `app` is null when nothing is being patched. */
    static final class Now {
        final String app, step; final int percent; final long done, total;
        Now(String app, String step, int percent, long done, long total) { this.app = app; this.step = step; this.percent = percent; this.done = done; this.total = total; }
    }

    private static final Now NOTHING = new Now(null, "", 0, 0, 0);
    private static volatile Now now = NOTHING;
    private static final Set<String> queued = new LinkedHashSet<>();
    private static int from, to;        // the percentages this step spans

    static Now now() { return now; }

    static boolean running(String app) { return app.equals(now.app); }

    static synchronized void queue(String... apps) { for (String a : apps) if (!running(a)) queued.add(a); }

    static synchronized boolean queued(String app) { return queued.contains(app); }

    static synchronized void unqueue(String... apps) { for (String a : apps) queued.remove(a); }

    static synchronized void begin(String app) { queued.remove(app); from = to = 0; now = new Now(app, "", 0, 0, 0); }

    static synchronized void end() { now = NOTHING; }

    /** The next step, which takes the job from `a` to `b` percent. Never goes back: a second try starts where the first got to. */
    static synchronized void step(String text, int a, int b) {
        if (now.app == null) return;
        from = Math.max(a, now.percent); to = Math.max(b, from);
        now = new Now(now.app, text, from, 0, 0);
    }

    /** This step is `part` (0 to 1) done. */
    static synchronized void part(double part) { set(part, 0, 0); }

    /** This step has downloaded `done` of `total` bytes (`total` below 1: unknown). */
    static synchronized void bytes(long done, long total) { set(total > 0 ? (double) done / total : 0, done, Math.max(0, total)); }

    private static void set(double part, long done, long total) {
        if (now.app == null) return;
        int p = from + (int) ((to - from) * Math.max(0, Math.min(1, part)));
        now = new Now(now.app, now.step, Math.max(now.percent, p), done, total);
    }

    private Progress() {}
}
