package com.thurea.guard;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Small view kit shared by Thurea's screens: cards, list rows, top bar, buttons.
 *
 * Colours follow Settings → Appearance (`prefs` "theme"): System, saved as "auto" (the phone's light or dark mode),
 * Light, Dark, Black (true black for OLED) or Material You Expressive (the wallpaper's colours on
 * Android 12+, rounder shapes, bolder type). Type sizes, weights and shapes come from Tokens,
 * generated from bend/design.bend: the same hierarchy as the Thurea window and the extension.
 * Each screen calls use() before building its views.
 */
final class Ui {
    static int BG, CARD, LINE, ACCENT, TEXT, MUTED, GOOD, WARN, BAD;
    /** Icon tiles and pressed surfaces; highlighted cards; small print; text fields; text on ACCENT. */
    static int RAISED, TINT, FAINT, FIELD, ON_ACCENT;
    /** The verse card, and a card that reports something done. */
    static int VERSE, VERSE_LINE, GOOD_TINT;
    static boolean LIGHT, EXPRESSIVE;
    static int[] T = Tokens.STANDARD;
    static final String[] THEMES = { "auto", "light", "dark", "black", "expressive" };
    static final String[] THEME_NAMES = { "System", "Light", "Dark", "Black", "Material You Expressive" };
    static final String[] THEME_SUBS = { "Follows your phone's light or dark mode", "Bright and clean", "Easy on the eyes",
        "True black, kind to OLED screens", "Your wallpaper's colours, rounder and bolder" };
    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static String applied = "";

    static { palette("dark", false, null); }

    static String theme(Context c) { return c.getSharedPreferences("prefs", Context.MODE_PRIVATE).getString("theme", "auto"); }

    private static boolean night(Context c) {
        return (c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
            == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    private static String key(Context c) { return theme(c) + "/" + night(c); }

    /** Sets the colours and tokens for this screen. */
    static void use(Context c) {
        applied = key(c);
        String t = theme(c);
        palette(t, night(c), c);
    }

    /** Has the theme (or the phone's dark mode) changed since this screen was built? */
    static boolean stale(Context c) { return !applied.equals(key(c)); }

    private static void palette(String t, boolean night, Context c) {
        EXPRESSIVE = "expressive".equals(t);
        T = EXPRESSIVE ? Tokens.EXPRESSIVE : Tokens.STANDARD;
        LIGHT = "light".equals(t) || (("auto".equals(t) || EXPRESSIVE) && !night);
        if (LIGHT) {
            BG = 0xFFF4F5F8; CARD = 0xFFFFFFFF; LINE = 0xFFE3E6EC; ACCENT = 0xFF2563EB; TEXT = 0xFF161A22; MUTED = 0xFF5D6573;
            GOOD = 0xFF15803D; WARN = 0xFFB45309; BAD = 0xFFB91C1C;
            RAISED = 0xFFEEF1F5; TINT = 0xFFE5EDFF; FAINT = 0xFF7B8290; FIELD = 0xFFF7F8FA; ON_ACCENT = 0xFFFFFFFF;
            VERSE = 0xFFEFF4FF; VERSE_LINE = 0xFFCCDAF5; GOOD_TINT = 0xFFDCFCE7;
        } else {
            BG = 0xFF111318; CARD = 0xFF1B1E26; LINE = 0xFF2A2F3B; ACCENT = 0xFF8CC8FF; TEXT = 0xFFECEEF2; MUTED = 0xFF9AA0AA;
            GOOD = 0xFF5DD39E; WARN = 0xFFFFB454; BAD = 0xFFFF6B6B;
            RAISED = 0xFF262B36; TINT = 0xFF1E2A3A; FAINT = 0xFF7A808A; FIELD = 0xFF13161C; ON_ACCENT = 0xFF0E1116;
            VERSE = 0xFF1C2433; VERSE_LINE = 0xFF2E3F5C; GOOD_TINT = 0xFF1E3A2A;
        }
        if ("black".equals(t)) {
            BG = 0xFF000000; CARD = 0xFF0C0D10; LINE = 0xFF1F2228; RAISED = 0xFF16181D; TINT = 0xFF10202F; FIELD = 0xFF07080A;
            VERSE = 0xFF0B1422; VERSE_LINE = 0xFF1E2E48;
        }
        // Material You: Android 12+ works out tonal palettes from the wallpaper.
        if (EXPRESSIVE && c != null && android.os.Build.VERSION.SDK_INT >= 31) {
            if (LIGHT) {
                BG = sys(c, android.R.color.system_neutral1_50); CARD = sys(c, android.R.color.system_neutral1_10);
                LINE = sys(c, android.R.color.system_neutral2_100); RAISED = sys(c, android.R.color.system_neutral2_100);
                TEXT = sys(c, android.R.color.system_neutral1_900); MUTED = sys(c, android.R.color.system_neutral2_700); FAINT = sys(c, android.R.color.system_neutral2_500);
                ACCENT = sys(c, android.R.color.system_accent1_600); ON_ACCENT = sys(c, android.R.color.system_accent1_0); TINT = sys(c, android.R.color.system_accent1_100);
                FIELD = sys(c, android.R.color.system_neutral1_10);
                VERSE = sys(c, android.R.color.system_accent3_50); VERSE_LINE = sys(c, android.R.color.system_accent3_100);
            } else {
                BG = sys(c, android.R.color.system_neutral1_900); CARD = blend(sys(c, android.R.color.system_neutral1_900), sys(c, android.R.color.system_neutral1_800), .45f);
                LINE = sys(c, android.R.color.system_neutral2_700); RAISED = sys(c, android.R.color.system_neutral2_800);
                TEXT = sys(c, android.R.color.system_neutral1_100); MUTED = sys(c, android.R.color.system_neutral2_200); FAINT = sys(c, android.R.color.system_neutral2_400);
                ACCENT = sys(c, android.R.color.system_accent1_200); ON_ACCENT = sys(c, android.R.color.system_accent1_800); TINT = sys(c, android.R.color.system_accent1_700);
                FIELD = sys(c, android.R.color.system_neutral1_900);
                VERSE = sys(c, android.R.color.system_accent3_800); VERSE_LINE = sys(c, android.R.color.system_accent3_700);
            }
        }
    }

    private static int sys(Context c, int id) { return c.getColor(id); }

    static int blend(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * t);
        int g = Math.round(((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * t);
        int bl = Math.round((a & 255) + ((b & 255) - (a & 255)) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    /** A token: Tokens.DISPLAY..CAPTION (size), or a shape (Tokens.RADIUS…). */
    static int size(int role) { return T[role * 4]; }
    static int shape(int which) { return T[which]; }

    /** The typeface for a role: its weight from the tokens. */
    static Typeface face(int role) { return Typeface.create(Typeface.SANS_SERIF, Math.min(1000, Math.max(1, T[role * 4 + 2])), false); }

    /** Text in a role of the hierarchy: its size, weight and tracking. */
    static TextView role(Context c, String s, int role, int color) {
        TextView t = text(c, s, size(role), color);
        t.setTypeface(face(role));
        t.setLetterSpacing(T[role * 4 + 3] / 1000f);
        return t;
    }

    /** The dialog theme that matches the screen. */
    static int dialog() {
        return LIGHT ? android.app.AlertDialog.THEME_DEVICE_DEFAULT_LIGHT : android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK;
    }

    /** Pressed views sink a little and spring back (more springy in Expressive). */
    static void press(View v) {
        v.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    x.animate().scaleX(.97f).scaleY(.97f).setDuration(90).setInterpolator(new android.view.animation.DecelerateInterpolator()).start(); break;
                case android.view.MotionEvent.ACTION_UP: case android.view.MotionEvent.ACTION_CANCEL:
                    x.animate().scaleX(1f).scaleY(1f).setDuration(EXPRESSIVE ? 380 : 220)
                        .setInterpolator(EXPRESSIVE ? new android.view.animation.OvershootInterpolator(2.2f) : new android.view.animation.DecelerateInterpolator()).start(); break;
                default: break;
            }
            return false;
        });
    }

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    /** Scrolling page with a top bar; returns the column to fill. Handles edge-to-edge insets. */
    static LinearLayout page(Activity a, View topBar) {
        a.getWindow().setStatusBarColor(BG);
        a.getWindow().setNavigationBarColor(BG);
        a.getWindow().getDecorView().setBackgroundColor(BG);
        lightBars(a);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        padForInsets(root, 0, 0, 0, 0);
        root.addView(topBar);
        ScrollView sv = new ScrollView(a);
        sv.setFillViewport(true);
        LinearLayout col = column(a);
        col.setPadding(dp(a, 20), dp(a, 12), dp(a, 20), dp(a, 36));
        sv.addView(col);
        root.addView(sv, new LinearLayout.LayoutParams(MATCH, 0, 1));
        readableWidth(sv, col, topBar);
        a.setContentView(root);
        return col;
    }

    /** The widest a column of cards gets: on tablets, foldables and phones turned sideways it sits in the middle. */
    static final int MAX_WIDTH_DP = 640;

    /**
     * Keeps the views in `keep` (cards, and the top bar above them) at most MAX_WIDTH_DP wide and
     * centred, as `frame` changes size (turning the phone, unfolding it, split screen, a resized window).
     */
    static void readableWidth(View frame, View... keep) {
        int[][] base = new int[keep.length][];
        for (int i = 0; i < keep.length; i++) base[i] = new int[]{ keep[i].getPaddingLeft(), keep[i].getPaddingRight() };
        int[] last = { -1 };
        frame.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int extra = Math.max(0, (r - l - dp(v.getContext(), MAX_WIDTH_DP)) / 2);
            if (extra == last[0]) return;
            last[0] = extra;
            // After this layout pass: changing padding during one is ignored on some versions.
            v.post(() -> {
                for (int i = 0; i < keep.length; i++)
                    keep[i].setPadding(base[i][0] + extra, keep[i].getPaddingTop(), base[i][1] + extra, keep[i].getPaddingBottom());
            });
        });
    }

    /**
     * Pads `v` by the system bars, the keyboard and the camera cutout (Android 15 draws every app
     * edge to edge, and a phone on its side has the cutout at the left or right), plus `l t r b` px.
     */
    static void padForInsets(View v, int l, int t, int r, int b) {
        v.setOnApplyWindowInsetsListener((x, in) -> {
            int il, it, ir, ib;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets s = in.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
                il = s.left; it = s.top; ir = s.right; ib = s.bottom;
            } else {
                il = in.getSystemWindowInsetLeft(); it = in.getSystemWindowInsetTop();
                ir = in.getSystemWindowInsetRight(); ib = in.getSystemWindowInsetBottom();
                android.view.DisplayCutout cut = in.getDisplayCutout();
                if (cut != null) {
                    il = Math.max(il, cut.getSafeInsetLeft()); it = Math.max(it, cut.getSafeInsetTop());
                    ir = Math.max(ir, cut.getSafeInsetRight()); ib = Math.max(ib, cut.getSafeInsetBottom());
                }
            }
            x.setPadding(l + il, t + it, r + ir, b + ib);
            return in;
        });
    }

    /** Title bar: optional back arrow, title, optional action icon on the right. */
    static View topBar(Activity a, String title, boolean back, String action, Runnable onAction) {
        LinearLayout bar = new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(a, back ? 4 : 20), dp(a, 14), dp(a, 8), dp(a, 14));
        if (back) bar.addView(iconButton(a, "←", a::finish));
        TextView t = role(a, title, back ? Tokens.TITLE : Tokens.DISPLAY, TEXT);
        if (back) t.setTextSize(size(Tokens.TITLE) + 3);
        t.setPadding(dp(a, back ? 4 : 0), 0, 0, 0);
        bar.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1));
        if (action != null) bar.addView(iconButton(a, action, onAction));
        return bar;
    }

    static TextView iconButton(Context c, String glyph, Runnable r) {
        TextView b = text(c, glyph, 22, TEXT);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ripple(0, 999));
        b.setOnClickListener(v -> r.run());
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)));
        return b;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        t.setLineSpacing(0, 1.2f);
        return t;
    }

    static TextView title(Context c, String s, float sp) {
        TextView t = text(c, s, sp + (EXPRESSIVE ? 1 : 0), TEXT);
        t.setTypeface(face(Tokens.TITLE));
        return t;
    }

    /** Small uppercase label above a group of cards. */
    static TextView section(Context c, String s) {
        TextView t = role(c, s.toUpperCase(), Tokens.CAPTION, MUTED);
        t.setPadding(dp(c, 6), dp(c, shape(Tokens.GAP) / 2f + 4), 0, dp(c, 10));
        return t;
    }

    /** Status and navigation bar icons dark on light themes. */
    static void lightBars(Activity a) {
        View d = a.getWindow().getDecorView();
        int f = d.getSystemUiVisibility();
        f = LIGHT ? f | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                  : f & ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        d.setSystemUiVisibility(f);
    }

    /** Card radius in px: a little rounder than the window's, as phones are held close. */
    static float radius(Context c) { return dp(c, shape(Tokens.RADIUS) + 8); }

    static GradientDrawable shape(int color, float radius, int stroke, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(radius);
        if (stroke > 0) g.setStroke(stroke, strokeColor);
        return g;
    }

    static RippleDrawable ripple(int color, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(LIGHT ? 0x14000000 : 0x22FFFFFF), color == 0 ? null : shape(color, radius, 0, 0), shape(0xFFFFFFFF, radius, 0, 0));
    }

    /** Rounded card; children are laid out vertically. */
    static LinearLayout card(Context c) {
        LinearLayout l = column(c);
        l.setBackground(shape(CARD, radius(c), LIGHT && !EXPRESSIVE ? 1 : 0, LINE));
        int pad = shape(Tokens.PAD);
        l.setPadding(dp(c, pad + 6), dp(c, pad + 4), dp(c, pad + 6), dp(c, pad + 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.bottomMargin = dp(c, 16);
        l.setLayoutParams(lp);
        return l;
    }

    /** A card with no padding that holds list rows. */
    static LinearLayout list(Context c) {
        LinearLayout l = card(c);
        l.setPadding(0, dp(c, 4), 0, dp(c, 4));
        l.setClipToOutline(true);
        return l;
    }

    /** List row: round icon, title + one-line subtitle, chevron. */
    static View row(Context c, String icon, String title, String sub, Runnable onClick) {
        TextView ic = text(c, icon, 20, TEXT);
        ic.setGravity(Gravity.CENTER);
        return row(c, ic, title, sub, onClick);
    }

    /** Same, with a drawable (e.g. Thurea's logo) as the icon. */
    static View row(Context c, android.graphics.drawable.Drawable icon, String title, String sub, Runnable onClick) {
        android.widget.ImageView ic = new android.widget.ImageView(c);
        ic.setImageDrawable(icon);
        ic.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        ic.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        return row(c, ic, title, sub, onClick);
    }

    private static View row(Context c, View ic, String title, String sub, Runnable onClick) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(c, 18), dp(c, 16), dp(c, 16), dp(c, 16));
        r.setMinimumHeight(dp(c, shape(Tokens.ROW) + 8));
        ic.setBackground(EXPRESSIVE ? shape(TINT, dp(c, shape(Tokens.TILE)), 0, 0) : shape(RAISED, 999, 0, 0));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44));
        ilp.rightMargin = dp(c, 14);
        r.addView(ic, ilp);
        LinearLayout tx = column(c);
        tx.addView(title(c, title, size(Tokens.BODY) + 1));
        if (sub != null && !sub.isEmpty()) {
            TextView s = text(c, sub, size(Tokens.LABEL), MUTED);
            s.setSingleLine(true); s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tx.addView(s);
        }
        r.addView(tx, new LinearLayout.LayoutParams(0, WRAP, 1));
        if (onClick != null) {
            r.addView(text(c, "›", 24, MUTED));
            r.setBackground(ripple(0, 0));
            r.setOnClickListener(v -> onClick.run());
        }
        return r;
    }

    /**
     * A setting with one of several values, as a drop-down: the title and what the current choice
     * does, the current value on the right with ▾; a tap opens the list under the row.
     */
    static View dropdown(Context c, String icon, String title, String value, String sub, String[] choices, int current,
                         java.util.function.IntConsumer chosen) {
        TextView ic = text(c, icon, 20, TEXT);
        ic.setGravity(Gravity.CENTER);
        LinearLayout r = (LinearLayout) row(c, ic, title, sub, null);
        TextView v = text(c, value + "  ▾", size(Tokens.LABEL) + 1, ACCENT);
        v.setTypeface(face(Tokens.LABEL));
        v.setPadding(dp(c, 12), dp(c, 8), dp(c, 12), dp(c, 8));
        v.setBackground(shape(RAISED, 999, 0, 0));
        r.addView(v);
        r.setBackground(ripple(0, 0));
        r.setOnClickListener(x -> {
            android.widget.PopupMenu m = new android.widget.PopupMenu(c, v, Gravity.END);
            for (int i = 0; i < choices.length; i++) m.getMenu().add(0, i, i, choices[i]).setCheckable(true).setChecked(i == current);
            m.getMenu().setGroupCheckable(0, true, true);
            m.setOnMenuItemClickListener(it -> { chosen.accept(it.getItemId()); return true; });
            m.show();
        });
        View sub2 = ((LinearLayout) r.getChildAt(1)).getChildAt(1);
        if (sub2 instanceof TextView) { ((TextView) sub2).setSingleLine(false); }
        return r;
    }

    /** A setting that's on or off: title and explanation, with a switch. */
    static View toggle(Context c, String icon, String title, String sub, boolean on, java.util.function.Consumer<Boolean> changed) {
        TextView ic = text(c, icon, 20, TEXT);
        ic.setGravity(Gravity.CENTER);
        LinearLayout r = (LinearLayout) row(c, ic, title, sub, null);
        android.widget.Switch sw = new android.widget.Switch(c);
        sw.setChecked(on);
        sw.setThumbTintList(ColorStateList.valueOf(on ? ACCENT : MUTED));
        sw.setOnCheckedChangeListener((b, v) -> { sw.setThumbTintList(ColorStateList.valueOf(v ? ACCENT : MUTED)); changed.accept(v); });
        r.addView(sw);
        r.setBackground(ripple(0, 0));
        r.setOnClickListener(v -> sw.toggle());
        // Long explanations wrap rather than cut off.
        View sub2 = ((LinearLayout) r.getChildAt(1)).getChildAt(1);
        if (sub2 instanceof TextView) { ((TextView) sub2).setSingleLine(false); }
        return r;
    }

    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, 1);
        lp.leftMargin = dp(c, 74);
        v.setLayoutParams(lp);
        return v;
    }

    /** Pill button: filled (accent) or outlined. */
    static Button button(Context c, String label, boolean filled, int color, Runnable r) {
        Button b = new Button(c);
        b.setText(label); b.setAllCaps(false); b.setTextSize(EXPRESSIVE ? 16 : 16);
        b.setTypeface(face(Tokens.LABEL));
        b.setTextColor(filled ? (color == ACCENT ? ON_ACCENT : 0xFF0E1116) : color);
        b.setStateListAnimator(null);
        int h = shape(Tokens.BUTTON) + 14;
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(LIGHT ? 0x22000000 : 0x33FFFFFF),
            shape(filled ? color : (EXPRESSIVE ? RAISED : 0), 999, filled || EXPRESSIVE ? 0 : dp(c, 1), color), null));
        b.setPadding(dp(c, EXPRESSIVE ? 26 : 22), 0, dp(c, EXPRESSIVE ? 26 : 22), 0);
        b.setMinHeight(dp(c, h)); b.setMinimumHeight(dp(c, h));
        press(b);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    /** A rounded progress bar that glides to each new value. */
    static final class Bar extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float shown = -1;
        private android.animation.ValueAnimator glide;

        Bar(Context c) { super(c); setLayoutParams(new LinearLayout.LayoutParams(MATCH, dp(c, 8))); }

        /** `percent` (0 to 100). The first value shows at once. */
        void set(int percent) {
            setContentDescription(percent + "%");
            if (shown < 0) { shown = percent; invalidate(); return; }
            if (glide != null) glide.cancel();
            glide = android.animation.ValueAnimator.ofFloat(shown, percent).setDuration(500);
            glide.setInterpolator(new android.view.animation.DecelerateInterpolator());
            glide.addUpdateListener(a -> { shown = (Float) a.getAnimatedValue(); invalidate(); });
            glide.start();
        }

        @Override protected void onDetachedFromWindow() { if (glide != null) glide.cancel(); super.onDetachedFromWindow(); }

        @Override protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), h = getHeight(), r = h / 2;
            paint.setColor(RAISED);
            c.drawRoundRect(0, 0, w, h, r, r, paint);
            paint.setColor(ACCENT);
            c.drawRoundRect(0, 0, Math.max(h, w * Math.max(0, shown) / 100), h, r, r, paint);
        }
    }

    static LinearLayout.LayoutParams gapTop(Context c, int dpTop) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(c, dpTop);
        return lp;
    }

    /** A numbered step a beginner can follow, on one card. */
    static View step(Context c, String n, String text) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setBaselineAligned(false);   // lining the text up with the number cut off its last line
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 14));
        r.setBackground(shape(RAISED, dp(c, 16), 0, 0));
        TextView b = text(c, n, 16, ON_ACCENT);
        b.setGravity(Gravity.CENTER);
        b.setTypeface(face(Tokens.LABEL));
        b.setBackground(shape(ACCENT, 999, 0, 0));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(c, 36), dp(c, 36));
        blp.rightMargin = dp(c, 12);
        r.addView(b, blp);
        TextView t = text(c, text, size(Tokens.BODY), TEXT);
        t.setLineSpacing(0, 1.28f);
        r.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(c, 10);
        r.setLayoutParams(lp);
        return r;
    }

    /** Protection is still on: a quiet green pill, always visible on these screens. */
    static TextView stays(Context c) {
        TextView t = text(c, c.getString(R.string.filtering_stays_on), 13, GOOD);
        t.setTypeface(face(Tokens.LABEL));
        t.setBackground(shape(GOOD_TINT, 999, 0, 0));
        t.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        return t;
    }

    private Ui() {}
}
