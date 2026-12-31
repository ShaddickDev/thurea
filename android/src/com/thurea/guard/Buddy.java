package com.thurea.guard;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Buddy alerts through the free mailbox (an ntfy server, ntfy.sh unless the household has its
 * own relay). The Rust core decides what to send and reads what arrives; this class only
 * carries already-encrypted text over HTTPS, and shows alerts for people this phone is a buddy
 * for. Nothing here is readable by the server: topics are random, messages are sealed.
 */
final class Buddy {
    private Buddy() {}

    private static volatile boolean running;
    private static int nextId = 400;

    /** Does this phone take part at all (it has a buddy, or is someone's)? */
    static boolean active() {
        try {
            JSONObject v = new JSONObject(Native.buddyView());
            return v.optJSONArray("buddies").length() > 0 || v.optJSONArray("watches").length() > 0;
        } catch (Exception e) { return false; }
    }

    /**
     * An ordinary phone with Thurea just installed as an app, to be someone's buddy: never set up
     * as a protected phone, so it isn't asked to finish that setup. Changes only what's shown.
     */
    static boolean only(Context c) {
        try {
            if (Policy.isOwner(c) || c.getSystemService(android.app.admin.DevicePolicyManager.class).isAdminActive(Policy.admin(c))) return false;
            if (Setup.helperOn(c) || c.getSharedPreferences("setup", Context.MODE_PRIVATE).getBoolean("helperWasOn", false)) return false;
            if (c.getSharedPreferences("setup", Context.MODE_PRIVATE).getBoolean("protect", false)) return false;
            Native.policy(c);
            return !new JSONObject(Native.household()).optBoolean("joined");
        } catch (Exception e) { return false; }
    }

    /** What was copied last (an invite, or the message it came in). Only on a tap. */
    static String clipboard(Context c) {
        try {
            android.content.ClipData d = c.getSystemService(android.content.ClipboardManager.class).getPrimaryClip();
            CharSequence t = d == null || d.getItemCount() == 0 ? null : d.getItemAt(0).coerceToText(c);
            return t == null ? "" : t.toString();
        } catch (Exception e) { return ""; }
    }

    /** One exchange, off the main thread: post what waits, read every topic once. */
    static void round(Context c) {
        if (running) return;
        running = true;
        new Thread(() -> {
            try {
                JSONArray out = new JSONArray(Native.buddyMailboxOut());
                for (int i = 0; i < out.length(); i++) {
                    JSONObject o = out.getJSONObject(i);
                    try { post(o.getString("url"), o.getString("body")); } catch (Exception ignored) {
                        // Alerts are resent until the buddy confirms; a lost "seen" goes again soon.
                    }
                }
                JSONArray boxes = new JSONArray(Native.buddyMailboxes());
                for (int i = 0; i < boxes.length(); i++) {
                    JSONObject b = boxes.getJSONObject(i);
                    String text;
                    try { text = get(b.getString("url")); } catch (Exception e) { continue; }
                    show(c, new JSONArray(Native.buddyMailboxIn(b.getString("topic"), text)));
                }
            } catch (Exception ignored) {
            } finally { running = false; }
        }, "thurea-buddy-mail").start();
    }

    /** Alerts for this phone's person (someone it's a buddy for). */
    static void show(Context c, JSONArray heard) {
        if (heard.length() == 0) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("buddy", "Buddy alerts", NotificationManager.IMPORTANCE_HIGH));
        PendingIntent open = PendingIntent.getActivity(c, 52, new Intent(c, PageActivity.class).putExtra("page", PageActivity.BUDDY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        for (int i = 0; i < heard.length(); i++) {
            String text = heard.optJSONObject(i).optString("text");
            nm.notify(nextId++ % 100 + 400, new Notification.Builder(c, "buddy").setSmallIcon(R.drawable.thurea_small)
                .setContentTitle("Thurea buddy").setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open).setAutoCancel(true).build());
        }
    }

    private static HttpURLConnection open(String url) throws Exception {
        if (!url.startsWith("https://") && !url.startsWith("http://")) throw new IllegalArgumentException(url);
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(20000);
        h.setRequestProperty("User-Agent", "Thurea");
        return h;
    }

    private static void post(String url, String body) throws Exception {
        HttpURLConnection h = open(url);
        h.setRequestMethod("POST");
        h.setDoOutput(true);
        h.setRequestProperty("Cache", "yes");
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        h.setFixedLengthStreamingMode(b.length);
        try (OutputStream o = h.getOutputStream()) { o.write(b); }
        int code = h.getResponseCode();
        h.disconnect();
        if (code / 100 != 2) throw new Exception("HTTP " + code);
    }

    private static String get(String url) throws Exception {
        HttpURLConnection h = open(url);
        int code = h.getResponseCode();
        if (code / 100 != 2) { h.disconnect(); throw new Exception("HTTP " + code); }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = h.getInputStream()) {
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0 && out.size() < (1 << 20); ) out.write(buf, 0, n);
        }
        h.disconnect();
        return out.toString("UTF-8");
    }
}
