package com.amit.otpforwarder;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Looks up contact names for phone numbers, with a small in-memory cache. */
final class Contacts {
    private Contacts() {}

    private static final Map<String, String[]> CACHE = new HashMap<>();

    static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    static synchronized void clearCache() { CACHE.clear(); }

    /** Returns {displayName or null, contactLookupUri or null}. */
    static synchronized String[] lookup(Context c, String number) {
        if (number == null || number.isEmpty()) return new String[]{null, null};
        String[] hit = CACHE.get(number);
        if (hit != null) return hit;
        String[] res = {null, null};
        if (allowed(c) && hasDigits(number)) {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
            try (Cursor cur = c.getContentResolver().query(uri, new String[]{
                    ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.LOOKUP_KEY,
                    ContactsContract.PhoneLookup._ID}, null, null, null)) {
                if (cur != null && cur.moveToFirst()) {
                    res[0] = cur.getString(0);
                    res[1] = ContactsContract.Contacts.getLookupUri(cur.getLong(2), cur.getString(1)).toString();
                }
            } catch (Exception ignored) { }
        }
        CACHE.put(number, res);
        return res;
    }

    private static boolean hasDigits(String s) {
        int d = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isDigit(s.charAt(i))) d++;
        return d >= 3;
    }

    static String name(Context c, String number) {
        String n = lookup(c, number)[0];
        return n != null ? n : (number == null || number.isEmpty() ? "Unknown" : number);
    }

    static String names(Context c, List<String> numbers) {
        if (numbers.isEmpty()) return "Unknown";
        StringBuilder sb = new StringBuilder();
        for (String n : numbers) {
            if (sb.length() > 0) sb.append(", ");
            String nm = name(c, n);
            if (numbers.size() > 1 && lookup(c, n)[0] != null) nm = nm.split(" ")[0];
            sb.append(nm);
        }
        return sb.toString();
    }

    /** Last 10 digits for comparing numbers written in different formats. */
    static String key(String number) {
        if (number == null) return "";
        String d = number.replaceAll("[^0-9]", "");
        if (d.length() < 7) return number.trim().toUpperCase();
        return d.length() > 10 ? d.substring(d.length() - 10) : d;
    }
}
