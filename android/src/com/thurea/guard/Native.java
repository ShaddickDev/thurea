package com.thurea.guard;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashSet;
import java.util.Set;

/**
 * Thurea's Rust core (libthurea_android.so, crates/thurea-android). It holds the family policy,
 * decides what counts as protected, and runs the household mesh: the same code as Thurea on
 * Linux and Windows. Java only does what needs Android's own APIs.
 */
final class Native {
    static { System.loadLibrary("thurea_android"); }

    private static volatile JSONObject policy;

    static native String init(String filesDir);
    static native String policyJson();
    static native boolean isBlocked(String site);
    /** Text typed into an app: "porn", "topic" or "" (thurea_core::words). services: an adult's
     *  phone (escort and massage searches pass). finished: the last word counts too. */
    static native String adultText(String text, boolean services, boolean finished);
    /** A medical or educational search. The words still classify as porn. */
    static native boolean adultEducation(String text);
    /** The text may still become a medical search. */
    static native boolean adultEducationPending(String text);
    /** Is this installed app an adult one (thurea_core::apps)? labelsJson: every name it shows. */
    static native boolean adultApp(String pkg, String labelsJson, boolean services);
    /** The same for X and Reddit, where more counts. sent: the search is made, not still being typed. */
    static native String adultFeedText(String text, boolean services, boolean finished, boolean sent);
    /** Is the VPN rule off? True on every phone but a child's: any VPN may run. */
    static native boolean vpnFree();
    /** "free" (not a child's phone), "ok", "unknown" (no DNS reported yet) or "bad:<server>". */
    static native String vpnVerdict(String[] dns);
    /** Status lines in, overall state out ("ok", "unknown", "degraded"). */
    static native String setStatus(String lines);
    static native boolean meshJoin(String keyHex, String name);
    /** Family / child screens: role, parents, devices, children's rules, inbox, own requests. */
    static native String familyJson();
    /** What this phone must enforce (apps to suspend, Chrome extras, DNS, restrictions). */
    static native String androidPlan(String appsJson, String knownJson, String clockJson);
    /** Child: a parent's offline code for extra time today. */
    static native String useCode(String code, String day);
    /** Parent: a code giving a child 15/30/60/120 extra minutes today. */
    static native String familyCode(String child, int minutes, String day);
    /** Parent: screen time — what: daily, limit, bedtime, pause, lock, extra, always. */
    static native String familyScreen(String child, String what, String a, String b);
    /** A child asks a parent: kind "app" or "site". Returns a message for the screen. */
    static native String ask(String kind, String item, String label);
    static native String familyCreate(String parentName);
    static native String familySetRole(String device, String name, String role, String child);
    /** minutes 0 = for good. */
    static native String familyAnswer(String requestId, boolean approve, int minutes);
    static native String familyCategory(String child, String category, boolean allowed);
    static native String familyRevoke(String child, String item);
    /** A user account on a household computer: a child's (child name) or an adult's (""). */
    static native String familyAccount(String device, String name, String user, String child);
    /** Ask the family's parents to make this phone a parent's (shows a match code). */
    static native String familyJoin(String name);
    /** The household's self-hosted relay ("host:port"; "" = none). Parents only. */
    static native String familyRelay(String addr);
    // Buddies (opt-in): see thurea_core::buddy. Changes answer "✓ …" / "! …"; add and invite
    // answer the invite as JSON ({"code", "qr": rows of 0/1, "buddy", "person"}).
    static native String buddyView();
    static native String buddyAdd(String name, String me);
    static native String buddyInvite(String id);
    static native String buddyRemove(String id);
    /** Whose invite this is ({"person"} or {"error"}), before accepting it. */
    static native String buddyPeek(String text);
    static native String buddyAccept(String code);
    static native String buddyLeave(String id);
    static native String buddyMailboxOut();
    static native String buddyMailboxes();
    static native String buddyMailboxIn(String topic, String text);
    /** flag: "hold_new_apps" or "block_debugging". */
    /** Mesh debug log to files/mesh.log (adb only, via Remote). */
    static native void meshDebug(boolean on, String logPath);
    static native String familyFlag(String child, String flag, boolean on);
    static native boolean meshStart();
    /** Peers reached by address (other networks, Tailscale), comma separated. */
    static native boolean meshAddPeers(String list);
    /** JSON array of {text, warning} and {policy_updated} events since the last call. */
    static native String pollEvents();
    /** {"line": "...", "peers": [...], "joined": bool} */
    static native String household();
    /** Today's verse by the local date: {"ref", "text", "translation", "notice"}. */
    static native String verseToday(long utcOffsetSecs);
    /**
     * What to do with a release manifest already checked against Thurea's release key:
     * {"action": "current"|"error", "note"} or {"action": "download", "version", "url", "sha256"}.
     */
    static native String updatePlan(String manifestJson, String haveVersion);
    /** Does the file match the signed manifest's SHA-256? */
    static native boolean apkMatches(String path, String sha256);
    /**
     * A GitHub "latest release" answer: {"tag"} (no leading "v"), plus {"url"}, the first .apk asset
     * under assetPrefix when one is given; {} if it isn't a release with a plain version number.
     */
    static native String latestRelease(String body, String assetPrefix);
    // ── Patching on the phone (Rust: twitch.rs) ──
    /** ReVanced's /v5/patches answer: {"tag", "rvp", "asc"}, or {} if it isn't from ReVanced's API. */
    static native String patchesRelease(String body);
    /** ReVanced's /v5/manager answer: {"tag", "apk", "asc"}, or {} if it isn't Manager's own release file. */
    static native String managerRelease(String body);
    /** "" if file is signed by ReVanced (sig: the detached signature file; keys: the /v5/patches/keys answer, or ""), else why not. */
    static native String revancedSigned(String file, String sig, String keys);
    /** Is an APK with these signing certificates (JSON array of SHA-256 hex) Twitch's own? */
    static native boolean genuineTwitch(String certsJson);
    /** Is an APK with these signing certificates ReVanced Manager's own? */
    static native boolean genuineManager(String certsJson);
    /** {"action": "current"|"error", "note"} or {"action": "patch", "patches", "twitch", "fresh"}. */
    static native String twitchPlan(String haveJson, String patchesTag, String compatibleJson);
    /**
     * APKMirror, one step at a time: "release" (a: version) → its page; "variant" (a: that page's
     * HTML, b: version) → the bundle's page; "key" (a: HTML, b: bundle page) → the download page;
     * "file" (a: HTML) → the file's address. "" when the page doesn't have what's expected.
     */
    static native String apkmirror(String step, String a, String b);

    // Patching YouTube and YouTube Music with Morphe's patches (morphe.rs).
    /** "" if the patches bundle carries Morphe's signature (its pinned key), else why not. */
    static native String morpheSigned(String path);
    /** kind: "patches" | "manager" (Morphe's API) | "microg" (GitHub). {"tag","url"} or {}. */
    static native String morpheRelease(String kind, String body, String abisJson);
    /** who: "manager" | "youtube" | "music". */
    static native boolean morpheGenuine(String who, String certsJson);
    static native String morphePlan(String app, String haveJson, String patchesTag, String targetsJson);
    // Keeping the patched apps up to date (upkeep.rs).
    /** by: "morphe" | "revanced". The patches and Manager versions to try, in order: [{"patches","manager"}] ("" for a version there isn't). */
    static native String patchAttempts(String by, String patches, String manager, String goodPatches, String goodManager, String skip, boolean ours);
    /** Patch now with patches `newest`? failures: how often they failed; broken: in patching itself; hours: since the last try. */
    static native boolean patchDue(String newest, String have, String skip, int failures, boolean broken, long hours);
    /** Why an update shouldn't start by itself yet: "wifi" | "battery" | "" (go ahead). battery: percent, -1 if unknown. */
    static native String patchHold(boolean metered, int battery, boolean charging);
    /** What an app's card says about its updates: {"tone","title","detail","action","button","percent"} (upkeep.rs, card). */
    static native String patchCard(String state);
    /** What to do about a patched app that keeps crashing, `days` after it was installed: "back" | "official" | "tell". */
    static native String patchCrashed(long days, boolean hasPrevious, boolean hasOfficial);
    /** Where a version downloads from: "morphe-patches" | "morphe-manager" | "revanced-manager". */
    static native String patcherDownload(String what, String version);
    /** step: "release" (a = version) | "variant" (a = page, b = version, c = Morphe.phone(): ABIs, Android API level, screen density). */
    static native String morpheApkmirror(String step, String app, String a, String b, String c);
    /** Is version a newer than b? Number by number ("1.0.10" is newer than "1.0.9"). */
    static native boolean newerVersion(String a, String b);
    /** For this phone's plan (androidPlan's JSON): {"host", "doh_host"}, its family DNS and DoH server. */
    static native String familyDns(String planJson);
    /** Chrome's managed settings for this phone's plan, as JSON (Policy.bundle makes them a Bundle). */
    static native String chromeRestrictions(String planJson, boolean dohReachable);
    /** Screen time: adds ms of app in front to today's tally ({"day", "ms": {app: ms}}); returns the new tally. */
    static native String screenAdd(String stored, String day, String app, long ms);
    /** Screen time: today's use from the tally, {app: minutes}. */
    static native String screenMinutes(String stored, String day);
    /** "1 h 05 min" / "45 min". */
    static native String duration(long minutes);

    /** Loads the policy once per process; cheap to call everywhere. */
    static synchronized JSONObject policy(Context c) {
        if (policy == null) {
            try { policy = new JSONObject(init(c.getFilesDir().getAbsolutePath())); }
            catch (Exception e) { throw new IllegalStateException("Thurea policy unreadable", e); }
        }
        return policy;
    }

    /** After the mesh delivered a newer policy. */
    static synchronized void reload() {
        try { policy = new JSONObject(policyJson()); } catch (Exception ignored) {}
    }

    static Set<String> set(Context c, String section, String key) {
        Set<String> out = new HashSet<>();
        JSONArray a = policy(c).optJSONObject(section).optJSONArray(key);
        for (int i = 0; a != null && i < a.length(); i++) out.add(a.optString(i));
        return out;
    }

    static String[] familyServers(Context c) {
        JSONArray a = policy(c).optJSONObject("family_dns").optJSONArray("servers");
        String[] out = new String[a.length()];
        for (int i = 0; i < out.length; i++) out[i] = a.optString(i);
        return out;
    }

    static JSONObject family(Context c) {
        policy(c);
        try { return new JSONObject(familyJson()); } catch (Exception e) { return new JSONObject(); }
    }

    static int policyVersion(Context c) { return policy(c).optInt("version"); }
}
