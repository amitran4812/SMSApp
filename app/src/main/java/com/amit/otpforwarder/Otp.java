package com.amit.otpforwarder;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recognises one-time-password messages and pulls out the code. */
final class Otp {
    private Otp() {}

    static final long LIFETIME_MS = 24L * 60 * 60 * 1000;

    private static final Pattern KEYWORD = Pattern.compile(
            "(?i)(\\botp\\b|one[\\s-]?time[\\s-]?pass(word|code)?|verification|verify|passcode|pass code"
                    + "|security code|login code|auth(entication)? code|\\bcode\\b|\\bpin\\b|password|\\btan\\b)");
    private static final Pattern NUMBER = Pattern.compile("(?<![0-9A-Za-z])([0-9]{4,8})(?![0-9])");

    static boolean isOtp(String body) { return extract(body) != null; }

    /** Returns the code, or null if this does not look like an OTP message. */
    static String extract(String body) {
        if (body == null || body.length() > 600) return null;
        Matcher k = KEYWORD.matcher(body);
        if (!k.find()) return null;
        String lower = body.toLowerCase(Locale.ROOT);
        String best = null;
        int bestDist = Integer.MAX_VALUE;
        Matcher m = NUMBER.matcher(body);
        while (m.find()) {
            int s = m.start(), e = m.end();
            if (isAmountOrRef(lower, s, e)) continue;
            int dist = distanceToKeyword(body, s);
            if (dist < bestDist) { bestDist = dist; best = m.group(1); }
        }
        return best;
    }

    private static int distanceToKeyword(String body, int pos) {
        Matcher k = KEYWORD.matcher(body);
        int best = Integer.MAX_VALUE;
        while (k.find()) {
            int d = pos >= k.end() ? pos - k.end() : k.start() - pos;
            if (d < best) best = d;
        }
        return best;
    }

    /** Skips amounts (Rs 500.00), masked account/card numbers (XX1234), dates, times and phone numbers. */
    private static boolean isAmountOrRef(String lower, int s, int e) {
        String before = lower.substring(Math.max(0, s - 12), s);
        if (before.matches(".*(rs\\.?|inr|₹|\\$|usd|amt|amount|x|\\*|a/c|ac|acct|card|ending|no\\.?|toll|call|dial|bal|balance)\\s*[:.-]?\\s*$")) return true;
        if (s > 0) {
            char p = lower.charAt(s - 1);
            boolean codePrefix = p == '-' && s > 1 && Character.isLetter(lower.charAt(s - 2)); // "G-123456"
            if (!codePrefix && (p == '/' || p == '.' || p == ',' || p == ':' || p == '-' || p == '+')) return true;
        }
        if (e < lower.length()) {
            char n = lower.charAt(e);
            if ((n == '/' || n == '.' || n == ',' || n == ':' || n == '-') && e + 1 < lower.length()
                    && Character.isDigit(lower.charAt(e + 1))) return true;
        }
        return false;
    }
}
