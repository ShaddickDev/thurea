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
    /** The protection tile, the questions panel, and something good or wrong to report. */
    static int SAFE, ON_SAFE, ASK, ON_ASK, GOOD_TINT, WARN_TINT, BAD_TINT;
    /** Each child's own colour {tile, text, ring}, by their place in the family: the same as the window's. */
    static int[][] KIDS;
    static boolean LIGHT, EXPRESSIVE;
    static int[] T = Tokens.STANDARD;
    static final String[] THEMES = { "auto", "light", "dark", "black", "expressive" };
    static final String[] THEME_NAMES = { "System", "Light", "Dark", "Black", "Material You Expressive" };
    static final String[] THEME_SUBS = { "Follows your phone's light or dark mode", "Bright and clean", "Easy on the eyes",
        "True black, kind to OLED screens", "Your wallpaper's colours, rounder and bolder" };
    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static String applied = "";
    private static android.content.res.Resources res;
    private static final android.util.SparseArray<Typeface> NUNITO = new android.util.SparseArray<>();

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
        res = c.getApplicationContext().getResources();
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
            BG = 0xFFF4F1FB; CARD = 0xFFFFFFFF; LINE = 0xFFDFD8F0; ACCENT = 0xFF5B3FD6; TEXT = 0xFF241B3A; MUTED = 0xFF5F5578;
            GOOD = 0xFF0E6B54; WARN = 0xFF8A5200; BAD = 0xFFA6253A;
            RAISED = 0xFFECE7F8; TINT = 0xFFE9E3FB; FAINT = 0xFF6C6286; FIELD = 0xFFECE7F8; ON_ACCENT = 0xFFFFFFFF;
            GOOD_TINT = 0xFFD3F1E5; WARN_TINT = 0xFFFFEBC2; BAD_TINT = 0xFFFBE1E5;
            SAFE = 0xFF0E6B54; ON_SAFE = 0xFFFFFFFF; ASK = 0xFFDCD3FA; ON_ASK = 0xFF241B3A;
            KIDS = new int[][]{ { 0xFFFFDF85, 0xFF463100, 0xFFA06400 }, { 0xFFBCE1FB, 0xFF0B3350, 0xFF0F6FAE }, { 0xFFC3ECCE, 0xFF123D20, 0xFF24793F },
                { 0xFFFFD0BD, 0xFF541F0B, 0xFFB24A1E }, { 0xFFBDEAEA, 0xFF083C40, 0xFF14727A }, { 0xFFF0D2EC, 0xFF481540, 0xFF973684 } };
        } else {
            BG = 0xFF16121F; CARD = 0xFF221C30; LINE = 0xFF3D3450; ACCENT = 0xFFB9A6FF; TEXT = 0xFFF3EFFC; MUTED = 0xFFB9AECD;
            GOOD = 0xFF7FDDB9; WARN = 0xFFFFC868; BAD = 0xFFFF9DAA;
            RAISED = 0xFF30283F; TINT = 0xFF382E5C; FAINT = 0xFFA398B8; FIELD = 0xFF30283F; ON_ACCENT = 0xFF1F1247;
            GOOD_TINT = 0xFF17392E; WARN_TINT = 0xFF40300F; BAD_TINT = 0xFF45202A;
            SAFE = 0xFF125C49; ON_SAFE = 0xFFEFFCF6; ASK = 0xFF372D61; ON_ASK = 0xFFF3EFFC;
            KIDS = new int[][]{ { 0xFF4B390F, 0xFFFFE9AE, 0xFFFFCB52 }, { 0xFF173C58, 0xFFD3EBFF, 0xFF7CC4F5 }, { 0xFF1B4328, 0xFFCFF5D9, 0xFF78D794 },
                { 0xFF57291B, 0xFFFFDDD0, 0xFFFF9E7B }, { 0xFF12444A, 0xFFC9F3F4, 0xFF66D0D8 }, { 0xFF4C2144, 0xFFFBDBF4, 0xFFEE97D8 } };
        }
        if ("black".equals(t)) { BG = 0xFF000000; CARD = 0xFF110E19; LINE = 0xFF2B243D; RAISED = 0xFF1D182B; FIELD = 0xFF1D182B; }
        // Material You: Android 12+ works out tonal palettes from the wallpaper.
        if (EXPRESSIVE && c != null && android.os.Build.VERSION.SDK_INT >= 31) {
            if (LIGHT) {
                BG = sys(c, android.R.color.system_neutral1_50); CARD = sys(c, android.R.color.system_neutral1_10);
                LINE = sys(c, android.R.color.system_neutral2_100); RAISED = sys(c, android.R.color.system_neutral2_100);
                TEXT = sys(c, android.R.color.system_neutral1_900); MUTED = sys(c, android.R.color.system_neutral2_700); FAINT = sys(c, android.R.color.system_neutral2_500);
                ACCENT = sys(c, android.R.color.system_accent1_600); ON_ACCENT = sys(c, android.R.color.system_accent1_0); TINT = sys(c, android.R.color.system_accent1_100);
                FIELD = RAISED; ASK = sys(c, android.R.color.system_accent1_100); ON_ASK = TEXT;
            } else {
                BG = sys(c, android.R.color.system_neutral1_900); CARD = blend(sys(c, android.R.color.system_neutral1_900), sys(c, android.R.color.system_neutral1_800), .45f);
                LINE = sys(c, android.R.color.system_neutral2_700); RAISED = sys(c, android.R.color.system_neutral2_800);
                TEXT = sys(c, android.R.color.system_neutral1_100); MUTED = sys(c, android.R.color.system_neutral2_200); FAINT = sys(c, android.R.color.system_neutral2_400);
                ACCENT = sys(c, android.R.color.system_accent1_200); ON_ACCENT = sys(c, android.R.color.system_accent1_800); TINT = sys(c, android.R.color.system_accent1_700);
                FIELD = RAISED; ASK = sys(c, android.R.color.system_accent1_700); ON_ASK = TEXT;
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
    static Typeface face(int role) { return weight(T[role * 4 + 2]); }

    /** Nunito (SIL Open Font License, res/font) at this weight; Expressive keeps the phone's own font. */
    static Typeface weight(int w) {
        w = Math.min(1000, Math.max(1, w));
        if (EXPRESSIVE || res == null) return Typeface.create(Typeface.SANS_SERIF, w, false);
        Typeface t = NUNITO.get(w);
        if (t == null) {
            try {
                android.graphics.fonts.Font f = new android.graphics.fonts.Font.Builder(res, R.font.nunito)
                    .setFontVariationSettings("'wght' " + w).setWeight(w).build();
                t = new Typeface.CustomFallbackBuilder(new android.graphics.fonts.FontFamily.Builder(f).build())
                    .setStyle(new android.graphics.fonts.FontStyle(w, android.graphics.fonts.FontStyle.FONT_SLANT_UPRIGHT))
                    .setSystemFallback("sans-serif").build();
            } catch (Exception e) { t = Typeface.create(Typeface.SANS_SERIF, w, false); }
            NUNITO.put(w, t);
        }
        return t;
    }

    /** Text in a role of the hierarchy: its size, weight and tracking. */
    static TextView role(Context c, String s, int role, int color) {
        TextView t = text(c, s, size(role), color);
        t.setTypeface(face(role));
        t.setLetterSpacing(T[role * 4 + 3] / 1000f);
        return t;
    }

    /** The dialog theme that matches the screen. */
    static int dialog() {
        if (EXPRESSIVE) return LIGHT ? android.app.AlertDialog.THEME_DEVICE_DEFAULT_LIGHT : android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK;
        return LIGHT ? R.style.ThureaDialogLight : R.style.ThureaDialogDark;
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
    static LinearLayout page(Activity a, View topBar) { return page(a, topBar, null); }

    /** The same with `tabs` (Tabs.bar) at the bottom. */
    static LinearLayout page(Activity a, View topBar, View tabs) {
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
        col.setPadding(dp(a, 16), dp(a, 8), dp(a, 16), dp(a, tabs == null ? 36 : 20));
        sv.addView(col);
        root.addView(sv, new LinearLayout.LayoutParams(MATCH, 0, 1));
        if (tabs != null) root.addView(tabs, new LinearLayout.LayoutParams(MATCH, WRAP));
        if (tabs == null) readableWidth(sv, col, topBar); else readableWidth(sv, col, topBar, tabs);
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

    /** Title bar: optional back arrow, then the title. */
    static View topBar(Activity a, String title, boolean back) {
        LinearLayout bar = new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(a, back ? 8 : 22), dp(a, 14), dp(a, 16), dp(a, 10));
        if (back) {
            View b = iconButton(a, R.drawable.ic_back, a::finish);
            b.setContentDescription("Back");
            bar.addView(b);
        }
        TextView t = role(a, title, back ? Tokens.HEADLINE : Tokens.DISPLAY, TEXT);
        t.setTypeface(weight(900));
        t.setPadding(dp(a, back ? 4 : 0), 0, 0, 0);
        bar.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1));
        return bar;
    }

    /** One of Thurea's own icons (res/drawable/ic_*), in this colour. */
    static android.widget.ImageView icon(Context c, int id, int color) {
        android.widget.ImageView v = new android.widget.ImageView(c);
        v.setImageResource(id);
        v.setImageTintList(ColorStateList.valueOf(color));
        return v;
    }

    static View iconButton(Context c, int id, Runnable r) {
        android.widget.ImageView b = icon(c, id, TEXT);
        b.setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12));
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
        t.setLineSpacing(0, 1.12f);
        t.setTypeface(weight(EXPRESSIVE ? 400 : 550));
        return t;
    }

    static TextView title(Context c, String s, float sp) {
        TextView t = text(c, s, sp + (EXPRESSIVE ? 1 : 0), TEXT);
        t.setTypeface(weight(EXPRESSIVE ? 700 : 800));
        return t;
    }

    /** The heading above a group of cards. */
    static TextView section(Context c, String s) {
        TextView t = role(c, s, Tokens.TITLE, TEXT);
        t.setTypeface(weight(800));
        t.setPadding(dp(c, 8), dp(c, shape(Tokens.GAP) / 2f), dp(c, 8), dp(c, 10));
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

    /** Card radius in px. */
    static float radius(Context c) { return dp(c, shape(Tokens.RADIUS)); }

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
        l.setBackground(shape(CARD, radius(c), 0, 0));
        int pad = shape(Tokens.PAD);
        l.setPadding(dp(c, pad), dp(c, pad - 2), dp(c, pad), dp(c, pad - 2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.bottomMargin = dp(c, 12);
        l.setLayoutParams(lp);
        return l;
    }

    /** A card with no padding that holds list rows. */
    static LinearLayout list(Context c) {
        LinearLayout l = card(c);
        l.setPadding(0, dp(c, 6), 0, dp(c, 6));
        l.setClipToOutline(true);
        return l;
    }

    /** List row: round icon (one of ic_*), title, a line or two under it, chevron. */
    static View row(Context c, int icon, String title, String sub, Runnable onClick) {
        return row(c, rowIcon(c, icon), title, sub, onClick);
    }

    private static View rowIcon(Context c, int icon) {
        View ic = icon(c, icon, ACCENT);
        ic.setPadding(dp(c, 11), dp(c, 11), dp(c, 11), dp(c, 11));
        return ic;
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
        r.setPadding(dp(c, 18), dp(c, 11), dp(c, 16), dp(c, 11));
        r.setMinimumHeight(dp(c, shape(Tokens.ROW) - 2));
        ic.setBackground(shape(TINT, EXPRESSIVE ? dp(c, shape(Tokens.TILE)) / 1.6f : 999, 0, 0));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44));
        ilp.rightMargin = dp(c, 14);
        r.addView(ic, ilp);
        LinearLayout tx = column(c);
        tx.addView(title(c, title, size(Tokens.BODY) + 1));
        if (sub != null && !sub.isEmpty()) {
            tx.addView(text(c, sub, size(Tokens.LABEL) + 1, MUTED));
        }
        r.addView(tx, new LinearLayout.LayoutParams(0, WRAP, 1));
        if (onClick != null) {
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(c, 20), dp(c, 20));
            alp.leftMargin = dp(c, 8);
            r.addView(icon(c, R.drawable.ic_arrow, MUTED), alp);
            r.setBackground(ripple(0, 0));
            r.setOnClickListener(v -> onClick.run());
        }
        return r;
    }

    /**
     * A setting with one of several values, as a drop-down: the title and what the current choice
     * does, the current value on the right with ▾; a tap opens the list under the row.
     */
    static View dropdown(Context c, int icon, String title, String value, String sub, String[] choices, int current,
                         java.util.function.IntConsumer chosen) {
        LinearLayout r = (LinearLayout) row(c, rowIcon(c, icon), title, sub, null);
        TextView v = text(c, value + "  ▾", size(Tokens.LABEL) + 2, TEXT);
        v.setTypeface(weight(800));
        v.setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9));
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
        return r;
    }

    /** A setting that's on or off: title and explanation, with a switch. */
    static View toggle(Context c, int icon, String title, String sub, boolean on, java.util.function.Consumer<Boolean> changed) {
        LinearLayout r = (LinearLayout) row(c, rowIcon(c, icon), title, sub, null);
        android.widget.Switch sw = new android.widget.Switch(c);
        sw.setChecked(on);
        sw.setContentDescription(title);
        int[][] st = { { android.R.attr.state_checked }, {} };
        // Our own track and thumb: the same switch as in the window, on every phone.
        sw.setTrackDrawable(track(c)); sw.setThumbDrawable(thumb(c));
        sw.setTrackTintList(new ColorStateList(st, new int[]{ ACCENT, blend(CARD, MUTED, .55f) }));
        sw.setThumbTintList(new ColorStateList(st, new int[]{ ON_ACCENT, 0xFFFFFFFF }));
        sw.setSwitchMinWidth(dp(c, 52));
        sw.setSplitTrack(false);
        sw.setShowText(false);
        sw.setBackground(null);
        sw.setOnCheckedChangeListener((b, v) -> changed.accept(v));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(WRAP, WRAP);
        slp.leftMargin = dp(c, 12);
        r.addView(sw, slp);
        r.setBackground(ripple(0, 0));
        r.setOnClickListener(v -> sw.toggle());
        return r;
    }

    private static android.graphics.drawable.Drawable track(Context c) {
        GradientDrawable g = shape(0xFFFFFFFF, 999, 0, 0);
        g.setSize(dp(c, 52), dp(c, 32));
        return g;
    }

    private static android.graphics.drawable.Drawable thumb(Context c) {
        GradientDrawable g = shape(0xFFFFFFFF, 999, 0, 0);
        // A clear edge keeps the white dot inside the track.
        g.setStroke(dp(c, 8), 0);
        g.setSize(dp(c, 32), dp(c, 32));
        return g;
    }

    /** Between two rows: a little room, no line. */
    static View divider(Context c) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(MATCH, dp(c, 2)));
        return v;
    }

    /** Pill button: filled with the accent, soft, or (BAD) a red outline. */
    static Button button(Context c, String label, boolean filled, int color, Runnable r) {
        boolean red = color == BAD && !filled;
        return pill(c, label, filled ? color : red ? 0 : TINT, filled ? (color == ACCENT ? ON_ACCENT : BG) : red ? BAD : TEXT, red ? (BAD & 0x00FFFFFF) | 0x59000000 : 0, r);
    }

    /** A pill in these colours; `ring` is its outline (0 for none). */
    static Button pill(Context c, String label, int fill, int ink, int ring, Runnable r) {
        Button b = new Button(c);
        b.setText(label); b.setAllCaps(false); b.setTextSize(16);
        b.setTypeface(weight(800));
        b.setTextColor(ink);
        b.setStateListAnimator(null);
        int h = shape(Tokens.BUTTON) + 8;
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(LIGHT ? 0x22000000 : 0x33FFFFFF),
            shape(fill, 999, ring == 0 ? 0 : dp(c, 2), ring), shape(0xFFFFFFFF, 999, 0, 0)));
        b.setPadding(dp(c, 18), 0, dp(c, 18), 0);
        b.setMinHeight(dp(c, h)); b.setMinimumHeight(dp(c, h));
        b.setMinWidth(0); b.setMinimumWidth(0);
        press(b);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    /** A child's picture: their first letter on their own colour. */
    static TextView avatar(Context c, String name, int[] colours, int sizeDp) {
        TextView t = text(c, name.isEmpty() ? "?" : name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase(), sizeDp * .42f, colours[1]);
        t.setTypeface(weight(900));
        t.setGravity(Gravity.CENTER);
        t.setBackground(shape(colours[0], 999, 0, 0));
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return t;
    }

    /** The ring on a child's tile: how much of today is left. */
    static final class Ring extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final int track, ring;
        private final float share;

        Ring(Context c, int track, int ring, float share) {
            super(c);
            this.track = track; this.ring = ring; this.share = Math.max(0, Math.min(1, share));
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        }

        @Override protected void onDraw(android.graphics.Canvas c) {
            float s = Math.min(getWidth(), getHeight()), w = s * .115f, in = w / 2 + 1, l = (getWidth() - s) / 2, t = (getHeight() - s) / 2;
            p.setStrokeWidth(w);
            p.setColor(track);
            c.drawArc(l + in, t + in, l + s - in, t + s - in, 0, 360, false, p);
            p.setColor(ring);
            if (share > 0) c.drawArc(l + in, t + in, l + s - in, t + s - in, -90, Math.max(.5f, 360 * share), false, p);
        }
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

    /** A numbered step a beginner can follow. */
    static View step(Context c, String n, String text) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setBaselineAligned(false);   // lining the text up with the number cut off its last line
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(c, 6), 0, dp(c, 6));
        TextView b = text(c, n, 16, ON_ACCENT);
        b.setGravity(Gravity.CENTER);
        b.setTypeface(weight(800));
        b.setBackground(shape(ACCENT, 999, 0, 0));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(c, 36), dp(c, 36));
        blp.rightMargin = dp(c, 14);
        r.addView(b, blp);
        TextView t = text(c, text, size(Tokens.BODY), TEXT);
        t.setLineSpacing(0, 1.15f);
        r.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(c, 4);
        r.setLayoutParams(lp);
        return r;
    }

    /** Protection is still on: a green pill, always visible on these screens. */
    static TextView stays(Context c) {
        TextView t = text(c, c.getString(R.string.filtering_stays_on), 14, ON_SAFE);
        t.setTypeface(weight(800));
        t.setBackground(shape(SAFE, 999, 0, 0));
        t.setPadding(dp(c, 14), dp(c, 6), dp(c, 14), dp(c, 6));
        t.setLayoutParams(new LinearLayout.LayoutParams(WRAP, WRAP));
        return t;
    }

    private Ui() {}
}
