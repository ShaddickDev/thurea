package com.thurea.guard;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.json.JSONArray;
import org.json.JSONObject;

/** What a parent sees first, on Home and in Family: the children's questions, and a tile for each child. */
final class FamilyTiles {
    /** A child's day so far. */
    static final class Day {
        String name, top = "";
        long used, allowed, pausedUntil;
        JSONObject bed;
        int[] colours;

        boolean paused() { return pausedUntil > System.currentTimeMillis() / 1000; }

        boolean inBed() {
            if (bed == null) return false;
            java.util.Calendar c = java.util.Calendar.getInstance();
            int m = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE), s = bed.optInt("start"), e = bed.optInt("end");
            return s <= e ? m >= s && m < e : m >= s || m < e;
        }

        long left() { return Math.max(0, allowed - used); }
    }

    static List<String> names(JSONObject fam) {
        List<String> l = new ArrayList<>();
        JSONObject k = fam.optJSONObject("children");
        if (k != null) for (Iterator<String> it = k.keys(); it.hasNext(); ) l.add(it.next());
        java.util.Collections.sort(l);          // the order the Rust core keeps them in, so the colours match the window's
        return l;
    }

    static int[] colours(JSONObject fam, String name) { return Ui.KIDS[Math.max(0, names(fam).indexOf(name)) % Ui.KIDS.length]; }

    /** From the reports the child's devices sent today. */
    static Day day(JSONObject fam, String name) {
        Day d = new Day();
        d.name = name;
        d.colours = colours(fam, name);
        JSONObject usage = fam.optJSONObject("usage"), kids = fam.optJSONObject("children");
        StringBuilder top = new StringBuilder();
        for (Iterator<String> it = usage == null ? java.util.Collections.<String>emptyIterator() : usage.keys(); it.hasNext(); ) {
            JSONObject u = usage.optJSONObject(it.next());
            if (u == null || !name.equals(u.optString("child")) || !ScreenTime.today().equals(u.optString("day"))) continue;
            d.used += u.optLong("used");
            d.allowed = Math.max(d.allowed, u.optLong("allowed"));     // today's limit with any extra time
            JSONArray t = u.optJSONArray("top");
            for (int i = 0; t != null && i < Math.min(3, t.length()); i++) {
                JSONArray x = t.optJSONArray(i);
                if (top.length() > 0) top.append(", ");
                top.append(x.optString(1)).append(' ').append(ScreenTime.duration(x.optLong(2)));
            }
        }
        d.top = top.toString();
        JSONObject k = kids == null ? null : kids.optJSONObject(name), sc = k == null ? null : k.optJSONObject("screen");
        if (sc != null) {
            if (d.allowed == 0 && !sc.isNull("daily_minutes")) d.allowed = sc.optLong("daily_minutes");
            if (!sc.isNull("paused_until")) d.pausedUntil = sc.optLong("paused_until");
            d.bed = sc.optJSONObject("bedtime");
        }
        return d;
    }

    private static String clock(Context c, long seconds) { return android.text.format.DateFormat.getTimeFormat(c).format(new java.util.Date(seconds * 1000)); }

    /** The ring with the time in it. */
    static View ring(Context c, Day d, int sizeDp) {
        FrameLayout f = new FrameLayout(c);
        float share = d.allowed > 0 ? d.left() / (float) d.allowed : 0;
        f.addView(new Ui.Ring(c, Ui.blend(d.colours[0], Ui.CARD, .66f), d.colours[2], share), new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        String big, small;
        float size;
        long m = d.allowed > 0 ? d.left() : d.used;
        if (d.paused()) { big = "Paused"; small = "until " + clock(c, d.pausedUntil); size = .14f; }
        else if (d.inBed()) { big = "Bedtime"; small = "until " + ScreenTime.hhmm(d.bed.optInt("end")); size = .14f; }
        else {
            String what = d.allowed > 0 ? "left" : "used today";
            if (m < 100) { big = String.valueOf(m); small = "min " + what; size = .28f; }
            else { big = m / 60 + " h" + (m % 60 == 0 ? "" : " " + m % 60); small = what; size = .18f; }
        }
        LinearLayout in = Ui.column(c);
        in.setGravity(Gravity.CENTER);
        TextView b = fixed(c, big, sizeDp * size, d.colours[1], 900), s = fixed(c, small, Math.max(11, sizeDp * .1f), d.colours[1], 750);
        in.addView(b); in.addView(s);
        f.addView(in, new FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH));
        f.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(c, sizeDp), Ui.dp(c, sizeDp)));
        return f;
    }

    /** Text inside the ring keeps its size: larger text would leave the ring. */
    private static TextView fixed(Context c, String s, float dp, int color, int weight) {
        TextView t = Ui.text(c, s, 10, color);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, dp);
        t.setTypeface(Ui.weight(weight));
        t.setLineSpacing(0, 1f);
        t.setIncludeFontPadding(false);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    /** One tile per child, two to a row; a tap opens that child's page. */
    static View kids(Activity a, JSONObject fam) {
        LinearLayout all = Ui.column(a);
        List<String> names = names(fam);
        for (int i = 0; i < names.size(); i += 2) {
            LinearLayout row = new LinearLayout(a);
            row.setBaselineAligned(false);
            for (int j = i; j < Math.min(i + 2, names.size()); j++) {
                String n = names.get(j);
                Day d = day(fam, n);
                LinearLayout t = Ui.column(a);
                t.setGravity(Gravity.CENTER_HORIZONTAL);
                t.setBackground(Ui.ripple(d.colours[0], Ui.radius(a)));
                t.setPadding(Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12), Ui.dp(a, 18));
                TextView name = Ui.role(a, n, Tokens.TITLE, d.colours[1]);
                name.setTypeface(Ui.weight(900));
                name.setTextSize(21);
                name.setGravity(Gravity.CENTER);
                t.addView(name);
                View ring = ring(a, d, 128);
                ((LinearLayout.LayoutParams) ring.getLayoutParams()).topMargin = Ui.dp(a, 10);
                t.addView(ring);
                t.setOnClickListener(v -> PageActivity.openChild(a, n));
                Ui.press(t);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.MATCH, 1);
                if (j > i) lp.leftMargin = Ui.dp(a, 12);
                row.addView(t, lp);
            }
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
            rp.bottomMargin = Ui.dp(a, 12);
            all.addView(row, rp);
        }
        return all;
    }

    private static final String[] COUNT = { "No", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine" };

    /** The children's questions. `change` runs an answer and draws the screen again. */
    static View questions(Activity a, JSONObject fam, Consumer<Supplier<String>> change) {
        JSONArray inbox = fam.optJSONArray("inbox");
        int n = inbox == null ? 0 : inbox.length();
        LinearLayout p = Ui.card(a);
        p.setBackground(Ui.shape(Ui.ASK, Ui.radius(a), 0, 0));
        p.setPadding(Ui.dp(a, 12), Ui.dp(a, 18), Ui.dp(a, 12), Ui.dp(a, 12));
        TextView h = Ui.role(a, n == 0 ? "No questions right now" : (n < COUNT.length ? COUNT[n] : n) + (n == 1 ? " question" : " questions") + " for you", Tokens.TITLE, Ui.ON_ASK);
        h.setTypeface(Ui.weight(900));
        h.setTextSize(21);
        h.setPadding(Ui.dp(a, 8), 0, Ui.dp(a, 8), Ui.dp(a, n == 0 ? 4 : 12));
        p.addView(h);
        if (n == 0) {
            TextView t = Ui.text(a, "When a child asks for an app or a website, it shows here.", 15, Ui.ON_ASK);
            t.setPadding(Ui.dp(a, 8), 0, Ui.dp(a, 8), Ui.dp(a, 8));
            p.addView(t);
        }
        for (int i = 0; i < n; i++) {
            JSONObject r = inbox.optJSONObject(i);
            String id = r.optString("id"), label = r.optString("label"), child = r.optString("child"), code = r.optString("code");
            boolean parent = "parent".equals(r.optString("what")), site = "site".equals(r.optString("what"));
            LinearLayout q = Ui.column(a), top = new LinearLayout(a), tx = Ui.column(a), b = new LinearLayout(a);
            q.setBackground(Ui.shape(Ui.CARD, Ui.dp(a, Ui.shape(Tokens.TILE)), 0, 0));
            q.setPadding(Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 14), Ui.dp(a, 14));
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView av = Ui.avatar(a, parent ? label : child, parent ? new int[]{ Ui.TINT, Ui.ACCENT, 0 } : colours(fam, child), 44);
            ((LinearLayout.LayoutParams) av.getLayoutParams()).rightMargin = Ui.dp(a, 12);
            top.addView(av);
            tx.addView(Ui.title(a, parent ? label + " wants to be a parent" : site ? "Can " + child + " open " + label + "?" : "Can " + child + " have " + label + "?", 18));
            tx.addView(Ui.text(a, parent ? "Their code: " + code : (site ? "Website, " : "App, ") + DateUtils.getRelativeTimeSpanString(r.optLong("at") * 1000), 14, Ui.MUTED));
            top.addView(tx, new LinearLayout.LayoutParams(0, Ui.WRAP, 1));
            q.addView(top);
            if (parent) {
                // A parent can change everything, so this answer is never one tap.
                answer(a, b, "Answer", true, () -> new AlertDialog.Builder(a, Ui.dialog()).setTitle(label + " as a parent?")
                    .setMessage("Only approve if their device shows the code " + code + ". A parent can change every rule for the children.")
                    .setPositiveButton("Approve", (d, w) -> change.accept(() -> Native.familyAnswer(id, true, 0)))
                    .setNegativeButton("Decline", (d, w) -> change.accept(() -> Native.familyAnswer(id, false, 0))).show());
            } else {
                answer(a, b, "30 min", true, () -> change.accept(() -> Native.familyAnswer(id, true, 30)));
                answer(a, b, "2 hours", false, () -> change.accept(() -> Native.familyAnswer(id, true, 120)));
                answer(a, b, "Always", false, () -> change.accept(() -> Native.familyAnswer(id, true, 0)));
                answer(a, b, "No", null, () -> change.accept(() -> Native.familyAnswer(id, false, 0)));
            }
            q.addView(b, Ui.gapTop(a, 12));
            LinearLayout.LayoutParams qp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
            if (i > 0) qp.topMargin = Ui.dp(a, 10);
            p.addView(q, qp);
        }
        return p;
    }

    /** strong: the one in colour; null: the "no". */
    private static void answer(Context c, LinearLayout row, String label, Boolean strong, Runnable r) {
        android.widget.Button b = Ui.button(c, label, strong != null && strong, strong == null ? Ui.BAD : Ui.ACCENT, r);
        b.setPadding(Ui.dp(c, 6), 0, Ui.dp(c, 6), 0);
        b.setMaxLines(1);
        b.setAutoSizeTextTypeUniformWithConfiguration(10, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(c, 48), label.length() + 3);
        if (row.getChildCount() > 0) lp.leftMargin = Ui.dp(c, 6);
        row.addView(b, lp);
    }

    private FamilyTiles() {}
}
