package com.thurea.guard;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** Home: verse of the day, protection summary, shortcuts. Details live on PageActivity screens. */
public class MainActivity extends Activity {
    private LinearLayout col;
    private String note;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.use(this);
        col = Ui.page(this, Ui.topBar(this, "Thurea", false, "⚙", () -> PageActivity.open(this, PageActivity.SETTINGS)));
        // The splash goes up first, so it's in the very first frame; home builds underneath it.
        if (b == null && animationOn()) splash();
        ReapplyJob.schedule(this);
        handle(getIntent());
        render();
        apply();
    }

    private boolean animationOn() { return getSharedPreferences("prefs", MODE_PRIVATE).getBoolean("animation", true); }

    /** Thurea keeps running (it can't be force-stopped), so "opening the app" is usually coming back
     *  to it: the logo draws itself then too, after half a minute or more away. */
    private long leftAt;

    @Override protected void onStop() { super.onStop(); leftAt = android.os.SystemClock.elapsedRealtime(); }

    @Override protected void onRestart() {
        super.onRestart();
        if (leftAt > 0 && android.os.SystemClock.elapsedRealtime() - leftAt > 30_000 && animationOn()) splash();
    }

    /** Launch screen: the Thurea logo draws itself (outline → fill → check), then fades into home. */
    private void splash() {
        android.widget.FrameLayout f = new android.widget.FrameLayout(this);
        f.setBackgroundColor(Ui.BG);
        f.setClickable(true);
        LinearLayout c = Ui.column(this);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        android.widget.ImageView logo = new android.widget.ImageView(this);
        android.graphics.drawable.AnimatedVectorDrawable avd =
            (android.graphics.drawable.AnimatedVectorDrawable) getDrawable(R.drawable.thurea_draw).mutate();
        logo.setImageDrawable(avd);
        c.addView(logo, new LinearLayout.LayoutParams(Ui.dp(this, 160), Ui.dp(this, 160)));
        TextView name = Ui.title(this, "Thurea", 26);
        name.setAlpha(0f);
        c.addView(name, Ui.gapTop(this, 12));
        ((LinearLayout.LayoutParams) name.getLayoutParams()).width = Ui.WRAP;
        f.addView(c, new android.widget.FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER));
        addContentView(f, new android.view.ViewGroup.LayoutParams(Ui.MATCH, Ui.MATCH));
        // Start drawing once the splash is actually on screen (a cold start keeps the main thread
        // busy for its first frames, and an animation started earlier would skip the outline).
        f.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            boolean started;
            @Override public boolean onPreDraw() {
                if (!started) {
                    started = true;
                    f.getViewTreeObserver().removeOnPreDrawListener(this);
                    f.postOnAnimation(() -> {
                        avd.start();
                        name.animate().alpha(1f).setStartDelay(900).setDuration(400);
                        f.postDelayed(() -> f.animate().alpha(0f).setDuration(300)
                            .withEndAction(() -> { if (f.getParent() != null) ((android.view.ViewGroup) f.getParent()).removeView(f); }), 1800);
                    });
                }
                return true;
            }
        });
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); handle(i); render(); apply(); }

    /** The screen on show, so a status saved in the background (a parent's change arriving) redraws it. */
    private static java.lang.ref.WeakReference<MainActivity> shown = new java.lang.ref.WeakReference<>(null);

    @Override protected void onResume() {
        super.onResume();
        if (Ui.stale(this)) { recreate(); return; }        // Settings → Appearance changed, or the phone's dark mode
        shown = new java.lang.ref.WeakReference<>(this); render();
    }
    @Override protected void onPause() { super.onPause(); if (shown.get() == this) shown.clear(); }

    /** A message passed on by Remote (e.g. the pin install that just started). */
    private void handle(Intent i) {
        // Read from Thurea's own storage, never from the intent: any app can open this screen.
        android.content.SharedPreferences sp = getSharedPreferences("status", MODE_PRIVATE);
        String n = sp.getString("note", null);
        if (n != null) { sp.edit().remove("note").apply(); note = n; }
    }

    /** Policy.apply waits on the network (family DNS), so it runs off the main thread. */
    private static long lastApply;

    private void apply() {
        if (android.os.SystemClock.elapsedRealtime() - lastApply < 10_000) return;
        lastApply = android.os.SystemClock.elapsedRealtime();
        new Thread(() -> {
            String r = Policy.apply(getApplicationContext());
            saveStatus(this, r);
            runOnUiThread(this::render);
        }).start();
    }

    private void render() {
        if (col == null) return;
        col.removeAllViews();
        if (Buddy.only(this)) { buddyHome(); return; }
        // The hierarchy of Thurea's window: whether this phone is protected comes first and biggest.
        col.addView(statusCard());
        if (Verses.on(this)) col.addView(verseCard());
        if (note != null) {
            LinearLayout n = Ui.card(this);
            n.setBackground(Ui.shape(Ui.TINT, Ui.radius(this), 0, 0));
            n.addView(Ui.text(this, note, 14, Ui.TEXT));
            n.setOnClickListener(v -> { note = null; render(); });
            col.addView(n);
        }
        if (!Setup.done(this) && (getSharedPreferences("setup", MODE_PRIVATE).getBoolean("qr", false) || !Setup.helperOn(this))) {
            LinearLayout f = Ui.card(this);
            f.setBackground(Ui.ripple(Ui.TINT, Ui.radius(this)));
            f.addView(Ui.title(this, "Finish setup", 17));
            f.addView(Ui.text(this, Setup.helperOn(this) ? "Get the app stores — tap here" : "Switch on the Thurea helper — tap here", 14, Ui.MUTED), Ui.gapTop(this, 4));
            f.setOnClickListener(v -> PageActivity.open(this, PageActivity.SETUP));
            col.addView(f);
        }
        org.json.JSONObject fam = Native.family(this);
        boolean child = "child".equals(fam.optString("role"));
        if (child) col.addView(askCard(fam));

        col.addView(Ui.section(this, "Shortcuts"));
        LinearLayout l = Ui.list(this);
        if (!child) {
            int waiting = fam.optJSONArray("inbox") == null ? 0 : fam.optJSONArray("inbox").length();
            l.addView(Ui.row(this, "👪", "Family",
                waiting > 0 ? waiting + " request" + (waiting == 1 ? "" : "s") + " waiting for you"
                    : fam.optBoolean("parent") ? "Children's devices, requests, rules"
                    : fam.optBoolean("has_family") ? "Part of a family" : "Protect your children's devices too",
                () -> PageActivity.open(this, PageActivity.FAMILY)));
            l.addView(Ui.divider(this));
        }
        if (!child) {
            String bsub = "Optional: someone you trust hears when something happens. Never what.";
            try {
                org.json.JSONObject bv = new org.json.JSONObject(Native.buddyView());
                org.json.JSONArray bb = bv.optJSONArray("buddies"), bw = bv.optJSONArray("watches");
                if (bb != null && bb.length() > 0) bsub = "Your buddy: " + bb.optJSONObject(0).optString("name") + (bb.length() > 1 ? " +" + (bb.length() - 1) : "");
                else if (bw != null && bw.length() > 0) bsub = "You look out for " + bw.optJSONObject(0).optString("person");
            } catch (Exception ignored) {}
            l.addView(Ui.row(this, "🤝", "Buddy", bsub, () -> PageActivity.open(this, PageActivity.BUDDY)));
            l.addView(Ui.divider(this));
        }
                List<Accounts.Account> accts = Accounts.list(this);
        l.addView(Ui.row(this, "🔑", "Accounts",
            accts.isEmpty() ? "Sign in with your YubiKey, no passwords" : accts.get(0).email + (accts.size() > 1 ? " +" + (accts.size() - 1) : ""),
            () -> PageActivity.open(this, PageActivity.LOGIN)));
        l.addView(Ui.divider(this));
        l.addView(Ui.row(this, "📌", "Pinned apps", pinSummary(), () -> PageActivity.open(this, PageActivity.PINS)));
        col.addView(l);
    }

    /** An ordinary phone, here to be someone's buddy: paste the invite, and that's all. */
    private void buddyHome() {
        String who = "";
        try {
            org.json.JSONArray w = new org.json.JSONObject(Native.buddyView()).optJSONArray("watches");
            for (int i = 0; w != null && i < w.length(); i++) if (!w.optJSONObject(i).optBoolean("ended"))
                who += (who.isEmpty() ? "" : ", ") + w.optJSONObject(i).optString("person");
        } catch (Exception ignored) {}
        LinearLayout c = Ui.card(this);
        c.setPadding(Ui.dp(this, 22), Ui.dp(this, 22), Ui.dp(this, 22), Ui.dp(this, 22));
        c.addView(Ui.role(this, who.isEmpty() ? "Someone asked you to be their buddy?" : "You look out for " + who, Tokens.HEADLINE, Ui.TEXT));
        c.addView(Ui.text(this, who.isEmpty()
            ? "Copy the whole message they sent you, then tap the button. You'll hear when something happens on their devices, never what they looked at."
            : "Thurea tells you when something happens, never what they looked at.", 15, Ui.MUTED), Ui.gapTop(this, 10));
        if (who.isEmpty()) {
            c.addView(Ui.step(this, "1", "Copy the whole invite message."), Ui.gapTop(this, 14));
            c.addView(Ui.step(this, "2", "Tap Paste the invite."));
            c.addView(Ui.button(this, "Paste the invite", true, Ui.ACCENT, () -> PageActivity.openInvite(this, Buddy.clipboard(this))), Ui.gapTop(this, 8));
        } else c.addView(Ui.button(this, "See what happened", true, Ui.ACCENT, () -> PageActivity.open(this, PageActivity.BUDDY)), Ui.gapTop(this, 14));
        col.addView(c);
        LinearLayout p = Ui.card(this);
        p.addView(Ui.title(this, "Protect this phone", 17));
        p.addView(Ui.text(this, "Apps, photos, and accounts stay. Switch on the Thurea helper, and porn searches are blocked with the same word lists.", 15, Ui.MUTED), Ui.gapTop(this, 8));
        p.addView(Ui.button(this, "Protect this phone", true, Ui.ACCENT, () -> {
            getSharedPreferences("setup", MODE_PRIVATE).edit().putBoolean("protect", true).apply();
            PageActivity.open(this, PageActivity.SETUP);
        }), Ui.gapTop(this, 12));
        col.addView(p);
        if (Verses.on(this)) col.addView(verseCard());
        col.addView(Ui.text(this, "A buddy's phone can stay unprotected. Protect this phone turns the helper on. Android will not let Thurea take full charge of a phone that is already set up.", 13, Ui.MUTED), Ui.gapTop(this, 14));
    }

    /** Child's phone: what's frozen and the way to ask a parent. */
    private View askCard(org.json.JSONObject fam) {
        int frozen = FamilyMode.frozenApps(this).size();
        int asked = fam.optJSONArray("asks") == null ? 0 : fam.optJSONArray("asks").length();
        LinearLayout c = Ui.card(this);
        c.setBackground(Ui.ripple(Ui.TINT, Ui.radius(this)));
        c.addView(Ui.title(this, "Ask a parent", 17));
        String sub = frozen == 0 ? "Ask for a website or an app" : frozen + " app" + (frozen == 1 ? " needs" : "s need") + " a parent's OK";
        if (asked > 0) sub += " · " + asked + " asked, waiting";
        c.addView(Ui.text(this, sub, 14, Ui.MUTED), Ui.gapTop(this, 4));
        c.setOnClickListener(v -> PageActivity.open(this, PageActivity.KIDS));
        return c;
    }

    private View verseCard() {
        String[] v = Verses.today();
        LinearLayout c = Ui.card(this);
        c.setBackground(Ui.shape(Ui.VERSE, Ui.radius(this), Ui.dp(this, 1), Ui.VERSE_LINE));
        c.setPadding(Ui.dp(this, 22), Ui.dp(this, 20), Ui.dp(this, 22), Ui.dp(this, 20));
        TextView h = Ui.role(this, "VERSE OF THE DAY", Tokens.CAPTION, Ui.ACCENT);
        c.addView(h);
        TextView t = Ui.text(this, "“" + v[1] + "”", 17, Ui.TEXT);
        t.setTypeface(Typeface.SERIF, Typeface.ITALIC);
        t.setLineSpacing(0, 1.3f);
        c.addView(t, Ui.gapTop(this, 10));
        TextView r = Ui.text(this, v[0] + " · " + v[2], 13, Ui.MUTED);
        r.setGravity(Gravity.END);
        c.addView(r, Ui.gapTop(this, 10));
        return c;
    }

    private View statusCard() {
        Status s = status(this);
        boolean ok = s.problems == 0 && !s.lines.isEmpty();
        LinearLayout c = Ui.card(this);
        c.setBackground(Ui.ripple(ok ? Ui.GOOD_TINT : Ui.CARD, Ui.radius(this)));
        c.setPadding(Ui.dp(this, 22), Ui.dp(this, 24), Ui.dp(this, 22), Ui.dp(this, 22));
        c.setGravity(Gravity.START);
        int color = s.lines.isEmpty() ? Ui.MUTED : ok ? Ui.GOOD : Ui.WARN;
        View icon;
        if (ok) {          // protected: Thurea's own logo, large
            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setImageDrawable(getDrawable(R.drawable.logo));
            iv.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
            icon = iv;
        } else {
            TextView t = Ui.text(this, s.lines.isEmpty() ? "…" : "!", 30, color);
            t.setGravity(Gravity.CENTER);
            t.setTypeface(null, Typeface.BOLD);
            icon = t;
        }
        icon.setBackground(Ui.shape((color & 0x00FFFFFF) | 0x26000000, 999, 0, 0));
        c.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 80), Ui.dp(this, 80)));
        String summary = s.lines.isEmpty() ? "Checking protection…"
            : ok ? getString(R.string.protection_summary) : "A few things need a look";
        TextView head = Ui.role(this, summary, Tokens.DISPLAY, Ui.TEXT);
        c.addView(head, Ui.gapTop(this, 14));
        c.addView(Ui.stays(this), Ui.gapTop(this, 12));
        if (s.when > 0) c.addView(Ui.text(this, "Checked " + android.text.format.DateUtils.getRelativeTimeSpanString(s.when)
            + (ok ? ". Tap for details." : ". Tap to see what to do."), 14, Ui.MUTED), Ui.gapTop(this, 10));
        c.setOnClickListener(v -> PageActivity.open(this, PageActivity.STATUS));
        return c;
    }

    private String pinSummary() {
        List<String> p = new ArrayList<>();
        for (String app : Pins.APPS)
            if (Pins.isPinned(this, app)) p.add(Pins.label(app) + " " + Pins.prefs(this).getString(app + ".version", ""));
        for (String app : Pins.APPS) if (!Pins.busy(this) && Pins.problem(this, app) != null) return "! Needs repair — tap to fix";
        Progress.Now now = Progress.now();
        if (now.app != null) return (Builds.ours(this, now.app) ? "Updating " : "Making ad-free ") + Pins.label(now.app) + " · " + now.percent + "%";
        for (String app : Pins.APPS) if (!Builds.readyVersion(this, app).isEmpty()) return Pins.label(app) + " " + Builds.readyVersion(this, app) + " is ready to install";
        return p.isEmpty() ? "Ad-free YouTube, YT Music & Twitch" : String.join(" · ", p);
    }

    // ── Last protection check, shared with the Status page ──

    static final class Status {
        final List<String> lines = new ArrayList<>();
        int problems;
        long when;
    }

    /**
     * Saves the protection check and hands it to the Rust core, which tells the household.
     * The household line is shown under it but never sent: one device's problem must not
     * make every other device report itself unprotected.
     */
    static void saveStatus(Context c, String r) {
        try { Native.policy(c); Native.setStatus(r); } catch (Throwable ignored) {}
        String hh = "";
        try {
            org.json.JSONObject h = new org.json.JSONObject(Native.household());
            if (h.optBoolean("joined")) {
                String line = h.optString("line");
                org.json.JSONArray peers = h.optJSONArray("peers");
                boolean allOk = true;
                for (int i = 0; peers != null && i < peers.length(); i++) if (!"ok".equals(peers.getJSONObject(i).optString("state"))) allOk = false;
                hh = (allOk ? "✓ Household: " : "! Household: ") + (line.isEmpty() ? "waiting for the other devices" : line);
            }
        } catch (Throwable ignored) {}
        if (!hh.isEmpty()) r = r.endsWith("\n") ? r + hh : r + "\n" + hh;
        c.getSharedPreferences("status", MODE_PRIVATE).edit().putString("result", r).putLong("when", System.currentTimeMillis()).apply();
        MainActivity m = shown.get();
        if (m != null) m.runOnUiThread(m::render);
    }

    static Status status(Context c) {
        Status s = new Status();
        android.content.SharedPreferences sp = c.getSharedPreferences("status", MODE_PRIVATE);
        s.when = sp.getLong("when", 0);
        for (String line : sp.getString("result", "").split("\n")) {
            line = line.trim();
            if (line.isEmpty()) continue;
            s.lines.add(line);
            if (bad(line)) s.problems++;
        }
        // A used phone is never shown as fully protected: Android will not give it the owner lock.
        if (!Policy.isOwner(c) && c.getSharedPreferences("setup", MODE_PRIVATE).getBoolean("protect", false) && s.problems == 0 && !s.lines.isEmpty())
            s.problems++;
        return s;
    }

    static boolean bad(String line) { return line.startsWith("!") || line.startsWith("?") || line.contains(" ! ") || line.contains("— !") || line.startsWith("Thurea is not") || line.startsWith("Thurea is not"); }
}
