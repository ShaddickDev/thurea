package com.thurea.guard;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Build;
import java.io.File;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Keeps the apps Thurea patches on the phone (YouTube and YouTube Music with Morphe, Twitch with
 * ReVanced) up to date with nobody stepping in: when to patch, which patches and patcher to try,
 * what to remember about what worked, and what to do about a build that doesn't. Morphe and
 * Patcher do the patching itself; Pins installs. The decisions are in Rust (upkeep.rs).
 *
 * What is remembered, in each patcher's own prefs:
 * - good.patches / good.manager: the last pair that made a build Android installed here;
 * - <app>.skip: a patches release whose build kept crashing (or that you went back from);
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

    /** Should `app` be patched now with patches `newest`? */
    static boolean due(Context c, String app, String newest) {
        SharedPreferences p = prefs(c, app);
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

    /** `app` couldn't be patched: its card says why, and you're told once per reason (it's tried again and again). */
    static void couldnt(Context c, String app, Throwable t) {
        String label = Pins.label(app), why = why(t);
        status(c, app, "! Couldn't patch " + label + ": " + why);
        if (why.equals(prefs(c, app).getString(app + ".told", ""))) return;
        prefs(c, app).edit().putString(app + ".told", why).apply();
        Pins.notify(c, twitch(app) ? 4 : 5, "Couldn't patch " + label, why + "\n\nYour current " + label + " is untouched and keeps working. Thurea keeps trying by itself.");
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

    /** Hands a signed build to Pins. Android's answer comes back through Pins.done → installed() or notInstalled(). */
    static void install(Context c, String app, File apk, String version, String tag, String manager, boolean fresh, File microg) {
        prefs(c, app).edit().putString("built.patches", tag).putString("built.manager", manager).commit();
        SharedPreferences.Editor e = Pins.prefs(c).edit();
        for (String[] kv : new String[][]{ { "package", pkg(app) }, { "official", twitch(app) ? "" : Morphe.official(app) },
                { "version", version }, { "patches", by(app) + " " + tag }, { "src", apk.getPath() }, { "source", "thurea" } })
            e.putString("new." + app + "." + kv[0], kv[1]);
        e.putBoolean("new." + app + ".fresh", fresh).remove("new." + app + ".back");
        if (microg != null) e.putString("new.microg.src", microg.getPath()).remove("new.microg.update");
        e.putString("queue", Pins.needsMicrog(app) ? "microg," + app : app).putString("log", "").commit();
        Pins.next(c);
    }

    // ── What became of a build (from Pins) ──

    /** Android installed `app` `version`, made with `patches` ("Morphe 2.4.0"): a new build, a repair or an earlier one. */
    static void installed(Context c, String app, String version, String patches) {
        String tag = tag(app, patches);
        SharedPreferences p = prefs(c, app);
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
        failed(c, app, tag(app, patches), true);
        status(c, app, "! Couldn't install the new " + Pins.label(app) + ": " + why);
    }

    /** The build in use doesn't work: leave its patches release out for `app` until there's a newer one. */
    static void skip(Context c, String app) {
        SharedPreferences p = prefs(c, app);
        String tag = tag(c, app);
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
