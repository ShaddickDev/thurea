package com.thurea.guard;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/** The places at the bottom of the screen. Home is MainActivity; the rest are pages above it, so Back always goes home. */
final class Tabs {
    static final String HOME = "home";

    /** {page, label} for this phone: a child asks a parent, and a phone that's only a buddy's has nothing to manage. */
    static List<String[]> of(Context c) {
        List<String[]> t = new ArrayList<>();
        t.add(new String[]{ HOME, "Home" });
        if (Buddy.only(c)) t.add(new String[]{ PageActivity.BUDDY, "Buddy" });
        else if ("child".equals(Native.family(c).optString("role"))) {
            t.add(new String[]{ PageActivity.KIDS, "Ask" });
            t.add(new String[]{ PageActivity.PINS, "Apps" });
        } else {
            t.add(new String[]{ PageActivity.FAMILY, "Family" });
            t.add(new String[]{ PageActivity.BUDDY, "Buddy" });
            t.add(new String[]{ PageActivity.PINS, "Apps" });
        }
        t.add(new String[]{ PageActivity.SETTINGS, "Settings" });
        return t;
    }

    static boolean is(Context c, String page) {
        for (String[] t : of(c)) if (t[0].equals(page)) return true;
        return false;
    }

    /** The bar itself: one rounded strip, the current place filled in. */
    static View bar(Activity a, String here) {
        LinearLayout frame = new LinearLayout(a), bar = new LinearLayout(a);
        frame.setPadding(Ui.dp(a, 12), Ui.dp(a, 4), Ui.dp(a, 12), Ui.dp(a, 10));
        bar.setBackground(Ui.shape(Ui.CARD, 999, 0, 0));
        int p = Ui.dp(a, 6);
        bar.setPadding(p, p, p, p);
        for (String[] t : of(a)) {
            boolean on = t[0].equals(here);
            TextView b = Ui.text(a, t[1], 14, on ? Ui.BG : Ui.TEXT);
            b.setTypeface(Ui.weight(800));
            b.setGravity(Gravity.CENTER);
            b.setMaxLines(1);
            b.setAutoSizeTextTypeUniformWithConfiguration(10, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            b.setMinHeight(Ui.dp(a, 48));
            b.setBackground(Ui.ripple(on ? Ui.TEXT : 0, 999));
            b.setSelected(on);
            b.setOnClickListener(v -> { if (!on) go(a, t[0]); });
            // Wider words get more room, so five places fit a small phone.
            bar.addView(b, new LinearLayout.LayoutParams(0, Ui.dp(a, 48), 2 + t[1].length() * .55f));
        }
        frame.addView(bar, new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP));
        return frame;
    }

    private static void go(Activity a, String page) {
        boolean home = HOME.equals(page), top = a instanceof MainActivity;
        if (home) a.startActivity(new Intent(a, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        else PageActivity.open(a, page);
        if (!top) a.finish();
        a.overridePendingTransition(0, 0);
    }

    private Tabs() {}
}
