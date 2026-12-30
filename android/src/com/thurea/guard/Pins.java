package com.thurea.guard;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import org.json.JSONObject;

/**
 * Pinned apps: patched YouTube / YouTube Music (built on the computer by pin/thurea-pin.sh with
 * Morphe's patches) plus MicroG-RE, which signs them in to Google as the official apps.
 *
 * Thurea installs them itself as device owner and claims update ownership, so nothing else
 * (not Play, not adb) can update them without you; Play can't anyway (different app name and
 * signature). While pinned, the official app is hidden and the pinned one can't be uninstalled.
 * The pin ends only when you tap Unpin in Thurea: the pinned app is removed and the official
 * app comes back (and updates from Play as normal).
 *
 * Recovery: every installed build is also kept in Thurea's private storage (pin-backup/), so
 * Repair / Pin again work on the phone alone — no computer needed. A pinned app or MicroG-RE
 * that goes missing is reinstalled from the backup automatically. When Thurea installs a newer
 * build it patched, the one before it is kept too (<app>.prev), so a build that turns out not to
 * work can be undone (goBack).
 */
final class Pins {
    static final String[] APPS = { "youtube", "music", "twitch" };

    /**
     * Apps you patch yourself on the phone (optional, your responsibility): app, the patched
     * package, the official app it stands in for, and the manager that builds it. Thurea adopts
     * whatever that manager installs — pins it, keeps a backup, hides the official app.
     */
    static final String[][] SELF = {
        { "youtube", "app.morphe.android.youtube", "com.google.android.youtube", "app.morphe.manager" },
        { "music", "app.morphe.android.apps.youtube.music", "com.google.android.apps.youtube.music", "app.morphe.manager" },
        { "twitch", "tv.twitch.android.app", "", "app.revanced.manager.flutter" } };

    /** Twitch signs in by itself; the YouTube apps go through MicroG-RE. */
    static boolean needsMicrog(String app) { return !"twitch".equals(app); }

    static boolean selfPatched(Context c, String app) { return "manager".equals(prefs(c).getString(app + ".source", "")); }
    static final String MICROG = "app.morphe.android.gms";
    /**
     * MicroG up to version 7. Version 8 (December 2026) is a new app beside it, signed with the same
     * key, and apps made with Morphe's patches from 2.8.0 on only sign in through that one.
     */
    static final String MICROG_OLD = "app.revanced.android.gms";
    static final String[] MICROGS = { MICROG, MICROG_OLD };
    /** MicroG-RE's signing certificate (SHA-256), as published in its README. */
    static final String MICROG_CERT = "0b6c9515afb195fac59601696ba0a7907a0b217ccf720b43148427ccf64343e7";

    /** True if the APK file is MicroG-RE signed with its published key. */
    static boolean genuineMicrog(Context c, File f) { return microgOf(c, f) != null; }

    /** Which MicroG the APK is ({@link #MICROG} or {@link #MICROG_OLD}); null unless it's MicroG's own build. */
    static String microgOf(Context c, File f) {
        if (f == null || !f.isFile()) return null;
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageArchiveInfo(f.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (pi == null || !(MICROG.equals(pi.packageName) || MICROG_OLD.equals(pi.packageName)) || pi.signingInfo == null) return null;
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            for (android.content.pm.Signature s : pi.signingInfo.getApkContentsSigners()) {
                StringBuilder h = new StringBuilder();
                for (byte b : md.digest(s.toByteArray())) h.append(String.format("%02x", b));
                if (MICROG_CERT.equals(h.toString())) return pi.packageName;
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** The MicroG on this phone: the new one if it's there, else the old one. */
    static String microg(Context c) { return installed(c, MICROG) || !installed(c, MICROG_OLD) ? MICROG : MICROG_OLD; }

    /** The MicroG a patched app signs in through: the patches name it in the app's manifest. */
    static String signIn(Context c, android.content.pm.PackageInfo app) {
        android.os.Bundle m = app == null || app.applicationInfo == null ? null : app.applicationInfo.metaData;
        if (m != null) for (String g : MICROGS) if (m.containsKey(g + ".SPOOFED_PACKAGE_NAME")) return g;
        return microg(c);
    }

    /** The same for the pinned `app` on this phone. */
    private static String signIn(Context c, String app) {
        try { return signIn(c, c.getPackageManager().getPackageInfo(prefs(c).getString(app + ".package", ""), PackageManager.GET_META_DATA)); }
        catch (Exception e) { return microg(c); }
    }

    /** The same for a build kept on the phone. */
    static String signIn(Context c, File apk) {
        return signIn(c, c.getPackageManager().getPackageArchiveInfo(apk.getPath(), PackageManager.GET_META_DATA));
    }

    /** Can the pinned `app` not sign in, because the MicroG it uses isn't here? */
    private static boolean noMicrog(Context c, String app) { return needsMicrog(app) && !installed(c, signIn(c, app)); }

    /** Does a pinned app, or a build kept to go back to, sign in through the MicroG named `g`? */
    private static boolean wanted(Context c, String g) {
        for (String app : APPS) {
            if (!needsMicrog(app) || !isPinned(c, app)) continue;
            if (g.equals(signIn(c, app)) || (hasPrevious(c, app) && g.equals(signIn(c, previous(c, app))))) return true;
        }
        return false;
    }

    /**
     * MicroG and the pinned apps' uninstall lock. The old MicroG is let go once nothing here needs it:
     * the new one takes the accounts over by itself, and then offers to remove it.
     */
    private static void lockMicrog(Context c) {
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        for (String g : MICROGS) if (installed(c, g)) {
            try { dpm.setUninstallBlocked(Policy.admin(c), g, g.equals(MICROG) || !installed(c, MICROG) || wanted(c, MICROG_OLD)); } catch (Exception ignored) {}
        }
    }

    private static final String PREFS = "pins";

    static String label(String app) { return "youtube".equals(app) ? "YouTube" : "twitch".equals(app) ? "Twitch" : "YouTube Music"; }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    static File dir(Context c) { return new File(c.getExternalFilesDir(null), "pins"); }

    /** Private copies of the builds Thurea installed, for Repair / Pin again. */
    static File backup(Context c, String item) { return new File(new File(c.getFilesDir(), "pin-backup"), item + ".apk"); }

    static boolean hasBackup(Context c, String item) {
        return backup(c, item).isFile() && ("microg".equals(item) || prefs(c).contains(item + ".bk.package"));
    }

    static String backupVersion(Context c, String app) { return prefs(c).getString(app + ".bk.version", "?"); }

    /** The build before the one in the backup: what "Go back" installs. */
    static File previous(Context c, String app) { return new File(new File(c.getFilesDir(), "pin-backup"), app + ".prev.apk"); }

    static boolean hasPrevious(Context c, String app) { return previous(c, app).isFile() && prefs(c).contains(app + ".prev.package"); }

    static String previousVersion(Context c, String app) { return prefs(c).getString(app + ".prev.version", "?"); }

    private static final String[] ABOUT = { "package", "official", "version", "patches" };

    /** Forgets the previous build (it's the one in use again, or the phone needs the room). */
    static void dropPrevious(Context c, String app) {
        previous(c, app).delete();
        SharedPreferences.Editor e = prefs(c).edit();
        for (String k : ABOUT) e.remove(app + ".prev." + k);
        e.commit();
    }

    static boolean busy(Context c) { return !prefs(c).getString("queue", "").isEmpty(); }

    /** Is `app` in the queue (being installed, or next)? */
    static boolean installing(Context c, String app) { return ("," + prefs(c).getString("queue", "") + ",").contains("," + app + ","); }

    /** What's wrong with a pinned app, or null if it's fine. */
    static String problem(Context c, String app) {
        if (!isPinned(c, app)) return null;
        String pkg = prefs(c).getString(app + ".package", "");
        if (!installed(c, pkg)) return "missing";
        if (noMicrog(c, app)) return "MicroG-RE (sign-in) is missing";
        if (Build.VERSION.SDK_INT >= 30 && !trustedInstaller(c, app, installer(c, pkg))) return "replaced outside Thurea";
        String v = installedVersion(c, pkg);
        if (v != null && !v.equals(prefs(c).getString(app + ".version", v))) return "version changed to " + v;
        return null;
    }

    static boolean isPinned(Context c, String app) { return prefs(c).contains(app + ".package"); }

    /** Thurea itself, or (for apps you patch yourself) their manager. */
    static boolean trustedInstaller(Context c, String app, String inst) {
        if (c.getPackageName().equals(inst)) return true;
        if (!selfPatched(c, app)) return false;
        for (String[] x : SELF) if (x[0].equals(app) && x[3].equals(inst)) return true;
        return false;
    }

    // ── Adopting apps you patched yourself (Morphe Manager / ReVanced Manager) ──

    /** From Policy.apply: pin anything a manager installed, or take its newer build. */
    static String adopt(Context c) {
        if (!Policy.isOwner(c) || busy(c)) return "";
        StringBuilder r = new StringBuilder();
        SharedPreferences sp = prefs(c);
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName a = Policy.admin(c);
        for (String[] x : SELF) {
            String app = x[0], pkg = x[1], official = x[2], manager = x[3];
            if (!installed(c, pkg) || !manager.equals(installer(c, pkg))) continue;
            String v = installedVersion(c, pkg);
            boolean pinned = isPinned(c, app);
            if (pinned && !selfPatched(c, app)) continue;              // a computer-built pin: leave it alone
            if (pinned && v != null && v.equals(sp.getString(app + ".version", ""))) continue;
            // Back up the installed APK (single-file builds only — that's what the managers install).
            boolean bk = false;
            try {
                android.content.pm.ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
                if (ai.splitSourceDirs == null || ai.splitSourceDirs.length == 0)
                    bk = keep(new File(ai.sourceDir), backup(c, app));
            } catch (Exception ignored) {}
            String patches = "Morphe Manager";
            if (manager.startsWith("app.revanced")) patches = "ReVanced Manager";
            SharedPreferences.Editor e = sp.edit()
                .putString(app + ".package", pkg).putString(app + ".official", official)
                .putString(app + ".version", v == null ? "?" : v).putString(app + ".patches", patches)
                .putString(app + ".source", "manager").remove(app + ".warned");
            if (!pinned) e.putLong(app + ".since", System.currentTimeMillis());
            if (bk) for (String[] kv : new String[][]{ { "package", pkg }, { "official", official }, { "version", v == null ? "?" : v }, { "patches", patches } })
                e.putString(app + ".bk." + kv[0], kv[1]);
            e.commit();
            try { dpm.setUninstallBlocked(a, pkg, true); } catch (Exception ignored) {}
            if (!official.isEmpty()) { try { dpm.setApplicationHidden(a, official, true); } catch (Exception ignored) {} }
            if (needsMicrog(app)) lockMicrog(c);
            String what = pinned ? label(app) + " updated to " + v : label(app) + " " + v + " pinned";
            r.append("✓ ").append(what).append(" (patched by you in ").append(patches).append(")\n");
            notify(c, 3, pinned ? label(app) + " updated" : label(app) + " pinned",
                what + (official.isEmpty() ? "." : ". The official app is hidden until you unpin.") + (bk ? " A backup is kept on the phone." : ""));
        }
        return r.toString();
    }

    /**
     * Patched apps this phone already has that Thurea hasn't pinned: they came with the phone's
     * previous device owner, which handed the phone over to Thurea. Pins each one and reinstalls
     * it from a copy of the installed APK (same version, so its data and sign-in stay), so only
     * Thurea may update it from now on; the copy becomes the backup. MicroG-RE stays as it is.
     * From Policy.apply, so it also runs right after ownership is handed over.
     */
    static String takeOver(Context c) {
        if (!Policy.isOwner(c) || busy(c)) return "";
        StringBuilder r = new StringBuilder();
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName a = Policy.admin(c);
        List<String> queue = new ArrayList<>();
        SharedPreferences.Editor e = prefs(c).edit();
        for (String[] x : SELF) {
            String app = x[0], pkg = x[1], official = x[2], manager = x[3];
            if (isPinned(c, app) || !installed(c, pkg)) continue;
            String inst = installer(c, pkg);
            if (manager.equals(inst) || c.getPackageName().equals(inst)) continue;   // adopt() / already ours
            File src;
            try {
                android.content.pm.ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
                if (ai.splitSourceDirs != null && ai.splitSourceDirs.length > 0) {
                    r.append("! ").append(label(app)).append(" is a split install — pin it again from the computer\n");
                    continue;
                }
                src = new File(ai.sourceDir);
            } catch (Exception ex) { continue; }
            File staged = new File(dir(c), "takeover-" + app + ".apk");   // deleted by finish()
            if (!keep(src, staged)) { r.append("! Couldn't copy ").append(label(app)).append('\n'); continue; }
            String v = installedVersion(c, pkg);
            if (v == null) v = "?";
            for (String[] kv : new String[][]{ { "package", pkg }, { "official", official }, { "version", v }, { "patches", "Morphe" } })
                e.putString("new." + app + "." + kv[0], kv[1]);
            e.putString("new." + app + ".src", staged.getPath()).putBoolean("new." + app + ".fresh", false)
             .remove("new." + app + ".source").remove("new." + app + ".back");
            try { dpm.setUninstallBlocked(a, pkg, true); } catch (Exception ignored) {}
            if (!official.isEmpty()) { try { dpm.setApplicationHidden(a, official, true); } catch (Exception ignored) {} }
            queue.add(app);
            r.append("✓ Taking over the pinned ").append(label(app)).append(' ').append(v).append('\n');
        }
        if (installed(c, microg(c))) {
            lockMicrog(c);
            if (!hasBackup(c, "microg")) {
                try {
                    File m = new File(c.getPackageManager().getApplicationInfo(microg(c), 0).sourceDir);
                    if (genuineMicrog(c, m)) keep(m, backup(c, "microg"));
                } catch (Exception ignored) {}
            }
        }
        if (queue.isEmpty()) return r.toString();
        e.putString("queue", String.join(",", queue)).putString("log", "").commit();
        next(c);
        return r.toString();
    }

    static boolean installed(Context c, String pkg) {
        try { c.getPackageManager().getPackageInfo(pkg, 0); return true; } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    /** Who installed (and may update) the package; null if unknown. Android 11+. */
    static String installer(Context c, String pkg) {
        try { return c.getPackageManager().getInstallSourceInfo(pkg).getInstallingPackageName(); } catch (Exception e) { return null; }
    }

    static String installedVersion(Context c, String pkg) {
        try { return c.getPackageManager().getPackageInfo(pkg, 0).versionName; } catch (Exception e) { return null; }
    }

    /** Packages Thurea must never hide or treat as browsers. */
    static Set<String> packages(Context c) {
        Set<String> s = new HashSet<>();
        s.add(MICROG_OLD);
        for (String a : APPS) { String p = prefs(c).getString(a + ".package", null); if (p != null) s.add(p); }
        return s;
    }

    /** The apps whose own boxes Thurea answers: the pinned ones and both MicroGs. */
    static Set<String> watched(Context c) {
        Set<String> s = packages(c);
        s.add(MICROG);
        return s;
    }

    // ── Install (started by thurea-pin.sh push → MainActivity --ez install_pins true) ──

    /** Queues MicroG-RE then every pushed app that isn't pinned yet, and starts installing. */
    static String startInstall(Context c) {
        if (!Policy.isOwner(c)) return "Thurea isn't the device owner — can't pin apps.";
        Properties p = new Properties();
        try (InputStream in = new FileInputStream(new File(dir(c), "pins.properties"))) { p.load(in); }
        catch (Exception e) { return "No pinned builds found on the phone (run thurea-pin.sh push)."; }
        List<String> queue = new ArrayList<>();
        StringBuilder skipped = new StringBuilder();
        for (String a : APPS) {
            if (p.getProperty(a + ".apk") == null) continue;
            if (isPinned(c, a) && installed(c, prefs(c).getString(a + ".package", ""))) {
                skipped.append(label(a)).append(" is pinned at ").append(prefs(c).getString(a + ".version", "?"))
                       .append(" — unpin it first to change version.\n");
                continue;
            }
            queue.add(a);
        }
        String pushed = p.getProperty("microg.apk") == null ? null : microgOf(c, new File(dir(c), p.getProperty("microg.apk")));
        boolean needMicrog = pushed != null && !installed(c, pushed);
        if (queue.isEmpty() && !needMicrog) { result(c, skipped.length() > 0 ? skipped.toString() : "Nothing to install."); return skipped.toString(); }
        queue.add(0, "microg");
        SharedPreferences.Editor e = prefs(c).edit().putString("queue", String.join(",", queue)).putString("log", skipped.toString());
        for (String k : p.stringPropertyNames()) e.putString("new." + k, p.getProperty(k));
        for (String k : new String[]{ "microg", "youtube", "music" })
            if (p.getProperty(k + ".apk") != null) e.putString("new." + k + ".src", new File(dir(c), p.getProperty(k + ".apk")).getPath()).remove("new." + k + ".fresh")
                .remove("new." + k + ".source").remove("new." + k + ".back");
        e.apply();
        next(c);
        List<String> names = new ArrayList<>();
        for (String a : queue.subList(1, queue.size())) names.add("music".equals(a) ? "YT Music" : label(a));
        return names.isEmpty() ? "Installing MicroG-RE…" : "Installing " + String.join(" & ", names) + "…";
    }

    /** Installs the next queued item; PinReceiver calls back when Android has finished. */
    static void next(Context c) {
        SharedPreferences sp = prefs(c);
        String q = sp.getString("queue", "");
        if (q.isEmpty()) { finish(c); return; }
        sp.edit().putLong("queue.at", System.currentTimeMillis()).commit();
        String item = q.split(",")[0];
        String src = sp.getString("new." + item + ".src", null);
        File f = src == null ? null : new File(src);
        String pkg = "microg".equals(item) ? microgOf(c, f) : sp.getString("new." + item + ".package", null);
        if ("microg".equals(item) && installed(c, pkg != null ? pkg : microg(c)) && !sp.getBoolean("new.microg.update", false)) {   // already there: keep it (it holds your sign-in)
            new Thread(() -> {
                if (pkg != null && !f.equals(backup(c, "microg"))) keep(f, backup(c, "microg"));
                done(c, item, true, "MicroG-RE already installed");
            }).start();
            return;
        }
        if (f == null || !f.isFile()) { done(c, item, false, "file missing"); return; }
        if (pkg == null) { done(c, item, false, "microg".equals(item) ? "not MicroG-RE's official signature — not installed" : "file missing"); return; }
        // Repair of a build that can't go on top of what's installed (other version / signature): remove it first.
        if (sp.getBoolean("new." + item + ".fresh", false) && installed(c, pkg)) {
            try { c.getSystemService(DevicePolicyManager.class).setUninstallBlocked(Policy.admin(c), pkg, false); } catch (Exception ignored) {}
            Intent cb = new Intent(c, PinReceiver.class).putExtra("op", "cleared").putExtra("item", item);
            c.getPackageManager().getPackageInstaller().uninstall(pkg,
                PendingIntent.getBroadcast(c, item.hashCode() + 7, cb, PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender());
            return;
        }
        new Thread(() -> {
            try {
                // Keep a private copy for Repair / Pin again (unless installing from that copy).
                File bk = backup(c, item);
                if (!f.equals(bk)) keep(f, new File(bk.getPath() + ".new"));
                PackageInstaller pi = c.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setAppPackageName(pkg);
                if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                // Only Thurea may update it from now on (Android 14+).
                if (Build.VERSION.SDK_INT >= 34) params.setRequestUpdateOwnership(true);
                int id = pi.createSession(params);
                try (PackageInstaller.Session s = pi.openSession(id)) {
                    try (InputStream in = new FileInputStream(f); OutputStream out = s.openWrite("base.apk", 0, f.length())) {
                        byte[] buf = new byte[1 << 16]; int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        s.fsync(out);
                    }
                    Intent cb = new Intent(c, PinReceiver.class).putExtra("op", "install").putExtra("item", item);
                    s.commit(PendingIntent.getBroadcast(c, id, cb, PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender());
                }
            } catch (Exception ex) { done(c, item, false, ex.getMessage()); }
        }).start();
    }

    /** The old build was removed for a fresh reinstall (from PinReceiver). */
    static void cleared(Context c, String item, boolean ok, String msg) {
        if (!ok) { done(c, item, false, "couldn't remove the old copy: " + msg); return; }
        prefs(c).edit().remove("new." + item + ".fresh").commit();
        next(c);
    }

    /**
     * An install Android never answered (the phone restarted, or Thurea was updated, halfway):
     * without this the queue stays busy for good and nothing is repaired or patched again. After 20
     * minutes it's dropped; enforce() then puts back an app that was removed for its new build.
     */
    static String unstick(Context c) {
        SharedPreferences sp = prefs(c);
        if (!busy(c)) return "";
        long now = System.currentTimeMillis(), at = sp.getLong("queue.at", 0);
        if (at == 0 || at > now) { sp.edit().putLong("queue.at", now).commit(); return ""; }     // only just queued: count from here
        if (now - at < 20 * 60_000L) return "";
        sp.edit().remove("queue").remove("queue.at").remove("repairing").remove("log").commit();
        return "! An app install was interrupted — Thurea is checking the pinned apps again\n";
    }

    private static boolean keep(File from, File to) {
        to.getParentFile().mkdirs();
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[1 << 16]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return true;
        } catch (Exception e) { to.delete(); return false; }
    }

    /**
     * A finished install: promote its staged backup copy. The build it replaces becomes the
     * previous one if Thurea patched both, unless this install was itself going back to it.
     */
    private static void promote(Context c, String item) {
        File bk = backup(c, item), staged = new File(bk.getPath() + ".new");
        if (!staged.isFile()) return;
        SharedPreferences sp = prefs(c);
        boolean back = sp.getBoolean("new." + item + ".back", false);
        if (!back && "thurea".equals(sp.getString("new." + item + ".source", "")) && "thurea".equals(sp.getString(item + ".source", ""))
                && hasBackup(c, item) && isPinned(c, item)
                && !(same(sp, item, "version") && same(sp, item, "patches")) && bk.renameTo(previous(c, item))) {
            SharedPreferences.Editor e = sp.edit();
            for (String k : ABOUT) e.putString(item + ".prev." + k, sp.getString(item + ".bk." + k, ""));
            e.commit();
        }
        if (staged.renameTo(bk) && back) dropPrevious(c, item);
    }

    /** Is the new build's `k` the same as the backup's? */
    private static boolean same(SharedPreferences sp, String item, String k) {
        return sp.getString("new." + item + "." + k, "").equals(sp.getString(item + ".bk." + k, ""));
    }

    /**
     * Reinstalls a pinned app (and MicroG-RE if needed) from the phone's backup, restoring Thurea's
     * lock on it; also re-pins an app that was unpinned. Keeps the app's data when the backup is
     * the same version as what's installed. Returns a message for the screen.
     */
    static String repair(Context c, String app) {
        if (!Policy.isOwner(c)) return "Thurea isn't the device owner — can't repair.";
        if (busy(c)) return "Already working on it…";
        if (!hasBackup(c, app)) return "No backup of " + label(app) + " on the phone." + (selfPatched(c, app) ? " Patch it again in its manager." : " Plug into the computer and run thurea-pin.sh push.");
        // Only the new MicroG is missing, and the phone has no copy of it: putting YouTube back wouldn't help.
        if (noMicrog(c, app) && installed(c, prefs(c).getString(app + ".package", "")) && !signIn(c, app).equals(microgOf(c, backup(c, "microg")))) {
            new Thread(() -> { if (!updateMicrog(c, true)) notify(c, 6, "MicroG-RE couldn't be downloaded", "Check the internet connection, then tap Repair again."); }).start();
            return "Getting MicroG-RE, so " + label(app) + " can sign in…";
        }
        reinstall(c, app, "bk", backup(c, app));
        return (isPinned(c, app) ? "Repairing " : "Pinning ") + label(app) + " " + backupVersion(c, app) + "…";
    }

    /**
     * Puts back the build before the current one, which doesn't work. Its Morphe patches release is
     * skipped from then on (Builds.skip), so the next check doesn't install it again.
     */
    static String goBack(Context c, String app) {
        if (!Policy.isOwner(c)) return "Thurea isn't the device owner — can't go back.";
        if (busy(c)) return "Already working on it…";
        if (!hasPrevious(c, app)) return "No earlier " + label(app) + " on the phone.";
        Builds.skip(c, app);
        reinstall(c, app, "prev", previous(c, app));
        return "Going back to " + label(app) + " " + previousVersion(c, app) + "…";
    }

    /** Queues a build kept on the phone (`which`: "bk" or "prev"), and MicroG-RE if it's missing. */
    private static void reinstall(Context c, String app, String which, File from) {
        SharedPreferences sp = prefs(c);
        String have = installedVersion(c, sp.getString(app + "." + which + ".package", ""));
        boolean fresh = have != null && !have.equals(sp.getString(app + "." + which + ".version", "?"));
        SharedPreferences.Editor e = sp.edit();
        for (String k : ABOUT) e.putString("new." + app + "." + k, sp.getString(app + "." + which + "." + k, ""));
        e.putString("new." + app + ".src", from.getPath()).putBoolean("new." + app + ".fresh", fresh)
         .remove("new." + app + ".source").putBoolean("new." + app + ".back", "prev".equals(which));
        e.putString("new.microg.src", backup(c, "microg").getPath());
        e.putString("queue", needsMicrog(app) ? "microg," + app : app).putString("log", "").putString("repairing", app).commit();
        next(c);
    }

    /**
     * The pinned app keeps crashing and there's no earlier build to go back to: removes it and
     * brings the official one back, until newer patches are out (Builds.skip was called). Unlike
     * unpinning, automatic patching stays on.
     */
    static void officialForNow(Context c, String app) {
        prefs(c).edit().putBoolean(app + ".fallback", true).commit();
        unpin(c, app);
    }

    /** One queued item finished (from PinReceiver). */
    static void done(Context c, String item, boolean ok, String msg) {
        SharedPreferences sp = prefs(c);
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName a = Policy.admin(c);
        StringBuilder log = new StringBuilder(sp.getString("log", ""));
        boolean restore = false;        // install the backup next: the new build failed and the old one is gone
        // Is the backup now the build just installed? (Not if copying it failed: the phone may be full.)
        boolean kept = ok && !"microg".equals(item) && (new File(backup(c, item).getPath() + ".new").isFile()
            || backup(c, item).getPath().equals(sp.getString("new." + item + ".src", "")));
        if (ok && !"microg".equals(item)) promote(c, item);     // (writes prefs of its own, so before the editor below)
        SharedPreferences.Editor e = sp.edit();
        if ("microg".equals(item)) {
            if (ok) {
                promote(c, "microg");
                if (hasBackup(c, "microg")) Builds.readyFile(c, "microg").delete();      // (the backup is a copy)
                if (sp.getBoolean("new.microg.update", false)) {
                    log.append("✓ MicroG-RE updated to ").append(installedVersion(c, microg(c))).append('\n');
                    new File(c.getFilesDir(), "microg-update.apk").delete();
                }
                e.remove("new.microg.update");
                lockMicrog(c);
                AccountHelper.fixMicrogBattery(c);      // no-op once the computer has set it
                try { dpm.setPermissionGrantState(a, microg(c), "android.permission.POST_NOTIFICATIONS", DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED); } catch (Exception ignored) {}
                log.append("✓ MicroG-RE ready (Google sign-in for pinned apps)\n");
            } else {
                log.append("! MicroG-RE failed: ").append(msg).append(" — pinned apps can't sign in without it\n");
            }
        } else {
            String pkg = sp.getString("new." + item + ".package", "");
            if (ok) {
                try { dpm.setUninstallBlocked(a, pkg, true); } catch (Exception ignored) {}
                String official = sp.getString("new." + item + ".official", "");
                if (kept) for (String k : ABOUT)
                    e.putString(item + ".bk." + k, sp.getString("new." + item + "." + k, ""));
                if (!official.isEmpty()) { try { dpm.setApplicationHidden(a, official, true); } catch (Exception ignored) {} }
                e.putString(item + ".package", pkg)
                 .putString(item + ".official", official)
                 .putString(item + ".version", sp.getString("new." + item + ".version", "?"))
                 .putString(item + ".patches", sp.getString("new." + item + ".patches", "?"))
                 .putLong(item + ".since", System.currentTimeMillis())
                 .remove(item + ".warned");
                String source = sp.getString("new." + item + ".source", null);
                if (source != null) e.putString(item + ".source", source);
                if ("thurea".equals(source == null ? sp.getString(item + ".source", "") : source))
                    Builds.installed(c, item, sp.getString("new." + item + ".version", "?"), sp.getString("new." + item + ".patches", ""));
                log.append("✓ ").append(label(item)).append(' ').append(sp.getString("new." + item + ".version", ""))
                   .append(" pinned (official app hidden until you unpin)\n");
            } else {
                new File(backup(c, item).getPath() + ".new").delete();
                log.append("! ").append(label(item)).append(" failed: ").append(msg).append('\n');
                boolean gone = isPinned(c, item) && !installed(c, sp.getString(item + ".package", ""));
                boolean wasNew = sp.contains("new." + item + ".source");       // a new build, not a repair or going back
                if (wasNew) Builds.notInstalled(c, item, sp.getString("new." + item + ".patches", ""), msg);
                // Never leave you without the app: if the pinned one is gone (it was removed to make
                // way), put back the build from before; failing that, bring back the official one.
                if (gone && wasNew && hasBackup(c, item)) {
                    restore = true;
                    for (String k : ABOUT) e.putString("new." + item + "." + k, sp.getString(item + ".bk." + k, ""));
                    e.putString("new." + item + ".src", backup(c, item).getPath());
                    log.append("  Putting ").append(label(item)).append(' ').append(backupVersion(c, item)).append(" back.\n");
                } else if (gone) {
                    try { dpm.setApplicationHidden(a, sp.getString(item + ".official", ""), false); } catch (Exception ignored) {}
                    e.remove(item + ".package");
                    log.append("  The official ").append(label(item)).append(" is back for now.\n");
                }
            }
        }
        e.remove("new." + item + ".source").remove("new." + item + ".back").remove("new." + item + ".fresh");
        String q = sp.getString("queue", "");
        if (restore) { e.putString("log", log.toString()).commit(); next(c); return; }    // the same item again, from its backup
        int comma = q.indexOf(',');
        e.putString("queue", comma < 0 ? "" : q.substring(comma + 1)).putString("log", log.toString()).commit();
        next(c);
    }

    private static void finish(Context c) {
        String log = prefs(c).getString("log", "");
        result(c, log);
        prefs(c).edit().remove("log").remove("repairing").remove("queue.at").apply();
        for (File f : dir(c).listFiles() == null ? new File[0] : dir(c).listFiles()) if (f.getName().endsWith(".apk")) f.delete();
        // An update that went as planned, or left the app you have in place, isn't worth interrupting you:
        // the Pinned apps screen shows it (and Builds tells you if it keeps failing).
        boolean quiet = prefs(c).getBoolean("quiet", false) && !log.contains("back");
        prefs(c).edit().remove("quiet").apply();
        if (!quiet) notify(c, 3, "Pinned apps", log.trim().isEmpty() ? "Done." : log.trim());
    }

    /** Written for thurea-pin.sh, which waits for it. */
    private static void result(Context c, String text) {
        try (OutputStream o = new FileOutputStream(new File(dir(c), "result.txt"))) { o.write(text.getBytes()); } catch (Exception ignored) {}
    }

    // ── Unpin (only from Thurea's screen) ──

    static void unpin(Context c, String app) {
        String pkg = prefs(c).getString(app + ".package", null);
        if (pkg == null) return;
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        try { dpm.setUninstallBlocked(Policy.admin(c), pkg, false); } catch (Exception ignored) {}
        Intent cb = new Intent(c, PinReceiver.class).putExtra("op", "unpin").putExtra("item", app);
        c.getPackageManager().getPackageInstaller().uninstall(pkg,
            PendingIntent.getBroadcast(c, app.hashCode(), cb, PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender());
    }

    static void unpinned(Context c, String app, boolean ok, String msg) {
        SharedPreferences sp = prefs(c);
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        boolean fallback = sp.getBoolean(app + ".fallback", false);
        sp.edit().remove(app + ".fallback").commit();
        if (!ok) {
            try { dpm.setUninstallBlocked(Policy.admin(c), sp.getString(app + ".package", ""), true); } catch (Exception ignored) {}
            notify(c, 3, "Unpin failed", label(app) + ": " + msg);
            return;
        }
        try { dpm.setApplicationHidden(Policy.admin(c), sp.getString(app + ".official", ""), false); } catch (Exception ignored) {}
        sp.edit().remove(app + ".package").remove(app + ".official").remove(app + ".version").remove(app + ".patches").remove(app + ".since")
          .remove(app + ".warned").remove(app + ".source").commit();
        dropPrevious(c, app);
        if (fallback) {        // the patched build kept crashing: don't offer it again; MicroG-RE stays for the next one
            backup(c, app).delete();
            SharedPreferences.Editor e = sp.edit();
            for (String k : ABOUT) e.remove(app + ".bk." + k);
            e.commit();
            notify(c, 5, "The official " + label(app) + " is back for now", "The patched " + label(app)
                + " kept crashing, so Thurea removed it. Thurea patches " + label(app) + " again when Morphe releases newer patches.");
            return;
        }
        // You unpinned it: no more automatic patching.
        if ("twitch".equals(app)) Patcher.stop(c); else Morphe.stop(c, app);
        boolean any = false;
        for (String a : APPS) any |= isPinned(c, a) && needsMicrog(a);
        if (!any) {        // nothing left that signs in through MicroG-RE
            for (String g : MICROGS) if (installed(c, g)) {
                try { dpm.setUninstallBlocked(Policy.admin(c), g, false); } catch (Exception ignored) {}
                c.getPackageManager().getPackageInstaller().uninstall(g,
                    PendingIntent.getBroadcast(c, 99, new Intent(c, PinReceiver.class).putExtra("op", "noop"), PendingIntent.FLAG_MUTABLE).getIntentSender());
            }
        }
        notify(c, 3, label(app) + " unpinned", "twitch".equals(app) ? "The patched Twitch is removed. Get the official Twitch from the Play Store if you want it."
            : "The official " + label(app) + " is back and updates from the Play Store again.");
    }

    // ── Kept in force by Policy.apply() ──

    static String enforce(Context c) {
        if (!Policy.isOwner(c)) return "";
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName a = Policy.admin(c);
        StringBuilder r = new StringBuilder();
        // MicroG-RE must be exempt from battery optimisation, or the pinned apps ask on every launch.
        boolean anyPinned = false;
        for (String app : APPS) anyPinned |= isPinned(c, app) && needsMicrog(app);
        if (anyPinned && installed(c, microg(c)) && !AccountHelper.microgExempt(c) && !AccountHelper.batteryPending(c)) AccountHelper.fixMicrogBattery(c);
        else if (AccountHelper.battery(c).contains("until") && !AccountHelper.batteryPending(c)) {    // done: switch the helper off
            AccountHelper.battery(c).edit().clear().apply();
            if (AccountHelper.prefs(c).getString("mode", "").isEmpty()) AccountHelper.setEnabled(c, false);
        }
        // Sign-in helper past its 30 minutes and nothing else for it to do: off.
        if (System.currentTimeMillis() > AccountHelper.prefs(c).getLong("until", 0) && !AccountHelper.batteryPending(c))
            AccountHelper.start(c, "off", null);
        for (String app : APPS) {
            if (!isPinned(c, app)) continue;
            SharedPreferences sp = prefs(c);
            String pkg = sp.getString(app + ".package", ""), official = sp.getString(app + ".official", "");
            if (installed(c, pkg)) {
                try { dpm.setUninstallBlocked(a, pkg, true); } catch (Exception ignored) {}
                if (!official.isEmpty()) { try { dpm.setApplicationHidden(a, official, true); } catch (Exception ignored) {} }
                if (needsMicrog(app)) lockMicrog(c);
                String v = installedVersion(c, pkg);
                // Replaced outside Thurea (only possible over USB debugging, and only with this computer's
                // signing key)? Android then drops Thurea's update ownership — say so.
                boolean outside = Build.VERSION.SDK_INT >= 30 && !trustedInstaller(c, app, installer(c, pkg));
                boolean changed = v != null && !v.equals(sp.getString(app + ".version", v));
                boolean noMicrog = noMicrog(c, app);
                if (noMicrog && !busy(c) && signIn(c, app).equals(microgOf(c, backup(c, "microg"))) && autoOk(c, "microg")) {
                    repair(c, app);       // MicroG-RE only (the app itself is the same version, so it stays as is)
                    r.append("! ").append(label(app)).append(": MicroG-RE was missing — reinstalling it from the backup\n");
                    continue;
                }
                r.append("📌 ").append(label(app)).append(" pinned at ").append(v)
                 .append(outside || changed || noMicrog ? " — ! " + problem(c, app) + ": tap Repair in Pinned apps" : "").append('\n');
                if ((outside || changed) && !sp.getBoolean(app + ".warned", false)) {
                    notify(c, 5, label(app) + " needs repair",
                        "The pinned " + label(app) + " was " + problem(c, app) + ". It's still pinned and can't be uninstalled. "
                        + "Tap to open Pinned apps, then Repair — no computer needed.");
                    sp.edit().putBoolean(app + ".warned", true).apply();
                }
            } else if (hasBackup(c, app) && !busy(c) && autoOk(c, app)) {    // gone somehow: put it back
                repair(c, app);
                r.append("! Pinned ").append(label(app)).append(" was missing — reinstalling it from the backup\n");
            } else if (!busy(c)) {   // no backup (or repair keeps failing): don't leave you without the app
                if (!official.isEmpty()) { try { dpm.setApplicationHidden(a, official, false); } catch (Exception ignored) {} }
                sp.edit().remove(app + ".package").apply();
                r.append("! Pinned ").append(label(app)).append(" was missing — official app restored\n");
            }
        }
        return r.toString();
    }

    // ── MicroG-RE updates: Thurea installs every new release itself (its own updater can't —
    //    installs from downloaded files are blocked on this phone). ──

    /** Every 6 hours (from ReapplyJob), or right away when MicroG shows "Update available" or you tap Repair. Background thread. True if one is being installed. */
    static synchronized boolean updateMicrog(Context c, boolean now) {
        if (!Policy.isOwner(c) || busy(c)) return false;
        // Not here, but a pinned app signs in through it: made with newer patches while the old MicroG was all there was.
        boolean missing = !installed(c, MICROG);
        if (missing && !wanted(c, MICROG)) return false;
        SharedPreferences sp = prefs(c);
        String checked = missing ? "microg.fetched" : "microg.checked";
        if (!now && System.currentTimeMillis() - sp.getLong(checked, 0) < (missing ? 1 : 6) * 3600_000L) return false;
        android.net.ConnectivityManager cm = c.getSystemService(android.net.ConnectivityManager.class);
        if (cm == null || cm.getActiveNetwork() == null || (cm.isActiveNetworkMetered() && !(now && missing))) return false;     // Wi-Fi only (it's ~100 MB)
        sp.edit().putLong(checked, System.currentTimeMillis()).apply();
        String tag, url;
        try {
            // The build for this phone's processor (the release has one per ABI, and one for all).
            JSONObject r = Morphe.microgRelease();
            if (!r.has("url")) return false;
            tag = r.getString("tag"); url = r.getString("url");
        } catch (Exception e) { return false; }
        String have = installedVersion(c, MICROG);
        if (!missing && (have == null || !newer(tag, have))) return false;
        File f = new File(c.getFilesDir(), "microg-update.apk");
        try {
            HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(20000); h.setReadTimeout(60000); h.setRequestProperty("User-Agent", "Thurea");
            try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                byte[] buf = new byte[1 << 16]; int n;
                long total = 0;
                while ((n = in.read(buf)) > 0) { out.write(buf, 0, n); if ((total += n) > 400L << 20) throw new java.io.IOException("too big"); }
            }
        } catch (Exception e) { f.delete(); return false; }
        // Must be MicroG-RE, newer, and signed by the same key as the one installed.
        PackageManager pm = c.getPackageManager();
        android.content.pm.PackageInfo pi = pm.getPackageArchiveInfo(f.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (pi == null || pi.signingInfo == null || (!missing && !sameSigner(c, pi)) || !MICROG.equals(microgOf(c, f))) {
            f.delete();
            notify(c, 6, "MicroG-RE update skipped", "The download for " + tag + " didn't match the installed MicroG-RE's signature, so Thurea didn't install it.");
            return false;
        }
        sp.edit().putString("queue", "microg").putString("log", "").putString("new.microg.src", f.getPath())
          .putBoolean("new.microg.update", true).putBoolean("quiet", true).commit();
        next(c);
        return true;
    }

    private static boolean sameSigner(Context c, android.content.pm.PackageInfo archive) {
        try {
            android.content.pm.SigningInfo now = c.getPackageManager().getPackageInfo(MICROG, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo;
            java.util.Set<String> a = new HashSet<>(), b = new HashSet<>();
            for (android.content.pm.Signature s : now.getApkContentsSigners()) a.add(s.toCharsString());
            for (android.content.pm.Signature s : archive.signingInfo.getApkContentsSigners()) b.add(s.toCharsString());
            return !a.isEmpty() && a.equals(b);
        } catch (Exception e) { return false; }
    }

    private static String get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000); h.setReadTimeout(15000);
        h.setRequestProperty("Accept", "application/vnd.github+json");
        h.setRequestProperty("User-Agent", "Thurea");
        try (InputStream in = h.getInputStream()) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0 && bo.size() < 1 << 20) bo.write(buf, 0, n);
            return bo.toString("UTF-8");
        }
    }

    // ── Hardening: the apps Thurea looks after can't be force-stopped, wiped or switched off ──

    /** Thurea, MicroG-RE, the pinned apps and the two allowed app stores (whichever are installed). */
    static List<String> guarded(Context c) {
        List<String> l = new ArrayList<>();
        l.add(c.getPackageName());
        for (String g : MICROGS) if (installed(c, g) && (g.equals(MICROG) || !installed(c, MICROG) || wanted(c, g))) l.add(g);
        for (String a : APPS) { String p = prefs(c).getString(a + ".package", null); if (p != null && installed(c, p)) l.add(p); }
        for (String p : Policy.allowedInstallers(c)) if (installed(c, p)) l.add(p);
        return l;
    }

    static String harden(Context c) {
        if (!Policy.isOwner(c)) return "";
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName a = Policy.admin(c);
        List<String> g = guarded(c);
        // Apps a parent hasn't approved on a child's phone stay frozen (FamilyMode), pinned or not.
        java.util.Set<String> childFrozen = FamilyMode.prefs(c).getStringSet("frozen", new java.util.HashSet<>());
        // No "Force stop" / "Clear storage" for these in Settings (Android 11+).
        if (Build.VERSION.SDK_INT >= 30) {
            List<String> protect = new ArrayList<>(g);
            protect.removeAll(childFrozen);       // frozen on a child's phone: Android can't freeze protected apps
            try { dpm.setUserControlDisabledPackages(a, protect); } catch (Exception ignored) {}
        }
        // Switched off (e.g. by Play Protect) or frozen by something else: bring it back.
        List<String> fixed = new ArrayList<>(), stuck = new ArrayList<>();
        for (String p : g) {
            android.content.pm.ApplicationInfo ai;
            try { ai = c.getPackageManager().getApplicationInfo(p, 0); } catch (Exception e) { continue; }
            boolean off = !ai.enabled, frozen = suspended(c, p) && !childFrozen.contains(p);
            if (!off && !frozen) continue;
            if (frozen) { try { dpm.setPackagesSuspended(a, new String[]{ p }, false); } catch (Exception ignored) {} }
            String app = null;
            for (String x : APPS) if (p.equals(prefs(c).getString(x + ".package", ""))) app = x;
            if (off && (app != null || microg(c).equals(p)) && !busy(c) && autoOk(c, "enable." + p)) {
                repair(c, app != null ? app : firstPinned(c));       // a fresh install switches it back on
                fixed.add(p);
            } else if (off || suspended(c, p)) stuck.add(p);
            else fixed.add(p);
        }
        if (!stuck.isEmpty() && !prefs(c).getBoolean("stuckWarned", false)) {
            notify(c, 7, "An app Thurea looks after was switched off",
                String.join(", ", stuck) + " was turned off by something on the phone. Thurea can't switch it back on by itself — plug the phone into the computer and run phone-setup.sh.");
            prefs(c).edit().putBoolean("stuckWarned", true).apply();
        } else if (stuck.isEmpty()) prefs(c).edit().remove("stuckWarned").apply();
        return fixed.isEmpty() ? "" : "! Switched back on: " + String.join(", ", fixed) + "\n";
    }

    private static boolean suspended(Context c, String p) {
        try { return c.getPackageManager().isPackageSuspended(p); } catch (Exception e) { return false; }
    }

    private static String firstPinned(Context c) {
        for (String x : APPS) if (isPinned(c, x)) return x;
        return APPS[0];
    }

    /** Automatic repairs at most once an hour per item, so a failing one can't loop. */
    private static boolean autoOk(Context c, String item) {
        SharedPreferences sp = prefs(c);
        if (System.currentTimeMillis() - sp.getLong(item + ".auto", 0) < 3600_000L) return false;
        sp.edit().putLong(item + ".auto", System.currentTimeMillis()).apply();
        return true;
    }

    // ── "YouTube Thurea update" notification: newer Morphe patches are out ──

    /** At most once a day, from ReapplyJob (background thread). Never updates anything itself. */
    static void checkForUpdate(Context c) {
        SharedPreferences sp = prefs(c);
        String current = null;
        // Only builds from the computer: Thurea's own (Twitch, and YouTube made on the phone) update by themselves.
        for (String a : APPS)
            if (isPinned(c, a) && needsMicrog(a) && !selfPatched(c, a) && !"thurea".equals(sp.getString(a + ".source", "")))
                current = sp.getString(a + ".patches", null);
        if (current == null) return;
        if (System.currentTimeMillis() - sp.getLong("checked", 0) < 24 * 3600_000L) return;
        sp.edit().putLong("checked", System.currentTimeMillis()).apply();
        String tag;
        try {
            JSONObject r = new JSONObject(Native.latestRelease(get("https://api.github.com/repos/MorpheApp/morphe-patches/releases/latest"), ""));
            if (!r.has("tag")) return;
            tag = r.getString("tag");
        } catch (Exception e) { return; }
        if (newer(tag, current) && !tag.equals(sp.getString("notified", ""))) {
            notify(c, 4, "YouTube Thurea update available",
                "Morphe patches " + tag + " are out (your pinned apps use " + current + "). Pinned apps never update by themselves.\n\n"
                + "To update: Thurea → Pinned apps → Unpin, then on the computer:\n~/Android/ThureaPhone/pin/thurea-pin.sh build\n~/Android/ThureaPhone/pin/thurea-pin.sh push");
            sp.edit().putString("notified", tag).apply();
        }
    }

    /** Is version a newer than b? (Thurea's Rust core: number by number.) */
    static boolean newer(String a, String b) { return Native.newerVersion(a, b); }

    static void notify(Context c, int id, String title, String text) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("pins", "Pinned apps", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, PageActivity.class).putExtra("page", PageActivity.PINS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String first = text.split("\n")[0];
        nm.notify(id, new Notification.Builder(c, "pins")
            .setSmallIcon(R.drawable.thurea_small)
            .setContentTitle(title)
            .setContentText(first)
            .setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true)
            .build());
    }
}
