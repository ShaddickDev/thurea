package com.thurea.guard;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Patches YouTube and YouTube Music on the phone with Morphe's patches, then pins them with
 * MicroG-RE for Google sign-in, as Thurea pins any other app. No computer, no Morphe Manager install.
 *
 * Every download is checked before use (the checks themselves are in Rust, morphe.rs):
 * - the patches (patches-<v>.mpp, Morphe's GitHub releases) carry Morphe's Ed25519 signature,
 *   from the key Thurea pins;
 * - the patcher comes from Morphe Manager's APK, which must be signed with Manager's certificate
 *   (Thurea pins it; it's also MicroG-RE's). Thurea loads the patcher's classes from it and never
 *   installs it;
 * - YouTube and YouTube Music (plain APKs from APKMirror) must be signed with Google's
 *   certificates for them, and MicroG-RE with its own.
 *
 * Runs in PatchService (a foreground service), one job at a time with Twitch's (Patcher).
 */
final class Morphe {
    static final String API = "https://api.morphe.software/v2/";
    static final String MICROG_RELEASES = "https://api.github.com/repos/MorpheApp/MicroG-RE/releases/latest";
    static final String[] APPS = { "youtube", "music" };
    private static final long MB = 1 << 20;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("morphe", Context.MODE_PRIVATE); }

    static File work(Context c) { return new File(c.getFilesDir(), "morphe"); }

    /** The official app (what the patches name) and the patched one (Morphe renames it). */
    static String official(String app) { return "music".equals(app) ? "com.google.android.apps.youtube.music" : "com.google.android.youtube"; }
    static String patched(String app) { return "music".equals(app) ? "app.morphe.android.apps.youtube.music" : "app.morphe.android.youtube"; }

    static boolean running(Context c) { return System.currentTimeMillis() - prefs(c).getLong("running", 0) < 3600_000L; }

    /** The last status line for `app` ("youtube" or "music"), for its card on the Pinned apps screen. */
    static String status(Context c, String app) { return prefs(c).getString("status." + app, ""); }

    /** Each app keeps its own line, so YouTube's card never shows YouTube Music's error (or the reverse). */
    private static void status(Context c, String app, String s) {
        prefs(c).edit().putString("status." + app, s).putLong("at", System.currentTimeMillis()).remove("status").apply();
    }

    /** Patches `app` and pins it, in the background. `apk`: a YouTube APK to use, or null to fetch it. */
    static void patch(Context c, String app, File apk) {
        Context a = c.getApplicationContext();
        if (running(a) || Patcher.running(a)) { status(a, app, "Already patching…"); return; }
        prefs(a).edit().putBoolean("auto." + app, true).remove(app + ".skip").apply();     // asked for: try even patches that failed before
        PatchService.startMorphe(a, new String[]{ app }, apk);
    }

    /** Does this phone want `app` patched by Thurea? Once asked for, or while it's pinned. */
    static boolean wanted(Context c, String app) {
        SharedPreferences p = prefs(c);
        if (p.contains("auto." + app)) return p.getBoolean("auto." + app, false);
        return Pins.isPinned(c, app) && !Pins.selfPatched(c, app);
    }

    /** No more automatic patching for `app` (it was unpinned). */
    static void stop(Context c, String app) { prefs(c).edit().putBoolean("auto." + app, false).apply(); }

    /** Is the pinned `app` one Thurea patched on this phone? */
    static boolean ours(Context c, String app) {
        return Pins.isPinned(c, app) && "thurea".equals(Pins.prefs(c).getString(app + ".source", ""))
            && Pins.installed(c, patched(app)) && c.getPackageName().equals(Pins.installer(c, patched(app)));
    }

    /** The Morphe patches release the pinned `app` was made with ("" if unknown). Only an install that worked changes it. */
    private static String tag(Context c, String app) { return tag(Pins.prefs(c).getString(app + ".patches", "")); }
    private static String tag(String patches) { return patches.startsWith("Morphe ") ? patches.substring(7) : ""; }

    /**
     * From ReapplyJob (background thread), at most every 20 hours: patches each wanted app the first
     * time, and again when Morphe releases new patches (they name the app version to use).
     */
    static void update(Context c) {
        if (!Policy.isOwner(c) || running(c) || Patcher.running(c) || Pins.busy(c)) return;
        List<String> apps = new ArrayList<>();
        for (String a : APPS) if (wanted(c, a)) apps.add(a);
        if (apps.isEmpty()) return;
        SharedPreferences p = prefs(c);
        long now = System.currentTimeMillis();
        // A new Thurea may fix what failed (a changed patcher API, say): try at once, not tomorrow.
        String build = build(c);
        if (now - p.getLong("tried", 0) < 20 * 3600_000L && build.equals(p.getString("tried.build", ""))) return;
        String tag;
        try { tag = new JSONObject(Native.morpheRelease("patches", Patcher.text(API + "patches", MB), "")).optString("tag"); }
        catch (Exception e) { return; }      // offline (or the job ran without network): try again in 15 minutes, not tomorrow
        if (tag.isEmpty()) return;
        p.edit().putLong("tried", now).putString("tried.build", build).apply();
        List<String> due = new ArrayList<>();
        for (String a : apps) 
            if (!tag.equals(p.getString(a + ".skip", "")) && (!ours(c, a) || !tag.equals(tag(c, a)))) due.add(a);
        if (!due.isEmpty()) PatchService.startMorphe(c, due.toArray(new String[0]), null);
    }

    /** This Thurea's version, so an update retries patching straight away. */
    private static String build(Context c) {
        try { return String.valueOf(c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode()); }
        catch (Exception e) { return ""; }
    }

    /** Runs the job on this thread (PatchService): each app in turn. */
    static void runNow(Context c, String[] apps, File apk) {
        if (running(c)) return;
        prefs(c).edit().putLong("running", System.currentTimeMillis()).apply();
        try {
            for (String app : apps) {
                try { run(c, app, apk); }
                catch (Throwable t) {
                    String why = t.getMessage() == null ? t.toString() : t.getMessage();
                    status(c, app, "! Couldn't patch " + Pins.label(app) + ": " + why);
                    // Tried every day until it works: tell you once, not daily.
                    if (why.equals(prefs(c).getString(app + ".told", ""))) continue;
                    prefs(c).edit().putString(app + ".told", why).apply();
                    Pins.notify(c, 5, "Couldn't patch " + Pins.label(app), why + "\n\nYour current " + Pins.label(app) + " is untouched and keeps working. Thurea tries again every day.");
                }
            }
        } finally {
            prefs(c).edit().remove("running").apply();
        }
    }

    /** Morphe's patches or patcher didn't work (not the network, the storage or the download): worth trying others. */
    private static final class Broken extends Exception {
        Broken(Throwable t) { super(t.getMessage() == null ? t.toString() : t.getMessage(), t); }
    }

    /**
     * Patches `app`, trying in turn (morphe.rs, attempts): Morphe's newest patches with its newest
     * patcher; the newest patches with the last patcher that worked here; and, if this phone has no
     * patched `app` yet, the last patches and patcher that worked. Whatever fails, nothing that's
     * installed is touched until a new build is patched, signed and checked.
     */
    private static void run(Context c, String app, File given) throws Exception {
        if (!Policy.isOwner(c)) throw new Exception("Thurea isn't the device owner");
        waitForPins(c);
        String label = Pins.label(app);
        File w = work(c); w.mkdirs();
        if (w.getUsableSpace() < Patcher.ROOM) Pins.dropPrevious(c, app);     // a full phone: the current build stays the backup
        Patcher.needRoom(w, label);

        SharedPreferences p = prefs(c);
        String goodPatches = p.getString("good.patches", ""), goodManager = p.getString("good.manager", "");
        if (!patchesFile(w, goodPatches).isFile() || !managerFile(w, goodManager).isFile()) goodPatches = goodManager = "";
        JSONObject rel = new JSONObject(), mgr = new JSONObject();
        Throwable first = null, last = null;       // what went wrong with the newest; with the try before this one
        status(c, app, "Checking Morphe's patches and patcher…");
        try {
            rel = new JSONObject(Native.morpheRelease("patches", Patcher.text(API + "patches", MB), ""));
            if (!rel.has("tag")) throw new Exception("Morphe's patches release couldn't be read");
            mgr = new JSONObject(Native.morpheRelease("manager", Patcher.text(API + "manager", MB), ""));
            if (!mgr.has("tag")) throw new Exception("Morphe Manager's release couldn't be read");
        } catch (Exception e) { first = e; }
        JSONArray tries = new JSONArray(Native.morpheAttempts(rel.optString("tag"), mgr.optString("tag"), goodPatches, goodManager,
            p.getString(app + ".skip", ""), ours(c, app)));
        for (int i = 0; i < tries.length(); i++) {
            JSONObject t = tries.getJSONObject(i);
            // The same patches with an older patcher only help if it was the patching that failed.
            if (last != null && !(last instanceof Broken) && t.getString("patches").equals(rel.optString("tag"))) continue;
            try {
                attempt(c, app, given, t.getString("patches"), rel, t.getString("manager"), mgr);
                return;
            } catch (Throwable e) {
                android.util.Log.e("Thurea", "Couldn't patch " + label + " with patches " + t.optString("patches") + ", Manager " + t.optString("manager"), e);
                last = e;
                if (first == null) first = e;
            }
        }
        if (first == null) throw new Exception("Morphe's patches " + rel.optString("tag") + " didn't work here; waiting for newer ones");
        if (first instanceof Exception) throw (Exception) first;
        throw new Exception(first);
    }

    private static File patchesFile(File w, String tag) { return new File(w, "patches-" + tag + ".mpp"); }
    private static File managerFile(File w, String tag) { return new File(w, "manager-" + tag + ".apk"); }

    /** One try, with patches `tag` and the patcher from Manager `manager`; downloads (rel, mgr) what isn't on the phone. */
    private static void attempt(Context c, String app, File given, String tag, JSONObject rel, String manager, JSONObject mgr) throws Exception {
        String label = Pins.label(app);
        File w = work(c);
        status(c, app, "Checking Morphe's patches…");
        File mpp = patchesFile(w, tag);
        if (!mpp.isFile() || !Native.morpheSigned(mpp.getPath()).isEmpty()) {
            mpp.delete();
            if (!tag.equals(rel.optString("tag"))) throw new Exception("Morphe's patches " + tag + " are no longer on the phone");
            Patcher.download(rel.getString("url"), mpp, 128 * MB);
            String why = Native.morpheSigned(mpp.getPath());
            if (!why.isEmpty()) { mpp.delete(); throw new Exception(mpp.getName() + ": " + why); }
        }

        status(c, app, "Checking Morphe's patcher…");
        File mApk = managerFile(w, manager);
        if (!genuineManager(c, mApk)) {
            mApk.delete();
            if (!manager.equals(mgr.optString("tag"))) throw new Exception("Morphe Manager " + manager + " is no longer on the phone");
            Patcher.download(mgr.getString("url"), mApk, 200 * MB);
            if (!genuineManager(c, mApk)) { mApk.delete(); throw new Exception("Morphe Manager's APK isn't signed with Manager's certificate"); }
        }
        SharedPreferences p = prefs(c);
        prune(w, mpp, mApk, patchesFile(w, p.getString("good.patches", "")), managerFile(w, p.getString("good.manager", "")));

        status(c, app, "Loading Morphe's patches " + tag + "…");
        Mo mo;
        Set<Object> chosen;
        JSONArray targets;
        try {
            mo = new Mo(c, mApk);
            chosen = mo.patchesFor(mpp, official(app));
            targets = mo.targets(chosen, official(app));
        } catch (Throwable t) { throw new Broken(t); }
        String version = null;
        if (targets.length() > 0) {
            JSONObject have = new JSONObject();
            if (ours(c, app)) have.put("patches", tag(c, app)).put("version", Pins.installedVersion(c, patched(app)));
            JSONObject plan = new JSONObject(Native.morphePlan(app, have.toString(), tag, targets.toString()));
            if ("error".equals(plan.optString("action"))) throw new Exception(plan.optString("note"));
            if (given == null && "current".equals(plan.optString("action"))) { status(c, app, "✓ " + plan.optString("note")); return; }
            version = plan.optString("version");
        }

        File apk = given;
        if (apk == null) {
            if (version == null) throw new Exception("Morphe's patches don't name a " + label + " version to download");
            status(c, app, "Downloading " + label + " " + version + " from APKMirror…");
            apk = new File(w, app + "-" + version + ".apk");
            apkmirror(app, version, apk);
        }

        File unsigned = new File(w, app + "-patched-unsigned.apk"), signed = new File(Pins.dir(c), app + "-patched.apk");
        String got;
        try {
            status(c, app, "Checking the " + label + " download…");
            PackageInfo pi = c.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
            if (pi == null || !official(app).equals(pi.packageName)) throw new Exception("the download isn't " + label);
            if (!Native.morpheGenuine(app, mo.rv.verifiedCerts(c, apk))) throw new Exception(label + " isn't signed by Google — not used");
            got = pi.versionName;
            if (targets.length() > 0) {
                boolean supported = false;
                for (int i = 0; i < targets.length(); i++) supported |= targets.getJSONObject(i).optString("version").equals(got);
                if (!supported) throw new Exception("Morphe's patches " + tag + " don't support " + label + " " + got);
            }

            status(c, app, "Patching " + label + " " + got + " (this takes a few minutes)…");
            try {
                List<String> failed = mo.patch(c, apk, chosen, unsigned);
                if (!failed.isEmpty()) throw new Exception("patches failed: " + String.join("; ", failed));
                status(c, app, "Signing " + label + "…");
                Pins.dir(c).mkdirs();
                mo.sign(c, unsigned, signed);
                String bad = "[]".equals(mo.rv.verifiedCerts(c, signed)) ? "its signature doesn't verify" : unusable(c, app, signed);
                if (bad != null) { signed.delete(); throw new Exception("the patched " + label + " can't be used: " + bad); }
            } catch (Throwable t) { throw new Broken(t); }
        } finally {
            if (given == null) apk.delete();
            unsigned.delete();
        }

        File microg = null;
        if (!Pins.installed(c, Pins.MICROG)) {
            status(c, app, "Downloading MicroG-RE (Google sign-in)…");
            microg = microg(c);
        }

        status(c, app, "Installing patched " + label + " " + got + "…");
        p.edit().putString("built.patches", tag).putString("built.manager", manager).apply();
        install(c, app, signed, got, tag, microg);
    }

    /**
     * Why a finished build mustn't be installed, or null. Checked before Pins touches the installed
     * app, because a build for another version replaces it by removing it first.
     */
    static String unusable(Context c, String app, File apk) {
        PackageInfo pi = c.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
        if (pi == null || pi.applicationInfo == null) return "Android can't read it";
        if (!patched(app).equals(pi.packageName)) return "it's named " + pi.packageName;
        if (pi.applicationInfo.minSdkVersion > Build.VERSION.SDK_INT) return "it needs a newer Android";
        return null;
    }

    // ── What became of a build (from Pins) ──

    /** Android installed `app` `version`, made with `patches` ("Morphe 2.4.0"): a new build, a repair or an earlier one. */
    static void installed(Context c, String app, String version, String patches) {
        String tag = tag(patches);
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor e = p.edit().remove(app + ".told");
        // These patches and this patcher work here: kept for when newer ones don't.
        if (!tag.isEmpty() && tag.equals(p.getString("built.patches", "")))
            e.putString("good.patches", tag).putString("good.manager", p.getString("built.manager", ""));
        e.commit();
        status(c, app, "✓ " + Pins.label(app) + " " + version + (tag.isEmpty() ? "" : ", patched with Morphe's patches " + tag) + ", is installed");
    }

    /** Android refused the new build: say so, and try again at the next daily check. */
    static void notInstalled(Context c, String app, String why) {
        status(c, app, "! Couldn't install the new " + Pins.label(app) + ": " + why);
    }

    /** The build in use doesn't work: leave its patches release out for `app` until there's a newer one. */
    static void skip(Context c, String app) {
        SharedPreferences p = prefs(c);
        String tag = tag(c, app);
        if (tag.isEmpty()) return;
        SharedPreferences.Editor e = p.edit().putString(app + ".skip", tag);
        if (tag.equals(p.getString("good.patches", ""))) e.remove("good.patches").remove("good.manager");
        e.commit();
    }

    /**
     * Android says `pkg` keeps crashing (HelperService saw its "keeps stopping" box). In the first
     * week of a build Thurea made, the build is taken to be the cause: back to the one before it, or
     * to the official app if there is none. Later than that it only tells you what you can do.
     */
    static void crashing(Context c, String pkg) {
        for (String app : APPS) {
            if (!patched(app).equals(pkg) || !ours(c, app) || Pins.busy(c)) continue;
            String label = Pins.label(app);
            long days = (System.currentTimeMillis() - Pins.prefs(c).getLong(app + ".since", 0)) / 86_400_000L;
            switch (Native.morpheCrashed(days, Pins.hasPrevious(c, app))) {
                case "back":
                    String to = Pins.previousVersion(c, app);
                    Pins.goBack(c, app);
                    status(c, app, "! The new " + label + " kept crashing, so Thurea is going back to " + to);
                    Pins.notify(c, 5, label + " kept crashing", "Thurea is putting back " + label + " " + to
                        + ", which worked before. It updates again when Morphe releases newer patches.");
                    break;
                case "official":
                    skip(c, app);
                    prefs(c).edit().putBoolean("auto." + app, true).apply();       // still wanted, once there are newer patches
                    status(c, app, "! The patched " + label + " kept crashing, so the official one is back until Morphe releases newer patches");
                    Pins.officialForNow(c, app);
                    break;
                default:
                    Pins.notify(c, 5, label + " keeps crashing", "Restart the phone first. If it still crashes, open Pinned apps in Thurea: "
                        + (Pins.hasPrevious(c, app) ? "Go back puts the earlier version back." : "Unpin brings the official " + label + " back."));
            }
        }
    }

    /** Waits (up to 10 minutes) for Pins to finish installing, e.g. YouTube before YouTube Music. */
    private static void waitForPins(Context c) throws Exception {
        for (int i = 0; i < 300 && Pins.busy(c); i++) Thread.sleep(2000);
        if (Pins.busy(c)) throw new Exception("pinned apps are being installed; try again in a minute");
    }

    private static boolean genuineManager(Context c, File apk) {
        if (!apk.isFile()) return false;
        PackageInfo pi = c.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
        return pi != null && "app.morphe.manager".equals(pi.packageName) && Native.morpheGenuine("manager", Patcher.certs(c, apk));
    }

    /** Removes older patches and Manager downloads. */
    private static void prune(File w, File... keep) {
        Set<String> k = new HashSet<>();
        for (File f : keep) k.add(f.getName());
        File[] all = w.listFiles();
        if (all != null) for (File f : all)
            if (f.isFile() && !k.contains(f.getName()) && (f.getName().startsWith("patches-") || f.getName().startsWith("manager-") || f.getName().endsWith(".apk"))) f.delete();
    }

    /** The phone's ABIs, best first, as JSON. */
    static String abis() {
        JSONArray a = new JSONArray();
        for (String s : Build.SUPPORTED_ABIS) a.put(s);
        return a.toString();
    }

    /**
     * This phone for APKMirror's variants, as JSON: its ABIs (best first), Android API level and
     * screen density, so the APK picked installs here and has the right-sized pictures.
     */
    static String phone() {
        try {
            return new JSONObject().put("abis", new JSONArray(abis())).put("sdk", Build.VERSION.SDK_INT)
                .put("dpi", android.content.res.Resources.getSystem().getDisplayMetrics().densityDpi).toString();
        } catch (Exception e) { return abis(); }
    }

    /**
     * Downloads `app` `version` from APKMirror: the plain APK (not a bundle) for this phone, following
     * its pages. What it gets isn't trusted: it must be signed by Google (run()).
     */
    static void apkmirror(String app, String version, File into) throws Exception {
        String label = Pins.label(app);
        String rel = Native.morpheApkmirror("release", app, version, "", "");
        String variant = Native.morpheApkmirror("variant", app, Patcher.text(rel, 4 * MB), version, phone());
        if (variant.isEmpty()) throw new Exception("APKMirror has no APK of " + label + " " + version + " for this phone");
        String key = Native.apkmirror("key", Patcher.text(variant, 4 * MB), variant);
        if (key.isEmpty()) throw new Exception("APKMirror's page for " + label + " " + version + " has changed — this Thurea needs an update");
        String file = Native.apkmirror("file", Patcher.text(key, 4 * MB), "");
        if (file.isEmpty()) throw new Exception("APKMirror's download page has changed — this Thurea needs an update");
        Patcher.download(file, into, 600 * MB);
    }

    /** Downloads the latest MicroG-RE for this phone into Pins' folder; it must be MicroG-RE's own build. */
    private static File microg(Context c) throws Exception {
        JSONObject r = new JSONObject(Native.morpheRelease("microg", Patcher.text(MICROG_RELEASES, MB), abis()));
        if (!r.has("url")) throw new Exception("MicroG-RE's release couldn't be read");
        File f = new File(Pins.dir(c), "microg-" + r.getString("tag") + ".apk");
        Patcher.download(r.getString("url"), f, 400 * MB);
        if (!Pins.genuineMicrog(c, f)) { f.delete(); throw new Exception("MicroG-RE's download isn't signed with MicroG-RE's key — not used"); }
        return f;
    }

    /** Hands the signed build (and MicroG-RE, if the phone has none) to Pins, which installs and pins them. */
    private static void install(Context c, String app, File apk, String version, String tag, File microg) throws Exception {
        String pkg = patched(app);
        String have = Pins.installedVersion(c, pkg);
        boolean fresh = have != null && (!sameSigner(c, apk, pkg) || Native.newerVersion(have, version));
        SharedPreferences.Editor e = Pins.prefs(c).edit();
        for (String[] kv : new String[][]{ { "package", pkg }, { "official", official(app) }, { "version", version }, { "patches", "Morphe " + tag } })
            e.putString("new." + app + "." + kv[0], kv[1]);
        e.putString("new." + app + ".src", apk.getPath()).putBoolean("new." + app + ".fresh", fresh)
         .putString("new." + app + ".source", "thurea").remove("new." + app + ".back");
        if (microg != null) e.putString("new.microg.src", microg.getPath()).remove("new.microg.update");
        e.putString("queue", "microg," + app).putString("log", "").commit();
        Pins.next(c);       // Android's answer comes back through Pins.done → installed() or notInstalled()
    }

    /** Is the installed `pkg` signed with the same key as `apk` (so it can update in place)? */
    private static boolean sameSigner(Context c, File apk, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo a = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
            PackageInfo i = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
            return a != null && a.signingInfo != null && i.signingInfo != null
                && a.signingInfo.getApkContentsSigners()[0].equals(i.signingInfo.getApkContentsSigners()[0]);
        } catch (Exception e) { return false; }
    }

    // ── Morphe's patcher, loaded from Morphe Manager's APK ──

    /**
     * The patcher (app.morphe.patcher), its Kotlin runtime, coroutines and apksig, from Manager's
     * APK in a class loader of their own, driven by reflection. Written against Morphe Patcher 2.8.2
     * (Manager 2.10.2); if a later Manager changes this API, the last patcher that worked is used
     * instead (run); if there is none, patching stops with an error and the pinned app stays as it is.
     */
    static final class Mo {
        final Patcher.Rv rv;
        final ClassLoader cl;

        Mo(Context c, File managerApk) throws Exception {
            rv = new Patcher.Rv(c, managerApk, "morphe");
            cl = rv.cl;
        }

        /** The patches to use on `pkg`: those on by default that name it. */
        Set<Object> patchesFor(File mpp, String pkg) throws Exception {
            File opt = new File(mpp.getParentFile(), "dex"); opt.mkdirs();
            mpp.setWritable(false, false);                  // Android 14+ refuses writable code files
            Class<?> k = cl.loadClass("app.morphe.patcher.patch.PatchKt");
            Collection<?> all = (Collection<?>) rv.call(k, "loadPatchesFromDex", new LinkedHashSet<>(Collections.singleton(mpp)), opt);
            Set<Object> out = new LinkedHashSet<>();
            for (Object p : all) {
                if (!(Boolean) rv.call(p, "getDefault")) continue;
                if (compatibility(p, pkg) != null) out.add(p);
            }
            if (out.isEmpty()) throw new Exception("Morphe's patches have none for " + pkg);
            return out;
        }

        /** The patch's Compatibility for `pkg`, or null (universal patches aren't chosen automatically). */
        Object compatibility(Object patch, String pkg) throws Exception {
            Object list = rv.call(patch, "getCompatibility");
            if (list == null) return null;
            for (Object comp : (Collection<?>) list) if (pkg.equals(rv.call(comp, "getPackageName"))) return comp;
            return null;
        }

        /**
         * The versions of `pkg` every chosen patch supports, as [{"version","experimental"}]
         * ([] means any version). A version is experimental if any patch says so.
         */
        JSONArray targets(Set<Object> patches, String pkg) throws Exception {
            Map<String, Boolean> common = null;
            for (Object p : patches) {
                Object comp = compatibility(p, pkg);
                Object ts = comp == null ? null : rv.call(comp, "getTargets");
                if (ts == null || ((Collection<?>) ts).isEmpty()) continue;
                Map<String, Boolean> mine = new LinkedHashMap<>();
                for (Object t : (Collection<?>) ts) {
                    Object v = rv.call(t, "getVersion");
                    if (v != null) mine.put(String.valueOf(v), (Boolean) rv.call(t, "isExperimental"));
                }
                if (mine.isEmpty()) continue;
                if (common == null) common = mine;
                else {
                    common.keySet().retainAll(mine.keySet());
                    for (Map.Entry<String, Boolean> e : common.entrySet()) e.setValue(e.getValue() || mine.get(e.getKey()));
                }
            }
            JSONArray a = new JSONArray();
            if (common != null) for (Map.Entry<String, Boolean> e : common.entrySet())
                a.put(new JSONObject().put("version", e.getKey()).put("experimental", e.getValue()));
            return a;
        }

        /** Runs the patches on `apk`; writes the (unsigned) result to `out`. Returns the failures. */
        List<String> patch(Context c, File apk, Set<Object> patches, File out) throws Exception {
            File tmp = new File(c.getCacheDir(), "morphe-patcher"), ws = new File(c.getCacheDir(), "morphe-workspace");
            Patcher.wipe(tmp); Patcher.wipe(ws); tmp.mkdirs(); ws.mkdirs();
            // Only this phone's processor's native code: a fraction of the size.
            Class<?> archK = cl.loadClass("app.morphe.patcher.resource.CpuArchitecture");
            Set<Object> keep = new LinkedHashSet<>();
            for (String abi : Build.SUPPORTED_ABIS)
                for (Object a : archK.getEnumConstants()) if (abi.equals(rv.call(a, "getArch"))) keep.add(a);
            Class<?> cfgK = cl.loadClass("app.morphe.patcher.PatcherConfig");
            Object cfg = config(cfgK, apk, tmp, keep, ws);
            Object patcher = cl.loadClass("app.morphe.patcher.Patcher").getConstructor(cfgK).newInstance(cfg);
            List<String> failed = new ArrayList<>();
            try {
                rv.call(patcher, "plusAssign", patches);
                Object flow = rv.call(patcher, "invoke", rv.fn(1, a -> null));
                for (Object r : collect(flow)) {
                    Object ex = rv.call(r, "getException");
                    if (ex != null) failed.add(rv.call(rv.call(r, "getPatch"), "getName") + ": " + ((Throwable) ex).getMessage());
                }
                if (!failed.isEmpty()) return failed;
                Object result = rv.call(patcher, "get");
                Patcher.copy(apk, out);
                rv.call(utils(), "applyTo", result, out);
            } finally {
                try { rv.call(patcher, "close"); } catch (Exception ignored) {}
                Patcher.wipe(tmp); Patcher.wipe(ws);
            }
            return failed;
        }

        /**
         * A PatcherConfig as Morphe Manager makes one: the APK, temporary files, the ABIs to keep and
         * the file workspace, with Kotlin's defaults for everything else (dex verifier, patcher
         * version, validation, progress, OBB files, and whatever a later patcher adds).
         *
         * Uses Kotlin's default-arguments constructor (…, int mask, DefaultConstructorMarker) and
         * fills it by type, not by position: Files in order (APK, temporary files, workspace) and the
         * Set of ABIs; every other parameter is left to its default. Patcher 2.6 had 10 parameters,
         * 2.8 has 9 (the bytecode mode went), so a fixed count breaks with each release.
         */
        Object config(Class<?> cfgK, File apk, File tmp, Set<Object> keep, File ws) throws Exception {
            Class<?> marker = cl.loadClass("kotlin.jvm.internal.DefaultConstructorMarker");
            Constructor<?> ctor = null;
            for (Constructor<?> k : cfgK.getDeclaredConstructors()) {
                Class<?>[] t = k.getParameterTypes();
                if (t.length >= 3 && t[t.length - 1] == marker && t[t.length - 2] == int.class) ctor = k;
            }
            if (ctor == null) throw new Exception("Morphe's patcher has no PatcherConfig it knows — this Thurea needs an update");
            Class<?>[] t = ctor.getParameterTypes();
            int n = t.length - 2;
            if (n > 31) throw new Exception("Morphe's patcher has a PatcherConfig it doesn't know — this Thurea needs an update");
            File[] files = { apk, tmp, ws };
            int f = 0, mask = 0;
            boolean set = false;
            Object[] args = new Object[t.length];
            for (int i = 0; i < n; i++) {
                if (t[i] == File.class && f < files.length) { args[i] = files[f++]; continue; }
                if (t[i] == Set.class && !set) { args[i] = keep; set = true; continue; }
                mask |= 1 << i;
                args[i] = zero(t[i]);
            }
            if (f != files.length || !set) throw new Exception("Morphe's patcher has a PatcherConfig it doesn't know — this Thurea needs an update");
            args[n] = mask;
            args[n + 1] = null;
            ctor.setAccessible(true);
            try { return ctor.newInstance(args); }
            catch (java.lang.reflect.InvocationTargetException e) {
                Throwable c = e.getCause() == null ? e : e.getCause();
                if (c instanceof Exception) throw (Exception) c;
                throw new Exception(c);
            }
        }

        /** A placeholder for a parameter Kotlin fills with its default (the mask bit tells it to). */
        static Object zero(Class<?> t) {
            if (!t.isPrimitive()) return null;
            if (t == boolean.class) return false;
            if (t == char.class) return (char) 0;
            if (t == byte.class) return (byte) 0;
            if (t == short.class) return (short) 0;
            if (t == int.class) return 0;
            if (t == long.class) return 0L;
            if (t == float.class) return 0f;
            return 0d;
        }

        Object utils() throws Exception { return cl.loadClass("app.morphe.patcher.apk.ApkUtils").getField("INSTANCE").get(null); }

        /**
         * Collects a kotlinx Flow from plain Java: Flow.collect with a collector that keeps each
         * value and a continuation that wakes this thread if the flow suspends.
         */
        List<Object> collect(Object flow) throws Exception {
            Object unit = rv.unit;
            Object ctx = cl.loadClass("kotlin.coroutines.EmptyCoroutineContext").getField("INSTANCE").get(null);
            Object suspended = cl.loadClass("kotlin.coroutines.intrinsics.CoroutineSingletons").getField("COROUTINE_SUSPENDED").get(null);
            List<Object> values = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch done = new CountDownLatch(1);
            Object[] result = new Object[1];
            InvocationHandler contH = (proxy, m, args) -> {
                switch (m.getName()) {
                    case "getContext": return ctx;
                    case "resumeWith": result[0] = args[0]; done.countDown(); return null;
                    case "hashCode": return System.identityHashCode(proxy);
                    case "equals": return proxy == args[0];
                    default: return "Thurea continuation";
                }
            };
            InvocationHandler collH = (proxy, m, args) -> {
                switch (m.getName()) {
                    case "emit": values.add(args[0]); return unit;
                    case "hashCode": return System.identityHashCode(proxy);
                    case "equals": return proxy == args[0];
                    default: return "Thurea collector";
                }
            };
            Object cont = Proxy.newProxyInstance(cl, new Class<?>[]{ cl.loadClass("kotlin.coroutines.Continuation") }, contH);
            Object coll = Proxy.newProxyInstance(cl, new Class<?>[]{ cl.loadClass("kotlinx.coroutines.flow.FlowCollector") }, collH);
            Object r = rv.call(flow, "collect", coll, cont);
            if (r == suspended) {
                if (!done.await(2, TimeUnit.HOURS)) throw new Exception("the patcher didn't finish");
                Object res = result[0];
                if (res != null && "kotlin.Result$Failure".equals(res.getClass().getName())) {
                    Throwable t = (Throwable) res.getClass().getField("exception").get(res);
                    if (t instanceof Exception) throw (Exception) t;
                    throw new Exception(t);
                }
            }
            return new ArrayList<>(values);
        }

        /**
         * Signs with this phone's own key for Morphe's apps (made on first use, kept in Thurea's
         * private storage, never leaves the phone), so each new build installs in place.
         */
        void sign(Context c, File in, File out) throws Exception {
            SharedPreferences p = prefs(c);
            String pass = p.getString("keystore.pass", null);
            if (pass == null) {
                byte[] r = new byte[24]; new SecureRandom().nextBytes(r);
                pass = Patcher.hex(r);
                p.edit().putString("keystore.pass", pass).commit();
            }
            File ks = new File(c.getFilesDir(), "morphe-apps.keystore");
            Class<?> d = cl.loadClass("app.morphe.patcher.apk.ApkUtils$KeyStoreDetails");
            Object details = d.getConstructor(File.class, String.class, String.class, String.class).newInstance(ks, pass, "thurea", pass);
            rv.call(utils(), "signApk", in, out, "Thurea", details);
            if (!out.isFile()) throw new Exception("signing produced nothing");
        }
    }
}
