package com.thurea.guard;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import com.reandroid.apk.ApkBundle;
import com.reandroid.apk.ApkModule;
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock;
import com.reandroid.arsc.chunk.xml.ResXmlAttribute;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import dalvik.system.DexClassLoader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Patches Twitch on the phone with ReVanced's patches; no computer, no ReVanced Manager install.
 *
 * Every download is checked before use (the checks themselves are in Rust, twitch.rs):
 * - the patches (api.revanced.app) carry ReVanced's OpenPGP signature, from the key Thurea pins;
 * - the patcher comes from ReVanced Manager's APK, which carries the same signature and Manager's
 *   own signing certificate. Thurea loads the patcher's classes from it and never installs it;
 * - every APK of the Twitch bundle is signed with Twitch's own certificate (checked with apksig,
 *   which verifies the whole file).
 *
 * The bundle's split APKs are merged into one (ARSCLib), patched (Manager's patcher, with the aapt2
 * Thurea carries in its native library folder), signed with a key that stays on this phone, and
 * handed to Pins, which installs and pins it like any other pinned app.
 *
 * Runs on a background thread; the steps can take a few minutes and a few hundred MB of memory.
 */
final class Patcher {
    static final String API = "https://api.revanced.app/v5/";
    static final String TWITCH = "tv.twitch.android.app";
    private static final String PREFS = "patcher";
    private static final long MB = 1 << 20;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    static File work(Context c) { return new File(c.getFilesDir(), "patcher"); }

    /** About what a patch run needs on disk at its peak: the download, the patched and the signed app, the patcher's own files. */
    static final long ROOM = 600 * MB;

    /**
     * Stops before downloading anything when the phone hasn't the room to patch (phones with 16 or
     * 32 GB fill up), with a message that says so, rather than failing halfway with a write error.
     */
    static void needRoom(File w, String what) throws Exception {
        long free = w.getUsableSpace();
        if (free > 0 && free < ROOM)
            throw new Exception("this phone has " + free / MB + " MB of storage free, and patching " + what + " needs about "
                + ROOM / MB + " MB. Free up some space (Settings → Storage)");
    }

    private static volatile boolean running;

    static boolean running(Context c) { return running; }

    /** The last status line, for the Pinned apps screen. */
    static String status(Context c) { return prefs(c).getString("status", ""); }

    private static void step(Context c, String text, int from, int to) { Builds.step(c, "twitch", text, from, to); }

    static void status(Context c, String s) { prefs(c).edit().putString("status", s).putLong("at", System.currentTimeMillis()).apply(); }

    /**
     * Patches Twitch and pins it, in the background (PatchService). `bundle`: a Twitch bundle
     * (.apkm, a folder of split APKs, or an APK) to use; null to fetch, from APKMirror, the version
     * ReVanced's patches support.
     */
    static void patchTwitch(Context c, File bundle) {
        Context app = c.getApplicationContext();
        if (Progress.running("twitch") || Progress.queued("twitch")) return;        // on its way already
        prefs(app).edit().putBoolean("auto", true).remove("twitch.skip").remove("twitch.failed.tag").apply();
        PatchService.start(app, bundle);
    }

    /** Does this phone want a patched Twitch? Yes once asked for, or if it has Twitch already. */
    static boolean wanted(Context c) {
        SharedPreferences p = prefs(c);
        if (p.contains("auto")) return p.getBoolean("auto", false);
        return Pins.isPinned(c, "twitch") || Pins.installed(c, TWITCH);
    }

    /** Stops the daily updates (Twitch was unpinned). */
    static void stop(Context c) {
        prefs(c).edit().putBoolean("auto", false).apply();
        Builds.drop(c, "twitch");
    }

    /**
     * From ReapplyJob or "Check now" (background thread): looks for new patches (Builds.update),
     * and patches Twitch the first time (a new phone, or one whose Twitch isn't patched by Thurea yet), and again when ReVanced
     * releases new patches; those name the Twitch version to use, so Twitch updates follow them.
     */
    static boolean update(Context c, boolean now) {
        if (!Policy.isOwner(c) || running(c) || Morphe.running(c) || Pins.busy(c) || !wanted(c)) return true;
        return Builds.update(c, java.util.Collections.singletonList("twitch"), now, () -> release().optString("tag"), due -> PatchService.start(c, null));
    }

    /** ReVanced's newest patches: {"tag", "rvp", "asc"}. */
    private static JSONObject release() throws Exception { return new JSONObject(Native.patchesRelease(text(API + "patches", MB))); }

    /** Runs the whole job on this thread (PatchService). */
    static void runNow(Context app, File bundle) {
        running = true;
        Progress.begin("twitch");
        try { run(app, bundle); }
        catch (Throwable t) { Builds.couldnt(app, "twitch", t); }
        finally { Progress.end(); running = false; }
    }

    private static void run(Context c, File given) throws Exception {
        if (!Policy.isOwner(c)) throw new Exception("Thurea isn't the device owner");
        Morphe.waitForPins(c);
        File w = work(c); w.mkdirs();
        if (w.getUsableSpace() < ROOM) Pins.dropPrevious(c, "twitch");     // a full phone: the current build stays the backup
        needRoom(w, "Twitch");
        String k = "";
        try { k = text(API + "patches/keys", MB); } catch (Exception ignored) {}   // the built-in key then
        String keys = k;

        step(c, "Looking for the newest patches", 0, 2);
        JSONObject r = new JSONObject();
        String manager = "";
        Exception offline = null;
        try {
            r = release();
            if (!r.has("tag")) throw new Exception("ReVanced's patches release couldn't be read");
            manager = new JSONObject(Native.managerRelease(text(API + "manager", MB))).optString("tag");
            if (manager.isEmpty()) throw new Exception("ReVanced Manager's release couldn't be read");
        } catch (Exception e) { offline = e; }
        JSONObject rel = r;
        File merged = new File(w, "twitch-merged.apk");
        merged.delete();
        try { Builds.run(c, "twitch", rel.optString("tag"), manager, offline, (tag, mgr) -> attempt(c, given, rel, keys, tag, mgr, merged)); }
        finally { merged.delete(); wipe(new File(w, "parts")); }
    }

    /**
     * One try, with patches `tag` and the patcher from Manager `manager`. `merged`: the official
     * Twitch as one APK, kept from an earlier try in this run (while another patcher is tried).
     */
    private static void attempt(Context c, File given, JSONObject rel, String keys, String tag, String manager, File merged) throws Exception {
        File w = work(c);
        step(c, "Getting ReVanced's patches", 2, 6);
        File rvp = new File(w, "patches-" + tag + ".rvp"), rvpSig = new File(w, "patches-" + tag + ".rvp.asc");
        if (tag.equals(rel.optString("tag"))) fetchSigned(c, rel.getString("rvp"), rvp, rel.getString("asc"), rvpSig, keys, 64 * MB);
        else if (!rvp.isFile() || !Native.revancedSigned(rvp.getPath(), rvpSig.getPath(), keys).isEmpty())     // ReVanced only serves the newest
            throw new Exception("ReVanced's patches " + tag + " are no longer on the phone");

        step(c, "Getting ReVanced's patcher", 6, 16);
        File mApk = new File(w, "manager-" + manager + ".apk"), mSig = new File(mApk.getPath() + ".asc");
        String url = Native.patcherDownload("revanced-manager", manager);
        fetchSigned(c, url, mApk, url + ".asc", mSig, keys, 200 * MB);
        if (!Native.genuineManager(certs(c, mApk))) throw new Exception("ReVanced Manager's APK isn't signed with Manager's certificate");
        String gp = "patches-" + prefs(c).getString("good.patches", "") + ".rvp", gm = "manager-" + prefs(c).getString("good.manager", "") + ".apk";
        prune(w, rvp, rvpSig, mApk, mSig, new File(w, gp), new File(w, gp + ".asc"), new File(w, gm), new File(w, gm + ".asc"));

        step(c, "Reading ReVanced's patches " + tag, 16, 20);
        Rv rv;
        Set<Object> chosen;
        JSONArray compatible;
        try {
            rv = new Rv(c, mApk);
            chosen = rv.twitchPatches(rvp);
            compatible = rv.compatible(chosen);
        } catch (Throwable t) { throw new Builds.Broken(t); }
        String have = Builds.ours(c, "twitch") ? Pins.installedVersion(c, TWITCH) : null;
        JSONArray versions = new JSONArray();        // to look for on APKMirror, best first
        if (compatible.length() > 0) {        // [] : every chosen patch works on any version
            JSONObject now = new JSONObject();
            if (have != null) now.put("patches", Builds.tag(c, "twitch")).put("twitch", have);
            JSONObject plan = new JSONObject(Native.twitchPlan(now.toString(), tag, compatible.toString()));
            if ("error".equals(plan.optString("action"))) throw new Exception(plan.optString("note"));
            if (given == null && "current".equals(plan.optString("action"))) { status(c, "✓ " + plan.optString("note")); return; }
            if (given == null && Builds.ours(c, "twitch") && plan.optBoolean("fresh")) { Morphe.older(c, "twitch", tag); return; }
            if (plan.has("versions")) versions = plan.getJSONArray("versions");
        } else if (have != null) versions.put(have);        // the one in use will do

        if (!merged.isFile()) {
            File bundle = given != null ? given : fetch(c, versions, w);
            try {
                step(c, "Checking the Twitch download", 45, 47);
                File parts = new File(w, "parts"); wipe(parts); parts.mkdirs();
                List<File> apks = unpack(bundle, parts);
                for (File f : apks)
                    if (!Native.genuineTwitch(rv.verifiedCerts(c, f))) throw new Exception(f.getName() + " isn't signed by Twitch — not used");
                step(c, "Putting Twitch's parts together", 47, 52);
                File part = new File(w, "twitch-merged.part");
                part.delete();
                merge(parts, keep(apks), part);
                wipe(parts);
                if (!part.renameTo(merged)) throw new Exception("couldn't save the merged Twitch");
            } finally { if (given == null) bundle.delete(); }
        }
        PackageInfo mi = c.getPackageManager().getPackageArchiveInfo(merged.getPath(), 0);
        if (mi == null || !TWITCH.equals(mi.packageName)) throw new Exception("the bundle isn't Twitch");
        String version = mi.versionName;

        if (compatible.length() > 0) {
            boolean supported = false;
            for (int i = 0; i < compatible.length(); i++) supported |= compatible.getString(i).equals(version);
            if (!supported) throw new Exception("ReVanced's patches " + tag + " don't support Twitch " + version);
        }

        step(c, "Patching Twitch " + version + ", a few minutes", 52, 88);
        File patched = new File(w, "twitch-patched-unsigned.apk"), signed = Builds.readyFile(c, "twitch");
        try {
            List<String> failed = rv.patch(c, merged, chosen, patched);
            if (!failed.isEmpty()) throw new Exception("patches failed: " + String.join("; ", failed));
            step(c, "Signing and checking Twitch", 88, 96);
            Builds.drop(c, "twitch");             // an older one still waiting makes way
            signed.getParentFile().mkdirs();
            rv.sign(c, patched, signed);
            String bad = "[]".equals(rv.verifiedCerts(c, signed)) ? "its signature doesn't verify" : Builds.unusable(c, "twitch", signed);
            if (bad != null) { signed.delete(); throw new Exception("the patched Twitch can't be used: " + bad); }
        } catch (Throwable t) { throw new Builds.Broken(t); }
        finally { patched.delete(); }

        step(c, "Installing Twitch " + version, 98, 100);
        Builds.finished(c, "twitch", version, tag, manager);
    }

    /** Twitch from APKMirror, in the first of `versions` it has. */
    private static File fetch(Context c, JSONArray versions, File w) throws Exception {
        Exception first = null;
        for (int i = 0; i < versions.length(); i++) {
            String version = versions.getString(i);
            File bundle = new File(w, "twitch-" + version + ".apkm");
            step(c, "Downloading Twitch " + version, 20, 45);
            try { apkmirror(version, bundle); return bundle; }
            catch (Exception e) { if (first == null) first = e; }
        }
        throw first != null ? first : new Exception("ReVanced's patches don't name a Twitch version to download");
    }

    // ── Downloads ──

    /** Downloads file and its signature (unless already here and still valid) and checks the signature. */
    private static void fetchSigned(Context c, String url, File f, String sigUrl, File sig, String keys, long limit) throws Exception {
        if (f.isFile() && sig.isFile() && Native.revancedSigned(f.getPath(), sig.getPath(), keys).isEmpty()) return;
        download(sigUrl, sig, MB);
        download(url, f, limit);
        String why = Native.revancedSigned(f.getPath(), sig.getPath(), keys);
        if (!why.isEmpty()) { f.delete(); sig.delete(); throw new Exception(f.getName() + ": " + why); }
    }

    /** Removes older patches and Manager downloads. */
    private static void prune(File w, File... keep) {
        Set<String> k = new HashSet<>();
        for (File f : keep) k.add(f.getName());
        File[] all = w.listFiles();
        if (all != null) for (File f : all)
            if (f.isFile() && !k.contains(f.getName()) && (f.getName().startsWith("patches-") || f.getName().startsWith("manager-"))) f.delete();
    }

    static String text(String url, long limit) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        fetch(url, bo, limit, false);
        return bo.toString("UTF-8");
    }

    static void download(String url, File f, long limit) throws Exception {
        File part = new File(f.getPath() + ".part");
        try (OutputStream o = new FileOutputStream(part)) { fetch(url, o, limit, true); }
        catch (Exception e) { part.delete(); throw e; }
        if (!part.renameTo(f)) { part.delete(); throw new Exception("couldn't save " + f.getName()); }
    }

    /** `show`: count it in Progress (a file, not a page). */
    private static void fetch(String url, OutputStream out, long limit, boolean show) throws Exception {
        for (int hop = 0; hop < 6; hop++) {   // GitHub and APKMirror redirect downloads to their CDNs
            if (!url.startsWith("https://")) throw new Exception("not HTTPS: " + url);
            HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(20000); h.setReadTimeout(60000);
            h.setInstanceFollowRedirects(false);
            h.setRequestProperty("User-Agent", "Thurea");
            int code = h.getResponseCode();
            if (code / 100 == 3) {
                URL next = new URL(new URL(url), h.getHeaderField("Location"));
                h.disconnect();
                url = next.toString(); continue;
            }
            if (code != 200) throw new Exception(url + ": HTTP " + code);
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[1 << 16]; int n; long total = 0, size = h.getContentLengthLong();
                while ((n = in.read(buf)) > 0) { total += n; if (total > limit) throw new Exception(url + ": too large"); out.write(buf, 0, n); if (show) Progress.bytes(total, size); }
                return;
            }
        }
        throw new Exception(url + ": too many redirects");
    }

    /**
     * Downloads Twitch `version` from APKMirror, following its pages (release → bundle → download
     * page → file). What it gets isn't trusted: every APK in it must be signed by Twitch (run()).
     */
    static void apkmirror(String version, File into) throws Exception {
        // APKMirror has named Twitch's releases differently over the years: try each name.
        String variant = "";
        Exception error = null;
        for (String rel : Native.apkmirror("release", version, "").split("\n")) {
            if (rel.isEmpty()) continue;
            String page;
            try { page = text(rel, 4 * MB); }
            catch (Exception e) {
                if (e.getMessage() == null || !e.getMessage().endsWith(": HTTP 404")) error = e;   // not just another name
                continue;
            }
            variant = Native.apkmirror("variant", page, version);
            if (!variant.isEmpty()) break;
        }
        if (variant.isEmpty() && error != null) throw error;
        if (variant.isEmpty()) throw new Exception("APKMirror has no download of Twitch " + version);
        String key = Native.apkmirror("key", text(variant, 4 * MB), variant);
        if (key.isEmpty()) throw new Exception("APKMirror's page for Twitch " + version + " has changed — this Thurea needs an update");
        String file = Native.apkmirror("file", text(key, 4 * MB), "");
        if (file.isEmpty()) throw new Exception("APKMirror's download page has changed — this Thurea needs an update");
        download(file, into, 600 * MB);
    }

    // ── The Twitch bundle ──

    /** The APKs of a bundle: an .apkm/.apks zip of APKs, a folder of them, or a single APK. */
    static List<File> unpack(File bundle, File into) throws Exception {
        List<File> out = new ArrayList<>();
        if (bundle.isDirectory()) {
            File[] all = bundle.listFiles();
            if (all != null) for (File f : all) if (f.getName().endsWith(".apk")) { File t = new File(into, f.getName()); copy(f, t); out.add(t); }
        } else if (isApk(bundle)) {
            File t = new File(into, "base.apk"); copy(bundle, t); out.add(t);
        } else {
            long total = 0;
            try (ZipInputStream z = new ZipInputStream(new java.io.FileInputStream(bundle))) {
                for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                    String name = e.getName();
                    if (e.isDirectory() || !name.endsWith(".apk")) continue;
                    if (name.contains("/") || name.contains("\\") || name.startsWith(".")) throw new Exception("unexpected file in the bundle: " + name);
                    File t = new File(into, name);
                    try (OutputStream o = new FileOutputStream(t)) {
                        byte[] buf = new byte[1 << 16]; int n;
                        while ((n = z.read(buf)) > 0) { total += n; if (total > 1024 * MB) throw new Exception("the bundle is too large"); o.write(buf, 0, n); }
                    }
                    out.add(t);
                }
            }
        }
        boolean base = false;
        for (File f : out) base |= f.getName().equals("base.apk");
        if (!base) throw new Exception("the bundle has no base.apk");
        return out;
    }

    /** A plain APK has AndroidManifest.xml at its root; a bundle has APKs instead. */
    private static boolean isApk(File f) {
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(f)) { return z.getEntry("AndroidManifest.xml") != null; }
        catch (Exception e) { return false; }
    }

    /**
     * The splits this phone needs: base, this phone's processor (ABI) and screen density, and every
     * language. Leaving out the other ABIs and densities keeps the patched app (and the patching)
     * a fraction of the size.
     */
    static List<File> keep(List<File> apks) {
        Set<String> abis = new HashSet<>();
        for (String a : new String[]{ "arm64_v8a", "armeabi_v7a", "armeabi", "x86", "x86_64", "mips", "mips64" }) abis.add(a);
        Set<String> dpis = new HashSet<>();
        for (String d : new String[]{ "ldpi", "mdpi", "tvdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi", "nodpi" }) dpis.add(d);
        // The best ABI the bundle has a split for: a 64-bit phone that also runs 32-bit code takes
        // armeabi_v7a when there's no arm64_v8a split, rather than every ABI.
        Set<String> names = new HashSet<>();
        for (File f : apks) names.add(split(f));
        String abi = Build.SUPPORTED_ABIS[0].replace('-', '_');
        for (String a : Build.SUPPORTED_ABIS) if (names.contains(a.replace('-', '_'))) { abi = a.replace('-', '_'); break; }
        String dpi = density(android.content.res.Resources.getSystem().getDisplayMetrics().densityDpi);
        boolean haveAbi = names.contains(abi), haveDpi = names.contains(dpi);
        List<File> out = new ArrayList<>();
        for (File f : apks) {
            String s = split(f);
            if (abis.contains(s) && haveAbi && !s.equals(abi)) continue;
            if (dpis.contains(s) && haveDpi && !s.equals(dpi)) continue;
            out.add(f);
        }
        return out;
    }

    /** "split_config.arm64_v8a.apk" → "arm64_v8a"; "base.apk" → "". */
    private static String split(File f) {
        String n = f.getName().replace(".apk", "");
        int i = n.lastIndexOf("config.");
        return i < 0 ? "" : n.substring(i + 7);
    }

    private static String density(int dpi) {
        if (dpi <= 120) return "ldpi";
        if (dpi <= 160) return "mdpi";
        if (dpi <= 213) return "tvdpi";
        if (dpi <= 240) return "hdpi";
        if (dpi <= 320) return "xhdpi";
        if (dpi <= 480) return "xxhdpi";
        return "xxxhdpi";
    }

    /** Merges the split APKs `apks` (all in `dir`) into one installable APK. */
    static void merge(File dir, List<File> apks, File out) throws Exception {
        File only = new File(dir, "keep"); only.mkdirs();
        for (File f : apks) if (!f.renameTo(new File(only, f.getName()))) throw new Exception("couldn't stage " + f.getName());
        try (ApkBundle b = new ApkBundle()) {
            b.loadApkDirectory(only);
            ApkModule m = b.mergeModules();
            m.removeDir("META-INF");                 // the splits' signatures: the patched app gets its own
            AndroidManifestBlock man = m.getAndroidManifest();
            ResXmlElement root = man.getManifestElement(), application = man.getApplicationElement();
            for (ResXmlElement e : new ResXmlElement[]{ root, application }) {
                if (e == null) continue;
                e.removeAttributesWithId(0x01010591);       // android:isSplitRequired
                e.removeAttributesWithName("isSplitRequired");
                e.removeAttributesWithName("requiredSplitTypes");
                e.removeAttributesWithName("splitTypes");
            }
            if (application != null) {
                // Play's split bookkeeping, which would make Android refuse the merged APK.
                application.removeElementsIf(x -> {
                    ResXmlElement el = (ResXmlElement) x;
                    if (!"meta-data".equals(el.getName())) return false;
                    ResXmlAttribute n = el.searchAttributeByResourceId(0x01010003);   // android:name
                    String v = n == null ? "" : n.getValueString();
                    return v != null && (v.startsWith("com.android.vending.splits") || v.startsWith("com.android.stamp.") || v.equals("com.android.vending.derived.apk.id"));
                });
            }
            m.setExtractNativeLibs(true);
            m.refreshManifest();
            m.writeApk(out);
            m.close();
        }
    }

    // ── Installing ──

    /** Is the installed Twitch signed with the same key as `apk` (so it can update in place)? */
    private static boolean sameSigner(Context c, File apk) {
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo a = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
            PackageInfo i = pm.getPackageInfo(TWITCH, PackageManager.GET_SIGNING_CERTIFICATES);
            return a != null && a.signingInfo != null && i.signingInfo != null
                && a.signingInfo.getApkContentsSigners()[0].equals(i.signingInfo.getApkContentsSigners()[0]);
        } catch (Exception e) { return false; }
    }

    /** SHA-256s of a full APK's signing certificates, as JSON, read by Android's own checks. */
    static String certs(Context c, File apk) {
        JSONArray a = new JSONArray();
        try {
            PackageInfo pi = c.getPackageManager().getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (pi != null && pi.signingInfo != null)
                for (android.content.pm.Signature s : pi.signingInfo.getApkContentsSigners()) a.put(hex(sha256(s.toByteArray())));
        } catch (Exception ignored) {}
        return a.toString();
    }

    static byte[] sha256(byte[] b) throws Exception { return MessageDigest.getInstance("SHA-256").digest(b); }

    static String hex(byte[] b) {
        StringBuilder h = new StringBuilder();
        for (byte x : b) h.append(String.format("%02x", x));
        return h.toString();
    }

    static void copy(File from, File to) throws Exception {
        try (InputStream in = new java.io.FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[1 << 16]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    static void wipe(File f) {
        File[] all = f.listFiles();
        if (all != null) for (File x : all) wipe(x);
        f.delete();
    }

    // ── ReVanced's patcher, loaded from Manager's APK ──

    /**
     * The patcher, its library (apksig, ApkUtils) and their Kotlin runtime, from Manager's APK, in
     * a class loader of their own (parent: Android's boot classes only), driven by reflection.
     * Written against ReVanced Patcher 22 / Library 4 (Manager 2.6.0); later ones that add or
     * drop optional parameters are driven too (call, make). If one changes more than that, the last
     * patcher that worked is used (Builds.run), and the pinned Twitch stays as it is meanwhile.
     */
    static final class Rv {
        final ClassLoader cl;
        final Object unit;

        Rv(Context c, File managerApk) throws Exception { this(c, managerApk, "revanced"); }

        /** Also for Morphe Manager's APK (Morphe): the same Kotlin runtime and apksig, in a cache of its own. */
        Rv(Context c, File managerApk, String cache) throws Exception {
            managerApk.setWritable(false, false);           // Android 14+ refuses writable code files
            File opt = new File(c.getCodeCacheDir(), cache); opt.mkdirs();
            cl = new DexClassLoader(managerApk.getPath(), opt.getPath(), null, ClassLoader.getSystemClassLoader().getParent());
            unit = cl.loadClass("kotlin.Unit").getField("INSTANCE").get(null);
        }

        /** A Kotlin lambda (kotlin.jvm.functions.FunctionN) backed by `body`. */
        Object fn(int arity, java.util.function.Function<Object[], Object> body) throws Exception {
            Class<?> f = cl.loadClass("kotlin.jvm.functions.Function" + arity);
            InvocationHandler h = (proxy, m, args) -> {
                switch (m.getName()) {
                    case "invoke": { Object r = body.apply(args == null ? new Object[0] : args); return r == null ? unit : r; }
                    case "hashCode": return System.identityHashCode(proxy);
                    case "equals": return proxy == args[0];
                    case "toString": return "Thurea lambda";
                    default: return null;
                }
            };
            return Proxy.newProxyInstance(cl, new Class<?>[]{ f }, h);
        }

        /**
         * Calls `name` on `target` (a Class: a static method). If a later patcher gave the method
         * more parameters with defaults, its Kotlin `name$default` twin is called instead, with
         * those left to their defaults, so an added option doesn't stop patching.
         */
        Object call(Object target, String name, Object... args) throws Exception {
            boolean fixed = target instanceof Class;
            Class<?> k = fixed ? (Class<?>) target : target.getClass();
            for (Method m : k.getMethods())
                if (m.getName().equals(name) && takes(m.getParameterTypes(), args)) return invoke(m, fixed ? null : target, args);
            for (Method m : k.getMethods()) {        // name$default(receiver?, …, int mask…, Object)
                if (!m.getName().equals(name + "$default")) continue;
                Class<?>[] t = m.getParameterTypes();
                int from = t.length > 0 && !fixed && t[0].isInstance(target) ? 1 : 0;
                Object[] all = defaults(t, from, args);
                if (all == null) continue;
                if (from == 1) all[0] = target;
                return invoke(m, null, all);
            }
            throw new Exception("the patcher has no " + k.getSimpleName() + "." + name + " that Thurea knows");
        }

        /**
         * Makes a `k` from `args`, given in order: with the constructor that takes just those, or
         * Kotlin's one for default arguments, each argument in the next parameter of its type and
         * the rest left to their defaults.
         */
        Object make(Class<?> k, Object... args) throws Exception {
            for (java.lang.reflect.Constructor<?> n : k.getConstructors())
                if (takes(n.getParameterTypes(), args)) return create(n, args);
            for (java.lang.reflect.Constructor<?> n : k.getDeclaredConstructors()) {        // (…, int mask…, DefaultConstructorMarker)
                Class<?>[] t = n.getParameterTypes();
                if (t.length < 2 || !t[t.length - 1].getName().equals("kotlin.jvm.internal.DefaultConstructorMarker")) continue;
                Object[] all = defaults(t, 0, args);
                if (all != null) return create(n, all);
            }
            throw new Exception("the patcher has no " + k.getSimpleName() + " that Thurea can make");
        }

        private static boolean takes(Class<?>[] t, Object[] args) {
            if (t.length != args.length) return false;
            for (int i = 0; i < t.length; i++) if (!fits(t[i], args[i])) return false;
            return true;
        }

        /** Can `v` be passed as a `t`? (null: as any object.) */
        private static boolean fits(Class<?> t, Object v) {
            return v == null ? !t.isPrimitive() : java.lang.invoke.MethodType.methodType(t).wrap().returnType().isInstance(v);
        }

        /**
         * The arguments for a Kotlin default-arguments method or constructor with parameters `t`:
         * `args` in order, each in the next parameter (from `from` on) it fits; a set bit in the
         * masks (one int for every 32 parameters, before the last one) for each parameter left out.
         * null if they don't all fit.
         */
        private static Object[] defaults(Class<?>[] t, int from, Object[] args) {
            int n = t.length - 1 - from, masks = 1;                     // the parameters and their masks
            while (n - masks > 32 * masks) masks++;
            n -= masks;
            if (n < args.length) return null;
            for (int m = 0; m < masks; m++) if (t[from + n + m] != int.class) return null;
            Object[] all = new Object[t.length];
            int[] mask = new int[masks];
            int a = 0;
            for (int i = 0; i < n; i++) {
                if (a < args.length && fits(t[from + i], args[a])) { all[from + i] = args[a++]; continue; }
                mask[i / 32] |= 1 << (i % 32);
                all[from + i] = zero(t[from + i]);
            }
            if (a < args.length) return null;
            for (int m = 0; m < masks; m++) all[from + n + m] = mask[m];
            return all;
        }

        /** A placeholder for a parameter Kotlin fills with its default (the mask bit tells it to). */
        private static Object zero(Class<?> t) {
            return t.isPrimitive() ? java.lang.reflect.Array.get(java.lang.reflect.Array.newInstance(t, 1), 0) : null;
        }

        private static Object invoke(Method m, Object target, Object[] args) throws Exception {
            m.setAccessible(true);
            try { return m.invoke(target, args); }
            catch (java.lang.reflect.InvocationTargetException e) { throw cause(e); }
        }

        private static Object create(java.lang.reflect.Constructor<?> n, Object[] args) throws Exception {
            n.setAccessible(true);
            try { return n.newInstance(args); }
            catch (java.lang.reflect.InvocationTargetException e) { throw cause(e); }
        }

        private static Exception cause(java.lang.reflect.InvocationTargetException e) {
            Throwable t = e.getCause() == null ? e : e.getCause();
            return t instanceof Exception ? (Exception) t : new Exception(t);
        }

        /**
         * The SHA-256s of an APK's signing certificates as JSON, if apksig (from Manager's APK)
         * verifies the whole file; else what Android's own parser reads ("[]" if neither can).
         */
        String verifiedCerts(Context c, File apk) {
            JSONArray a = new JSONArray();
            try {
                Class<?> b = cl.loadClass("com.android.apksig.ApkVerifier$Builder");
                Object builder = b.getConstructor(File.class).newInstance(apk);
                Object result = call(call(builder, "build"), "verify");
                if (!(Boolean) call(result, "isVerified")) return a.toString();
                for (Object cert : (List<?>) call(result, "getSignerCertificates")) a.put(hex(sha256(((X509Certificate) cert).getEncoded())));
                return a.toString();
            } catch (Exception ignored) {}
            return certs(c, apk);
        }

        /** The patches to use on Twitch: those on by default that name Twitch. */
        Set<Object> twitchPatches(File rvp) throws Exception {
            rvp.setWritable(false, false);                  // the patcher loads it as code: Android 14+ refuses writable code files
            Object onFail = fn(2, a -> null);
            Class<?> loader = cl.loadClass("app.revanced.patcher.patch.Patch_androidKt");
            Collection<?> all = (Collection<?>) call(loader, "loadPatches", new File[]{ rvp }, onFail);
            Set<Object> out = new java.util.LinkedHashSet<>();
            for (Object p : all) {
                if (!(Boolean) call(p, "getUse")) continue;
                if (versions(p) != null) out.add(p);
            }
            if (out.isEmpty()) throw new Exception("ReVanced's patches have no Twitch patches");
            return out;
        }

        /**
         * The Twitch versions a patch names: an empty set for "any version", null if it isn't a
         * Twitch patch. Patcher 22 keeps compatible packages as Kotlin Pairs (name, versions or null).
         */
        Set<String> versions(Object patch) throws Exception {
            Object packages = call(patch, "getCompatiblePackages");
            if (packages == null) return null;          // universal patches: not chosen automatically
            for (Object pkg : (Collection<?>) packages) {
                Object name = call(pkg, "getFirst"), vs = call(pkg, "getSecond");
                if (!TWITCH.equals(name)) continue;
                Set<String> s = new TreeSet<>();
                if (vs != null) for (Object v : (Collection<?>) vs) s.add(String.valueOf(v));
                return s;
            }
            return null;
        }

        /** The Twitch versions every chosen patch supports, as a JSON array ([] means any). */
        JSONArray compatible(Set<Object> patches) throws Exception {
            Set<String> common = null;
            for (Object p : patches) {
                Set<String> v = versions(p);
                if (v == null || v.isEmpty()) continue;
                if (common == null) common = new TreeSet<>(v); else common.retainAll(v);
            }
            if (common != null && common.isEmpty()) throw new Exception("ReVanced's patches don't share one version of Twitch");
            JSONArray a = new JSONArray();
            if (common != null) for (String v : common) a.put(v);
            return a;
        }

        /** Runs the patches on `apk`; writes the (unsigned) result to `out`. Returns the failures. */
        List<String> patch(Context c, File apk, Set<Object> patches, File out) throws Exception {
            File tmp = new File(work(c), "tmp"); wipe(tmp); tmp.mkdirs();
            File framework = new File(c.getCacheDir(), "revanced-framework"); framework.mkdirs();
            File aapt = new File(c.getApplicationInfo().nativeLibraryDir, "libaapt2.so");
            if (!aapt.isFile()) throw new Exception("this Thurea build has no aapt2 for " + Build.SUPPORTED_ABIS[0]);
            Class<?> k = cl.loadClass("app.revanced.patcher.PatchingKt");
            Object getPatches = fn(2, a -> patches);
            // patcher(apkFile, temporaryFilesPath, aaptBinaryPath: File?, frameworkFileDirectory: String?, getPatches).
            // Both the File and the String fit either slot, so a swap still runs and only fails later inside apktool.
            Object run = call(k, "patcher", apk, tmp, aapt, framework.getPath(), getPatches);
            List<String> failed = new ArrayList<>();
            int[] did = { 0 };
            Object onResult = fn(1, a -> {
                did[0]++;
                Progress.part(.95 * did[0] / Math.max(did[0], patches.size()));
                try {
                    Object ex = call(a[0], "getException");
                    if (ex != null) failed.add(call(call(a[0], "getPatch"), "getName") + ": " + ((Throwable) ex).getMessage());
                } catch (Exception ignored) {}
                return null;
            });
            Object result = call(run, "invoke", onResult);
            copy(apk, out);
            Object utils = cl.loadClass("app.revanced.library.ApkUtils").getField("INSTANCE").get(null);
            call(utils, "applyTo", result, out);
            wipe(tmp);
            return failed;
        }

        /**
         * Signs with this phone's own key (made on first use, kept in Thurea's private storage, never
         * leaves the phone). Every patched Twitch is signed with it, so updates install in place.
         */
        void sign(Context c, File in, File out) throws Exception {
            SharedPreferences p = prefs(c);
            String pass = p.getString("keystore.pass", null);
            if (pass == null) {
                byte[] r = new byte[24]; new SecureRandom().nextBytes(r);
                pass = hex(r);
                p.edit().putString("keystore.pass", pass).commit();
            }
            File ks = new File(c.getFilesDir(), "patched-apps.keystore");
            Class<?> d = cl.loadClass("app.revanced.library.ApkUtils$KeyStoreDetails");
            Object details = make(d, ks, pass, "thurea", pass);
            Object utils = cl.loadClass("app.revanced.library.ApkUtils").getField("INSTANCE").get(null);
            call(utils, "signApk", in, out, "Thurea", details);
            if (!out.isFile()) throw new Exception("signing produced nothing");
        }
    }
}
