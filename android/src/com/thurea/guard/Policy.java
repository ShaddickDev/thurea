package com.thurea.guard;

import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.UserManager;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Iterator;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Set;

/**
 * The phone's protection. Only works while Thurea is the device owner.
 * Safe mode is off on every phone (it starts without the Thurea helper). Factory reset is deliberately
 * left available for recovery, except on a child's phone (FamilyMode).
 */
final class Policy {
    static final String CHROME = "com.android.chrome";

    // The lists (browsers hidden on sight, browsers kept, allowed installers) and the blocklist
    // come from the family policy in Thurea's Rust core: the same policy the household's
    // computers enforce, kept in step over the mesh.
    static Set<String> browserList(Context c) { return Native.set(c, "android", "browsers"); }
    static Set<String> keep(Context c) { return Native.set(c, "android", "keep"); }
    static Set<String> allowedInstallers(Context c) { return Native.set(c, "android", "installers"); }

    static ComponentName admin(Context c) { return new ComponentName(c, AdminReceiver.class); }

    private static JSONObject json(String s) {
        try { return new JSONObject(s); } catch (Exception e) { return new JSONObject(); }
    }

    /** Managed settings as Android wants them: switches, numbers, lists of text and text. */
    static Bundle bundle(JSONObject o) {
        Bundle b = new Bundle();
        for (Iterator<String> it = o.keys(); it.hasNext();) {
            String k = it.next();
            Object v = o.opt(k);
            if (v instanceof Boolean) b.putBoolean(k, (Boolean) v);
            else if (v instanceof Integer) b.putInt(k, (Integer) v);
            else if (v instanceof JSONArray) {
                JSONArray a = (JSONArray) v;
                String[] l = new String[a.length()];
                for (int i = 0; i < l.length; i++) l[i] = a.optString(i);
                b.putStringArray(k, l);
            } else if (v != null && v != JSONObject.NULL) b.putString(k, v.toString());
        }
        return b;
    }

    /** Does this network let us connect to host:port (within a few seconds)? Off the main thread. */
    static boolean reachable(String host, int port) {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress(host, port), 5000);
            return true;
        } catch (Exception e) { return false; }
    }

    static boolean isOwner(Context c) {
        return c.getSystemService(DevicePolicyManager.class).isDeviceOwnerApp(c.getPackageName());
    }

    /** One part of the protection. If it fails it says so, and the other parts still run. */
    private interface Step { String run() throws Exception; }

    private static String step(String what, Step s) {
        try { return s.run(); }
        catch (Throwable e) {
            android.util.Log.w("Thurea", what, e);
            return "! " + what + ": " + e + "\n";
        }
    }

    /** What the parts of apply() that need no network did: the report, and the family plan it used. */
    static final class Local {
        String text = "";
        JSONObject plan = new JSONObject();
    }

    /** Applies every setting; returns a short report for the screen. Off the main thread. */
    static String apply(Context c) {
        if (!isOwner(c)) return usedPhone(c);
        // Whatever needs no network goes first, so a slow network never delays hiding a new app.
        Local l = local(c);
        final boolean[] doh = { false };
        String dns = step("Family DNS", () -> familyDns(c, l.plan, doh));
        return dns + l.text + managed(c, l.plan, doh[0]);
    }

    /**
     * Everything that works without the network: child mode, restrictions, the install guard,
     * other browsers and adult apps. One at a time, so two passes never undo each other.
     */
    static synchronized Local local(Context c) {
        Local l = new Local();
        if (!isOwner(c)) return l;
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName a = admin(c);
        StringBuilder r = new StringBuilder();

        // 1. Adult's or child's phone? (from the parent-signed family policy)
        try { l.plan = FamilyMode.plan(c); }
        catch (Throwable e) {
            l.plan = FamilyMode.unknown(FamilyMode.prefs(c), FamilyMode.prefs(c).getBoolean("child", false));
            r.append("! Family rules: ").append(e).append('\n');
        }

        // 1b. Child mode: apps frozen until a parent approves, child-only restrictions. Before the
        // installer guard, which may freeze some of the same apps for its own reasons.
        r.append(step("Child mode", () -> FamilyMode.enforce(c, dpm, a, l.plan)));

        // 2. No other people/profiles.
        // A work profile, private space or cloned app would be a second phone inside this one, with
        // its own unwatched apps (each restriction exists only on newer Androids, hence the names).
        // Resetting the network settings would undo the family DNS until the next check.
        // Safe mode would start the phone without Thurea's helper. (After FamilyMode.enforce, which
        // lifts it with the other child-only restrictions when a phone stops being a child's.)
        for (String x : new String[]{ UserManager.DISALLOW_CONFIG_PRIVATE_DNS, UserManager.DISALLOW_SAFE_BOOT, UserManager.DISALLOW_ADD_USER,
                "no_add_managed_profile", "no_add_private_profile", "no_add_clone_profile", UserManager.DISALLOW_NETWORK_RESET }) {
            try { dpm.addUserRestriction(a, x); } catch (Exception ignored) {}
        }
        r.append(step("Installing apps", () -> installers(c, dpm, a)));

        // 3. Every other browser hidden, and every adult app.
        r.append(step("Other browsers", () -> {
            List<String> hidden = new ArrayList<>();
            for (String p : browsers(c)) {
                try { if (dpm.setApplicationHidden(a, p, true)) hidden.add(p); } catch (Exception ignored) {}
            }
            return "✓ Other browsers hidden: " + (hidden.isEmpty() ? "none found" : String.join(", ", hidden)) + "\n";
        }));
        r.append(step("Adult apps", () -> adultApps(c, dpm, a)));
        l.text = r.toString();
        return l;
    }

    /** Did the last pass find a network that blocks the family DNS, and let the lock go for it? */
    static boolean dnsUnlocked(Context c) { return c.getSharedPreferences("dns", Context.MODE_PRIVATE).getBoolean("unlocked", false); }

    /**
     * Private DNS locked to a family DNS (whole phone while the VPN is off): Cloudflare for
     * Families, or for a child CleanBrowsing's Family filter (it also forces YouTube Restricted
     * Mode in every app). Android looks the host up over the network here, which it forbids on
     * the main thread. The host (and its DNS-over-HTTPS server) come from Thurea's Rust core.
     */
    private static String familyDns(Context c, JSONObject plan, boolean[] doh) throws Exception {
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName a = admin(c);
        Native.policy(c);
        JSONObject target = json(Native.familyDns(plan.toString()));
        final String familyDns = target.optString("host"), familyDoh = target.optString("doh_host");
        if (familyDns.isEmpty()) return "! Family DNS: its address couldn't be read, left as it is\n";
        // Some networks can't reach it (a router, ISP or hotspot that blocks DNS over TLS, port 853,
        // or intercepts 1.1.1.x). Locking Private DNS there leaves the whole phone, Chrome included,
        // with no internet at all, so it's locked only where it works; elsewhere Android uses
        // it when it can (opportunistic) and Thurea tries again on the next network and at every re-apply.
        final String[] dns = { "! Family DNS: timed out\n" };
        Thread t = new Thread(() -> {
            try {
                doh[0] = reachable(familyDoh, 443);
                boolean locked = dpm.getGlobalPrivateDnsMode(a) == DevicePolicyManager.PRIVATE_DNS_MODE_PROVIDER_HOSTNAME
                    && familyDns.equals(dpm.getGlobalPrivateDnsHost(a));
                if (!reachable(familyDns, 853)) {
                    // Offline (flight mode, no signal) is no reason to let go: the lock would then be
                    // off when the phone comes back online.
                    if (locked && c.getSystemService(android.net.ConnectivityManager.class).getActiveNetwork() == null) {
                        dns[0] = "✓ Family DNS locked on (the phone is offline)\n";
                        return;
                    }
                    if (dpm.getGlobalPrivateDnsMode(a) != DevicePolicyManager.PRIVATE_DNS_MODE_OPPORTUNISTIC) dpm.setGlobalPrivateDnsModeOpportunistic(a);
                    unlocked(c, true);
                    dns[0] = "! Family DNS can't be reached on this network: using the network's own DNS until it can\n";
                    return;
                }
                int res = locked ? DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR : dpm.setGlobalPrivateDnsModeSpecifiedHost(a, familyDns);
                unlocked(c, res != DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR);
                dns[0] = res == DevicePolicyManager.PRIVATE_DNS_SET_NO_ERROR ? "✓ Family DNS locked on\n" : "! Family DNS: error " + res + "\n";
            } catch (Exception e) { dns[0] = "! Family DNS: " + e + "\n"; }
        });
        t.start();
        t.join(30000);
        return dns[0];
    }

    private static void unlocked(Context c, boolean on) {
        c.getSharedPreferences("dns", Context.MODE_PRIVATE).edit().putBoolean("unlocked", on).apply();
    }

    /** The rest of apply(): Chrome, the VPN rule, the helper, pinned apps, the household. */
    private static synchronized String managed(Context c, JSONObject plan, boolean doh) {
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        ComponentName a = admin(c);
        StringBuilder r = new StringBuilder();

        // 4. Chrome: managed settings (work even with ProtonVPN on — DNS is filtered inside Chrome),
        // from Thurea's Rust core: family DNS over HTTPS ("secure" only when the family DoH server
        // answers on this network, or Chrome couldn't open any page at all), Google's safe-sites
        // filter, SafeSearch, YouTube Restricted, no incognito, and the blocklist.
        try { dpm.setUninstallBlocked(a, CHROME, true); } catch (Exception ignored) {}
        r.append(step("Chrome", () -> {
            Bundle chrome = bundle(json(Native.chromeRestrictions(plan.toString(), doh)));
            String[] sites = chrome.getStringArray("URLBlocklist");
            // Never replace working rules with none.
            if (sites == null || sites.length == 0) return "! Chrome: its rules couldn't be read, left as they are\n";
            dpm.setApplicationRestrictions(a, CHROME, chrome);
            return "✓ Chrome locked: family DNS, safe-sites filter, SafeSearch, YouTube Restricted" + (FamilyMode.isChild(plan) ? " (strict)" : "")
                + ", no incognito, " + sites.length + " harmful sites blocked\n";
        }));

        // 5. On a child's phone, VPNs must use family DNS (watched whenever a VPN connects); Thurea
        // may show notices. Every other phone may run any VPN.
        try { dpm.setPermissionGrantState(a, c.getPackageName(), "android.permission.POST_NOTIFICATIONS", DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED); } catch (Exception ignored) {}
        r.append(step("VPN rule", () -> { VpnCheck.watch(c); return VpnCheck.check(c) + "\n"; }));

        // 6. Thurea helper (accessibility service) kept switched on. The setup-only account helper is
        //    for USB setup (it needs the permission only USB can grant); after QR setup it's hidden.
        boolean usb = c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED;
        try {
            c.getPackageManager().setComponentEnabledSetting(new ComponentName(c, AccountHelper.class),
                usb ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT : PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        } catch (Exception ignored) {}
        r.append(step("Thurea helper", () -> helperService(c) + "\n"));
        r.append(step("Pinned apps", () -> Pins.unstick(c) + Pins.adopt(c) + Pins.takeOver(c)));
        r.append(step("Pinned apps", () -> Pins.enforce(c)));
        r.append(step("Pinned apps", () -> Pins.harden(c)));
        r.append(step("Family policy", () -> "✓ Family policy v" + Native.policyVersion(c) + " (shared with the household)\n"));

        // 7. A YubiKey tapped by NFC opens Thurea's guide straight away (Chrome also claims these links).
        try {
            android.content.IntentFilter f = new android.content.IntentFilter(android.nfc.NfcAdapter.ACTION_NDEF_DISCOVERED);
            f.addCategory(Intent.CATEGORY_DEFAULT);
            f.addDataScheme("https");
            f.addDataAuthority("my.yubico.com", null);
            dpm.addPersistentPreferredActivity(a, f, new ComponentName(c, YubiKeyGuide.class));
        } catch (Exception ignored) {}

        // 8. The household mesh (only once this phone was paired from a computer over USB).
        MeshService.start(c);
        return r.toString();
    }

    // ── Adult apps ──

    /** Every name the app shows: its own and each of its home screen icons'. */
    private static String names(PackageManager pm, android.content.pm.ApplicationInfo ai) {
        JSONArray out = new JSONArray();
        try { out.put(pm.getApplicationLabel(ai).toString()); } catch (Exception ignored) {}
        try {
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(ai.packageName);
            for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) out.put(ri.loadLabel(pm).toString());
        } catch (Exception ignored) {}
        return out.toString();
    }

    /** An app someone installed (not part of the phone, Thurea or a pinned app) that is a porn app. */
    private static boolean adult(Context c, android.content.pm.ApplicationInfo ai) {
        if ((ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 || ai.packageName.equals(c.getPackageName())
            || Pins.packages(c).contains(ai.packageName) || Arrays.asList(Pins.MICROGS).contains(ai.packageName)) return false;
        return Native.adultApp(ai.packageName, names(c.getPackageManager(), ai), !FamilyMode.prefs(c).getBoolean("child", false));
    }

    private static boolean hideAdult(Context c, DevicePolicyManager dpm, ComponentName a, android.content.pm.ApplicationInfo ai) {
        String name = String.valueOf(c.getPackageManager().getApplicationLabel(ai));
        if (!dpm.setApplicationHidden(a, ai.packageName, true)) return false;
        android.content.SharedPreferences sp = c.getSharedPreferences("adultapps", Context.MODE_PRIVATE);
        Set<String> all = new HashSet<>(sp.getStringSet("hidden", new HashSet<>()));
        all.add(ai.packageName);
        sp.edit().putStringSet("hidden", all).apply();
        android.app.NotificationManager nm = c.getSystemService(android.app.NotificationManager.class);
        nm.createNotificationChannel(new android.app.NotificationChannel("adultapps", "Blocked apps", android.app.NotificationManager.IMPORTANCE_DEFAULT));
        nm.notify(10, new android.app.Notification.Builder(c, "adultapps").setSmallIcon(R.drawable.thurea_small)
            .setContentTitle("Thurea blocked an adult app").setContentText(name + " can't be opened on this phone.").setAutoCancel(true).build());
        return true;
    }

    /** Hides every adult app on the phone, wherever it was installed from (an APK, a store, a computer). */
    private static String adultApps(Context c, DevicePolicyManager dpm, ComponentName a) {
        List<String> failed = new ArrayList<>();
        for (android.content.pm.ApplicationInfo ai : c.getPackageManager().getInstalledApplications(0)) {
            try { if (adult(c, ai) && !hideAdult(c, dpm, a, ai)) failed.add(ai.packageName); }
            catch (Exception e) { failed.add(ai.packageName); }
        }
        if (!failed.isEmpty()) return "! Adult apps: couldn't check or hide " + String.join(", ", failed) + "\n";
        int n = c.getSharedPreferences("adultapps", Context.MODE_PRIVATE).getStringSet("hidden", new HashSet<>()).size();
        return "✓ Adult apps blocked" + (n > 0 ? " (" + n + " so far)" : "") + "\n";
    }

    /** A new or changed app: a browser or an adult app is hidden at once. */
    static synchronized void checkApp(Context c, String pkg) throws Exception {
        if (!isOwner(c)) return;
        DevicePolicyManager dpm = c.getSystemService(DevicePolicyManager.class);
        Native.policy(c);
        if (browsers(c).contains(pkg)) { dpm.setApplicationHidden(admin(c), pkg, true); return; }
        android.content.pm.ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
        if (adult(c, ai)) hideAdult(c, dpm, admin(c), ai);
    }

    /** Apps the install guard below has paused. */
    static Set<String> pausedInstallers(Context c) {
        return new HashSet<>(c.getSharedPreferences("installers", Context.MODE_PRIVATE).getStringSet("frozen", new HashSet<>()));
    }

    /**
     * Installing apps: only Droid-ify and Obtainium (plus Thurea and the Play Store). Android can't
     * block "Install unknown apps" per app, so the blanket block is lifted and Thurea polices it:
     * its helper backs out of that switch for any other app, and any other app found allowed is
     * frozen (suspended) until the switch is turned off again. Anything installed that opens web
     * addresses is hidden like every other browser.
     */
    static String installers(Context c, DevicePolicyManager dpm, ComponentName a) {
        for (String k : new String[]{ UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES }) {
            try { dpm.clearUserRestriction(a, k); } catch (Exception ignored) {}
        }
        android.app.AppOpsManager ops = c.getSystemService(android.app.AppOpsManager.class);
        android.content.SharedPreferences sp = c.getSharedPreferences("installers", Context.MODE_PRIVATE);
        Set<String> wasFrozen = new HashSet<>(sp.getStringSet("frozen", new HashSet<>()));
        Set<String> frozen = new HashSet<>();
        PackageManager pm = c.getPackageManager();
        Set<String> allowed = allowedInstallers(c);
        for (android.content.pm.PackageInfo pi : pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)) {
            String p = pi.packageName;
            if (allowed.contains(p) || p.equals(c.getPackageName()) || p.equals("com.android.vending")   // Play Store always works
                    || pi.requestedPermissions == null
                    || !Arrays.asList(pi.requestedPermissions).contains("android.permission.REQUEST_INSTALL_PACKAGES")) continue;
            int mode;
            try { mode = ops.unsafeCheckOpNoThrow("android:request_install_packages", pi.applicationInfo.uid, p); }
            catch (Exception e) { continue; }
            if (mode == android.app.AppOpsManager.MODE_ALLOWED) frozen.add(p);
        }
        Set<String> thaw = new HashSet<>(wasFrozen); thaw.removeAll(frozen);
        thaw.removeAll(FamilyMode.prefs(c).getStringSet("frozen", new HashSet<>()));    // closed on a child's phone: stays closed
        // One at a time, and only what Android really paused is called paused.
        List<String> names = new ArrayList<>(), refused = new ArrayList<>();
        for (String p : frozen) {
            boolean ok;
            try { ok = dpm.setPackagesSuspended(a, new String[]{ p }, true).length == 0; } catch (Exception e) { ok = false; }
            String name = p;
            try { name = pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString(); } catch (Exception ignored) {}
            (ok ? names : refused).add(name);
        }
        try { if (!thaw.isEmpty()) dpm.setPackagesSuspended(a, thaw.toArray(new String[0]), false); } catch (Exception ignored) {}
        sp.edit().putStringSet("frozen", frozen).apply();
        if (frozen.isEmpty()) return "✓ No extra users; only Droid-ify, Obtainium, Epic Games and the patch managers can install apps\n";
        String fix = "turn off its \"Install unknown apps\" in Settings";
        return (names.isEmpty() ? "" : "! Installing apps: " + String.join(", ", names) + " paused — " + fix + " to use it again\n")
            + (refused.isEmpty() ? "" : "! Installing apps: Android wouldn't pause " + String.join(", ", refused) + " — " + fix + "\n");
    }

    /**
     * Keeps the Thurea helper (HelperService: install guard, YouTube ads, prompts) switched on.
     * With WRITE_SECURE_SETTINGS (granted over USB by phone-setup.sh) Thurea switches it back on
     * itself; after QR setup Android only lets you do it, so Thurea asks (and the helper refuses
     * to let its own switch be turned off).
     */
    static String helperService(Context c) {
        android.content.SharedPreferences sp = c.getSharedPreferences("setup", Context.MODE_PRIVATE);
        String ok = "✓ Thurea helper on (guards installs, hides YouTube ads)";
        if (Setup.helperOn(c)) { sp.edit().putBoolean("helperWasOn", true).apply(); Setup.remind(c); return ok; }
        String me = new ComponentName(c, HelperService.class).flattenToString();
        try {
            String cur = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (cur == null) cur = "";
            Settings.Secure.putString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, cur.isEmpty() ? me : cur + ":" + me);
            Settings.Secure.putString(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, "1");
            sp.edit().putBoolean("helperWasOn", true).apply();
            return ok;
        } catch (SecurityException e) {
            Setup.remind(c);
            return "! Thurea helper is off — open Thurea → Finish setup to switch it on";
        }
    }

    /**
     * A phone that is already set up cannot become fully managed: Android only allows that
     * before setup finishes. While the helper is on, the same adult-app and browser lists still
     * decide what is sent home. Owner phones keep the stronger lock in apply().
     */
    static String usedPhone(Context c) {
        if (!c.getSharedPreferences("setup", Context.MODE_PRIVATE).getBoolean("protect", false) && !Setup.helperOn(c))
            return "Thurea is not protecting this phone yet.";
        String helper = step("Thurea helper", () -> helperService(c) + "\n");
        if (!Setup.helperOn(c))
            return helper + "! Switch on the Thurea helper to block porn searches.\n";
        return helper
            + "✓ Porn searches are blocked with the same word lists. Other browsers and adult apps are sent home.\n"
            + "! Android will not let Thurea take full charge of a phone that is already set up. Family DNS is not locked, and the app can still be removed.\n";
    }

    private static long browsersAt;
    private static Set<String> browserCache = new HashSet<>();

    /** Same lists as an owner phone: another browser, or an adult app, should not stay open. */
    static boolean blockedHere(Context c, String pkg) {
        if (isOwner(c) || pkg == null || pkg.isEmpty() || pkg.equals(c.getPackageName())) return false;
        if (!Setup.helperOn(c)) return false;
        try {
            Native.policy(c);
            if (keep(c).contains(pkg) || Pins.packages(c).contains(pkg)) return false;
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - browsersAt > 5000 || browserCache.isEmpty()) {
                browserCache = browsers(c);
                browsersAt = now;
            }
            if (browserCache.contains(pkg)) return true;
            return adult(c, c.getPackageManager().getApplicationInfo(pkg, 0));
        } catch (Exception e) { return false; }
    }

    /** Installed apps that open any web address (browsers), except the ones we keep. */
    static Set<String> browsers(Context c) {
        PackageManager pm = c.getPackageManager();
        Set<String> out = new HashSet<>();
        for (String s : new String[]{ "http", "https" }) {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(s + "://example.com/"));
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            for (ResolveInfo ri : pm.queryIntentActivities(i, PackageManager.MATCH_ALL)) out.add(ri.activityInfo.packageName);
        }
        // Or says it is a browser, whichever addresses it opens.
        Intent app = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER);
        for (ResolveInfo ri : pm.queryIntentActivities(app, PackageManager.MATCH_ALL)) out.add(ri.activityInfo.packageName);
        for (String p : browserList(c)) {
            try { pm.getPackageInfo(p, PackageManager.MATCH_UNINSTALLED_PACKAGES); out.add(p); } catch (PackageManager.NameNotFoundException ignored) {}
        }
        out.removeAll(keep(c));
        out.removeAll(Pins.packages(c));
        out.remove(c.getPackageName());
        return out;
    }
}
