package com.amit.otpforwarder;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** App-private data: tracked OTPs, scheduled messages, starred messages, and per-chat flags. */
final class Store extends SQLiteOpenHelper {
    private static Store instance;

    static synchronized Store get(Context c) {
        if (instance == null) instance = new Store(c.getApplicationContext());
        return instance;
    }

    private final Context ctx;

    private Store(Context c) {
        super(c, "app.db", null, 3);
        ctx = c;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE otp (sms_id INTEGER PRIMARY KEY, thread_id INTEGER, address TEXT, body TEXT, code TEXT, ts INTEGER)");
        db.execSQL("CREATE TABLE sched (id INTEGER PRIMARY KEY AUTOINCREMENT, thread_id INTEGER, addresses TEXT, body TEXT, sub_id INTEGER, at INTEGER)");
        db.execSQL("CREATE TABLE star (msg_key TEXT PRIMARY KEY, thread_id INTEGER, address TEXT, body TEXT, ts INTEGER)");
        db.execSQL("CREATE TABLE IF NOT EXISTS trash (id INTEGER PRIMARY KEY AUTOINCREMENT, address TEXT, body TEXT, date INTEGER, type INTEGER, sub_id INTEGER, mms INTEGER, deleted_at INTEGER)");
        db.execSQL(CREATE_TXN_MANUAL);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int o, int n) {
        if (o < 2) db.execSQL("CREATE TABLE IF NOT EXISTS trash (id INTEGER PRIMARY KEY AUTOINCREMENT, address TEXT, body TEXT, date INTEGER, type INTEGER, sub_id INTEGER, mms INTEGER, deleted_at INTEGER)");
        if (o < 3) db.execSQL(CREATE_TXN_MANUAL);
    }

    // ---------- Transactions you typed in yourself (cash or offline payments with no bank SMS) ----------
    private static final String CREATE_TXN_MANUAL = "CREATE TABLE IF NOT EXISTS txn_manual (id INTEGER PRIMARY KEY AUTOINCREMENT, credit INTEGER, amount REAL, party TEXT, mode TEXT, date INTEGER, category TEXT, note TEXT)";

    /** Manual entries carry a negative smsId (minus their row id), so they never clash with a real SMS. */
    List<Txn> manualTxns() {
        List<Txn> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("txn_manual", null, null, null, null, null, "date DESC")) {
            while (c.moveToNext()) {
                Txn t = new Txn();
                t.manual = true;
                t.smsId = -c.getLong(c.getColumnIndexOrThrow("id"));
                t.credit = c.getInt(c.getColumnIndexOrThrow("credit")) != 0;
                t.amount = c.getDouble(c.getColumnIndexOrThrow("amount"));
                t.amountText = java.math.BigDecimal.valueOf(t.amount).stripTrailingZeros().toPlainString();
                t.party = c.getString(c.getColumnIndexOrThrow("party"));
                t.bank = c.getString(c.getColumnIndexOrThrow("mode"));
                t.date = c.getLong(c.getColumnIndexOrThrow("date"));
                t.category = c.getString(c.getColumnIndexOrThrow("category"));
                t.note = c.getString(c.getColumnIndexOrThrow("note"));
                out.add(t);
            }
        }
        return out;
    }

    /** Adds a manual entry (smsId 0) or replaces the one with the same smsId. */
    void saveManualTxn(Txn t) {
        ContentValues v = new ContentValues();
        if (t.smsId != 0) v.put("id", -t.smsId);
        v.put("credit", t.credit ? 1 : 0);
        v.put("amount", t.amount);
        v.put("party", t.party);
        v.put("mode", t.bank);
        v.put("date", t.date);
        v.put("category", t.category);
        v.put("note", t.note);
        getWritableDatabase().insertWithOnConflict("txn_manual", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    void deleteManualTxn(long smsId) { getWritableDatabase().delete("txn_manual", "id=?", new String[]{"" + -smsId}); }

    // ---------- Deleted messages bin (kept 20 days) ----------
    static final long TRASH_DAYS = 20;
    static final long TRASH_MS = TRASH_DAYS * 24L * 60 * 60 * 1000;

    static final class Trashed {
        long id, date, deletedAt;
        int type, subId;
        boolean mms;
        String address, body;
    }

    void addTrash(String address, String body, long date, int type, int subId, boolean mms) {
        ContentValues v = new ContentValues();
        v.put("address", address);
        v.put("body", body);
        v.put("date", date);
        v.put("type", type);
        v.put("sub_id", subId);
        v.put("mms", mms ? 1 : 0);
        v.put("deleted_at", System.currentTimeMillis());
        getWritableDatabase().insert("trash", null, v);
    }

    List<Trashed> trash() {
        List<Trashed> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("trash", null, null, null, null, null, "deleted_at DESC, date DESC")) {
            while (c.moveToNext()) {
                Trashed t = new Trashed();
                t.id = c.getLong(c.getColumnIndexOrThrow("id"));
                t.address = c.getString(c.getColumnIndexOrThrow("address"));
                t.body = c.getString(c.getColumnIndexOrThrow("body"));
                t.date = c.getLong(c.getColumnIndexOrThrow("date"));
                t.type = c.getInt(c.getColumnIndexOrThrow("type"));
                t.subId = c.getInt(c.getColumnIndexOrThrow("sub_id"));
                t.mms = c.getInt(c.getColumnIndexOrThrow("mms")) != 0;
                t.deletedAt = c.getLong(c.getColumnIndexOrThrow("deleted_at"));
                out.add(t);
            }
        }
        return out;
    }

    void removeTrash(long id) { getWritableDatabase().delete("trash", "id=?", new String[]{"" + id}); }

    void emptyTrash() { getWritableDatabase().delete("trash", null, null); }

    int purgeTrash() {
        return getWritableDatabase().delete("trash", "deleted_at<?", new String[]{"" + (System.currentTimeMillis() - TRASH_MS)});
    }

    // ---------- OTPs ----------
    static final class OtpRow {
        long smsId, threadId, ts;
        String address, body, code;
    }

    void trackOtp(long smsId, long threadId, String address, String body, String code, long ts) {
        ContentValues v = new ContentValues();
        v.put("sms_id", smsId);
        v.put("thread_id", threadId);
        v.put("address", address);
        v.put("body", body);
        v.put("code", code);
        v.put("ts", ts);
        getWritableDatabase().insertWithOnConflict("otp", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    void untrackOtp(long smsId) { getWritableDatabase().delete("otp", "sms_id=?", new String[]{"" + smsId}); }

    List<OtpRow> otps(String where, String[] args) {
        List<OtpRow> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("otp", null, where, args, null, null, "ts DESC")) {
            while (c.moveToNext()) {
                OtpRow r = new OtpRow();
                r.smsId = c.getLong(c.getColumnIndexOrThrow("sms_id"));
                r.threadId = c.getLong(c.getColumnIndexOrThrow("thread_id"));
                r.address = c.getString(c.getColumnIndexOrThrow("address"));
                r.body = c.getString(c.getColumnIndexOrThrow("body"));
                r.code = c.getString(c.getColumnIndexOrThrow("code"));
                r.ts = c.getLong(c.getColumnIndexOrThrow("ts"));
                out.add(r);
            }
        }
        return out;
    }

    Set<Long> otpSmsIds() {
        Set<Long> s = new HashSet<>();
        try (Cursor c = getReadableDatabase().query("otp", new String[]{"sms_id"}, null, null, null, null, null)) {
            while (c.moveToNext()) s.add(c.getLong(0));
        }
        return s;
    }

    int otpCountInThread(long threadId) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM otp WHERE thread_id=?", new String[]{"" + threadId})) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    // ---------- Scheduled ----------
    static final class Sched {
        long id, threadId, at;
        int subId;
        String addresses, body;
    }

    long schedule(long threadId, String addresses, String body, int subId, long at) {
        ContentValues v = new ContentValues();
        v.put("thread_id", threadId);
        v.put("addresses", addresses);
        v.put("body", body);
        v.put("sub_id", subId);
        v.put("at", at);
        return getWritableDatabase().insert("sched", null, v);
    }

    void unschedule(long id) { getWritableDatabase().delete("sched", "id=?", new String[]{"" + id}); }

    List<Sched> scheduled(String where, String[] args) {
        List<Sched> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("sched", null, where, args, null, null, "at ASC")) {
            while (c.moveToNext()) {
                Sched s = new Sched();
                s.id = c.getLong(0);
                s.threadId = c.getLong(1);
                s.addresses = c.getString(2);
                s.body = c.getString(3);
                s.subId = c.getInt(4);
                s.at = c.getLong(5);
                out.add(s);
            }
        }
        return out;
    }

    // ---------- Stars ----------
    boolean starred(String key) {
        try (Cursor c = getReadableDatabase().query("star", new String[]{"msg_key"}, "msg_key=?", new String[]{key}, null, null, null)) {
            return c.moveToFirst();
        }
    }

    Set<String> starKeys() {
        Set<String> s = new HashSet<>();
        try (Cursor c = getReadableDatabase().query("star", new String[]{"msg_key"}, null, null, null, null, null)) {
            while (c.moveToNext()) s.add(c.getString(0));
        }
        return s;
    }

    void setStar(String key, boolean on, long threadId, String address, String body, long ts) {
        if (!on) { getWritableDatabase().delete("star", "msg_key=?", new String[]{key}); return; }
        ContentValues v = new ContentValues();
        v.put("msg_key", key);
        v.put("thread_id", threadId);
        v.put("address", address);
        v.put("body", body);
        v.put("ts", ts);
        getWritableDatabase().insertWithOnConflict("star", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    Cursor stars() { return getReadableDatabase().query("star", null, null, null, null, null, "ts DESC"); }

    // ---------- Per-chat flags (pinned, archived, muted) and drafts ----------
    private SharedPreferences flags() { return ctx.getSharedPreferences("chat_flags", Context.MODE_PRIVATE); }

    boolean has(String flag, long threadId) { return flags().getStringSet(flag, new HashSet<>()).contains("" + threadId); }

    void set(String flag, long threadId, boolean on) {
        Set<String> s = new HashSet<>(flags().getStringSet(flag, new HashSet<>()));
        if (on) s.add("" + threadId); else s.remove("" + threadId);
        flags().edit().putStringSet(flag, s).apply();
    }

    Set<String> all(String flag) { return new HashSet<>(flags().getStringSet(flag, new HashSet<>())); }

    String draft(long threadId) { return flags().getString("draft_" + threadId, ""); }

    void setDraft(long threadId, String text) {
        if (text == null || text.trim().isEmpty()) flags().edit().remove("draft_" + threadId).apply();
        else flags().edit().putString("draft_" + threadId, text).apply();
    }

    static final String PINNED = "pinned", ARCHIVED = "archived", MUTED = "muted", SPAM = "spam", NOT_SPAM = "not_spam";

    // ---------- Quick replies ----------
    static final String DEFAULT_TEMPLATES = "I'll call you back\nOn my way\nCan't talk now, text me\nOkay 👍\nThanks!\nRunning late, be there soon";

    java.util.List<String> templates() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String s : flags().getString("templates", DEFAULT_TEMPLATES).split("\n")) if (!s.trim().isEmpty()) out.add(s.trim());
        return out;
    }

    void setTemplates(java.util.List<String> t) { flags().edit().putString("templates", android.text.TextUtils.join("\n", t)).apply(); }
}
