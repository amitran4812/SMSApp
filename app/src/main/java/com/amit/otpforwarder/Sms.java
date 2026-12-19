package com.amit.otpforwarder;

import android.Manifest;
import android.app.role.RoleManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.Telephony;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reads and writes the phone's shared SMS/MMS database (the one every SMS app uses). */
final class Sms {
    private Sms() {}

    static final Uri CONVERSATIONS = Uri.parse("content://mms-sms/conversations?simple=true");
    static final Uri CANONICAL = Uri.parse("content://mms-sms/canonical-addresses");
    static final Uri SMS = Uri.parse("content://sms");
    static final Uri MMS = Uri.parse("content://mms");

    static boolean isDefault(Context c) {
        if (Build.VERSION.SDK_INT >= 29) {
            RoleManager rm = c.getSystemService(RoleManager.class);
            return rm != null && rm.isRoleHeld(RoleManager.ROLE_SMS);
        }
        return c.getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(c));
    }

    static boolean canRead(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    // ---------------- Conversations ----------------
    static final class Thread {
        long id, date;
        int count, unread;
        String snippet = "";
        List<String> addresses = new ArrayList<>();
        boolean pinned, muted, archived, hasDraft;
        String title;
        boolean isGroup() { return addresses.size() > 1; }
        String key() { return addresses.isEmpty() ? "" + id : addresses.get(0); }
    }

    static Map<Long, String> canonical(Context c) {
        Map<Long, String> m = new HashMap<>();
        try (Cursor cur = c.getContentResolver().query(CANONICAL, new String[]{"_id", "address"}, null, null, null)) {
            while (cur != null && cur.moveToNext()) m.put(cur.getLong(0), cur.getString(1));
        } catch (Exception ignored) { }
        return m;
    }

    static List<Thread> threads(Context c) {
        List<Thread> out = new ArrayList<>();
        if (!canRead(c)) return out;
        Map<Long, String> addr = canonical(c);
        Map<Long, Integer> unread = unreadCounts(c);
        Store st = Store.get(c);
        Set<String> pinned = st.all(Store.PINNED), muted = st.all(Store.MUTED), archived = st.all(Store.ARCHIVED);
        try (Cursor cur = c.getContentResolver().query(CONVERSATIONS,
                new String[]{"_id", "date", "message_count", "recipient_ids", "snippet"}, null, null, "date DESC")) {
            while (cur != null && cur.moveToNext()) {
                Thread t = new Thread();
                t.id = cur.getLong(0);
                t.date = cur.getLong(1);
                t.count = cur.getInt(2);
                if (t.count == 0) continue;
                String ids = cur.getString(3);
                if (ids != null) for (String s : ids.trim().split(" ")) {
                    try { String a = addr.get(Long.parseLong(s)); if (a != null) t.addresses.add(a); } catch (NumberFormatException ignored) { }
                }
                t.snippet = cur.getString(4) == null ? "" : cur.getString(4);
                Integer u = unread.get(t.id);
                t.unread = u == null ? 0 : u;
                String k = "" + t.id;
                t.pinned = pinned.contains(k);
                t.muted = muted.contains(k);
                t.archived = archived.contains(k);
                String d = st.draft(t.id);
                if (!d.isEmpty()) { t.hasDraft = true; t.snippet = d; }
                t.title = Contacts.names(c, t.addresses);
                out.add(t);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static Map<Long, Integer> unreadCounts(Context c) {
        Map<Long, Integer> m = new HashMap<>();
        countUnread(c, SMS, "read=0 AND type=1", m);
        countUnread(c, MMS, "read=0 AND msg_box=1", m);
        return m;
    }

    private static void countUnread(Context c, Uri uri, String where, Map<Long, Integer> m) {
        try (Cursor cur = c.getContentResolver().query(uri, new String[]{"thread_id"}, where, null, null)) {
            while (cur != null && cur.moveToNext()) {
                long t = cur.getLong(0);
                Integer n = m.get(t);
                m.put(t, n == null ? 1 : n + 1);
            }
        } catch (Exception ignored) { }
    }

    static List<String> threadAddresses(Context c, long threadId) {
        Map<Long, String> addr = canonical(c);
        List<String> out = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(CONVERSATIONS, new String[]{"_id", "recipient_ids"},
                null, null, null)) {
            while (cur != null && cur.moveToNext()) {
                if (cur.getLong(0) != threadId) continue;
                String ids = cur.getString(1);
                if (ids != null) for (String s : ids.trim().split(" ")) {
                    try { String a = addr.get(Long.parseLong(s)); if (a != null) out.add(a); } catch (NumberFormatException ignored) { }
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    static long threadIdFor(Context c, List<String> addresses) {
        try {
            if (addresses.size() == 1) return Telephony.Threads.getOrCreateThreadId(c, addresses.get(0));
            return Telephony.Threads.getOrCreateThreadId(c, new java.util.HashSet<>(addresses));
        } catch (Exception e) {
            return -1;
        }
    }

    // ---------------- Messages ----------------
    static final class Msg {
        boolean mms;
        long id, threadId, date;
        int type;          // Telephony.Sms.MESSAGE_TYPE_* (for MMS mapped from msg_box)
        int status = -1;   // delivery status for SMS
        boolean read;
        int subId = -1;
        String address = "", body = "";
        List<Uri> images = new ArrayList<>();
        long schedId;      // > 0 for a scheduled (not yet sent) message
        boolean incoming() { return type == Telephony.Sms.MESSAGE_TYPE_INBOX; }
        String key() { return (mms ? "m" : "s") + id; }
        Uri uri() { return Uri.withAppendedPath(mms ? MMS : SMS, "" + id); }
    }

    static List<Msg> messages(Context c, long threadId, int limit) {
        List<Msg> out = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(SMS,
                new String[]{"_id", "address", "body", "date", "type", "status", "read", "sub_id"},
                "thread_id=?", new String[]{"" + threadId}, "date DESC LIMIT " + limit)) {
            while (cur != null && cur.moveToNext()) {
                Msg m = new Msg();
                m.id = cur.getLong(0);
                m.threadId = threadId;
                m.address = nz(cur.getString(1));
                m.body = nz(cur.getString(2));
                m.date = cur.getLong(3);
                m.type = cur.getInt(4);
                m.status = cur.isNull(5) ? -1 : cur.getInt(5);
                m.read = cur.getInt(6) != 0;
                m.subId = cur.isNull(7) ? -1 : cur.getInt(7);
                out.add(m);
            }
        } catch (Exception e) {
            // Some phones have no sub_id column: retry without it.
            try (Cursor cur = c.getContentResolver().query(SMS,
                    new String[]{"_id", "address", "body", "date", "type", "status", "read"},
                    "thread_id=?", new String[]{"" + threadId}, "date DESC LIMIT " + limit)) {
                while (cur != null && cur.moveToNext()) {
                    Msg m = new Msg();
                    m.id = cur.getLong(0);
                    m.threadId = threadId;
                    m.address = nz(cur.getString(1));
                    m.body = nz(cur.getString(2));
                    m.date = cur.getLong(3);
                    m.type = cur.getInt(4);
                    m.status = cur.isNull(5) ? -1 : cur.getInt(5);
                    m.read = cur.getInt(6) != 0;
                    out.add(m);
                }
            } catch (Exception ignored) { }
        }
        out.addAll(mmsMessages(c, "thread_id=?", new String[]{"" + threadId}, limit));
        Collections.sort(out, (a, b) -> Long.compare(a.date, b.date));
        if (out.size() > limit) out = new ArrayList<>(out.subList(out.size() - limit, out.size()));
        return out;
    }

    static List<Msg> mmsMessages(Context c, String where, String[] args, int limit) {
        List<Msg> out = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(MMS,
                new String[]{"_id", "thread_id", "date", "msg_box", "read", "sub"},
                where, args, "date DESC LIMIT " + limit)) {
            while (cur != null && cur.moveToNext()) {
                Msg m = new Msg();
                m.mms = true;
                m.id = cur.getLong(0);
                m.threadId = cur.getLong(1);
                m.date = cur.getLong(2) * 1000L;
                int box = cur.getInt(3);
                m.type = box == Telephony.Mms.MESSAGE_BOX_INBOX ? Telephony.Sms.MESSAGE_TYPE_INBOX
                        : box == Telephony.Mms.MESSAGE_BOX_OUTBOX ? Telephony.Sms.MESSAGE_TYPE_OUTBOX
                        : box == Telephony.Mms.MESSAGE_BOX_FAILED ? Telephony.Sms.MESSAGE_TYPE_FAILED
                        : Telephony.Sms.MESSAGE_TYPE_SENT;
                m.read = cur.getInt(4) != 0;
                String subject = cur.getString(5);
                loadMmsParts(c, m);
                if (subject != null && !subject.isEmpty() && m.body.isEmpty()) m.body = subject;
                m.address = mmsSender(c, m.id, m.incoming());
                out.add(m);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static void loadMmsParts(Context c, Msg m) {
        StringBuilder sb = new StringBuilder();
        try (Cursor p = c.getContentResolver().query(Uri.parse("content://mms/part"),
                new String[]{"_id", "ct", "text"}, "mid=?", new String[]{"" + m.id}, null)) {
            while (p != null && p.moveToNext()) {
                String ct = nz(p.getString(1)).toLowerCase();
                if (ct.equals("text/plain")) {
                    String t = p.getString(2);
                    if (t != null) { if (sb.length() > 0) sb.append('\n'); sb.append(t); }
                } else if (ct.startsWith("image/")) {
                    m.images.add(Uri.parse("content://mms/part/" + p.getLong(0)));
                }
            }
        } catch (Exception ignored) { }
        m.body = sb.toString();
    }

    private static String mmsSender(Context c, long id, boolean incoming) {
        String type = incoming ? "137" : "151";
        try (Cursor a = c.getContentResolver().query(Uri.parse("content://mms/" + id + "/addr"),
                new String[]{"address"}, "type=?", new String[]{type}, null)) {
            if (a != null && a.moveToFirst()) {
                String s = a.getString(0);
                if (s != null && !s.contains("insert-address-token")) return s;
            }
        } catch (Exception ignored) { }
        return "";
    }

    static Msg smsById(Context c, long id) {
        try (Cursor cur = c.getContentResolver().query(Uri.withAppendedPath(SMS, "" + id),
                new String[]{"_id", "thread_id", "address", "body", "date", "type"}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                Msg m = new Msg();
                m.id = cur.getLong(0);
                m.threadId = cur.getLong(1);
                m.address = nz(cur.getString(2));
                m.body = nz(cur.getString(3));
                m.date = cur.getLong(4);
                m.type = cur.getInt(5);
                return m;
            }
        } catch (Exception ignored) { }
        return null;
    }

    static List<Msg> search(Context c, String q, int limit) {
        List<Msg> out = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(SMS,
                new String[]{"_id", "thread_id", "address", "body", "date", "type"},
                "body LIKE ?", new String[]{"%" + q + "%"}, "date DESC LIMIT " + limit)) {
            while (cur != null && cur.moveToNext()) {
                Msg m = new Msg();
                m.id = cur.getLong(0);
                m.threadId = cur.getLong(1);
                m.address = nz(cur.getString(2));
                m.body = nz(cur.getString(3));
                m.date = cur.getLong(4);
                m.type = cur.getInt(5);
                out.add(m);
            }
        } catch (Exception ignored) { }
        return out;
    }

    // ---------------- Writes (need default SMS app) ----------------
    static Uri insertInbox(Context c, String address, String body, long sentAt, int subId) {
        ContentValues v = new ContentValues();
        v.put("address", address);
        v.put("body", body);
        v.put("date", System.currentTimeMillis());
        v.put("date_sent", sentAt);
        v.put("read", 0);
        v.put("seen", 0);
        v.put("type", Telephony.Sms.MESSAGE_TYPE_INBOX);
        if (subId >= 0) v.put("sub_id", subId);
        try {
            return c.getContentResolver().insert(Telephony.Sms.Inbox.CONTENT_URI, v);
        } catch (Exception e) {
            v.remove("sub_id");
            try { return c.getContentResolver().insert(Telephony.Sms.Inbox.CONTENT_URI, v); } catch (Exception e2) { return null; }
        }
    }

    static long threadOf(Context c, Uri msgUri) {
        if (msgUri == null) return -1;
        try (Cursor cur = c.getContentResolver().query(msgUri, new String[]{"thread_id"}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getLong(0);
        } catch (Exception ignored) { }
        return -1;
    }

    static void markRead(Context c, long threadId) {
        ContentValues v = new ContentValues();
        v.put("read", 1);
        v.put("seen", 1);
        try {
            c.getContentResolver().update(SMS, v, "thread_id=? AND (read=0 OR seen=0)", new String[]{"" + threadId});
            c.getContentResolver().update(MMS, v, "thread_id=? AND (read=0 OR seen=0)", new String[]{"" + threadId});
        } catch (Exception ignored) { }
        Notifier.cancel(c, threadId);
    }

    static void markUnread(Context c, long threadId) {
        // Marks the newest incoming message unread, like other messaging apps do.
        try (Cursor cur = c.getContentResolver().query(SMS, new String[]{"_id"}, "thread_id=? AND type=1",
                new String[]{"" + threadId}, "date DESC LIMIT 1")) {
            if (cur != null && cur.moveToFirst()) {
                ContentValues v = new ContentValues();
                v.put("read", 0);
                c.getContentResolver().update(Uri.withAppendedPath(SMS, "" + cur.getLong(0)), v, null, null);
            }
        } catch (Exception ignored) { }
    }

    static void markAllRead(Context c) {
        ContentValues v = new ContentValues();
        v.put("read", 1);
        v.put("seen", 1);
        try {
            c.getContentResolver().update(SMS, v, "read=0 OR seen=0", null);
            c.getContentResolver().update(MMS, v, "read=0 OR seen=0", null);
        } catch (Exception ignored) { }
        Notifier.cancelAll(c);
    }

    /** Deletes a message you chose to delete, keeping a copy in the bin for 20 days. */
    static boolean trashMessage(Context c, Msg m, List<String> threadAddresses) {
        String addr = m.address;
        if ((addr == null || addr.isEmpty()) && threadAddresses != null && !threadAddresses.isEmpty()) addr = threadAddresses.get(0);
        String body = m.body;
        if (m.mms && !m.images.isEmpty()) body = (body.isEmpty() ? "" : body + "\n") + "[picture]";
        Store.get(c).addTrash(addr, body, m.date, m.type, m.subId, m.mms);
        return deleteMessage(c, m.uri());
    }

    /** Puts a whole chat into the bin, then deletes it from the phone's message store. */
    static void trashThread(Context c, long threadId) {
        List<String> addrs = threadAddresses(c, threadId);
        for (Msg m : messages(c, threadId, 100000)) {
            String addr = m.address.isEmpty() && !addrs.isEmpty() ? addrs.get(0) : m.address;
            String body = m.body;
            if (m.mms && !m.images.isEmpty()) body = (body.isEmpty() ? "" : body + "\n") + "[picture]";
            Store.get(c).addTrash(addr, body, m.date, m.type, m.subId, m.mms);
        }
        deleteThread(c, threadId);
    }

    /** Puts a binned message back as a text message in its chat. Returns false if that failed. */
    static boolean restore(Context c, Store.Trashed t) {
        ContentValues v = new ContentValues();
        v.put("address", t.address);
        v.put("body", t.body);
        v.put("date", t.date);
        int type = t.type;
        if (type != Telephony.Sms.MESSAGE_TYPE_INBOX) type = type == Telephony.Sms.MESSAGE_TYPE_FAILED
                ? Telephony.Sms.MESSAGE_TYPE_FAILED : Telephony.Sms.MESSAGE_TYPE_SENT;
        v.put("type", type);
        v.put("read", 1);
        v.put("seen", 1);
        if (t.subId >= 0) v.put("sub_id", t.subId);
        try {
            Uri u;
            try { u = c.getContentResolver().insert(SMS, v); }
            catch (Exception e) { v.remove("sub_id"); u = c.getContentResolver().insert(SMS, v); }
            if (u == null) return false;
            Store.get(c).removeTrash(t.id);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static void deleteThread(Context c, long threadId) {
        try { c.getContentResolver().delete(Uri.parse("content://mms-sms/conversations/" + threadId), null, null); } catch (Exception ignored) { }
        Store st = Store.get(c);
        for (Store.OtpRow r : st.otps("thread_id=?", new String[]{"" + threadId})) st.untrackOtp(r.smsId);
        st.setDraft(threadId, "");
        Notifier.cancel(c, threadId);
    }

    static boolean deleteMessage(Context c, Uri uri) {
        try { return c.getContentResolver().delete(uri, null, null) > 0; } catch (Exception e) { return false; }
    }

    static String nz(String s) { return s == null ? "" : s; }
}
