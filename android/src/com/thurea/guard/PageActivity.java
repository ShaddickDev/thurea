package com.thurea.guard;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/** Thurea's inner screens: Settings, Protection status, Accounts, Pinned apps. */
public class PageActivity extends Activity {
    static final String SETTINGS = "settings", STATUS = "status", LOGIN = "login", PINS = "pins", SETUP = "setup",
        FAMILY = "family", KIDS = "kids", BUDDY = "buddy";
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[a-z]{2,}$", Pattern.CASE_INSENSITIVE);
    private LinearLayout col;
    private String page;

    static void open(Context c, String page) { c.startActivity(new Intent(c, PageActivity.class).putExtra("page", page)); }

    /** The Buddy page, asking whether to accept this invite (its code, link or whole message). */
    static void openInvite(Context c, String text) {
        c.startActivity(new Intent(c, PageActivity.class).putExtra("page", BUDDY).putExtra("invite", text));
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        page = getIntent().getStringExtra("page");
        if (page == null) page = SETTINGS;
        Ui.use(this);
        String title = SETTINGS.equals(page) ? "Settings" : STATUS.equals(page) ? "Protection status"
            : LOGIN.equals(page) ? "Accounts" : SETUP.equals(page) ? "Finish setup"
            : FAMILY.equals(page) ? "Family" : KIDS.equals(page) ? "Ask a parent" : BUDDY.equals(page) ? "Buddy" : "Pinned apps";
        col = Ui.page(this, Ui.topBar(this, title, true, null, null));
        String invite = getIntent().getStringExtra("invite");
        if (b == null && invite != null) offerInvite(invite);
    }

    /** Is one of these screens in front? (Builds.inUse: then you aren't in another app.) */
    static volatile boolean showing;

    @Override protected void onPause() { showing = false; col.removeCallbacks(pinsTick); super.onPause(); }

    @Override protected void onResume() { super.onResume(); showing = true; if (Ui.stale(this)) { recreate(); return; } render(); }

    private void render() {
        col.removeAllViews();
        switch (page) {
            case STATUS: status(); break;
            case LOGIN: login(); break;
            case PINS: pins(); break;
            case SETUP: setup(); break;
            case FAMILY: family(); break;
            case KIDS: kids(); break;
            case BUDDY: buddy(); break;
            default: settings();
        }
    }

    // ── Buddy (opt-in): someone you trust hears that something happened, never what ──

    private String buddyNote;

    private void buddyDo(java.util.function.Supplier<String> change) {
        new Thread(() -> {
            String m = change.get();
            if (m.startsWith("{")) { runOnUiThread(() -> { showInvite(m); render(); }); return; }
            buddyNote = m;
            if (m.startsWith("✓")) { MainActivity.saveStatus(this, Policy.apply(getApplicationContext())); MeshService.start(this); }
            runOnUiThread(this::render);
        }).start();
    }

    /** Whose invite is it? Then accept it, or say what's wrong and let them paste it by hand. */
    private void offerInvite(String text) {
        Native.policy(this);
        org.json.JSONObject i;
        try { i = new org.json.JSONObject(Native.buddyPeek(text)); } catch (Exception e) { i = new org.json.JSONObject(); }
        String who = i.optString("person");
        if (who.isEmpty()) {
            pasteInvite(text.trim().isEmpty() ? "Nothing is copied yet. Copy the whole message they sent you." : "What you copied has no whole invite in it. Copy the whole message they sent you.");
            return;
        }
        new AlertDialog.Builder(this, Ui.dialog()).setTitle("Be " + who + "'s buddy?")
            .setMessage("You'll hear when their browser locks, when protection stops on one of their devices, or when they loosen a rule. Never what they looked at.\n\nNothing on this phone changes, and you can stop at any time.")
            .setPositiveButton("Accept", (d, w) -> {
                buddyDo(() -> Native.buddyAccept(text));
                askNotifications();
            })
            .setNegativeButton("Not now", null).show();
    }

    private void pasteInvite(String why) {
        EditText e = new EditText(this);
        e.setHint("Paste it here");
        e.setMaxLines(4);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        new AlertDialog.Builder(this, Ui.dialog()).setTitle("Paste the invite").setMessage(why).setView(e)
            .setPositiveButton("Next", (d, w) -> offerInvite(e.getText().toString()))
            .setNegativeButton("Cancel", null).show();
    }

    private boolean notificationsOn() { return getSystemService(android.app.NotificationManager.class).areNotificationsEnabled(); }

    /** Android 13+ asks before an app may notify; without it a buddy would hear nothing. */
    private void askNotifications() {
        if (!notificationsOn() && android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(new String[] { "android.permission.POST_NOTIFICATIONS" }, 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        render();
    }

    private static String ago(long t, long now) {
        if (t <= 0) return "";
        long m = (now - t) / 60;
        return m < 2 ? "just now" : m < 90 ? m + " min ago" : m < 2880 ? Math.round(m / 60.0) + " h ago" : Math.round(m / 1440.0) + " days ago";
    }

    /** The invite: a QR code to scan, the code to copy, and Android's share sheet. */
    private void showInvite(String json) {
        org.json.JSONObject j;
        try { j = new org.json.JSONObject(json); } catch (Exception e) { return; }
        String code = j.optString("code"), who = j.optString("buddy");
        org.json.JSONArray rows = j.optJSONArray("qr");
        LinearLayout box = Ui.column(this);
        box.setPadding(Ui.dp(this, 22), Ui.dp(this, 8), Ui.dp(this, 22), 0);
        if (rows != null && rows.length() > 0) {
            int n = rows.length(), px = 8;
            android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(n * px, n * px, android.graphics.Bitmap.Config.ARGB_8888);
            bm.eraseColor(0xFFFFFFFF);
            for (int y = 0; y < n; y++) {
                String r = rows.optString(y);
                for (int x = 0; x < r.length(); x++) if (r.charAt(x) == '1')
                    for (int dy = 0; dy < px; dy++) for (int dx = 0; dx < px; dx++) bm.setPixel(x * px + dx, y * px + dy, 0xFF14171C);
            }
            android.widget.ImageView iv = new android.widget.ImageView(this);
            iv.setImageBitmap(bm);
            iv.setAdjustViewBounds(true);
            box.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 240), Ui.dp(this, 240)));
        }
        TextView t = Ui.text(this, code, 12, Ui.MUTED);
        t.setTextIsSelectable(true);
        t.setMaxLines(4);
        box.addView(t, Ui.gapTop(this, 10));
        new AlertDialog.Builder(this, Ui.dialog()).setTitle("Invite for " + who)
            .setMessage("Tap Share to send " + who + " a message that says how to join: install an app, paste the message. Nothing on their phone is reset. If they have Thurea already, their camera can scan this.")
            .setView(box)
            .setPositiveButton("Share", (d, w) -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, j.optString("message", code)), "Send the invite")))
            .setNegativeButton("Done", null).show();
    }

    private void buddy() {
        org.json.JSONObject v;
        try { v = new org.json.JSONObject(Native.buddyView()); } catch (Exception e) { v = new org.json.JSONObject(); }
        long now = v.optLong("now");
        org.json.JSONArray buddies = v.optJSONArray("buddies"), watches = v.optJSONArray("watches");
        int nb = buddies == null ? 0 : buddies.length(), nw = watches == null ? 0 : watches.length();
        boolean joined = Native.family(this).optBoolean("joined");
        if (buddyNote != null) {
            LinearLayout n = Ui.card(this);
            n.addView(Ui.text(this, buddyNote, 14, buddyNote.startsWith("!") ? Ui.WARN : Ui.TEXT));
            col.addView(n);
        }
        Runnable add = () -> ask("Who will be your buddy?", "Their first name, e.g. Sam", "", name -> {
            if (name.isEmpty()) return;
            ask("What should they call you?", "Your name", getSharedPreferences("prefs", MODE_PRIVATE).getString("buddy_me", ""), me -> {
                if (me.isEmpty()) return;
                getSharedPreferences("prefs", MODE_PRIVATE).edit().putString("buddy_me", me).apply();
                buddyDo(() -> Native.buddyAdd(name, me));
            });
        });
        boolean only = Buddy.only(this);        // this phone is just someone's buddy: show that part alone
        if (nw > 0 && !notificationsOn()) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.title(this, "Notifications are off", 17));
            c.addView(Ui.text(this, "Thurea can't tell you when something happens until you allow them.", 14, Ui.WARN), Ui.gapTop(this, 6));
            c.addView(Ui.button(this, "Allow notifications", true, Ui.ACCENT, () -> startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName()))), Ui.gapTop(this, 14));
            col.addView(c);
        }
        if (only) {
            // nothing to add here: a buddy of its own needs a protected phone
        } else if (nb == 0) {
            LinearLayout c = Ui.card(this);
            c.setPadding(Ui.dp(this, 22), Ui.dp(this, 22), Ui.dp(this, 22), Ui.dp(this, 22));
            c.addView(Ui.role(this, "It's your choice", Tokens.HEADLINE, Ui.TEXT));
            c.addView(Ui.text(this, "Optional. Someone you trust hears that something happened, never what you looked at.", 15, Ui.MUTED), Ui.gapTop(this, 8));
            c.addView(Ui.stays(this), Ui.gapTop(this, 12));
            c.addView(Ui.step(this, "1", "Tap Add a buddy and type their name."), Ui.gapTop(this, 14));
            c.addView(Ui.step(this, "2", "Share the message Thurea makes."));
            c.addView(Ui.step(this, "3", "They install Thurea like any app and paste that message. Their phone is not reset."));
            if (joined) c.addView(Ui.button(this, "Add a buddy", true, Ui.ACCENT, add), Ui.gapTop(this, 8));
            else c.addView(Ui.text(this, "To have a buddy, set this phone up with Thurea on a computer first (Phones). You can still be someone else's buddy below.", 15, Ui.TEXT), Ui.gapTop(this, 12));
            col.addView(c);
        } else {
            col.addView(Ui.section(this, nb == 1 ? "Your buddy" : "Your buddies"));
            LinearLayout l = Ui.list(this);
            for (int i = 0; i < nb; i++) {
                org.json.JSONObject b = buddies.optJSONObject(i);
                String id = b.optString("id"), name = b.optString("name");
                long heard = b.optLong("last_heard");
                String st = heard == 0 ? "Hasn't accepted the invite yet" : now - heard < 4 * 3600 ? "Connected" : "Last heard " + ago(heard, now);
                org.json.JSONArray told = b.optJSONArray("told");
                if (told != null && told.length() > 0) st += " · told: " + told.optJSONObject(0).optString("line");
                if (i > 0) l.addView(Ui.divider(this));
                l.addView(Ui.row(this, "🤝", name, st, () -> {
                    StringBuilder sb = new StringBuilder();
                    for (int k = 0; told != null && k < Math.min(10, told.length()); k++)
                        sb.append("• ").append(told.optJSONObject(k).optString("line")).append(" (").append(ago(told.optJSONObject(k).optLong("at"), now)).append(")\n");
                    new AlertDialog.Builder(this, Ui.dialog()).setTitle(name)
                        .setMessage(sb.length() == 0 ? name + " hasn't been told anything yet." : "What " + name + " has been told:\n\n" + sb)
                        .setPositiveButton("Show invite", (d, w) -> buddyDo(() -> Native.buddyInvite(id)))
                        .setNegativeButton("Remove", (d, w) -> new AlertDialog.Builder(this, Ui.dialog()).setTitle("Remove " + name + "?")
                            .setMessage(name + " is told you removed them, so it's never a surprise.")
                            .setPositiveButton("Remove", (d2, w2) -> buddyDo(() -> Native.buddyRemove(id))).setNegativeButton("Cancel", null).show())
                        .setNeutralButton("Close", null).show();
                }));
            }
            if (nb < 8) { l.addView(Ui.divider(this)); l.addView(Ui.row(this, "➕", "Add another buddy", null, add)); }
            col.addView(l);
        }

        if (!only) {
        col.addView(Ui.section(this, "What a buddy hears"));
        LinearLayout h = Ui.list(this);
        h.addView(Ui.row(this, "🔒", "Your browser locks", "After a search Thurea blocks, and for how long", null));
        h.addView(Ui.divider(this));
        h.addView(Ui.row(this, "🛡", "Protection stops", "On one of your devices for 5 minutes, and when it's back", null));
        h.addView(Ui.divider(this));
        h.addView(Ui.row(this, "🔑", "You loosen a rule", "Removing a buddy, unblocking a site, switching SafeSearch off", null));
        h.addView(Ui.divider(this));
        h.addView(Ui.row(this, "⏰", "Your devices go quiet for a day", "They're asked to check in", null));
        h.addView(Ui.divider(this));
        h.addView(Ui.row(this, "✓", "Never what you looked at", "No sites, searches, screenshots or app lists leave your phone", null));
        col.addView(h);
        }

        col.addView(Ui.section(this, "I'm someone's buddy"));
        LinearLayout w = Ui.list(this);
        for (int i = 0; i < nw; i++) {
            org.json.JSONObject x = watches.optJSONObject(i);
            String person = x.optString("person"), id = x.optString("id");
            org.json.JSONArray notes = x.optJSONArray("notes");
            String sub = x.optBoolean("ended") ? "They ended it" : notes != null && notes.length() > 0
                ? notes.optJSONObject(0).optString("line") + " · " + ago(notes.optJSONObject(0).optLong("at"), now)
                : x.optLong("last_heard") > 0 ? "All quiet · heard " + ago(x.optLong("last_heard"), now) : "Waiting for their devices";
            if (i > 0) w.addView(Ui.divider(this));
            w.addView(Ui.row(this, "🙋", person, sub, () -> {
                StringBuilder sb = new StringBuilder();
                for (int k = 0; notes != null && k < Math.min(15, notes.length()); k++)
                    sb.append("• ").append(notes.optJSONObject(k).optString("line")).append(" (").append(ago(notes.optJSONObject(k).optLong("at"), now)).append(")\n");
                new AlertDialog.Builder(this, Ui.dialog()).setTitle(person)
                    .setMessage(sb.length() == 0 ? "Nothing has happened. That's good news." : sb.toString())
                    .setNegativeButton("Stop being their buddy", (d, ww) -> buddyDo(() -> Native.buddyLeave(id)))
                    .setPositiveButton("Close", null).show();
            }));
        }
        if (nw > 0) w.addView(Ui.divider(this));
        w.addView(Ui.row(this, "📩", nw > 0 ? "Add someone else" : "Someone asked you to be their buddy?", "Copy the message they sent you, then tap here", () -> offerInvite(Buddy.clipboard(this))));
        col.addView(w);

        String via = v.optString("via");
        col.addView(Ui.text(this, via.startsWith("http") ? "Alerts travel encrypted through " + via.replaceFirst("^https?://", "")
            + ", a free public message service that only sees scrambled data. Nothing to pay, nothing to host."
            : "Alerts travel encrypted through your own relay (" + via + ").", 12, Ui.MUTED), Ui.gapTop(this, 14));
    }

    // ── Family (parents) ──

    private String famNote;

    /** Runs a family change off the main thread, then shows its message and redraws. */
    private void famDo(java.util.function.Supplier<String> change) {
        new Thread(() -> {
            String m = change.get();
            famNote = m;
            if (m.startsWith("✓")) MainActivity.saveStatus(this, Policy.apply(getApplicationContext()));
            runOnUiThread(this::render);
        }).start();
    }

    private void ask(String title, String hint, String preset, java.util.function.Consumer<String> done) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(preset);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        new AlertDialog.Builder(this, Ui.dialog()).setTitle(title).setView(e)
            .setPositiveButton("OK", (d, w) -> done.accept(e.getText().toString().trim()))
            .setNegativeButton("Cancel", null).show();
    }

    private void family() {
        org.json.JSONObject f = Native.family(this);
        if (famNote != null) {
            LinearLayout n = Ui.card(this);
            n.addView(Ui.text(this, famNote, 14, famNote.startsWith("!") ? Ui.WARN : Ui.TEXT));
            col.addView(n);
        }
        if (!f.optBoolean("joined")) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.title(this, "Join your household first", 17));
            c.addView(Ui.text(this, "Pair this phone with a computer that runs Thurea (thurea pair-android). Family settings travel between your devices, encrypted, through that household.", 14, Ui.MUTED), Ui.gapTop(this, 6));
            col.addView(c);
            return;
        }
        if (!f.optBoolean("has_family")) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.title(this, "Protect your children too", 17));
            c.addView(Ui.text(this, "Make this phone a parent's. You can then mark your children's phones, approve what they ask for, and choose what they may use. Only a parent's phone can change a child's rules.", 14, Ui.MUTED), Ui.gapTop(this, 6));
            c.addView(Ui.button(this, "Start a family", true, Ui.ACCENT, () ->
                ask("Your name", "e.g. Mum", "", name -> famDo(() -> Native.familyCreate(name)))), Ui.gapTop(this, 14));
            col.addView(c);
            return;
        }
        if (!f.optBoolean("parent")) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.title(this, "Part of a family", 17));
            c.addView(Ui.text(this, "Parents: " + join(f.optJSONArray("parents")) + ". Only their devices can change the family's rules.", 14, Ui.MUTED), Ui.gapTop(this, 6));
            String code = f.optString("join_code", "");
            if (!code.isEmpty() && !"null".equals(code)) {
                c.addView(Ui.text(this, "Waiting for a parent to approve this phone. They'll see the code " + code + " — check it matches.", 14, Ui.TEXT), Ui.gapTop(this, 12));
            } else {
                c.addView(Ui.button(this, "I'm a parent too", false, Ui.ACCENT, () ->
                    ask("Your name", "e.g. Dad", "", name -> famDo(() -> Native.familyJoin(name)))), Ui.gapTop(this, 14));
            }
            col.addView(c);
            return;
        }

        // Requests from children.
        org.json.JSONArray inbox = f.optJSONArray("inbox");
        col.addView(Ui.section(this, "Requests"));
        LinearLayout rl = Ui.list(this);
        if (inbox == null || inbox.length() == 0) rl.addView(Ui.row(this, "✓", "Nothing waiting", "When a child asks for an app or a website, it shows here", null));
        for (int i = 0; inbox != null && i < inbox.length(); i++) {
            org.json.JSONObject r = inbox.optJSONObject(i);
            if (i > 0) rl.addView(Ui.divider(this));
            String id = r.optString("id");
            if ("parent".equals(r.optString("what"))) {
                String code = r.optString("code");
                rl.addView(Ui.row(this, "👪", r.optString("label") + " wants to be a parent",
                    "Code " + code + " · tap to answer", () ->
                    new AlertDialog.Builder(this).setTitle(r.optString("label") + " as a parent?")
                        .setMessage("Only approve if their device shows the code " + code + ". A parent can change every rule for the children.")
                        .setPositiveButton("Approve", (d, w) -> famDo(() -> Native.familyAnswer(id, true, 0)))
                        .setNegativeButton("Decline", (d, w) -> famDo(() -> Native.familyAnswer(id, false, 0))).show()));
                continue;
            }
            String what = r.optString("label") + ("site".equals(r.optString("what")) ? " (website)" : "");
            rl.addView(Ui.row(this, "🙋", r.optString("child") + " asks for " + what,
                DateUtils.getRelativeTimeSpanString(r.optLong("at") * 1000) + " · tap to answer", () ->
                new AlertDialog.Builder(this).setTitle(r.optString("child") + ": " + what)
                    .setItems(new String[]{ "Allow for 30 minutes", "Allow for 2 hours", "Allow always", "Decline" }, (d, w) -> {
                        int[] minutes = { 30, 120, 0 };
                        famDo(() -> w == 3 ? Native.familyAnswer(id, false, 0) : Native.familyAnswer(id, true, minutes[w]));
                    }).show()));
        }
        col.addView(rl);

        // Children and their rules.
        org.json.JSONObject kids = f.optJSONObject("children");
        if (kids != null && kids.length() > 0) {
            for (java.util.Iterator<String> it = kids.keys(); it.hasNext(); ) {
                String name = it.next();
                org.json.JSONObject k = kids.optJSONObject(name);
                org.json.JSONObject cats = k.optJSONObject("categories");
                col.addView(Ui.section(this, name));
                LinearLayout kl = Ui.list(this);
                kl.addView(Ui.toggle(this, "💬", "Social media", "TikTok, Instagram, Snapchat, Discord… Off: only what you approve",
                    cats != null && cats.optBoolean("social"), on -> famDo(() -> Native.familyCategory(name, "social", on))));
                kl.addView(Ui.divider(this));
                kl.addView(Ui.toggle(this, "✉", "Messaging", "WhatsApp, Signal, Telegram, Messages",
                    cats == null || cats.optBoolean("messaging", true), on -> famDo(() -> Native.familyCategory(name, "messaging", on))));
                kl.addView(Ui.divider(this));
                kl.addView(Ui.toggle(this, "📦", "Hold new apps", "New apps stay frozen until you approve them",
                    k.optBoolean("hold_new_apps", true), on -> famDo(() -> Native.familyFlag(name, "hold_new_apps", on))));
                kl.addView(Ui.divider(this));
                kl.addView(Ui.toggle(this, "🔌", "Block USB debugging", "Off only while you set the phone up from a computer",
                    k.optBoolean("block_debugging", true), on -> famDo(() -> Native.familyFlag(name, "block_debugging", on))));
                List<String> approved = new ArrayList<>();
                for (String key : new String[]{ "allowed_apps", "allowed_sites" }) {
                    org.json.JSONArray a = k.optJSONArray(key);
                    for (int i = 0; a != null && i < a.length(); i++) approved.add(a.optString(i));
                }
                org.json.JSONArray g = k.optJSONArray("grants");
                for (int i = 0; g != null && i < g.length(); i++) approved.add(g.optJSONObject(i).optString("item") + " (until "
                    + DateFormat.getTimeFormat(this).format(new java.util.Date(g.optJSONObject(i).optLong("until") * 1000)) + ")");
                for (String item : approved) {
                    kl.addView(Ui.divider(this));
                    String bare = item.replaceAll(" \\(until .*\\)$", "");
                    kl.addView(Ui.row(this, "✓", item, "Approved · tap to take back", () ->
                        new AlertDialog.Builder(this).setTitle("Take back " + bare + "?")
                            .setPositiveButton("Take back", (d, w) -> famDo(() -> Native.familyRevoke(name, bare)))
                            .setNegativeButton("Keep", null).show()));
                }
                col.addView(kl);
                screenTime(name, k, f);
            }
        }

        // Devices in the household: whose are they?
        col.addView(Ui.section(this, "Devices"));
        LinearLayout dl = Ui.list(this);
        org.json.JSONObject devices = f.optJSONObject("devices");
        List<String[]> all = new ArrayList<>();       // id, name, platform
        java.util.Map<String, org.json.JSONArray> peerAccounts = new java.util.HashMap<>();
        try {
            org.json.JSONArray peers = new org.json.JSONObject(Native.household()).optJSONArray("peers");
            for (int i = 0; peers != null && i < peers.length(); i++) {
                org.json.JSONObject p = peers.optJSONObject(i);
                all.add(new String[]{ p.optString("id"), p.optString("name"), p.optString("platform") });
                if (p.optJSONArray("accounts") != null) peerAccounts.put(p.optString("id"), p.optJSONArray("accounts"));
            }
        } catch (Exception ignored) {}
        for (java.util.Iterator<String> it = devices == null ? java.util.Collections.<String>emptyIterator() : devices.keys(); it.hasNext(); ) {
            String id = it.next();
            boolean listed = false;
            for (String[] d : all) listed |= d[0].equals(id);
            if (!listed) all.add(new String[]{ id, devices.optJSONObject(id).optString("name"), "offline" });
        }
        if (all.isEmpty()) dl.addView(Ui.row(this, "…", "No other devices seen yet", "Devices appear here when they're on the same network", null));
        boolean first = true;
        for (String[] d : all) {
            if (!first) dl.addView(Ui.divider(this));
            first = false;
            org.json.JSONObject entry = devices == null ? null : devices.optJSONObject(d[0]);
            boolean isChild = entry != null && "child".equals(entry.optString("role"));
            String sub = (isChild ? entry.optString("child") + "'s device" : "Adult's device") + " · " + d[2] + " · tap to change";
            dl.addView(Ui.row(this, isChild ? "🧒" : "🧑", d[1], sub, () ->
                new AlertDialog.Builder(this).setTitle(d[1])
                    .setItems(new String[]{ "A child's device…", "An adult's device" }, (dd, w) -> {
                        if (w == 1) famDo(() -> Native.familySetRole(d[0], d[1], "adult", ""));
                        else ask("Whose device?", "Child's name", isChild ? entry.optString("child") : "",
                            child -> { if (!child.isEmpty()) famDo(() -> Native.familySetRole(d[0], d[1], "child", child)); });
                    }).show()));
            // A shared computer: which of its accounts are a child's.
            java.util.Set<String> users = new java.util.TreeSet<>();
            org.json.JSONArray pa = peerAccounts.get(d[0]);
            for (int i = 0; pa != null && i < pa.length(); i++) users.add(pa.optString(i));
            org.json.JSONObject mapped = entry == null ? null : entry.optJSONObject("accounts");
            for (java.util.Iterator<String> it = mapped == null ? java.util.Collections.<String>emptyIterator() : mapped.keys(); it.hasNext(); ) users.add(it.next());
            for (String u : users) {
                String owner = mapped == null ? "" : mapped.optString(u, "");
                dl.addView(Ui.divider(this));
                dl.addView(Ui.row(this, "👤", "   " + u + " (account on " + d[1] + ")",
                    owner.isEmpty() ? "An adult's account · tap to change" : owner + "'s account · tap to change", () ->
                    new AlertDialog.Builder(this).setTitle("Account " + u)
                        .setItems(new String[]{ "A child's account…", "An adult's account" }, (dd, w) -> {
                            if (w == 1) famDo(() -> Native.familyAccount(d[0], d[1], u, ""));
                            else ask("Whose account?", "Child's name", owner, child -> { if (!child.isEmpty()) famDo(() -> Native.familyAccount(d[0], d[1], u, child)); });
                        }).show()));
            }
        }
        col.addView(dl);
        // Reach the family from anywhere: the household's own relay.
        col.addView(Ui.section(this, "Away from home"));
        LinearLayout rr = Ui.list(this);
        String relay = f.isNull("relay") ? "" : f.optString("relay", "");
        rr.addView(Ui.row(this, "🛰", "Relay", relay.isEmpty() ? "Not set — requests only reach you on the home network" : relay + " · tap to change", () ->
            ask("Relay address", "relay.example.org:47830 (blank = none)", relay, a -> famDo(() -> Native.familyRelay(a)))));
        col.addView(rr);

        TextView hint = Ui.text(this, "A child's device gets YouTube Restricted Mode, family DNS, social media blocked until you approve, new apps held until you approve, and no factory reset.", 13, Ui.MUTED);
        hint.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), 0);
        col.addView(hint);
    }

    /** A child's screen time: today, limits, bedtime, and pause / lock / extra time / offline code. */
    private void screenTime(String name, org.json.JSONObject k, org.json.JSONObject f) {
        org.json.JSONObject sc = k.optJSONObject("screen");
        if (sc == null) sc = new org.json.JSONObject();
        final org.json.JSONObject screen = sc;
        col.addView(Ui.section(this, name + " · screen time"));
        LinearLayout l = Ui.list(this);
        // Today, from the child's devices.
        long used = 0; StringBuilder top = new StringBuilder();
        org.json.JSONObject usage = f.optJSONObject("usage");
        for (java.util.Iterator<String> it = usage == null ? java.util.Collections.<String>emptyIterator() : usage.keys(); it.hasNext(); ) {
            org.json.JSONObject u = usage.optJSONObject(it.next());
            if (u == null || !name.equals(u.optString("child")) || !ScreenTime.today().equals(u.optString("day"))) continue;
            used += u.optLong("used");
            org.json.JSONArray t = u.optJSONArray("top");
            for (int i = 0; t != null && i < Math.min(3, t.length()); i++) {
                org.json.JSONArray x = t.optJSONArray(i);
                if (top.length() > 0) top.append(", ");
                top.append(x.optString(1)).append(' ').append(ScreenTime.duration(x.optLong(2)));
            }
        }
        long daily = screen.isNull("daily_minutes") ? 0 : screen.optLong("daily_minutes");
        l.addView(Ui.row(this, "📊", "Today: " + ScreenTime.duration(used) + (daily > 0 ? " of " + ScreenTime.duration(daily) : ""),
            top.length() == 0 ? "Nothing reported yet today" : top.toString(), null));
        l.addView(Ui.divider(this));
        l.addView(Ui.row(this, "⏳", "Daily limit", daily > 0 ? ScreenTime.duration(daily) + " a day · tap to change" : "Off · tap to set", () -> {
            String[] labels = { "Off", "30 min", "1 h", "1 h 30", "2 h", "2 h 30", "3 h", "4 h", "Other…" };
            int[] mins = { 0, 30, 60, 90, 120, 150, 180, 240 };
            new AlertDialog.Builder(this).setTitle("Daily limit for " + name).setItems(labels, (d, w) -> {
                if (w < mins.length) famDo(() -> Native.familyScreen(name, "daily", String.valueOf(mins[w]), ""));
                else ask("Minutes a day", "e.g. 75", daily > 0 ? String.valueOf(daily) : "", v -> {
                    int m; try { m = Integer.parseInt(v.trim()); } catch (NumberFormatException e) { m = -1; }
                    if (m < 1 || m > 1440) { famNote = "! Enter minutes between 1 and 1440"; render(); return; }
                    String mv = String.valueOf(m);
                    famDo(() -> Native.familyScreen(name, "daily", mv, ""));
                });
            }).show();
        }));
        org.json.JSONObject limits = screen.optJSONObject("limits");
        long social = limits == null ? 0 : limits.optLong("social");
        l.addView(Ui.divider(this));
        l.addView(Ui.row(this, "💬", "Social media limit", social > 0 ? ScreenTime.duration(social) + " a day (when allowed)" : "Off · tap to set", () -> {
            String[] labels = { "Off", "15 min", "30 min", "45 min", "1 h", "1 h 30" };
            int[] mins = { 0, 15, 30, 45, 60, 90 };
            new AlertDialog.Builder(this).setTitle("Social media a day").setItems(labels,
                (d, w) -> famDo(() -> Native.familyScreen(name, "limit", "social", String.valueOf(mins[w])))).show();
        }));
        org.json.JSONObject bed = screen.optJSONObject("bedtime");
        l.addView(Ui.divider(this));
        l.addView(Ui.row(this, "🌙", "Bedtime", bed == null ? "Off · tap to set"
                : ScreenTime.hhmm(bed.optInt("start")) + "–" + ScreenTime.hhmm(bed.optInt("end")) + " · only always-allowed apps", () -> {
            String[] labels = { "Off", "20:00–07:00", "21:00–07:00", "22:00–07:00", "Other…" };
            String[] vals = { "off", "20:00-07:00", "21:00-07:00", "22:00-07:00" };
            new AlertDialog.Builder(this).setTitle("Bedtime for " + name).setItems(labels, (d, w) -> {
                if (w < 4) famDo(() -> Native.familyScreen(name, "bedtime", vals[w], ""));
                else ask("Bedtime", "21:30-06:45", "", v -> famDo(() -> Native.familyScreen(name, "bedtime", v, "")));
            }).show();
        }));
        // Apps that limits, bedtime and pauses never stop (a school app, the phone).
        org.json.JSONArray alwaysJson = screen.optJSONArray("always_allowed");
        List<String> always = new ArrayList<>();
        for (int i = 0; alwaysJson != null && i < alwaysJson.length(); i++) always.add(alwaysJson.optString(i));
        l.addView(Ui.divider(this));
        l.addView(Ui.row(this, "⭐", "Always allowed", always.isEmpty() ? "None · tap to add a school app or the phone" : String.join(", ", always), () -> {
            String[] items = new String[always.size() + 1];
            for (int i = 0; i < always.size(); i++) items[i] = "Remove " + always.get(i);
            items[always.size()] = "Add an app…";
            new AlertDialog.Builder(this).setTitle("Always allowed for " + name).setItems(items, (d, w) -> {
                if (w < always.size()) { String a = always.get(w); famDo(() -> Native.familyScreen(name, "always", a, "off")); }
                else ask("App's package name", "org.school.app", "", v -> { if (!v.isEmpty()) famDo(() -> Native.familyScreen(name, "always", v, "on")); });
            }).show();
        }));
        col.addView(l);
        // Right now.
        boolean paused = !screen.isNull("paused_until") && screen.optLong("paused_until") > System.currentTimeMillis() / 1000;
        LinearLayout row1 = new LinearLayout(this), row2 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL); row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
        lp.rightMargin = Ui.dp(this, 8);
        row1.addView(Ui.button(this, paused ? "Resume" : "Pause 1 h", false, Ui.ACCENT,
            () -> famDo(() -> Native.familyScreen(name, "pause", paused ? "0" : "60", ""))), lp);
        row1.addView(Ui.button(this, "Lock now", false, Ui.ACCENT, () -> new AlertDialog.Builder(this).setTitle("Lock " + name + "'s devices now?")
            .setMessage("Their phone and their accounts on shared computers lock once. Always-allowed apps still work.")
            .setPositiveButton("Lock now", (d, w) -> famDo(() -> Native.familyScreen(name, "lock", "", ""))).setNegativeButton("Cancel", null).show()), lp);
        row2.addView(Ui.button(this, "+15", false, Ui.ACCENT, () -> famDo(() -> Native.familyScreen(name, "extra", "15", ScreenTime.today()))), lp);
        row2.addView(Ui.button(this, "+30", false, Ui.ACCENT, () -> famDo(() -> Native.familyScreen(name, "extra", "30", ScreenTime.today()))), lp);
        row2.addView(Ui.button(this, "Code", false, Ui.ACCENT, () -> {
            String[] labels = { "15 min", "30 min", "1 h", "2 h" };
            int[] mins = { 15, 30, 60, 120 };
            new AlertDialog.Builder(this).setTitle("Extra time code for " + name).setItems(labels, (d, w) -> {
                String code = Native.familyCode(name, mins[w], ScreenTime.today());
                new AlertDialog.Builder(this).setTitle(code)
                    .setMessage(name + " types this in Thurea → Ask a parent → \"I have a code\". It works today only, once, even without internet.")
                    .setPositiveButton("OK", null).show();
            }).show();
        }), lp);
        col.addView(row1, Ui.gapTop(this, 10));
        col.addView(row2, Ui.gapTop(this, 8));
    }

    private static String join(org.json.JSONArray a) {
        List<String> l = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) l.add(a.optString(i));
        return String.join(", ", l);
    }

    // ── Ask a parent (child's phone) ──

    private void kids() {
        org.json.JSONObject f = Native.family(this);
        if (famNote != null) {
            LinearLayout n = Ui.card(this);
            n.addView(Ui.text(this, famNote, 14, famNote.startsWith("!") ? Ui.WARN : Ui.TEXT));
            col.addView(n);
        }
        List<String> asked = new ArrayList<>();
        org.json.JSONArray asks = f.optJSONArray("asks");
        for (int i = 0; asks != null && i < asks.length(); i++) asked.add(asks.optJSONObject(i).optString("item"));

        // Screen time today, and a parent's code for extra time.
        String line = FamilyMode.screenLine(FamilyMode.plan(this));
        LinearLayout st = Ui.card(this);
        st.addView(Ui.title(this, line.isEmpty() ? "No time limits" : line, 17));
        st.addView(Ui.button(this, "I have a code from a parent", false, Ui.ACCENT, () -> {
            EditText e = new EditText(this);
            e.setHint("6 digits");
            e.setInputType(InputType.TYPE_CLASS_NUMBER);
            new AlertDialog.Builder(this).setTitle("Parent's code").setView(e)
                .setPositiveButton("OK", (d, w) -> famDo(() -> {
                    String m = Native.useCode(e.getText().toString(), ScreenTime.today());
                    FamilyMode.screenTick(getApplicationContext());
                    return m;
                })).setNegativeButton("Cancel", null).show();
        }), Ui.gapTop(this, 12));
        col.addView(st);

        col.addView(Ui.section(this, "Apps that need a parent's OK"));
        LinearLayout l = Ui.list(this);
        List<String[]> frozen = FamilyMode.frozenApps(this);
        if (frozen.isEmpty()) l.addView(Ui.row(this, "✓", "Nothing frozen", "All your apps are open to you", null));
        boolean first = true;
        for (String[] a : frozen) {
            if (!first) l.addView(Ui.divider(this));
            first = false;
            boolean waiting = asked.contains(a[0]);
            if ("screen".equals(a[3])) {           // time, not permission: a parent's code or tomorrow
                l.addView(Ui.row(this, "⏰", a[1], a[2], null));
                continue;
            }
            l.addView(Ui.row(this, waiting ? "⏳" : "🙋", a[1], a[2] + (waiting ? " · asked, waiting for a parent" : " · tap to ask"),
                waiting ? null : () -> famDo(() -> { String m = Native.ask("app", a[0], a[1]); Native.meshStart(); return m; })));
        }
        col.addView(l);

        col.addView(Ui.section(this, "A website"));
        LinearLayout w = Ui.list(this);
        w.addView(Ui.row(this, "🌐", "Ask for a website", "e.g. a site for school that's blocked", () ->
            ask("Which website?", "example.com", "", site -> { if (!site.isEmpty()) famDo(() -> { String m = Native.ask("site", site, site); Native.meshStart(); return m; }); })));
        for (int i = 0; asks != null && i < asks.length(); i++) {
            org.json.JSONObject r = asks.optJSONObject(i);
            if (!"site".equals(r.optString("what"))) continue;
            w.addView(Ui.divider(this));
            w.addView(Ui.row(this, "⏳", r.optString("label"), "Asked, waiting for a parent", null));
        }
        col.addView(w);
        TextView hint = Ui.text(this, "Your parent sees your request on their phone and can say yes for a while or for good.", 13, Ui.MUTED);
        hint.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), 0);
        col.addView(hint);
    }

    // ── Settings ──

    private void settings() {
        MainActivity.Status s = MainActivity.status(this);
        col.addView(Ui.section(this, "Protection"));
        LinearLayout l = Ui.list(this);
        l.addView(Ui.row(this, getDrawable(R.drawable.logo), "Protection status",
            s.lines.isEmpty() ? "Not checked yet" : s.problems == 0 ? "All " + s.lines.size() + " on" : s.problems + " need a look",
            () -> open(this, STATUS)));
        col.addView(l);

        // Thurea updates itself from its signed GitHub releases (Updater); this checks at once.
        col.addView(Ui.section(this, "Updates"));
        LinearLayout u = Ui.list(this);
        u.addView(Ui.row(this, "⟳", "Check for updates", Updater.summary(this), () -> {
            Updater.note(Updater.prefs(this), "Checking GitHub for a newer Thurea...");
            render();
            new Thread(() -> { Updater.check(getApplicationContext(), true); runOnUiThread(this::render); }).start();
        }));
        col.addView(u);

        // Same settings as Thurea's tray apps on Windows and Linux.
        col.addView(Ui.section(this, "Display"));
        android.content.SharedPreferences prefs = getSharedPreferences("prefs", MODE_PRIVATE);
        LinearLayout d = Ui.list(this);
        d.addView(Ui.toggle(this, "✝", "Verse of the day", "A Bible verse on the home screen each day (NIV)",
            prefs.getBoolean("verses", true), on -> prefs.edit().putBoolean("verses", on).apply()));
        d.addView(Ui.divider(this));
        d.addView(Ui.toggle(this, "✦", "Opening animation", "The Thurea logo draws itself when Thurea opens",
            prefs.getBoolean("animation", true), on -> prefs.edit().putBoolean("animation", on).apply()));
        col.addView(d);

        // Appearance: the same choices as the Thurea window on a computer, in one drop-down (they're
        // all one setting). Applies at once.
        col.addView(Ui.section(this, "Appearance"));
        LinearLayout th = Ui.list(this);
        String cur = Ui.theme(this);
        int ci = Math.max(0, java.util.Arrays.asList(Ui.THEMES).indexOf(cur));
        th.addView(Ui.dropdown(this, "◐", "Theme", "expressive".equals(Ui.THEMES[ci]) ? "Expressive" : Ui.THEME_NAMES[ci],
            Ui.THEME_SUBS[ci] + ("expressive".equals(cur) && android.os.Build.VERSION.SDK_INT < 31 ? " (Android 12+ for wallpaper colours)" : ""),
            Ui.THEME_NAMES, ci, i -> {
                if (Ui.THEMES[i].equals(cur)) return;
                prefs.edit().putString("theme", Ui.THEMES[i]).apply();
                toast("Theme applied");
                recreate();
            }));
        col.addView(th);

        col.addView(Ui.section(this, "About"));
        LinearLayout a = Ui.card(this);
        String ver = "?";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        a.addView(Ui.title(this, "Thurea " + ver, 17));
        a.addView(Ui.text(this, "Keeps this phone safe. Managed by device policy.", 14, Ui.MUTED), Ui.gapTop(this, 4));
        a.addView(fine("Bible verses: " + Verses.notice()), Ui.gapTop(this, 16));
        a.addView(fine("Pinned YouTube apps are patched with Morphe's open-source patches and sign in through MicroG-RE; pinned Twitch with ReVanced's. Thurea runs only on this phone — nothing about you is sent anywhere."), Ui.gapTop(this, 10));
        a.addView(fine(CREDITS), Ui.gapTop(this, 10));
        col.addView(a);
    }

    /** Third-party credits (the full list is CREDITS.md in Thurea's source). */
    static final String CREDITS = "Credits: Morphe patches (GPL-3.0) and MicroG-RE (Apache-2.0) by MorpheApp, ReVanced patches (GPL-3.0), "
        + "all downloaded from their authors' GitHub releases. Family DNS by Cloudflare for Families (children's phones: CleanBrowsing Family filter). Adult-site list by StevenBlack/hosts (MIT) "
        + "and The Block List Project (Unlicense). Rust crates serde, sha2, hmac, getrandom, jni, ed25519-dalek and chacha20poly1305 (MIT / Apache-2.0).";

    private TextView fine(String s) { return Ui.text(this, s, 12, Ui.FAINT); }

    // ── Protection status ──

    private void status() {
        MainActivity.Status s = MainActivity.status(this);
        boolean ok = s.problems == 0 && !s.lines.isEmpty();
        LinearLayout hero = Ui.card(this);
        hero.setBackground(Ui.shape(ok ? Ui.GOOD_TINT : Ui.CARD, Ui.radius(this), 0, 0));
        hero.setPadding(Ui.dp(this, 22), Ui.dp(this, 22), Ui.dp(this, 22), Ui.dp(this, 22));
        hero.addView(Ui.role(this, s.lines.isEmpty() ? "Checking protection…"
            : ok ? getString(R.string.protection_summary) : "A few things need a look", Tokens.DISPLAY, Ui.TEXT));
        hero.addView(Ui.stays(this), Ui.gapTop(this, 12));
        if (s.when > 0) hero.addView(Ui.text(this, "Checked " + DateUtils.getRelativeTimeSpanString(s.when), 14, Ui.MUTED), Ui.gapTop(this, 10));
        col.addView(hero);
        LinearLayout l = Ui.list(this);
        boolean first = true;
        for (String line : s.lines) {
            if (!first) l.addView(Ui.divider(this));
            first = false;
            l.addView(statusRow(line));
        }
        if (s.lines.isEmpty()) l.addView(Ui.row(this, "…", "Not checked yet", "Tap Re-apply", null));
        col.addView(l);
        android.widget.Button[] again = new android.widget.Button[1];
        again[0] = Ui.button(this, "Re-apply now", true, Ui.ACCENT, () -> {
            again[0].setText("Applying…"); again[0].setEnabled(false);
            new Thread(() -> {
                MainActivity.saveStatus(this, Policy.apply(getApplicationContext()));
                runOnUiThread(this::render);
            }).start();
        });
        col.addView(again[0], Ui.gapTop(this, 8));
    }

    private View statusRow(String line) {
        boolean bad = MainActivity.bad(line);
        String t = line.replaceFirst("^(✓|!|📌)\\s*", "");
        String head = t, detail = null;
        int i = t.indexOf(": "), k = t.indexOf(" — "), p = t.indexOf(" (");
        if (k > 0 && (i < 0 || k < i)) { head = t.substring(0, k); detail = t.substring(k + 3).replaceFirst("^!\\s*", ""); }
        else if (i > 0 && i < 40) { head = t.substring(0, i); detail = t.substring(i + 2); }
        else if (p > 0 && t.endsWith(")")) { head = t.substring(0, p); detail = t.substring(p + 2, t.length() - 1); }
        if (detail != null && !detail.isEmpty()) detail = Character.toUpperCase(detail.charAt(0)) + detail.substring(1);
        LinearLayout r = new LinearLayout(this);
        r.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 16));
        TextView dot = Ui.text(this, bad ? "!" : "✓", 16, bad ? Ui.WARN : Ui.GOOD);
        dot.setTypeface(null, Typeface.BOLD);
        dot.setGravity(Gravity.CENTER);
        dot.setBackground(Ui.shape(((bad ? Ui.WARN : Ui.GOOD) & 0x00FFFFFF) | 0x26000000, 999, 0, 0));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28));
        dlp.rightMargin = Ui.dp(this, 14);
        r.addView(dot, dlp);
        LinearLayout tx = Ui.column(this);
        tx.addView(Ui.title(this, head, 16));
        if (detail != null) tx.addView(Ui.text(this, detail, 14, Ui.MUTED), Ui.gapTop(this, 4));
        r.addView(tx, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        return r;
    }

    // ── Accounts (emails only: passwords are never stored or typed; the YubiKey signs you in) ──

    private void login() {
        TextView intro = Ui.text(this, "Thurea fills in your email and picks your security key. You just tap your YubiKey. Only emails are saved, never passwords.", 14, Ui.MUTED);
        intro.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), Ui.dp(this, 6));
        col.addView(intro);

        List<Accounts.Account> accounts = Accounts.list(this);
        if (!accounts.isEmpty()) {
            col.addView(Ui.section(this, "Saved accounts"));
            LinearLayout l = Ui.list(this);
            for (int i = 0; i < accounts.size(); i++) {
                if (i > 0) l.addView(Ui.divider(this));
                l.addView(accountRow(accounts.get(i)));
            }
            col.addView(l);
        }

        col.addView(Ui.section(this, "Add account"));
        LinearLayout add = Ui.card(this);
        // Which site: Google, Microsoft, GitHub or another site (by its sign-in page).
        final String[] chosen = { Accounts.SERVICES[0].id };
        LinearLayout pick = new LinearLayout(this);
        pick.setOrientation(LinearLayout.HORIZONTAL);
        List<android.widget.Button> chips = new ArrayList<>();
        EditText site = field("https://site.example/login", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        site.setVisibility(View.GONE);
        List<String[]> choices = new ArrayList<>();
        for (Accounts.Service sv : Accounts.SERVICES) choices.add(new String[]{ sv.id, sv.name });
        choices.add(new String[]{ Accounts.OTHER, "Other" });
        for (String[] ch : choices) {
            android.widget.Button b = Ui.button(this, ch[1], false, Ui.ACCENT, () -> {});
            b.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
            b.setOnClickListener(v -> {
                chosen[0] = ch[0];
                for (android.widget.Button o : chips) o.setAlpha(o == v ? 1f : 0.5f);
                site.setVisibility(Accounts.OTHER.equals(ch[0]) ? View.VISIBLE : View.GONE);
            });
            b.setAlpha(chips.isEmpty() ? 1f : 0.5f);
            chips.add(b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.WRAP, 1);
            lp.rightMargin = Ui.dp(this, 4);
            pick.addView(b, lp);
        }
        add.addView(pick);
        add.addView(site, Ui.gapTop(this, 8));
        EditText in = field("you@example.com", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        add.addView(in, Ui.gapTop(this, 8));
        TextView err = Ui.text(this, "", 13, Ui.BAD);
        err.setVisibility(View.GONE);
        add.addView(err, Ui.gapTop(this, 6));
        add.addView(Ui.button(this, "Save", true, Ui.ACCENT, () -> {
            Accounts.Account a = Accounts.make(chosen[0], in.getText().toString(), site.getText().toString());
            if (a == null) {
                err.setText(Accounts.OTHER.equals(chosen[0]) && Accounts.httpsUrl(site.getText().toString()).isEmpty()
                    ? "Give the site's sign-in page (https://…)." : "That doesn't look like an email address.");
                err.setVisibility(View.VISIBLE);
                return;
            }
            List<Accounts.Account> l = Accounts.list(this);
            if (!l.contains(a)) l.add(a);
            Accounts.save(this, l);
            render();
        }), Ui.gapTop(this, 10));
        col.addView(add);

        TextView tip = Ui.text(this, "New to the key? \"Add key\" opens the site's page for adding your YubiKey as a passkey. The YubiKey guide walks through Google step by step.", 13, Ui.MUTED);
        tip.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6), 0);
        col.addView(tip);
        col.addView(Ui.button(this, "Open the YubiKey guide", false, Ui.ACCENT, () -> startActivity(new Intent(this, YubiKeyGuide.class))), Ui.gapTop(this, 8));
    }

    private EditText field(String hint, int type) {
        EditText in = new EditText(this);
        in.setHint(hint);
        in.setInputType(type);
        in.setTextColor(Ui.TEXT); in.setHintTextColor(Ui.FAINT); in.setTextSize(16);
        in.setSingleLine(true);
        in.setBackground(Ui.shape(Ui.FIELD, Ui.dp(this, Ui.shape(Tokens.CONTROL) + 2), Ui.dp(this, 1), Ui.LINE));
        in.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        return in;
    }

    /** Google signs in through Android's own account screen (the account helper steers it to the key); the rest in Chrome. */
    private void signIn(Accounts.Account a) {
        if (a.isGoogle()) { AccountHelper.start(this, "add", a.email); return; }
        openInChrome(a.signInUrl());
    }

    private void openInChrome(String url) {
        Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).setPackage(Policy.CHROME);
        try { startActivity(i); } catch (Exception e) { i.setPackage(null); try { startActivity(i); } catch (Exception ignored) {} }
    }

    private View accountRow(Accounts.Account a) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12));
        TextView av = Ui.title(this, a.label().substring(0, 1).toUpperCase(), 18);
        av.setTextColor(Ui.ON_ACCENT);
        av.setGravity(Gravity.CENTER);
        av.setBackground(Ui.shape(Ui.ACCENT, 999, 0, 0));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        alp.rightMargin = Ui.dp(this, 12);
        r.addView(av, alp);
        LinearLayout tx = Ui.column(this);
        TextView e = Ui.text(this, a.email, 15, Ui.TEXT);
        e.setSingleLine(true); e.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        tx.addView(e);
        tx.addView(Ui.text(this, a.label(), 12, Ui.MUTED));
        r.addView(tx, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        r.addView(Ui.button(this, "Sign in", true, Ui.ACCENT, () -> signIn(a)));
        Accounts.Service sv = a.svc();
        if (sv != null) {
            TextView k = Ui.iconButton(this, "🔑", () -> openInChrome(sv.addKey));
            k.setContentDescription("Add your YubiKey to this account");
            k.setTextSize(16);
            r.addView(k);
        }
        TextView x = Ui.iconButton(this, "✕", () -> new AlertDialog.Builder(this, Ui.dialog())
            .setTitle("Forget " + a.email + "?")
            .setMessage("Only removes it from Thurea's list. The account stays signed in.")
            .setPositiveButton("Forget", (d, w) -> { List<Accounts.Account> l = Accounts.list(this); l.remove(a); Accounts.save(this, l); render(); })
            .setNegativeButton("Cancel", null).show());
        x.setTextSize(16); x.setTextColor(Ui.MUTED);
        r.addView(x);
        return r;
    }

    // ── Pinned apps ──

    // ── Pinned apps: each app's updates, live ──

    /** The part of an app's card that changes while you look at it. */
    private final class Live {
        final String app;
        String look = "";
        TextView title, detail, percent;
        Ui.Bar bar;
        Live(String app) { this.app = app; }

        /** Which views the card has; anything else is changed in place. */
        String look(org.json.JSONObject k) { return k.optString("tone") + k.optString("action") + k.optString("title") + Pins.isPinned(PageActivity.this, app)
            + (Pins.busy(PageActivity.this) ? "busy" : Pins.problem(PageActivity.this, app)) + Pins.hasPrevious(PageActivity.this, app) + Pins.prefs(PageActivity.this).getString(app + ".version", ""); }

        void show(org.json.JSONObject k) {
            if (detail != null && !detail.getText().toString().equals(k.optString("detail"))) detail.setText(k.optString("detail"));
            int p = k.optInt("percent", -1);
            if (bar != null && p >= 0) { bar.set(p); percent.setText(p + "%"); }
        }
    }

    private final List<Live> live = new ArrayList<>();
    private boolean checking;
    private final Runnable pinsTick = new Runnable() {
        @Override public void run() {
            if (isFinishing() || !PINS.equals(page)) return;
            for (Live l : live) {
                org.json.JSONObject k = Builds.card(PageActivity.this, l.app);
                if (!l.look.equals(l.look(k))) { redrawPins(); return; }
                l.show(k);
            }
            col.postDelayed(this, 700);
        }
    };

    /** Builds the cards again (one gained or lost something), staying where you had scrolled to. */
    private void redrawPins() {
        android.widget.ScrollView sv = (android.widget.ScrollView) col.getParent();
        int y = sv.getScrollY();
        render();
        sv.post(() -> sv.scrollTo(0, y));
    }

    private void pins() {
        col.removeCallbacks(pinsTick);
        live.clear();
        boolean busy = Pins.busy(this);
        List<String> pinned = new ArrayList<>(), others = new ArrayList<>();
        for (String app : Pins.APPS) (Pins.isPinned(this, app) ? pinned : others).add(app);

        boolean any = false;
        for (String app : Pins.APPS) any |= Builds.ours(this, app);
        if (any) col.addView(updates());
        for (String app : pinned) col.addView(pinnedCard(app, busy));

        // Not pinned: one tap to pin from the phone's backup; otherwise Thurea makes it (optional).
        boolean intro = false;
        for (String app : others) {
            if (!Pins.hasBackup(this, app) && !intro) {
                intro = true;
                LinearLayout n = Ui.card(this);
                n.setBackground(Ui.shape(Ui.TINT, Ui.radius(this), 0, 0));
                n.addView(Ui.title(this, "Ad-free apps (optional)", 16));
                n.addView(Ui.text(this, "Thurea can make ad-free versions on this phone from open-source patches (Morphe for YouTube, ReVanced for Twitch), "
                    + "and keeps them up to date by itself. You choose to use them and are responsible for it. "
                    + "A pinned app can't be uninstalled, the official one is hidden, and a backup is kept.", 14, Ui.MUTED), Ui.gapTop(this, 6));
                col.addView(n);
            }
            col.addView(otherCard(app, busy));
        }
        col.postDelayed(pinsTick, 700);
    }

    /** The top of the screen: how the updates stand, and Check now. */
    private View updates() {
        LinearLayout c = Ui.card(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout tx = Ui.column(this);
        int working = 0, waiting = 0, trouble = 0;
        for (String app : Pins.APPS) {
            String tone = Builds.card(this, app).optString("tone");
            if ("busy".equals(tone)) working++; else if ("wait".equals(tone)) waiting++; else if ("warn".equals(tone)) trouble++;
        }
        tx.addView(Ui.title(this, working > 0 ? "Updating now" : trouble > 0 ? "Trying again soon" : waiting > 0 ? "An update is waiting" : "Everything is up to date", 17));
        tx.addView(Ui.text(this, working > 0 ? "You can keep using your phone and the app." : "Updates install by themselves while you're not using the app.", 13, Ui.MUTED), Ui.gapTop(this, 3));
        c.addView(tx, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        if (working == 0) {
            android.widget.Button b = Ui.button(this, checking ? "Checking…" : "Check now", false, Ui.ACCENT, () -> {
                if (checking) return;
                checking = true;
                redrawPins();
                new Thread(() -> {
                    String m = Builds.checkNow(getApplicationContext());
                    runOnUiThread(() -> { checking = false; if (isFinishing()) return; if (!m.isEmpty()) toast(m); if (showing) redrawPins(); });
                }).start();
            });
            b.setEnabled(!checking);
            c.addView(b, gapLeft());
        }
        return c;
    }

    private LinearLayout heading(String app, String pill, int color) {
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(Ui.title(this, Pins.label(app), 18), new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        top.addView(pill(pill, color));
        return top;
    }

    /** How `app`'s updates stand, with progress while one is being made. Nothing if there's nothing to say. */
    private void updateState(LinearLayout c, String app) {
        Live l = new Live(app);
        org.json.JSONObject k = Builds.card(this, app);
        l.look = l.look(k);
        live.add(l);
        String tone = k.optString("tone"), action = k.optString("action");
        if (tone.isEmpty() || "idle".equals(tone)) return;
        int color = "good".equals(tone) ? Ui.GOOD : "warn".equals(tone) ? Ui.WARN : Ui.ACCENT;
        LinearLayout box = Ui.column(this);
        box.setBackground(Ui.shape(Ui.BG, Ui.dp(this, 14), 0, 0));
        box.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        l.title = Ui.title(this, ("good".equals(tone) ? "✓  " : "") + k.optString("title"), 15);
        l.title.setTextColor(color);
        head.addView(l.title, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        if ("busy".equals(tone)) {
            l.percent = Ui.title(this, "", 15);
            l.percent.setTextColor(color);
            head.addView(l.percent);
        }
        box.addView(head);
        if ("busy".equals(tone)) {
            l.bar = new Ui.Bar(this);
            LinearLayout.LayoutParams bp = Ui.gapTop(this, 10);
            bp.height = Ui.dp(this, 8);
            bp.bottomMargin = Ui.dp(this, 4);
            box.addView(l.bar, bp);
        }
        l.detail = Ui.text(this, "", 14, Ui.MUTED);
        box.addView(l.detail, Ui.gapTop(this, 4));
        l.show(k);
        if (!action.isEmpty()) {
            LinearLayout row = new LinearLayout(this);
            row.addView(Ui.button(this, k.optString("button"), true, Ui.ACCENT, () -> {
                if ("install".equals(action)) new Thread(() -> Builds.installReady(getApplicationContext(), app)).start();
                else Builds.updateNow(this, app);
                col.removeCallbacks(pinsTick);
                col.postDelayed(pinsTick, 150);
            }));
            String error = Builds.status(this, app);
            if ("warn".equals(tone) && error.startsWith("!")) row.addView(Ui.button(this, "Details", false, Ui.ACCENT, () ->
                new AlertDialog.Builder(this, Ui.dialog()).setTitle("What happened").setMessage(error.substring(1).trim()).setPositiveButton("OK", null).show()), gapLeft());
            box.addView(row, Ui.gapTop(this, 12));
        }
        c.addView(box, Ui.gapTop(this, 14));
    }

    private View pinnedCard(String app, boolean busy) {
        SharedPreferences sp = Pins.prefs(this);
        boolean ours = Builds.ours(this, app);
        String problem = busy ? null : Pins.problem(this, app);
        LinearLayout c = Ui.card(this);
        c.addView(heading(app, sp.getString(app + ".version", "?"), Ui.ACCENT));
        if (problem != null) {
            TextView w = Ui.text(this, "! " + Character.toUpperCase(problem.charAt(0)) + problem.substring(1) + ". Tap Repair to fix it.", 14, Ui.WARN);
            w.setBackground(Ui.shape((Ui.WARN & 0x00FFFFFF) | 0x26000000, Ui.dp(this, 12), 0, 0));
            w.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
            c.addView(w, Ui.gapTop(this, 12));
        } else {
            c.addView(chips("twitch".equals(app) ? Arrays.asList("No ads", sp.getString(app + ".patches", "ReVanced"))
                : Arrays.asList("No ads", "SponsorBlock", "Dislikes", "Background play")), Ui.gapTop(this, 12));
        }
        updateState(c, app);
        c.addView(Ui.text(this, (Pins.selfPatched(this, app) ? "Updates when you patch a newer one in " + sp.getString(app + ".patches", "its manager")
                : ours ? "Updated " + DateFormat.getDateFormat(this).format(sp.getLong(app + ".since", 0)) + " · " + sp.getString(app + ".patches", "")
                : "Pinned " + DateFormat.getDateFormat(this).format(sp.getLong(app + ".since", 0)) + " · never updates by itself")
            + (Pins.hasBackup(this, app) ? " · backup on phone ✓" : ""), 13, Ui.MUTED), Ui.gapTop(this, 12));
        if (busy) return c;
        LinearLayout btns = new LinearLayout(this);
        btns.addView(Ui.button(this, "Repair", problem != null, Ui.ACCENT, () -> confirmRepair(app)));
        if (Pins.hasPrevious(this, app) && ours) btns.addView(Ui.button(this, "Go back", false, Ui.ACCENT, () -> confirmGoBack(app)), gapLeft());
        btns.addView(Ui.button(this, "Unpin", false, Ui.BAD, () -> new AlertDialog.Builder(this, Ui.dialog())
            .setTitle("Unpin " + Pins.label(app) + "?")
            .setMessage(("twitch".equals(app) ? "The ad-free Twitch is removed. The official one is in the Play Store."
                    : "The official " + Pins.label(app) + " comes back, with ads and Play Store updates. Downloads in the pinned app are removed.")
                + (Pins.hasBackup(this, app) ? "\n\nYou can pin it again from here later. No computer needed." : ""))
            .setPositiveButton("Unpin", (d, w) -> Pins.unpin(this, app))
            .setNegativeButton("Keep", null).show()), gapLeft());
        // Three buttons are wider than a small phone (or large text): they scroll rather than squash.
        android.widget.HorizontalScrollView h = new android.widget.HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        h.addView(btns);
        c.addView(h, Ui.gapTop(this, 14));
        return c;
    }

    private View otherCard(String app, boolean busy) {
        LinearLayout c = Ui.card(this);
        c.addView(heading(app, "Not pinned", Ui.MUTED));
        String tone = Builds.card(this, app).optString("tone");
        boolean idle = tone.isEmpty() || "idle".equals(tone);
        if (Pins.hasBackup(this, app)) {
            c.addView(Ui.text(this, "Ad-free " + Pins.label(app) + " " + Pins.backupVersion(this, app) + " is saved on the phone.", 14, Ui.MUTED), Ui.gapTop(this, 8));
            if (!busy && !"busy".equals(tone)) {
                LinearLayout.LayoutParams blp = Ui.gapTop(this, 14);
                blp.width = Ui.WRAP;
                c.addView(Ui.button(this, "Pin", true, Ui.ACCENT, () -> { toast(Pins.repair(this, app)); redrawPins(); }), blp);
            }
        } else if (idle) {
            c.addView(Ui.text(this, "twitch".equals(app)
                ? "Thurea makes ad-free Twitch here with ReVanced's patches. Every file is checked: the patches and patcher are signed by ReVanced, and Twitch by Twitch. "
                    + "It replaces the official Twitch if you have it, so you sign in once more."
                : "Thurea makes ad-free " + Pins.label(app) + " here with Morphe's patches. Every file is checked: the patches and patcher are signed by Morphe, "
                    + Pins.label(app) + " by Google, and MicroG-RE (for Google sign-in) by its own key. The official app stays installed but hidden.", 14, Ui.MUTED), Ui.gapTop(this, 8));
            if (!busy) {
                LinearLayout.LayoutParams blp = Ui.gapTop(this, 14);
                blp.width = Ui.WRAP;
                c.addView(Ui.button(this, "Get " + Pins.label(app), true, Ui.ACCENT, () -> { Builds.updateNow(this, app); redrawPins(); }), blp);
            }
        }
        updateState(c, app);
        return c;
    }

    private boolean anyBusy() { for (Apps.App a : Apps.ALL) if (Apps.busy(this, a)) return true; return false; }

    /**
     * One app Thurea fetches: Get → (installer: Allow it to install apps) → Open.
     * Shows progress / a failure under the button.
     */
    private View appStep(Apps.App a, boolean installer) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        boolean have = Pins.installed(this, a.pkg) || (a == Apps.OBTAINIUM && Pins.installed(this, "dev.imranr.obtainium.fdroid"));
        String pkg = a == Apps.OBTAINIUM && !Pins.installed(this, a.pkg) && have ? "dev.imranr.obtainium.fdroid" : a.pkg;
        boolean allowed = have && (!installer || Apps.mayInstall(this, pkg));
        String st = Apps.state(this, a);
        LinearLayout tx = Ui.column(this);
        tx.addView(Ui.title(this, (allowed ? "✓ " : "") + a.name, 15));
        String sub = Apps.busy(this, a) ? st.substring(1) + "…" : st != null ? st
            : !have ? "Not installed" : !allowed ? "Needs permission to install apps" : installer ? "Ready" : "Installed";
        tx.addView(Ui.text(this, sub, 13, st != null && !Apps.busy(this, a) ? Ui.BAD : Ui.MUTED));
        row.addView(tx, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
        if (Apps.busy(this, a)) return row;
        if (!have) row.addView(Ui.button(this, "Get", true, Ui.ACCENT, () -> { toast(Apps.install(this, a)); render(); }));
        else if (!allowed) row.addView(Ui.button(this, "Allow", true, Ui.ACCENT, () -> {
            toast("Turn on \"Allow from this source\", then come back");
            Apps.openInstallSwitch(this, pkg);
        }));
        else if (installer && a != Apps.DROIDIFY && a != Apps.OBTAINIUM) row.addView(Ui.button(this, "Open", false, Ui.ACCENT, () -> {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) startActivity(i);
        }));
        return row;
    }

    // ── Finish setup (after QR setup there's no computer: these steps happen here) ──

    private void setup() {
        LinearLayout hero = Ui.card(this);
        hero.setPadding(Ui.dp(this, 22), Ui.dp(this, 22), Ui.dp(this, 22), Ui.dp(this, 22));
        hero.addView(Ui.role(this, Setup.done(this) ? "All set" : "Finish setup", Tokens.DISPLAY, Ui.TEXT));
        hero.addView(Ui.stays(this), Ui.gapTop(this, 12));
        boolean owner = Policy.isOwner(this);
        hero.addView(Ui.text(this, owner
            ? "Two short steps, once. Protection is already on. Your accounts stay signed in."
            : "Apps, photos, and accounts stay. Switch on the helper. Porn searches then use the same word lists.", 15, Ui.MUTED), Ui.gapTop(this, 10));
        col.addView(hero);

        col.addView(Ui.section(this, "1 · Thurea helper"));
        LinearLayout h = Ui.card(this);
        boolean on = Setup.helperOn(this);
        h.addView(Ui.title(this, on ? "Thurea helper is on" : "Switch on the Thurea helper", 18));
        if (!on) {
            h.addView(Ui.text(this, "This lets Thurea hide ads and block searches in apps. Android asks you to switch it on.", 15, Ui.MUTED), Ui.gapTop(this, 8));
            h.addView(Ui.step(this, "1", "Tap the button below."), Ui.gapTop(this, 12));
            h.addView(Ui.step(this, "2", "Open Installed apps (or Downloaded apps) → Thurea helper → On → Allow."));
            h.addView(Ui.text(this, "If the switch is greyed out: Settings → Apps → Thurea → ⋮ → Allow restricted settings, then try again.", 14, Ui.MUTED), Ui.gapTop(this, 4));
            LinearLayout.LayoutParams blp = Ui.gapTop(this, 12);
            blp.width = Ui.MATCH;
            h.addView(Ui.button(this, "Open accessibility settings", true, Ui.ACCENT, () -> Setup.openHelperSettings(this)), blp);
        } else {
            h.addView(Ui.text(this, owner ? "It stays on: Thurea won't let it be switched off." : "Porn searches are blocked while it is on.", 15, Ui.MUTED), Ui.gapTop(this, 6));
        }
        col.addView(h);
        if (!owner) {
            col.addView(Ui.text(this, "Android will not let Thurea take full charge of a phone that is already set up. Family DNS is not locked on this path, and the app can still be removed.", 14, Ui.MUTED), Ui.gapTop(this, 12));
            new Thread(() -> Setup.remind(getApplicationContext())).start();
            return;
        }

        col.addView(Ui.section(this, "2 · App stores"));
        LinearLayout st = Ui.card(this);
        st.addView(Ui.title(this, "App stores", 18));
        st.addView(Ui.text(this, "The only apps (with the Play Store) allowed to install apps. Thurea downloads them from their developers and checks their signatures.", 15, Ui.MUTED), Ui.gapTop(this, 8));
        st.addView(appStep(Apps.DROIDIFY, true), Ui.gapTop(this, 14));
        st.addView(appStep(Apps.OBTAINIUM, true), Ui.gapTop(this, 12));
        col.addView(st);

        col.addView(Ui.section(this, "Optional"));
        LinearLayout l = Ui.list(this);
        l.addView(Ui.row(this, "📌", "Ad-free YouTube, YT Music & Twitch", "Made on the phone; Thurea pins them and keeps them up to date", () -> open(this, PINS)));
        col.addView(l);

        col.addView(Ui.section(this, "Privacy"));
        LinearLayout pv = Ui.card(this);
        pv.addView(Ui.text(this, "Thurea runs only on this phone: no account, no server, no remote access. Nothing about you or your phone is sent anywhere — "
            + "Thurea only downloads the apps above from GitHub.", 14, Ui.MUTED));
        col.addView(pv);

        if (anyBusy()) col.postDelayed(() -> { if (!isFinishing()) render(); }, 2000);
        new Thread(() -> Setup.remind(getApplicationContext())).start();
    }

    private void confirmRepair(String app) {
        if (!Pins.hasBackup(this, app)) { toast(Pins.repair(this, app)); return; }
        String have = Pins.installedVersion(this, Pins.prefs(this).getString(app + ".package", ""));
        boolean keepsData = have == null || have.equals(Pins.backupVersion(this, app));
        new AlertDialog.Builder(this, Ui.dialog())
            .setTitle("Repair " + Pins.label(app) + "?")
            .setMessage("Thurea reinstalls " + Pins.label(app) + " " + Pins.backupVersion(this, app) + " from its backup and locks it again."
                + (keepsData ? " Your downloads and settings stay." : " The installed copy is a different version, so it's removed first (downloads in it are lost)."))
            .setPositiveButton("Repair", (d, w) -> { toast(Pins.repair(this, app)); render(); })
            .setNegativeButton("Cancel", null).show();
    }

    private LinearLayout.LayoutParams gapLeft() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        p.leftMargin = Ui.dp(this, 10);
        return p;
    }

    /** The newest build doesn't work well: put the one before it back. */
    private void confirmGoBack(String app) {
        String to = Pins.previousVersion(this, app);
        boolean keepsData = to.equals(Pins.installedVersion(this, Pins.prefs(this).getString(app + ".package", "")));
        new AlertDialog.Builder(this, Ui.dialog())
            .setTitle("Go back to the earlier " + Pins.label(app) + "?")
            .setMessage("If the newest " + Pins.label(app) + " doesn't work well, Thurea puts " + to + " back and skips these patches. It updates again when Morphe releases newer ones."
                + (keepsData ? " Your downloads and settings stay." : " It's a different version, so the current one is removed first (downloads in it are lost)."))
            .setPositiveButton("Go back", (d, w) -> { toast(Pins.goBack(this, app)); render(); })
            .setNegativeButton("Cancel", null).show();
    }

    private void toast(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show(); }

    private TextView pill(String s, int color) {
        TextView v = Ui.text(this, s, 13, color);
        v.setBackground(Ui.shape(Ui.TINT, 999, 0, 0));
        v.setPadding(Ui.dp(this, 10), Ui.dp(this, 3), Ui.dp(this, 10), Ui.dp(this, 3));
        return v;
    }

    private View chips(List<String> labels) {
        LinearLayout row = new LinearLayout(this);
        for (String s : labels) {
            TextView t = Ui.text(this, s, 12, Ui.TEXT);
            t.setBackground(Ui.shape(Ui.RAISED, 999, 0, 0));
            t.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
            lp.rightMargin = Ui.dp(this, 6);
            row.addView(t, lp);
        }
        android.widget.HorizontalScrollView h = new android.widget.HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        h.addView(row);
        return h;
    }
}
