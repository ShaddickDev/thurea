package com.thurea.guard;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Thurea's account manager: the accounts Thurea signs you into with your YubiKey. Only the email
 * (and, for another site, its sign-in page) is kept. There are no passwords to keep: each account
 * has the YubiKey as a passkey (the key holds up to 100), Thurea fills in the email and picks the
 * passkey / security-key option, and you touch or tap the key.
 *
 * The same list of sites is in extension/accounts-catalog.js (extension/tests/accounts.test.js
 * checks the two match).
 */
final class Accounts {
    private Accounts() {}

    static final class Service {
        final String id, name, signIn, addKey;
        Service(String id, String name, String signIn, String addKey) { this.id = id; this.name = name; this.signIn = signIn; this.addKey = addKey; }
    }

    // id, name, sign-in page ({email} is filled in), where to add the YubiKey as a passkey.
    static final Service[] SERVICES = {
        new Service("google", "Google",
            "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmyaccount.google.com%2F&Email={email}",
            "https://myaccount.google.com/signinoptions/passkeys"),
        new Service("microsoft", "Microsoft",
            "https://login.live.com/login.srf?username={email}",
            "https://account.live.com/proofs/manage/additional"),
        new Service("github", "GitHub",
            "https://github.com/login?login={email}",
            "https://github.com/settings/security"),
    };

    static final String OTHER = "other";
    static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[a-z]{2,}$", Pattern.CASE_INSENSITIVE);

    static final class Account {
        final String service, email, url;
        Account(String service, String email, String url) { this.service = service; this.email = email; this.url = url == null ? "" : url; }
        Service svc() { return byId(service); }
        boolean isGoogle() { return "google".equals(service); }
        String label() {
            Service s = svc();
            if (s != null) return s.name;
            String h = Uri.parse(url).getHost();
            return h == null ? "Other" : h.replaceFirst("^www\\.", "");
        }
        /** The page that starts signing this account in. */
        String signInUrl() {
            Service s = svc();
            return s != null ? s.signIn.replace("{email}", Uri.encode(email)) : url;
        }
        String line() { return service + "\t" + email + "\t" + url; }
        @Override public boolean equals(Object o) { return o instanceof Account && ((Account) o).line().equals(line()); }
        @Override public int hashCode() { return line().hashCode(); }
    }

    static Service byId(String id) {
        for (Service s : SERVICES) if (s.id.equals(id)) return s;
        return null;
    }

    static String httpsUrl(String u) {
        if (u == null) return "";
        Uri x = Uri.parse(u.trim());
        return "https".equalsIgnoreCase(x.getScheme()) && x.getHost() != null && !x.getHost().isEmpty() ? x.toString() : "";
    }

    /** A clean account, or null if Thurea can't sign it in. */
    static Account make(String service, String email, String url) {
        String e = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(e).matches()) return null;
        if (byId(service) != null) return new Account(service, e, "");
        String u = httpsUrl(url);
        return u.isEmpty() ? null : new Account(OTHER, e, u);
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("login", Context.MODE_PRIVATE); }

    /** Saved accounts. Earlier versions kept Google emails only ("emails"); those are Google accounts. */
    static List<Account> list(Context c) {
        SharedPreferences sp = prefs(c);
        List<Account> l = new ArrayList<>();
        if (sp.contains("accounts")) {
            for (String line : sp.getString("accounts", "").split("\n")) {
                String[] f = line.split("\t", -1);
                Account a = f.length >= 2 ? make(f[0], f[1], f.length > 2 ? f[2] : "") : null;
                if (a != null && !l.contains(a)) l.add(a);
            }
        } else {
            for (String e : sp.getString("emails", "").split("\n")) {
                Account a = make("google", e, "");
                if (a != null && !l.contains(a)) l.add(a);
            }
        }
        return l;
    }

    static void save(Context c, List<Account> l) {
        List<String> lines = new ArrayList<>();
        for (Account a : l) if (!lines.contains(a.line())) lines.add(a.line());
        prefs(c).edit().putString("accounts", String.join("\n", lines)).remove("emails").apply();
    }

    /** Adds an account if it isn't saved yet (Keep my phone remembers each Google account it signs back in). */
    static void remember(Context c, String service, String email) {
        Account a = make(service, email, "");
        if (a == null) return;
        List<Account> l = list(c);
        if (!l.contains(a)) { l.add(a); save(c, l); }
    }

    static List<String> googleEmails(Context c) {
        List<String> out = new ArrayList<>();
        for (Account a : list(c)) if (a.isGoogle()) out.add(a.email);
        return out;
    }
}
