package com.thurea.guard;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Ad blocker for the YouTube app. YouTube serves ads from the same servers as videos, so DNS
 * can't stop them; instead this reads YouTube's screen (accessibility) and:
 *  • taps "Skip" the moment it appears;
 *  • while an ad plays: mutes it and covers the player with a black panel, so you never see it;
 *  • covers "Sponsored" cards in the home feed, search results and under videos;
 *  • swipes past sponsored Shorts.
 * Used for the official YouTube app when it isn't pinned (the pinned one has ads removed inside it).
 *
 * Porn typed into any app (X, Grok, Reddit, TikTok, any search or chat box): the box is emptied,
 * the search is gone, and the app is started again from its first screen, on every phone (an
 * adult's too). The text is read only to decide that (thurea_core::words, the same list as the
 * browser) and never kept or sent anywhere. Password boxes are never read. Search boxes are also
 * read when an app comes to the front, and in X, Reddit and Chrome as the screen changes, for
 * searches made by tapping or still open. An app where porn was blocked starts afresh at once.
 * Otherwise only YouTube's screen is read.
 * Policy.apply() switches the service on and back on if it's turned off.
 */
public class HelperService extends AccessibilityService {
    static final String YT = "com.google.android.youtube";

    // Player ad markers (resource ids change between YouTube versions, so ids, text and descriptions are all used).
    private static final Pattern SKIP_ID = Pattern.compile("skip_ad|skip_button|ad_skip", Pattern.CASE_INSENSITIVE);
    private static final Pattern SKIP_TEXT = Pattern.compile("^(skip|skip ads?|skip ad now|skip ads now)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PLAYER_AD_ID = Pattern.compile(
        "ad_progress_text|ad_countdown|ad_badge|ad_text|ad_info|ad_title|ad_cta|player_learn_more|visit_advertiser|ad_overlay|ad_attribution|modern_skip_ad|skip_ad|preskip",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern PLAYER_AD_TEXT = Pattern.compile(
        "^(ad|ads|sponsored)(\\s*[·•:]\\s*.*|\\s+\\d+\\s+of\\s+\\d+.*|\\s+\\d+:\\d\\d.*)?$|^(visit advertiser|learn more about this ad|why this ad\\??|my ad center)$",
        Pattern.CASE_INSENSITIVE);
    // Feed/Shorts ad markers.
    private static final Pattern FEED_AD_TEXT = Pattern.compile("^(sponsored|ad|promoted)(\\s*[·•]\\s*.*)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern FEED_AD_ID = Pattern.compile("ad_badge|promoted|sponsored|ad_cta", Pattern.CASE_INSENSITIVE);
    private static final Pattern PLAYER_ID = Pattern.compile("watch_player|player_view|player_fragment|inline_player|youtube_player|player_container|watch_while", Pattern.CASE_INSENSITIVE);
    private static final Pattern REEL_ID = Pattern.compile("reel_", Pattern.CASE_INSENSITIVE);

    private final Handler h = new Handler(Looper.getMainLooper());
    private final List<View> covers = new ArrayList<>();
    private WindowManager wm;
    private AudioManager am;
    private boolean mutedByUs = false;
    private long lastReelSwipe = 0, lastSkip = 0;
    private boolean scanQueued = false;

    // What one pass over the screen found.
    private static final class Found {
        final List<AccessibilityNodeInfo> skips = new ArrayList<>();
        final List<Rect> feedAds = new ArrayList<>();
        Rect player = null;
        boolean playerAd = false;
        boolean reels = false;
        AccessibilityNodeInfo reelAdScroller = null;
        Rect reelAd = null;
        int visited = 0;
    }

    private static java.lang.ref.WeakReference<HelperService> running = new java.lang.ref.WeakReference<>(null);

    /** The apps on screen now, also in split screen or a corner (picture in picture); null if the helper is off or can't tell. */
    static java.util.Set<String> onScreen() {
        HelperService h = running.get();
        if (h == null) return null;
        java.util.Set<String> s = new java.util.HashSet<>();
        boolean app = false;
        try {
            android.content.pm.ResolveInfo home = h.getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
            for (android.view.accessibility.AccessibilityWindowInfo w : h.getWindows()) {
                AccessibilityNodeInfo r = w.getRoot();
                if (r == null || r.getPackageName() == null) continue;
                String p = r.getPackageName().toString();
                s.add(p);
                app |= w.getType() == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
                    && ((home != null && p.equals(home.activityInfo.packageName)) || h.getPackageManager().getLaunchIntentForPackage(p) != null);
            }
        } catch (Exception e) { return null; }
        // Only Android's own box (a permission question, the share sheet): the app behind it isn't listed.
        return app ? s : null;
    }

    /** A finished build may be waiting for you to leave its app: installed a little after you do, or once the screen is off. */
    private final Runnable installReady = () -> new Thread(() -> {
        try { Builds.installReady(getApplicationContext()); } catch (Exception ignored) {}
    }).start();

    private void leftApp(long delay) {
        if (!Builds.anyReady(this)) return;
        h.removeCallbacks(installReady);
        h.postDelayed(installReady, delay);
    }

    @Override public void onDestroy() {
        try { if (screenOff != null) unregisterReceiver(screenOff); } catch (Exception ignored) {}
        super.onDestroy();
    }

    private android.content.BroadcastReceiver screenOff;

    /** Locks the screen through accessibility (works where the device owner can't: phones whose
     *  device owner was set up before Thurea asked for the "force lock" policy). */
    static boolean lockScreen() {
        HelperService h = running.get();
        return h != null && android.os.Build.VERSION.SDK_INT >= 28 && h.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }

    /** Every minute on a child's phone: count, and close what screen time says (off the main thread). */
    private final Runnable screenTick = new Runnable() {
        @Override public void run() {
            if (FamilyMode.prefs(HelperService.this).getBoolean("child", false)) {
                // The app in front now (after a restart Thurea doesn't know until the next switch).
                try {
                    android.view.accessibility.AccessibilityNodeInfo r = getRootInActiveWindow();
                    if (r != null && r.getPackageName() != null) ScreenTime.foreground(HelperService.this, r.getPackageName().toString());
                } catch (Exception ignored) {}
                new Thread(() -> FamilyMode.screenTick(getApplicationContext())).start();
            }
            h.postDelayed(this, 60_000);
        }
    };

    @Override protected void onServiceConnected() {
        running = new java.lang.ref.WeakReference<>(this);
        h.removeCallbacks(screenTick);
        h.postDelayed(screenTick, 30_000);
        wm = getSystemService(WindowManager.class);
        am = getSystemService(AudioManager.class);
        // Watch every app (pinned apps change after this service starts) and drop events from
        // anything that isn't YouTube, a pinned app, MicroG-RE, the Play Store or Settings.
        android.accessibilityservice.AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) { info.packageNames = null; setServiceInfo(info); }
        if (screenOff == null) {
            screenOff = new android.content.BroadcastReceiver() {
                @Override public void onReceive(android.content.Context c, android.content.Intent i) { leftApp(20_000); }
            };
            registerReceiver(screenOff, new android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF));
        }
        // A newly installed app: check it now (hide it if it's a browser or an adult app), then re-apply (check what may install apps).
        Watch.start(this);
    }

    // ── Prompts Thurea answers for you ──
    // Pinned apps' "Android System WebView is out of date" box is dismissed for good ("Do not show
    // again") — nothing opens. Thurea never acts inside the Play Store.
    private static final String SETTINGS = "com.android.settings";
    private long lastPromptTap, lastInstallCheck;
    private boolean promptQueued;

    private boolean prompts(AccessibilityEvent e) {
        String pkg = e.getPackageName() == null ? "" : e.getPackageName().toString();
        boolean pinned = Pins.watched(this).contains(pkg) || YT.equals(pkg);
        if (!pinned && !SETTINGS.equals(pkg)) return false;
        if (!promptQueued) {
            promptQueued = true;
            h.postDelayed(() -> { promptQueued = false; answerPrompts(); }, 500);
        }
        return true;
    }

    private void answerPrompts() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        if (r == null || SystemClock.uptimeMillis() - lastPromptTap < 1500) return;
        String pkg = r.getPackageName() == null ? "" : r.getPackageName().toString();
        if (SETTINGS.equals(pkg)) {
            // The Thurea helper's own on/off page: it stays on (Android won't let Thurea switch it back on
            // after QR setup). Only its page has the exact name next to a switch that is on.
            if (ownSwitchOn(r) && SystemClock.uptimeMillis() - lastPromptTap > 4000) {
                android.util.Log.i("Thurea", "helper page with switch on: backing out");
                lastPromptTap = SystemClock.uptimeMillis();
                performGlobalAction(GLOBAL_ACTION_BACK);
                android.widget.Toast.makeText(this, "Thurea: the Thurea helper stays on", android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            // "Install unknown apps → Allow from this source": only the allowed installers may be switched on.
            if (findText(r, "allow from this source") == null) return;
            // Whatever happens on this page, Thurea re-checks who may install apps within seconds
            // (an app merely *named* like Droid-ify/Obtainium is frozen then).
            if (SystemClock.uptimeMillis() - lastInstallCheck > 5000) { lastInstallCheck = SystemClock.uptimeMillis(); ReapplyJob.soon(this); }
            // The allowed installers, by the exact names this phone shows for them.
            java.util.Set<String> ok = new java.util.HashSet<>();
            for (String p : Policy.allowedInstallers(this)) {
                try { ok.add(getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(p, 0)).toString().trim()); } catch (Exception ignored) {}
            }
            if (findBy(r, t -> ok.contains(t.trim()), 0) != null) return;
            AccessibilityNodeInfo sw = findBy2(r, n -> n.isCheckable(), 0);
            if (sw != null && sw.isChecked()) return;           // switching it OFF is always fine
            lastPromptTap = SystemClock.uptimeMillis();
            android.util.Log.i("Thurea", "install switch for a non-allowed app: backing out");
            performGlobalAction(GLOBAL_ACTION_BACK);
            android.widget.Toast.makeText(this, "Thurea: this app isn't allowed to install apps", android.widget.Toast.LENGTH_LONG).show();
        } else if ((Pins.MICROG.equals(pkg) || Pins.MICROG_OLD.equals(pkg))) {
            // MicroG-RE's own "Update available" box: its updater can't install here, Thurea does it.
            if (findText(r, "update available") == null) return;
            AccessibilityNodeInfo cancel = findMatch(r, Pattern.compile("^cancel$", Pattern.CASE_INSENSITIVE));
            if (cancel != null && click(cancel)) {
                lastPromptTap = SystemClock.uptimeMillis();
                new Thread(() -> Pins.updateMicrog(getApplicationContext(), true)).start();
            }
        } else if (findText(r, "accessibility controls for the video player") != null) {
            // YouTube offers its own accessibility controls because Thurea's helper is on: say no.
            AccessibilityNodeInfo no = findMatch(r, Pattern.compile("^(dismiss|no thanks|not now)$", Pattern.CASE_INSENSITIVE));
            if (no != null && click(no)) lastPromptTap = SystemClock.uptimeMillis();
        } else if (findText(r, "webview is out of date") != null) {
            // Dismiss it for good, silently: nothing opens. (WebView updates itself through the Play Store.)
            // Only when the dialog's own button is there, so on-screen text alone can't trigger it.
            AccessibilityNodeInfo never = findMatch(r, Pattern.compile("^do not show again$", Pattern.CASE_INSENSITIVE));
            if (never != null && click(never)) lastPromptTap = SystemClock.uptimeMillis();
        }
    }

    private static final Pattern MY_NAME = Pattern.compile("^(use )?(thurea|thurea) helper$", Pattern.CASE_INSENSITIVE);
    /** Lists of services (where nothing should happen): Pixel "Downloaded apps", Samsung "Installed apps". */
    private static final Pattern LIST_PAGE = Pattern.compile("^(downloaded apps|installed apps|installed services|screen reader|talkback)$", Pattern.CASE_INSENSITIVE);

    /**
     * Is this the Thurea helper's own page with its main switch on? Either a switch row labelled
     * with its name (Pixel: "Use Thurea helper"), or its page title plus a switch that's on, on a
     * page that isn't a list of services (Samsung's page has a plain "On" switch bar).
     */
    private static boolean ownSwitchOn(AccessibilityNodeInfo r) {
        if (findMatch(r, MY_NAME) == null || findMatch(r, LIST_PAGE) != null) return false;
        if (findText(r, "allow from this source") != null) return false;
        AccessibilityNodeInfo on = findBy2(r, n -> n.isCheckable() && n.isChecked() && rowNamed(n), 0);
        if (on != null) return true;
        // Fallback: the first switch on the page is on and it isn't a "shortcut" switch.
        AccessibilityNodeInfo first = findBy2(r, AccessibilityNodeInfo::isCheckable, 0);
        return first != null && first.isChecked() && !rowText(first).contains("shortcut");
    }

    /** The switch's row (up to 3 levels up) names Thurea helper itself (not its shortcut). */
    private static boolean rowNamed(AccessibilityNodeInfo n) {
        String t = rowText(n);
        return MY_NAME.matcher(t.trim()).find() || t.contains("use thurea helper") || t.contains("use thurea helper");
    }

    private static String rowText(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo row = n;
        for (int i = 0; i < 3 && row.getParent() != null; i++) row = row.getParent();
        StringBuilder b = new StringBuilder();
        collect(row, b, 0);
        return b.toString().toLowerCase();
    }

    private static void collect(AccessibilityNodeInfo n, StringBuilder b, int d) {
        if (n == null || d > 6) return;
        if (n.getText() != null) b.append(n.getText()).append('\n');
        for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), b, d + 1);
    }

    private static AccessibilityNodeInfo findBy2(AccessibilityNodeInfo n, java.util.function.Predicate<AccessibilityNodeInfo> t, int depth) {
        if (n == null || depth > 40) return null;
        if (t.test(n)) return n;
        for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo r = findBy2(n.getChild(i), t, depth + 1); if (r != null) return r; }
        return null;
    }

    private static AccessibilityNodeInfo findText(AccessibilityNodeInfo n, String lower) { return findBy(n, t -> t.toLowerCase().contains(lower), 0); }

    private static AccessibilityNodeInfo findMatch(AccessibilityNodeInfo n, Pattern p) { return findBy(n, t -> p.matcher(t.trim()).matches(), 0); }

    private static AccessibilityNodeInfo findBy(AccessibilityNodeInfo n, java.util.function.Predicate<String> t, int depth) {
        if (n == null || depth > 40) return null;
        if (n.getText() != null && t.test(n.getText().toString())) return n;
        for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo r = findBy(n.getChild(i), t, depth + 1); if (r != null) return r; }
        return null;
    }

    // ── Porn typed into an app ──
    private AccessibilityNodeInfo typedNode;
    private String typedText = "";
    private long lastTypedBlock;
    private boolean typedFeed;
    private String typedIn = "";
    private long lastTyped = -10_000;
    private final Runnable typedPause = () -> checkTyped(true, false);
    // X and Reddit: a longer pause, for one-word searches ("sex") that may still become "sex education".
    private final Runnable typedLongPause = () -> checkTyped(true, true);

    private void typed(AccessibilityEvent e, String from) {
        if (from.isEmpty() || from.equals(getPackageName()) || e.isPassword()) return;
        AccessibilityNodeInfo src = e.getSource();
        if (src != null && src.isPassword()) return;
        boolean hint = src != null && android.os.Build.VERSION.SDK_INT >= 26 && src.isShowingHintText();
        CharSequence t = hint ? "" : src != null && src.getText() != null ? src.getText()
            : e.getText() != null && !e.getText().isEmpty() ? e.getText().get(0) : null;
        if (t == null) return;
        // The box was emptied before the pause was over: the text was sent (Grok, a chat) or the
        // app cleared its search box. Read it now.
        if (t.toString().trim().isEmpty() && !typedText.trim().isEmpty()
            && (h.hasCallbacks(typedPause) || (typedFeed && h.hasCallbacks(typedLongPause))) && checkTyped(true, typedFeed)) return;
        h.removeCallbacks(typedPause);
        h.removeCallbacks(typedLongPause);
        typedNode = src;
        typedText = t.toString();
        typedIn = from;
        lastTyped = SystemClock.elapsedRealtime();
        if (typedText.trim().isEmpty()) return;
        typedFeed = onFeed(from);
        // Finished words at once ("free porn "); the whole text after a short pause, which is
        // also when a search is sent with the keyboard's search key.
        if (checkTyped(false, false)) return;
        h.postDelayed(typedPause, 700);
        if (typedFeed) h.postDelayed(typedLongPause, 2500);
    }

    private boolean checkTyped(boolean finished, boolean sent) {
        String text = typedText;
        // "sex " may still become "sex education". A bare word is blocked when the search is sent.
        if (!typedFeed && !finished && !sent && educationPending(text)) return false;
        if (!typedFeed && (finished || sent) && education(text)) return false;
        if (!isPorn(text, typedFeed, finished, sent)) return false;
        h.removeCallbacks(typedPause);
        h.removeCallbacks(typedLongPause);
        typedText = "";
        AccessibilityNodeInfo n = typedNode;
        if (n != null) clearSearchBox(n);
        clearSearchBoxes(getRootInActiveWindow());
        performGlobalAction(GLOBAL_ACTION_HOME);
        blockedIn(typedIn);
        restartBlocked(typedIn);
        return true;
    }

    private static boolean imageSearch(android.net.Uri u) {
        String path = u.getPath() == null ? "" : u.getPath();
        String tbm = u.getQueryParameter("tbm"), udm = u.getQueryParameter("udm");
        String ia = u.getQueryParameter("ia"), iax = u.getQueryParameter("iax");
        return "isch".equals(tbm) || "2".equals(udm) || "images".equals(ia) || "images".equals(iax)
            || path.matches("(?i).*/images(?:/.*)?");
    }

    /** Topic or anatomy image search. Text searches of those words are unchanged. */
    private boolean adultImage(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        if (text.matches("(?i).*\\b(anatomy|anatomical|reproductive|genitalia)\\b.*")) return true;
        boolean services = !FamilyMode.prefs(this).getBoolean("child", false);
        String t = text.length() > 2000 ? text.substring(0, 2000) : text;
        try { return "topic".equals(Native.adultText(t, services, true)); }
        catch (Throwable ignored) { return false; }
    }

    private boolean education(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        try { return Native.adultEducation(text.length() > 2000 ? text.substring(0, 2000) : text); }
        catch (Throwable ignored) { return false; }
    }

    private boolean educationPending(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        try { return Native.adultEducationPending(text.length() > 2000 ? text.substring(0, 2000) : text); }
        catch (Throwable ignored) { return false; }
    }

    private boolean isPorn(String text, boolean feed, boolean finished, boolean sent) {
        if (text == null || text.trim().isEmpty()) return false;
        // Escort and massage searches pass on an adult's phone; porn is blocked on every phone.
        boolean services = !FamilyMode.prefs(this).getBoolean("child", false);
        String t = text.length() > 2000 ? text.substring(0, 2000) : text;
        try { return "porn".equals(feed ? Native.adultFeedText(t, services, finished, sent) : Native.adultText(t, services, finished)); }
        catch (Throwable ignored) { return false; }
    }

    private void sayBlocked() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastTypedBlock <= 3000) return;
        lastTypedBlock = now;
        android.widget.Toast.makeText(this, "That search is blocked. The app is starting again.", android.widget.Toast.LENGTH_LONG).show();
    }

    // ── X and Reddit ──
    // They have no SafeSearch, so more counts there (thurea_core::words, Feed). A search can also be
    // made without typing (a suggestion, a recent search, a hashtag): the search box above the
    // results says what was searched for, so it's read when the screen changes (checkScreen).
    private static final java.util.Set<String> FEED_APPS = new java.util.HashSet<>(java.util.Arrays.asList(
        "com.twitter.android", "com.twitter.android.lite", "com.reddit.frontpage"));
    private static final Pattern FEED_SITE = Pattern.compile("^(https?://)?([a-z0-9-]+\\.)*(x|twitter|reddit)\\.com([/?#].*)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SEARCH_BOX_ID = Pattern.compile(
        "/(search_)?(query|query_view|query_text|search_text|search_box|search_bar|search_field|search_src_text|search_edit_text|search_input|search_view)$", Pattern.CASE_INSENSITIVE);

    /** X's or Reddit's app, or their site in the phone's browser. */
    private boolean onFeed(String pkg) {
        if (FEED_APPS.contains(pkg)) return true;
        if (!"com.android.chrome".equals(pkg)) return false;
        try {
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r == null) return false;
            for (AccessibilityNodeInfo n : r.findAccessibilityNodeInfosByViewId(pkg + ":id/url_bar"))
                if (n.getText() != null && FEED_SITE.matcher(n.getText().toString().trim()).matches()) return true;
        } catch (Exception ignored) {}
        return false;
    }

    // ── An app started again ──
    // After a blocked search the app is sent home, its process is stopped, and it is opened again
    // at its first screen so the search and its results are gone. If that restart doesn't take,
    // the next time the app is in front it is started afresh. Only the app's name is remembered,
    // never the search.
    private static final String BLOCKED_IN = "blocked_in";
    private static final String CHROME = "com.android.chrome";
    private static final long SETTLE = 1500;           // the app is still closing until then
    private static final long WATCH = 10 * 60_000;     // after a block: the app's boxes are read as it changes
    private final java.util.Map<String, Long> blockedAt = new java.util.HashMap<>();
    private java.util.Set<String> toRestart;
    private final Runnable screenCheck = this::checkScreen;

    private android.content.SharedPreferences blockedPrefs() { return getSharedPreferences(BLOCKED_IN, MODE_PRIVATE); }

    /** Apps to start afresh (kept over a restart of the phone, which brings back the recent apps). */
    private java.util.Set<String> toRestart() {
        if (toRestart == null) toRestart = new java.util.HashSet<>(blockedPrefs().getStringSet("apps", new java.util.HashSet<>()));
        return toRestart;
    }

    private void blockedIn(String pkg) {
        sayBlocked();
        if (pkg.isEmpty()) return;
        blockedAt.put(pkg, SystemClock.elapsedRealtime());
        if (toRestart().add(pkg)) blockedPrefs().edit().putStringSet("apps", new java.util.HashSet<>(toRestart())).apply();
        // Opened again before it had closed: there may be no event left to notice that by.
        h.postDelayed(screenCheck, SETTLE + 100);
    }

    private boolean blockedLately(String pkg) {
        Long at = blockedAt.get(pkg);
        return at != null && SystemClock.elapsedRealtime() - at < WATCH;
    }

    private void queueScreenCheck(long delay) {
        if (!h.hasCallbacks(screenCheck)) h.postDelayed(screenCheck, delay);
    }

    /** The app in front: start it afresh if porn was blocked in it, else read its search boxes. */
    private void checkScreen() {
        try {
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r == null || r.getPackageName() == null) return;
            String pkg = r.getPackageName().toString();
            if (pkg.equals(getPackageName())) return;
            Long at = blockedAt.get(pkg);
            long since = at == null ? Long.MAX_VALUE : SystemClock.elapsedRealtime() - at;
            if (since < SETTLE) { queueScreenCheck(SETTLE - since + 50); return; }
            if (toRestart().remove(pkg)) {
                blockedPrefs().edit().putStringSet("apps", new java.util.HashSet<>(toRestart())).apply();
                if (startAfresh(pkg)) { h.removeCallbacks(screenCheck); queueScreenCheck(1500); return; }
            }
            if (!pornSearchOn(r, pkg)) return;
            clearSearchBoxes(r);
            // Back first, so the app leaves the results even where it can't be started afresh.
            performGlobalAction(GLOBAL_ACTION_BACK);
            h.postDelayed(() -> performGlobalAction(GLOBAL_ACTION_HOME), 400);
            blockedIn(pkg);
            restartBlocked(pkg);
        } catch (Exception ignored) {}
    }

    /** Stop the app and open it again at its first screen, with the blocked search gone. */
    private void restartBlocked(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        h.postDelayed(() -> {
            try {
                android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
                if (am != null) am.killBackgroundProcesses(pkg);
            } catch (Exception ignored) {}
            if (startAfresh(pkg) && toRestart().remove(pkg))
                blockedPrefs().edit().putStringSet("apps", new java.util.HashSet<>(toRestart())).apply();
        }, SETTLE);
    }

    /** Empty one search or text box. The text is not kept. */
    private void clearSearchBox(AccessibilityNodeInfo n) {
        if (n == null || n.isPassword()) return;
        android.os.Bundle b = new android.os.Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "");
        try { n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b); } catch (Exception ignored) {}
    }

    /** Empty search boxes on this screen so the blocked search is gone before the app restarts. */
    private void clearSearchBoxes(AccessibilityNodeInfo root) {
        if (root == null) return;
        java.util.ArrayDeque<AccessibilityNodeInfo> todo = new java.util.ArrayDeque<>();
        todo.add(root);
        for (int seen = 0; !todo.isEmpty() && seen < 400; seen++) {
            AccessibilityNodeInfo n = todo.poll();
            if (n == null) continue;
            for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo c = n.getChild(i); if (c != null) todo.add(c); }
            if (!n.isEditable() || n.isPassword()) continue;
            CharSequence t = n.getText();
            if (t == null || t.length() == 0 || t.length() > 300) continue;
            String id = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName();
            boolean box = SEARCH_BOX_ID.matcher(id).find() || SEARCHY.matcher(id).find()
                || (n.getHintText() != null && SEARCHY.matcher(n.getHintText()).find());
            if (box || isPorn(t.toString(), false, true, true)) clearSearchBox(n);
        }
    }

    /** Opens the app at its first screen, everything it had open closed. */
    private boolean startAfresh(String pkg) {
        try {
            android.content.Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null && CHROME.equals(pkg)) {
                i = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/")).setPackage(pkg);
                i.putExtra(android.provider.Browser.EXTRA_APPLICATION_ID, pkg);
            }
            if (i == null) return false;
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK
                | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
            return true;
        } catch (Exception e) { return false; }
    }

    private static final Pattern SEARCHY = Pattern.compile("search|query", Pattern.CASE_INSENSITIVE);

    private static final Pattern RESULT_TAB = Pattern.compile("(top|latest|people|media|lists|posts|communities|comments|profiles)(,.*)?", Pattern.CASE_INSENSITIVE);

    /** Does a search box on this screen hold a porn search? (typed() reads what is being typed.) */
    private boolean pornSearchOn(AccessibilityNodeInfo root, String pkg) {
        boolean feedApp = FEED_APPS.contains(pkg), feed = feedApp || onFeed(pkg), lately = blockedLately(pkg);
        boolean typing = SystemClock.elapsedRealtime() - lastTyped < 3000;
        java.util.ArrayDeque<AccessibilityNodeInfo> todo = new java.util.ArrayDeque<>();
        todo.add(root);
        // X's and Reddit's results: the search can be plain text at the top, without a name to know it
        // by, so there the tabs under it (Top, Latest, Communities...) say it's a results page.
        int tabs = 0, top = feedApp ? screen().height() / 8 : 0;
        boolean heading = false;
        // The box is near the top of the screen's tree, so a part of it is enough.
        for (int seen = 0; !todo.isEmpty() && seen < (feedApp ? 800 : 400); seen++) {
            AccessibilityNodeInfo n = todo.poll();
            if (feedApp && n.isVisibleToUser() && !n.isPassword()) {
                for (CharSequence c : new CharSequence[]{ n.getText(), n.getContentDescription() }) {
                    if (c == null || c.length() == 0 || c.length() > 80) continue;
                    if (RESULT_TAB.matcher(c.toString().trim()).matches()) { tabs++; break; }
                    if (heading) continue;
                    Rect b = new Rect(); n.getBoundsInScreen(b);
                    heading = b.bottom > 0 && b.centerY() < top && !(typing && n.isFocused()) && isPorn(c.toString(), true, true, true);
                }
                if (heading && tabs >= 2) return true;
            }
            for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo c = n.getChild(i); if (c != null) todo.add(c); }
            CharSequence t = n.getText();
            if (t == null || t.length() == 0 || t.length() > 300 || n.isPassword()) continue;
            if (android.os.Build.VERSION.SDK_INT >= 26 && n.isShowingHintText()) continue;
            String id = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName();
            boolean sent = !(typing && n.isFocused());
            if (CHROME.equals(pkg) && id.endsWith("/url_bar")) {
                if (!n.isFocused() && pornAddress(t.toString())) return true;
                continue;
            }
            boolean box = SEARCH_BOX_ID.matcher(id).find();
            // An app's other boxes (a note's title, a message) are left alone, unless porn was just
            // typed in this app or it's X or Reddit.
            if (!box && n.isEditable()) box = feedApp || lately || SEARCHY.matcher(id).find()
                || (n.getHintText() != null && SEARCHY.matcher(n.getHintText()).find())
                || (n.getContentDescription() != null && SEARCHY.matcher(n.getContentDescription()).find());
            if (box && isPorn(t.toString(), feed, true, sent)) return true;
        }
        return false;
    }

    /** A porn search in the address of the page Chrome shows. */
    private boolean pornAddress(String address) {
        try {
            android.net.Uri u = android.net.Uri.parse(address.contains("://") ? address : "https://" + address);
            boolean feed = FEED_SITE.matcher(address.trim()).matches();
            for (String k : new String[]{ "q", "p", "query", "text", "search_query" }) {
                String q = u.getQueryParameter(k);
                if (imageSearch(u) && (isPorn(q, feed, true, true) || adultImage(q) || education(q))) return true;
                // A medical search in the browser is left for educational results. A bare word still blocks.
                if (!feed && education(q)) continue;
                if (isPorn(q, feed, true, true)) return true;
            }
            java.util.List<String> path = u.getPathSegments();
            if (!feed || path.size() < 2) return false;
            // X's hashtags, and Reddit's communities by name (r/sex alone is no search).
            return ("hashtag".equals(path.get(0)) && isPorn(path.get(1), true, true, true))
                || ("r".equals(path.get(0)) && isPorn(path.get(1), true, true, false));
        } catch (Exception e) { return false; }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null) return;
        String from = e.getPackageName() == null ? "" : e.getPackageName().toString();
        if (e.getEventType() == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) { typed(e, from); return; }
        // An app coming to the front; and X, Reddit, Chrome and apps where porn was just blocked, as they change.
        if (toRestart().contains(from)) queueScreenCheck(100);
        else if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) queueScreenCheck(400);
        else if (FEED_APPS.contains(from) || CHROME.equals(from) || blockedLately(from)) queueScreenCheck(1000);
        // Screen time on a child's phone: which app is in front.
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && FamilyMode.prefs(this).getBoolean("child", false))
            ScreenTime.foreground(this, from);
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && "android".equals(from)) crashBox(e);
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && !Pins.watched(this).contains(from)) leftApp(30_000);
        // A phone Android will not fully manage: still send other browsers and adult apps home.
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && Policy.blockedHere(this, from)) {
            performGlobalAction(GLOBAL_ACTION_HOME);
            android.widget.Toast.makeText(this, "Thurea: this app is blocked on this phone", android.widget.Toast.LENGTH_LONG).show();
        }
        if (!YT.equals(from) && !SETTINGS.equals(from) && !Pins.watched(this).contains(from)) {
            if (!covers.isEmpty()) queueScan(60);     // left YouTube: take the covers down
            return;
        }
        prompts(e);                    // (the scan below still runs, so covers clear when you leave YouTube)
        // Scroll events need covers to follow quickly; everything else is batched a little.
        queueScan(e.getEventType() == AccessibilityEvent.TYPE_VIEW_SCROLLED ? 16 : 60);
    }

    private long lastCrash = -600_000;

    /**
     * Android's own "YouTube keeps stopping" box, for an app Thurea patched: the build is bad, so
     * Thurea goes back to one that works (Builds.crashing). Android's text for it is looked up in
     * the phone's language; a single crash ("has stopped") isn't counted.
     */
    private void crashBox(AccessibilityEvent e) {
        android.content.res.Resources sys = android.content.res.Resources.getSystem();
        StringBuilder said = new StringBuilder();
        for (CharSequence t : e.getText()) said.append(t).append('\n');
        for (String app : Pins.APPS) {
            String pkg = Builds.pkg(app);
            try {
                String name = getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString();
                for (String id : new String[]{ "aerr_application_repeated", "aerr_process_repeated" }) {
                    int res = sys.getIdentifier(id, "string", "android");
                    if (res == 0 || !Arrays.asList(said.toString().split("\n")).contains(sys.getString(res, name))) continue;
                    if (SystemClock.uptimeMillis() - lastCrash < 600_000) return;
                    lastCrash = SystemClock.uptimeMillis();
                    new Thread(() -> Builds.crashing(getApplicationContext(), pkg)).start();
                    return;
                }
            } catch (Exception ignored) {}      // not installed
        }
    }

    private void queueScan(long delay) {
        if (scanQueued) return;
        scanQueued = true;
        h.postDelayed(() -> { scanQueued = false; scan(); }, delay);
    }

    private void scan() {
        AccessibilityNodeInfo root = youTubeRoot();
        if (root == null) { clear(); return; }
        Found f = new Found();
        walk(root, f, false, 0);

        // 1. Skip.
        long now = SystemClock.uptimeMillis();
        if (!f.skips.isEmpty() && now - lastSkip > 400) {
            for (AccessibilityNodeInfo s : f.skips) if (click(s)) { lastSkip = now; break; }
        }

        // 2. Player ad: mute + cover; undo once it's over.
        List<Rect> rects = new ArrayList<>(f.feedAds);
        if (f.playerAd) {
            if (f.player != null) rects.add(f.player);
            mute(true);
            queueScan(250);           // keep watching for Skip and for the ad ending
        } else {
            mute(false);
        }

        // 3. Sponsored Short: cover it and move on to the next one.
        if (f.reelAd != null) {
            rects.add(f.reelAd);
            if (now - lastReelSwipe > 1500) {
                lastReelSwipe = now;
                if (f.reelAdScroller == null || !f.reelAdScroller.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) swipeUp(f.reelAd);
            }
            queueScan(400);
        }
        show(rects);
    }

    /** YouTube's app window, if it's on screen. */
    private AccessibilityNodeInfo youTubeRoot() {
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r != null && YT.contentEquals(r.getPackageName() == null ? "" : r.getPackageName())) return r;
            }
        } catch (Exception ignored) {}
        AccessibilityNodeInfo r = getRootInActiveWindow();
        return r != null && r.getPackageName() != null && YT.contentEquals(r.getPackageName()) ? r : null;
    }

    private void walk(AccessibilityNodeInfo n, Found f, boolean inPlayer, int depth) {
        if (n == null || depth > 60 || f.visited++ > 6000) return;
        String id = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName();
        String text = n.getText() == null ? "" : n.getText().toString().trim();
        String desc = n.getContentDescription() == null ? "" : n.getContentDescription().toString().trim();

        if (!inPlayer && PLAYER_ID.matcher(id).find()) {
            inPlayer = true;
            Rect r = new Rect(); n.getBoundsInScreen(r);
            if (r.width() > 100 && r.height() > 100 && (f.player == null || area(r) > area(f.player))) f.player = r;
        }
        if (REEL_ID.matcher(id).find()) f.reels = true;

        if (n.isVisibleToUser()) {
            boolean skip = SKIP_ID.matcher(id).find() || SKIP_TEXT.matcher(text).matches() || SKIP_TEXT.matcher(desc).matches();
            if (skip) f.skips.add(n);

            boolean playerMarker = PLAYER_AD_ID.matcher(id).find() || PLAYER_AD_TEXT.matcher(text).matches() || PLAYER_AD_TEXT.matcher(desc).matches();
            boolean feedMarker = FEED_AD_TEXT.matcher(text).matches() || FEED_AD_TEXT.matcher(desc).matches()
                || FEED_AD_ID.matcher(id).find() || desc.toLowerCase().contains("sponsored");

            if (inPlayer && (playerMarker || skip)) {
                f.playerAd = true;
            } else if (feedMarker || (playerMarker && !inPlayer && !text.isEmpty())) {
                if (f.reels) {
                    Rect r = new Rect(); n.getBoundsInScreen(r);
                    AccessibilityNodeInfo sc = scrollableAncestor(n);
                    if (sc != null) { Rect s = new Rect(); sc.getBoundsInScreen(s); f.reelAd = s; f.reelAdScroller = sc; }
                    else f.reelAd = screen();
                } else {
                    Rect card = cardBounds(n);
                    if (card != null) f.feedAds.add(card);
                }
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) walk(n.getChild(i), f, inPlayer, depth + 1);
    }

    /** The whole feed item around an ad label: the ancestor that is a direct child of a list. */
    private Rect cardBounds(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo cur = n;
        for (int i = 0; i < 14 && cur != null; i++) {
            AccessibilityNodeInfo p = cur.getParent();
            if (p == null) break;
            CharSequence cls = p.getClassName();
            if (cls != null && (cls.toString().contains("RecyclerView") || cls.toString().contains("ListView") || p.isScrollable())) {
                Rect r = new Rect(); cur.getBoundsInScreen(r);
                return r.width() > 0 && r.height() > 0 ? r : null;
            }
            cur = p;
        }
        // No list found: cover a generous box around the label itself.
        Rect r = new Rect(); n.getBoundsInScreen(r);
        Rect s = screen();
        return new Rect(s.left, Math.max(s.top, r.top - 400), s.right, Math.min(s.bottom, r.bottom + 200));
    }

    private static AccessibilityNodeInfo scrollableAncestor(AccessibilityNodeInfo n) {
        for (AccessibilityNodeInfo p = n.getParent(); p != null; p = p.getParent()) if (p.isScrollable()) return p;
        return null;
    }

    private static boolean click(AccessibilityNodeInfo n) {
        for (AccessibilityNodeInfo c = n; c != null; c = c.getParent()) {
            if (c.isClickable() && c.isEnabled()) return c.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        return false;
    }

    private void swipeUp(Rect area) {
        Path p = new Path();
        p.moveTo(area.centerX(), area.top + area.height() * 0.8f);
        p.lineTo(area.centerX(), area.top + area.height() * 0.2f);
        dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, 200)).build(), null, null);
    }

    private void mute(boolean on) {
        if (am == null || on == mutedByUs) return;
        try { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, on ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0); mutedByUs = on; } catch (Exception ignored) {}
    }

    // ── Covers: black panels drawn over ads (they don't catch touches, so the app still works) ──
    private void show(List<Rect> rects) {
        if (wm == null) return;
        while (covers.size() < rects.size()) {
            TextView v = new TextView(this);
            v.setBackgroundColor(Color.rgb(15, 15, 15));
            v.setTextColor(Color.rgb(120, 120, 120));
            v.setGravity(Gravity.CENTER);
            v.setText("Ad hidden by Thurea");
            android.graphics.drawable.Drawable logo = getDrawable(R.drawable.logo);
            int s = Math.round(18 * getResources().getDisplayMetrics().density);
            logo.setBounds(0, 0, s, s);
            v.setCompoundDrawables(logo, null, null, null);
            v.setCompoundDrawablePadding(s / 2);
            try { wm.addView(v, params(new Rect(0, 0, 1, 1))); covers.add(v); } catch (Exception e) { return; }
        }
        for (int i = 0; i < covers.size(); i++) {
            View v = covers.get(i);
            if (i < rects.size()) {
                v.setVisibility(View.VISIBLE);
                try { wm.updateViewLayout(v, params(rects.get(i))); } catch (Exception ignored) {}
            } else v.setVisibility(View.GONE);
        }
    }

    private static WindowManager.LayoutParams params(Rect r) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            Math.max(1, r.width()), Math.max(1, r.height()),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = r.left; lp.y = r.top;
        return lp;
    }

    /**
     * The whole screen, in the coordinates the covers use. A service's display metrics leave out the
     * system bars and, on foldables and tablets, can be another screen's size; the window
     * manager knows the real one (Android 11+).
     */
    private Rect screen() {
        if (android.os.Build.VERSION.SDK_INT >= 30 && wm != null) {
            try { return new Rect(wm.getMaximumWindowMetrics().getBounds()); } catch (Exception ignored) {}
        }
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        try { getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(m); } catch (Exception e) { m = getResources().getDisplayMetrics(); }
        return new Rect(0, 0, m.widthPixels, m.heightPixels);
    }

    private static int area(Rect r) { return r.width() * r.height(); }

    private void clear() { show(new ArrayList<>()); mute(false); }

    @Override public void onInterrupt() { clear(); }

    @Override public boolean onUnbind(android.content.Intent i) {
        clear();
        ReapplyJob.soon(this);        // turned off in Settings → switch it straight back on
        return super.onUnbind(i);
    }
}
