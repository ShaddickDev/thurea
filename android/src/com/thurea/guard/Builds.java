package com.thurea.guard;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Build;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Keeps the apps Thurea patches on the phone (YouTube and YouTube Music with Morphe, Twitch with
 * ReVanced) up to date with nobody stepping in: when to patch, which patches and patcher to try,
 * what to remember about what worked, and what to do about a build that doesn't. Morphe and
 * Patcher do the patching itself; Pins installs. The decisions are in Rust (upkeep.rs).
 *
 * An update is meant to go unnoticed: it starts by itself only on Wi-Fi and with enough battery
 * (hold), and a finished build waits (ready) until the app isn't on screen or playing (inUse).
 *
 * What is remembered, in each patcher's own prefs:
 * - good.patches / good.manager: the last pair that made a build Android installed here;
 * - <app>.skip: a patches release whose build kept crashing (or that you went back from);
 * - newest: the newest patches release seen; hold: why an update that's due hasn't started;
 * - <app>.ready.*: a finished build that waits to be installed (its file: readyFile);
 * - <app>.failed.*: the newest release that didn't work, when, how often and with which Thurea.
 */
final class Builds {
    /** Patches or a patcher that didn't work (not the network, the storage or the download): worth trying others. */
    static final class Broken extends Exception {
        Broken(Throwable t) { super(why(t), t); }
    }

    /** One try: patch, sign and hand over to Pins, with these patches and the patcher from this Manager. */
    interface Try { void with(String patches, String manager) throws Exception; }

    private static boolean twitch(String app) { return "twitch".equals(app); }

    static SharedPreferences prefs(Context c, String app) { return twitch(app) ? Patcher.prefs(c) : Morphe.prefs(c); }

    /** The patched app's package. */
    static String pkg(String app) { return twitch(app) ? Patcher.TWITCH : Morphe.patched(app); }

    private static String by(String app) { return twitch(app) ? "ReVanced" : "Morphe"; }

    /** The next step of the job: `text` for the screen and the notification; it spans `a` to `b` percent. */
    static void step(Context c, String app, String text, int a, int b) {
        status(c, app, text + "…");
        Progress.step(text, a, b);
    }

    static String status(Context c, String app) { return twitch(app) ? Patcher.status(c) : Morphe.status(c, app); }

    static void status(Context c, String app, String s) { if (twitch(app)) Patcher.status(c, s); else Morphe.status(c, app, s); }

    static String why(Throwable t) { return t.getMessage() == null ? t.toString() : t.getMessage(); }

    /** Is the pinned `app` one Thurea patched on this phone? */
    static boolean ours(Context c, String app) {
        return Pins.isPinned(c, app) && "thurea".equals(Pins.prefs(c).getString(app + ".source", ""))
            && Pins.installed(c, pkg(app)) && c.getPackageName().equals(Pins.installer(c, pkg(app)));
    }

    /** The patches release the pinned `app` was made with ("" if unknown). Only an install that worked changes it. */
    static String tag(Context c, String app) { return tag(app, Pins.prefs(c).getString(app + ".patches", "")); }

    /** "Morphe 2.8.0" → "2.8.0". */
    private static String tag(String app, String patches) {
        String prefix = by(app) + " ";
        return patches.startsWith(prefix) ? patches.substring(prefix.length()) : "";
    }

    // ── When ──

    /** Look for new patches now? Once an hour (it's one small request), and at once after Thurea itself was updated. */
    static boolean timeToCheck(Context c, String app) {
        SharedPreferences p = prefs(c, app);
        long ago = System.currentTimeMillis() - p.getLong("checked", 0);
        return ago < 0 || ago >= 3600_000L || !build(c).equals(p.getString("checked.build", ""));
    }

    static void checked(Context c, String app) {
        prefs(c, app).edit().putLong("checked", System.currentTimeMillis()).putString("checked.build", build(c)).apply();
    }

    /** Reads the newest patches version from the project. */
    interface Newest { String get() throws Exception; }

    /**
     * From ReapplyJob, every 15 minutes: looks for new patches if it's time to (`now`: you asked),
     * and starts each of `apps` (all of one patcher) that isn't made with them yet, unless it should wait
     * for Wi-Fi or the battery. False if the project couldn't be reached.
     */
    static boolean update(Context c, List<String> apps, boolean now, Newest newest, java.util.function.Consumer<List<String>> start) {
        if (apps.isEmpty()) return true;
        String any = apps.get(0);
        boolean reached = true;
        if (now || timeToCheck(c, any)) {
            try {
                String tag = newest.get();
                if (tag.isEmpty()) return false;
                prefs(c, any).edit().putString("newest", tag).apply();
                checked(c, any);
            } catch (Exception e) { reached = false; }       // offline: what was known before still counts
        }
        String tag = prefs(c, any).getString("newest", "");
        for (String a : apps) {
            // A try that never ended: the phone restarted, or Android stopped Thurea. Counted as a
            // failure, or one that brings Thurea down would start over every 15 minutes.
            String cut = prefs(c, a).getString(a + ".trying", "");
            if (cut.isEmpty()) continue;
            prefs(c, a).edit().remove(a + ".trying").commit();
            failed(c, a, cut, false);
            status(c, a, "! Couldn't patch " + Pins.label(a) + ": it was interrupted");
        }
        List<String> due = new ArrayList<>();
        for (String a : apps) if (!tag.isEmpty() && due(c, a, tag)) due.add(a);
        String hold = due.isEmpty() ? "" : hold(c);
        prefs(c, any).edit().putString("hold", hold).apply();
        if (reached && !due.isEmpty() && hold.isEmpty()) start.accept(due);
        return reached;
    }

    /** "Check now": looks for new patches for every app. A message for the screen (off the main thread). */
    static String checkNow(Context c) {
        boolean morphe = Morphe.update(c, true), revanced = Patcher.update(c, true);
        if (!morphe && !revanced) return "Couldn't look for updates. Check the internet connection.";
        if (!morphe || !revanced) return "Couldn't reach " + (morphe ? "ReVanced (Twitch)" : "Morphe (YouTube)") + ". Thurea tries again soon.";
        return "";
    }

    /** "Update now": starts at once, on any network, even with patches that failed before. */
    static void updateNow(Context c, String app) { if (twitch(app)) Patcher.patchTwitch(c, null); else Morphe.patch(c, app, null); }

    private static String hold(Context c) {
        android.net.ConnectivityManager cm = c.getSystemService(android.net.ConnectivityManager.class);
        android.content.Intent b = c.registerReceiver(null, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
        int level = b == null ? -1 : b.getIntExtra("level", -1), scale = b == null ? 0 : b.getIntExtra("scale", 0);
        return Native.patchHold(cm != null && cm.isActiveNetworkMetered(), level < 0 || scale <= 0 ? -1 : level * 100 / scale, b != null && b.getIntExtra("plugged", 0) != 0);
    }

    /** Is Thurea patching or installing right now? (Its own update waits, because it would stop the job.) */
    static boolean working(Context c) { return Morphe.running(c) || Patcher.running(c) || Pins.busy(c); }

    /** Should `app` be patched now with patches `newest`? */
    static boolean due(Context c, String app, String newest) {
        SharedPreferences p = prefs(c, app);
        if (!readyVersion(c, app).isEmpty() && newest.equals(p.getString(app + ".ready.patches", ""))) return false;      // made already
        // A new Thurea may fix what failed: its failures start from nothing.
        boolean same = newest.equals(p.getString(app + ".failed.tag", "")) && build(c).equals(p.getString(app + ".failed.build", ""));
        long hours = same ? Math.max(0, (System.currentTimeMillis() - p.getLong(app + ".failed.at", 0)) / 3600_000L) : 0;
        return Native.patchDue(newest, ours(c, app) ? tag(c, app) : "", p.getString(app + ".skip", ""),
            same ? p.getInt(app + ".failed.count", 0) : 0, p.getBoolean(app + ".failed.broken", false), hours);
    }

    /** Patches `newest` didn't work for `app`; `broken`: patching itself failed, rather than a download. */
    private static void failed(Context c, String app, String newest, boolean broken) {
        SharedPreferences p = prefs(c, app);
        boolean same = newest.equals(p.getString(app + ".failed.tag", "")) && build(c).equals(p.getString(app + ".failed.build", ""));
        p.edit().putString(app + ".failed.tag", newest).putString(app + ".failed.build", build(c)).putLong(app + ".failed.at", System.currentTimeMillis())
            .putInt(app + ".failed.count", (same ? p.getInt(app + ".failed.count", 0) : 0) + 1).putBoolean(app + ".failed.broken", broken).commit();
    }

    /** This Thurea's version. */
    private static String build(Context c) {
        try { return String.valueOf(c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode()); }
        catch (Exception e) { return ""; }
    }

    // ── What to try ──

    /**
     * Patches `app`, trying in turn (upkeep.rs, attempts): the newest patches with the newest
     * patcher; the newest patches with the last patcher that worked; and, if this phone has no
     * patched `app` yet, the last patches and patcher that worked. Before anything has worked here,
     * "worked" means the versions this Thurea was made for. Whatever fails, nothing that's installed
     * is touched until a new build is patched, signed and checked.
     *
     * `patches`, `manager`: the newest versions, "" if they couldn't be read; `offline` says why.
     */
    static void run(Context c, String app, String patches, String manager, Exception offline, Try t) throws Exception {
        SharedPreferences p = prefs(c, app);
        JSONArray tries = new JSONArray(Native.patchAttempts(twitch(app) ? "revanced" : "morphe", patches, manager,
            p.getString("good.patches", ""), p.getString("good.manager", ""), p.getString(app + ".skip", ""), ours(c, app)));
        if (!patches.isEmpty()) p.edit().putString(app + ".trying", patches).commit();
        try { tryEach(c, app, patches, offline, t, tries); }
        finally { p.edit().remove(app + ".trying").commit(); }
    }

    private static void tryEach(Context c, String app, String patches, Exception offline, Try t, JSONArray tries) throws Exception {
        Throwable first = offline, last = null;       // what went wrong with the newest; with the try before this one
        for (int i = 0; i < tries.length(); i++) {
            String tag = tries.getJSONObject(i).getString("patches"), mgr = tries.getJSONObject(i).getString("manager");
            // The same patches with another patcher only help if it was the patching that failed.
            if (last != null && !(last instanceof Broken) && tag.equals(patches)) continue;
            try {
                t.with(tag, mgr);
                // Older patches did it: the newest still count as failed, or they'd be tried again every hour.
                if (!tag.equals(patches) && !patches.isEmpty()) failed(c, app, patches, first instanceof Broken);
                return;
            } catch (Throwable e) {
                android.util.Log.e("Thurea", "Couldn't patch " + app + " with patches " + tag + ", Manager " + mgr, e);
                last = e;
                if (first == null) first = e;
            }
        }
        if (first == null) throw new Exception(by(app) + "'s patches " + patches + " didn't work here; waiting for newer ones");
        if (!patches.isEmpty()) failed(c, app, patches, first instanceof Broken);
        if (first instanceof Exception) throw (Exception) first;
        throw new Exception(first);
    }

    /**
     * `app` couldn't be patched: its card says so. You're told once per reason, and about an update
     * of an app that works only when it has failed several times: Thurea tries again by itself.
     */
    static void couldnt(Context c, String app, Throwable t) {
        String label = Pins.label(app), why = why(t);
        status(c, app, "! Couldn't patch " + label + ": " + why);
        tell(c, app, "Couldn't patch " + label, why);
    }

    private static void tell(Context c, String app, String title, String why) {
        boolean ours = ours(c, app);
        if (ours && prefs(c, app).getInt(app + ".failed.count", 0) < 4) return;
        if (why.equals(prefs(c, app).getString(app + ".told", ""))) return;
        prefs(c, app).edit().putString(app + ".told", why).apply();
        Pins.notify(c, twitch(app) ? 4 : 5, title, why + "\n\n" + (ours ? "Your current " + Pins.label(app) + " is untouched and keeps working. " : "") + "Thurea keeps trying by itself.");
    }

    /**
     * Why a finished build mustn't be installed, or null. Checked before Pins touches the installed
     * app, because a build for another version replaces it by removing it first.
     */
    static String unusable(Context c, String app, File apk) {
        PackageInfo pi = c.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
        if (pi == null || pi.applicationInfo == null) return "Android can't read it";
        if (!pkg(app).equals(pi.packageName)) return "it's named " + pi.packageName;
        if (pi.applicationInfo.minSdkVersion > Build.VERSION.SDK_INT) return "it needs a newer Android";
        return null;
    }

    // ── Installing without interrupting you ──

    /** Where a signed build is written, and waits until it's installed. */
    static File readyFile(Context c, String item) { return new File(new File(c.getFilesDir(), "ready"), item + ".apk"); }

    /** The version of the build that waits to be installed, or "". */
    static String readyVersion(Context c, String app) {
        return readyFile(c, app).isFile() ? prefs(c, app).getString(app + ".ready.version", "") : "";
    }

    /**
     * A signed build (in readyFile) of `version`, made with patches `tag` and Manager `manager`:
     * installed now, or once `app` isn't in use. Android's answer comes back through Pins.done →
     * installed() or notInstalled().
     */
    static void finished(Context c, String app, String version, String tag, String manager) {
        prefs(c, app).edit().putString(app + ".ready.version", version).putString(app + ".ready.patches", tag)
            .putString(app + ".ready.manager", manager).commit();
        if (inUse(c, app)) status(c, app, "✓ " + Pins.label(app) + " " + version + " is ready and installs when you're not using it");
        else installReady(c, app);
    }

    /** Installs the builds that are ready, except of apps in use (from ReapplyJob and HelperService). */
    static void installReady(Context c) {
        for (String app : Pins.APPS) if (!readyVersion(c, app).isEmpty() && !Pins.busy(c) && !inUse(c, app)) installReady(c, app);
    }

    /** Does a finished build wait to be installed? */
    static boolean anyReady(Context c) {
        for (String app : Pins.APPS) if (!readyVersion(c, app).isEmpty()) return true;
        return false;
    }

    /** Hands the build that's ready for `app` to Pins, now. */
    static synchronized void installReady(Context c, String app) {
        String version = readyVersion(c, app);
        if (version.isEmpty() || Pins.busy(c) || !Policy.isOwner(c)) return;
        SharedPreferences p = prefs(c, app);
        File apk = readyFile(c, app), microg = readyFile(c, "microg");
        String tag = p.getString(app + ".ready.patches", "");
        if (unusable(c, app, apk) != null || tag.equals(p.getString(app + ".skip", ""))) { drop(c, app); return; }
        String on = Pins.installedVersion(c, pkg(app));
        // It can't go on top of one with another signature or a newer version: that one is removed first.
        boolean fresh = on != null && (!Morphe.sameSigner(c, apk, pkg(app)) || Native.newerVersion(on, version));
        status(c, app, "Installing " + Pins.label(app) + " " + version + "…");
        p.edit().putString("built.patches", tag).putString("built.manager", p.getString(app + ".ready.manager", "")).commit();
        SharedPreferences.Editor e = Pins.prefs(c).edit();
        for (String[] kv : new String[][]{ { "package", pkg(app) }, { "official", twitch(app) ? "" : Morphe.official(app) },
                { "version", version }, { "patches", by(app) + " " + tag }, { "src", apk.getPath() }, { "source", "thurea" } })
            e.putString("new." + app + "." + kv[0], kv[1]);
        e.putBoolean("new." + app + ".fresh", fresh).remove("new." + app + ".back").putBoolean("quiet", ours(c, app));
        e.putString("new.microg.src", (microg.isFile() ? microg : Pins.backup(c, "microg")).getPath()).remove("new.microg.update");
        e.putString("queue", Pins.needsMicrog(app) ? "microg," + app : app).putString("log", "").commit();
        Pins.next(c);
    }

    /** Forgets the build that waits for `app`. */
    static void drop(Context c, String app) {
        readyFile(c, app).delete();
        prefs(c, app).edit().remove(app + ".ready.version").remove(app + ".ready.patches").remove(app + ".ready.manager").commit();
    }

    /**
     * Would installing `app` now interrupt you? Yes while it (or the official app it stands in for)
     * is on screen, also in a corner, or while anything is playing: it may be what plays in the
     * background. Without the helper Thurea can't see which app is open, so it waits for the
     * screen to go off, unless you're in Thurea itself.
     */
    static boolean inUse(Context c, String app) {
        String official = twitch(app) ? "" : Morphe.official(app);
        if (!Pins.installed(c, pkg(app)) && (official.isEmpty() || !Pins.installed(c, official))) return false;
        android.media.AudioManager am = c.getSystemService(android.media.AudioManager.class);
        if (am != null && am.isMusicActive()) return true;
        android.os.PowerManager pm = c.getSystemService(android.os.PowerManager.class);
        if (pm != null && !pm.isInteractive()) return false;
        java.util.Set<String> open = HelperService.onScreen();
        if (open != null) return open.contains(pkg(app)) || open.contains(official);
        return !PageActivity.showing;
    }

    /** What the Pinned apps screen says about `app`'s updates (upkeep.rs, card). */
    static JSONObject card(Context c, String app) {
        try {
            SharedPreferences p = prefs(c, app);
            Progress.Now now = Progress.now();
            boolean running = Progress.running(app), ours = ours(c, app);
            String newest = p.getString("newest", ""), st = status(c, app);
            boolean failed = build(c).equals(p.getString(app + ".failed.build", "")) && !p.getString(app + ".failed.tag", "").isEmpty()
                && (newest.isEmpty() || newest.equals(p.getString(app + ".failed.tag", "")));
            long checked = p.getLong("checked", 0), t = System.currentTimeMillis();
            boolean wanted = twitch(app) ? Patcher.wanted(c) : Morphe.wanted(c, app);
            return new JSONObject(Native.patchCard(new JSONObject()
                .put("label", Pins.label(app)).put("ours", ours).put("version", Pins.prefs(c).getString(app + ".version", ""))
                .put("running", running).put("step", running ? now.step : "").put("percent", running ? now.percent : 0)
                .put("done", running ? now.done : 0).put("total", running ? now.total : 0)
                .put("queued", Progress.queued(app)).put("installing", Pins.installing(c, app)).put("ready", readyVersion(c, app))
                .put("newest", newest).put("have", ours ? tag(c, app) : "").put("skip", p.getString(app + ".skip", ""))
                .put("failures", failed && wanted ? p.getInt(app + ".failed.count", 0) : 0).put("broken", p.getBoolean(app + ".failed.broken", false))
                .put("hours", Math.max(0, (t - p.getLong(app + ".failed.at", 0)) / 3600_000L)).put("error", st.startsWith("!") ? st : "")
                .put("hold", wanted ? p.getString("hold", "") : "").put("checked", checked == 0 ? -1 : Math.max(0, (t - checked) / 60_000L)).toString()));
        } catch (Exception e) { return new JSONObject(); }
    }

    // ── What became of a build (from Pins) ──

    /** Android installed `app` `version`, made with `patches` ("Morphe 2.4.0"): a new build, a repair or an earlier one. */
    static void installed(Context c, String app, String version, String patches) {
        String tag = tag(app, patches);
        SharedPreferences p = prefs(c, app);
        if (version.equals(p.getString(app + ".ready.version", "")) && tag.equals(p.getString(app + ".ready.patches", ""))) drop(c, app);
        readyFile(c, "microg").delete();
        SharedPreferences.Editor e = p.edit().remove(app + ".told");
        if (tag.equals(p.getString(app + ".failed.tag", ""))) for (String k : new String[]{ "tag", "build", "at", "count", "broken" }) e.remove(app + ".failed." + k);
        // These patches and this patcher work here: used again if newer ones don't.
        if (!tag.isEmpty() && tag.equals(p.getString("built.patches", "")))
            e.putString("good.patches", tag).putString("good.manager", p.getString("built.manager", ""));
        e.commit();
        status(c, app, "✓ " + Pins.label(app) + " " + version + (tag.isEmpty() ? "" : ", patched with " + by(app) + "'s patches " + tag) + ", is installed");
    }

    /** Android refused the new build: say so, and try again later. */
    static void notInstalled(Context c, String app, String patches, String why) {
        drop(c, app);
        failed(c, app, tag(app, patches), true);
        status(c, app, "! Couldn't install the new " + Pins.label(app) + ": " + why);
        tell(c, app, "Couldn't install the new " + Pins.label(app), why);
    }

    /** The build in use doesn't work: leave its patches release out for `app` until there's a newer one. */
    static void skip(Context c, String app) { skip(c, app, tag(c, app)); }

    /** Leaves patches release `tag` out for `app`. */
    static void skip(Context c, String app, String tag) {
        SharedPreferences p = prefs(c, app);
        if (tag.isEmpty()) return;
        SharedPreferences.Editor e = p.edit().putString(app + ".skip", tag);
        if (tag.equals(p.getString("good.patches", ""))) e.remove("good.patches").remove("good.manager");
        e.commit();
    }

    /**
     * Android says `pkg` keeps crashing (HelperService saw its "keeps stopping" box). In the first
     * week of a build Thurea made, the build is taken to be the cause: back to the one before it, or
     * to the official app if there is none. Later than that, or for Twitch with nothing to go back
     * to (its patched app replaced the official one), it tells you what you can do.
     */
    static void crashing(Context c, String pkg) {
        for (String app : Pins.APPS) {
            if (!pkg(app).equals(pkg) || !ours(c, app) || Pins.busy(c)) continue;
            String label = Pins.label(app), by = by(app);
            long days = (System.currentTimeMillis() - Pins.prefs(c).getLong(app + ".since", 0)) / 86_400_000L;
            String what = Native.patchCrashed(days, Pins.hasPrevious(c, app), !twitch(app));
            if ("back".equals(what)) {
                String to = Pins.previousVersion(c, app);
                Pins.goBack(c, app);
                status(c, app, "! The new " + label + " kept crashing, so Thurea is going back to " + to);
                Pins.notify(c, 5, label + " kept crashing", "Thurea is putting back " + label + " " + to
                    + ", which worked before. It updates again when " + by + " releases newer patches.");
            } else if ("official".equals(what)) {
                skip(c, app);
                prefs(c, app).edit().putBoolean("auto." + app, true).apply();       // still wanted, once there are newer patches
                status(c, app, "! The patched " + label + " kept crashing, so the official one is back until " + by + " releases newer patches");
                Pins.officialForNow(c, app);
            } else {
                Pins.notify(c, 5, label + " keeps crashing", "Restart the phone first. If it still crashes, open Pinned apps in Thurea: "
                    + (Pins.hasPrevious(c, app) ? "Go back puts the earlier version back."
                       : twitch(app) ? "Unpin removes it, and the Play Store has the official Twitch."
                       : "Unpin brings the official " + label + " back."));
            }
        }
    }
}
