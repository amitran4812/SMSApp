package com.amit.otpforwarder;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Simple settings store: who to forward to, which senders/keywords to match, and a short activity log. */
final class Prefs {
    private static final String FILE = "otp_forwarder";
    static final String KEY_ENABLED = "enabled";
    static final String KEY_TARGET = "target_number";
    static final String KEY_SENDERS = "sender_filters";
    static final String KEY_KEYWORDS = "body_keywords";
    static final String KEY_LOG = "log";
    static final String KEY_TARGET_NAME = "target_name";
    static final String KEY_RECENT = "recent_senders";
    static final String DEFAULT_SENDERS = "PLUXEE, SODEXO";
    private static final int MAX_LOG_LINES = 30;

    private Prefs() {}

    static SharedPreferences get(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) { return get(c).getBoolean(KEY_ENABLED, false); }
    static String target(Context c) { return get(c).getString(KEY_TARGET, "").trim(); }
    static String senders(Context c) { return get(c).getString(KEY_SENDERS, DEFAULT_SENDERS); }
    static String keywords(Context c) { return get(c).getString(KEY_KEYWORDS, ""); }

    /** Splits "A, b ,C" into upper-case tokens, ignoring blanks. */
    static List<String> tokens(String csv) {
        List<String> out = new ArrayList<>();
        if (csv == null) return out;
        for (String s : csv.split(",")) {
            String t = s.trim();
            if (!t.isEmpty()) out.add(t.toUpperCase(Locale.ROOT));
        }
        return out;
    }

    static synchronized void log(Context c, String line) {
        String stamp = new SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(new Date());
        String existing = get(c).getString(KEY_LOG, "");
        String[] lines = existing.isEmpty() ? new String[0] : existing.split("\n");
        StringBuilder sb = new StringBuilder(stamp).append("  ").append(line.replace('\n', ' '));
        for (int i = 0; i < lines.length && i < MAX_LOG_LINES - 1; i++) sb.append('\n').append(lines[i]);
        get(c).edit().putString(KEY_LOG, sb.toString()).apply();
    }

    /** Remembers the last few distinct senders (names only, never message text) so you can tap to pick one. */
    static synchronized void rememberSender(Context c, String sender) {
        if (sender == null || sender.trim().isEmpty()) return;
        List<String> list = new ArrayList<>();
        list.add(sender.trim());
        for (String s : get(c).getString(KEY_RECENT, "").split("\n")) {
            if (!s.isEmpty() && !s.equalsIgnoreCase(sender.trim()) && list.size() < 15) list.add(s);
        }
        get(c).edit().putString(KEY_RECENT, String.join("\n", list)).apply();
    }

    static List<String> recentSenders(Context c) {
        List<String> out = new ArrayList<>();
        for (String s : get(c).getString(KEY_RECENT, "").split("\n")) if (!s.isEmpty()) out.add(s);
        return out;
    }

    private static final String KEY_FORWARDED = "forwarded_keys";

    /** Marks a message as forwarded. Returns false if it already was. Remembers the last 50 messages. */
    static synchronized boolean claimForward(Context c, String key) {
        List<String> list = new ArrayList<>();
        list.add(key);
        for (String s : get(c).getString(KEY_FORWARDED, "").split("\n")) {
            if (s.equals(key)) return false;
            if (!s.isEmpty() && list.size() < 50) list.add(s);
        }
        get(c).edit().putString(KEY_FORWARDED, String.join("\n", list)).commit();
        return true;
    }

    /** Undoes claimForward after a failed send, so the message can be tried again. */
    static synchronized void releaseForward(Context c, String key) {
        List<String> list = new ArrayList<>();
        for (String s : get(c).getString(KEY_FORWARDED, "").split("\n")) if (!s.isEmpty() && !s.equals(key)) list.add(s);
        get(c).edit().putString(KEY_FORWARDED, String.join("\n", list)).commit();
    }

    static String log(Context c) { return get(c).getString(KEY_LOG, ""); }
}
