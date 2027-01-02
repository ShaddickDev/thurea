package com.thurea.guard;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** Home: protection, the children and their questions, the verse of the day. Details live on PageActivity screens. */
public class MainActivity extends Activity {
    private LinearLayout col;
    private String note;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.use(this);
        col = Ui.page(this, Ui.topBar(this, "Thurea", false), Tabs.bar(this, Tabs.HOME));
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
        if (note != null) {
            LinearLayout n = Ui.card(this);
            n.setBackground(Ui.shape(note.startsWith("!") ? Ui.WARN_TINT : Ui.TINT, Ui.radius(this), 0, 0));
            n.addView(Ui.text(this, note, 16, Ui.TEXT));
            n.setOnClickListener(v -> { note = null; render(); });
            col.addView(n);
        }
        if (!Setup.done(this) && (getSharedPreferences("setup", MODE_PRIVATE).getBoolean("qr", false) || !Setup.helperOn(this))) {
            LinearLayout f = Ui.card(this);
            f.setBackground(Ui.ripple(Ui.TINT, Ui.radius(this)));
            f.addView(Ui.title(this, "Finish setup", 19));
            f.addView(Ui.text(this, Setup.helperOn(this) ? "Get the app stores. Tap here." : "Switch on the Thurea helper. Tap here.", 15, Ui.MUTED), Ui.gapTop(this, 4));
            f.setOnClickListener(v -> PageActivity.open(this, PageActivity.SETUP));
            col.addView(f);
        }
        org.json.JSONObject fam = Native.family(this);
        boolean child = "child".equals(fam.optString("role"));
        if (child) col.addView(askCard(fam));

        if (fam.optBoolean("parent")) {
            if (!FamilyTiles.names(fam).isEmpty()) col.addView(FamilyTiles.kids(this, fam));
            col.addView(FamilyTiles.questions(this, fam, this::change));
        }
        if (Verses.on(this)) col.addView(verseCard());

        // What isn't one of the places at the bottom.
        LinearLayout l = Ui.list(this);
        if (!child && !fam.optBoolean("has_family")) l.addView(Ui.row(this, R.drawable.ic_users, "Protect your children too", "Start a family, or join one", () -> PageActivity.open(this, PageActivity.FAMILY)));
        List<Accounts.Account> accts = Accounts.list(this);
        l.addView(Ui.row(this, R.drawable.ic_key, "Accounts",
            accts.isEmpty() ? "Sign in with your YubiKey, no passwords" : accts.get(0).email + (accts.size() > 1 ? " +" + (accts.size() - 1) : ""),
            () -> PageActivity.open(this, PageActivity.LOGIN)));
        l.addView(Ui.row(this, R.drawable.ic_pin, "Pinned apps", pinSummary(), () -> PageActivity.open(this, PageActivity.PINS)));
        col.addView(l);
    }

    /** Runs a family change (an answer to a question) off the main thread, then says what happened. */
    private void change(java.util.function.Supplier<String> what) {
        new Thread(() -> {
            String m = what.get();
            note = m;
            if (m.startsWith("✓")) saveStatus(this, Policy.apply(getApplicationContext()));
            runOnUiThread(this::render);
        }).start();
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
            c.addView(Ui.button(this, "Paste the invite", true, Ui.ACCENT, () -> PageActivity.openInvite(this, Buddy.clipboard(this))), Ui.gapTop(this, 16));
        } else c.addView(Ui.button(this, "See what happened", true, Ui.ACCENT, () -> PageActivity.open(this, PageActivity.BUDDY)), Ui.gapTop(this, 14));
        col.addView(c);
        if (Verses.on(this)) col.addView(verseCard());
        col.addView(Ui.text(this, "Nothing on this phone is blocked or changed, and it isn't protected by Thurea. To protect it too, open Thurea on a computer → Phones.", 13, Ui.MUTED), Ui.gapTop(this, 14));
    }

    /** Child's phone: what's frozen and the way to ask a parent. */
    private View askCard(org.json.JSONObject fam) {
        int frozen = FamilyMode.frozenApps(this).size();
        int asked = fam.optJSONArray("asks") == null ? 0 : fam.optJSONArray("asks").length();
        LinearLayout c = Ui.card(this);
        c.setBackground(Ui.ripple(Ui.ASK, Ui.radius(this)));
        TextView h = Ui.title(this, "Ask a parent", 21);
        h.setTypeface(Ui.weight(900)); h.setTextColor(Ui.ON_ASK);
        c.addView(h);
        String sub = frozen == 0 ? "Ask for a website or an app" : frozen + " app" + (frozen == 1 ? " needs" : "s need") + " a parent's OK";
        if (asked > 0) sub += ", " + asked + " asked and waiting";
        c.addView(Ui.text(this, sub, 16, Ui.ON_ASK), Ui.gapTop(this, 4));
        c.setOnClickListener(v -> PageActivity.open(this, PageActivity.KIDS));
        return c;
    }

    private View verseCard() {
        String[] v = Verses.today();
        LinearLayout c = Ui.card(this);
        TextView t = Ui.text(this, "“" + v[1] + "”", 18, Ui.TEXT);
        t.setTypeface(Ui.weight(Ui.EXPRESSIVE ? 500 : 650));
        t.setLineSpacing(0, 1.18f);
        c.addView(t);
        c.addView(Ui.text(this, v[0] + ", " + v[2], 15, Ui.MUTED), Ui.gapTop(this, 8));
        return c;
    }

    private View statusCard() {
        Status s = status(this);
        View c = safeCard(this, s);
        c.setOnClickListener(v -> PageActivity.open(this, PageActivity.STATUS));
        return c;
    }

    /** Is this phone protected? One green tile, amber when something needs a look. */
    static LinearLayout safeCard(Activity a, Status s) {
        boolean wait = s.lines.isEmpty(), ok = s.problems == 0 && !wait;
        int fill = wait ? Ui.CARD : ok ? Ui.SAFE : Ui.WARN_TINT, ink = ok ? Ui.ON_SAFE : Ui.TEXT;
        LinearLayout c = Ui.card(a);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setBackground(Ui.ripple(fill, Ui.radius(a)));
        c.setPadding(Ui.dp(a, 20), Ui.dp(a, 22), Ui.dp(a, 20), Ui.dp(a, 22));
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(Ui.dp(a, 68), Ui.dp(a, 80));
        ip.rightMargin = Ui.dp(a, 18);
        c.addView(new Shield(a, wait ? Ui.ACCENT : ok ? Ui.ON_SAFE : Ui.WARN, fill, ok || wait), ip);
        LinearLayout tx = Ui.column(a);
        TextView head = Ui.role(a, wait ? "Checking protection…" : ok ? a.getString(R.string.protection_summary) : "A few things need a look", Tokens.HEADLINE, ink);
        head.setTypeface(Ui.weight(900));
        head.setLineSpacing(0, 1f);
        tx.addView(head);
        tx.addView(Ui.text(a, ok ? "This phone is protected. Filtering stays on." : a.getString(R.string.filtering_stays_on) + ".", 15, ink), Ui.gapTop(a, 4));
        if (s.when > 0) tx.addView(Ui.text(a, "Checked " + DateUtils.getRelativeTimeSpanString(s.when), 15, ink));
        c.addView(tx, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        return c;
    }

    /** Thurea's shield in the tile's own two colours: a tick, or "!" when something needs a look. */
    static final class Shield extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int fill, mark;
        private final boolean ok;

        Shield(Context c, int fill, int mark, boolean ok) { super(c); this.fill = fill; this.mark = mark; this.ok = ok; }

        @Override protected void onDraw(android.graphics.Canvas c) {
            float k = Math.min(getWidth() / 46f, getHeight() / 55f);
            c.translate((getWidth() - 46 * k) / 2 - 31 * k, (getHeight() - 55 * k) / 2 - 27 * k);
            c.scale(k, k);
            android.graphics.Path s = new android.graphics.Path();        // the logo's outline, in its own coordinates
            s.moveTo(54, 27); s.lineTo(77, 35.5f); s.lineTo(77, 52); s.cubicTo(77, 66.5f, 67.5f, 76.5f, 54, 82);
            s.cubicTo(40.5f, 76.5f, 31, 66.5f, 31, 52); s.lineTo(31, 35.5f); s.close();
            p.setStyle(android.graphics.Paint.Style.FILL); p.setColor(fill);
            c.drawPath(s, p);
            android.graphics.Path m = new android.graphics.Path();
            if (ok) { m.moveTo(43.5f, 54.5f); m.lineTo(51, 62); m.lineTo(65, 47); }
            else { m.moveTo(54, 42); m.lineTo(54, 56); m.moveTo(54, 66); m.lineTo(54, 66.1f); }
            p.setStyle(android.graphics.Paint.Style.STROKE); p.setColor(mark); p.setStrokeWidth(5.6f);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND); p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            c.drawPath(m, p);
        }
    }

    private String pinSummary() {
        List<String> p = new ArrayList<>();
        for (String app : Pins.APPS)
            if (Pins.isPinned(this, app)) p.add(Pins.label(app) + " " + Pins.prefs(this).getString(app + ".version", ""));
        for (String app : Pins.APPS) if (!Pins.busy(this) && Pins.problem(this, app) != null) return "Needs repair. Tap to fix.";
        Progress.Now now = Progress.now();
        if (now.app != null) return (Builds.ours(this, now.app) ? "Updating " : "Making ad-free ") + Pins.label(now.app) + ", " + now.percent + "%";
        for (String app : Pins.APPS) if (!Builds.readyVersion(this, app).isEmpty()) return Pins.label(app) + " " + Builds.readyVersion(this, app) + " is ready to install";
        return p.isEmpty() ? "Ad-free YouTube, YT Music and Twitch" : String.join(", ", p);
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
        return s;
    }

    static boolean bad(String line) { return line.startsWith("!") || line.startsWith("?") || line.contains(" ! ") || line.contains("— !") || line.startsWith("Thurea is not") || line.startsWith("Thurea is not"); }
}
