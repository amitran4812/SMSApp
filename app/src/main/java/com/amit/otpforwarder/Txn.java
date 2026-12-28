package com.amit.otpforwarder;

import android.content.Context;
import android.database.Cursor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Picks bank "credited / debited" SMS out of the inbox and reads the amount, account, party and balance. */
final class Txn {
    boolean credit;
    double amount;
    String amountText = "", account = "", party = "", balance = "", bank = "", body = "", address = "";
    long smsId, threadId, date;
    boolean corrected;
    boolean manual; // typed in by you, not read from an SMS; "bank" then holds how it was paid (Cash, UPI...)

    // ---- your corrections, by SMS id: "credit", "debit" or "ignore" ----
    private static android.content.SharedPreferences fixes(Context c) {
        return c.getSharedPreferences("txn_fixes", Context.MODE_PRIVATE);
    }

    static String fix(Context c, long smsId) { return fixes(c).getString("s" + smsId, ""); }

    static void setFix(Context c, long smsId, String value) {
        if (value == null || value.isEmpty()) fixes(c).edit().remove("s" + smsId).apply();
        else fixes(c).edit().putString("s" + smsId, value).apply();
    }

    // ---- your note and category per transaction ----
    static final String[] CATEGORIES = {"Food", "Shopping", "Bills", "Travel", "Fuel", "Health", "Investment",
            "Salary", "Rent", "Transfer", "Education", "Entertainment", "Other"};

    /** How a manually added transaction was paid. */
    static final String[] MODES = {"Cash", "UPI", "Card", "Bank transfer", "Other"};

    /** Reads an amount typed by hand ("1,250.50"); 0 if it isn't a usable amount. */
    static double typedAmount(String s) {
        try {
            double v = new java.math.BigDecimal(s.replaceAll("[,₹\\s]", ""))
                    .setScale(2, java.math.RoundingMode.HALF_UP).doubleValue();
            return v > 0 && v < 1e10 ? v : 0;
        } catch (NumberFormatException e) { return 0; }
    }

    /** The bank SMS for the same payment, if there is one: same type and amount, within a day. */
    static Txn sameFromSms(List<Txn> all, Txn typed) {
        for (Txn x : all) {
            if (!x.manual && x.credit == typed.credit && Math.abs(x.amount - typed.amount) < 0.005
                    && Math.abs(x.date - typed.date) < 24 * 60 * 60 * 1000L) return x;
        }
        return null;
    }

    private static android.content.SharedPreferences notes(Context c) {
        return c.getSharedPreferences("txn_notes", Context.MODE_PRIVATE);
    }

    static String note(Context c, long smsId) { return notes(c).getString("n" + smsId, ""); }
    static String category(Context c, long smsId) { return notes(c).getString("c" + smsId, ""); }

    static void setNote(Context c, long smsId, String category, String note) {
        android.content.SharedPreferences.Editor e = notes(c).edit();
        if (note == null || note.trim().isEmpty()) e.remove("n" + smsId); else e.putString("n" + smsId, note.trim());
        if (category == null || category.isEmpty()) e.remove("c" + smsId); else e.putString("c" + smsId, category);
        e.apply();
    }

    String note = "", category = "";

    /** First rupee amount that isn't a balance or limit; 0 if none. */
    static double firstAmount(String body, StringBuilder text) {
        String lower = body.toLowerCase(Locale.ROOT);
        Matcher am = AMOUNT.matcher(body);
        while (am.find()) {
            String before = lower.substring(Math.max(0, am.start() - 14), am.start());
            if (before.matches(".*(bal|balance|limit|lmt)\\W*(is)?\\W*$")) continue;
            try {
                double v = Double.parseDouble(am.group(1).replace(",", ""));
                if (text != null) text.append(am.group(1));
                return v;
            } catch (NumberFormatException ignored) { }
        }
        return 0;
    }

    private static final Pattern CREDIT = Pattern.compile(
            "(?i)\\b(credited|received|deposited|refunded|refund of|cashback of|reversed|cr\\.?)(?![a-z])");
    private static final Pattern DEBIT = Pattern.compile(
            "(?i)\\b(debited|spent|withdrawn|withdrawal|deducted|paid|sent|transferred|purchase|purchased|charged|used|dr\\.?)(?![a-z])");
    private static final Pattern NOT_TXN = Pattern.compile(
            "(?i)(\\boffer|pre-?approved|eligible|apply now|\\bwin\\b|will be (debited|credited)|is due|due (on|date)|"
                    + "reminder|scheduled|request(ed)? (of|for)|requesting|failed|declined|unsuccessful|kindly pay|mandate (is )?(created|registered|set ?up)|"
                    + "has been (registered|created)|will be auto|upcoming|"
                    + "limit of|up ?to rs|upto)");
    private static final Pattern AMOUNT = Pattern.compile(
            "(?i)(?:rs\\.?|inr|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)");
    private static final Pattern BALANCE = Pattern.compile(
            "(?i)(?:avl|avbl|available|clear|total)?\\.?\\s*bal(?:ance)?\\s*(?:is|:|-)?\\s*(?:rs\\.?|inr|₹)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)");
    private static final Pattern ACCOUNT = Pattern.compile(
            "(?i)(?:a/c|ac|acct|account|card)\\s*(?:no\\.?|number|ending(?: with)?)?\\s*[:.-]?\\s*([x*]*\\d{3,6})|ending\\s*(?:with\\s*)?(\\d{4})");
    private static final Pattern VPA = Pattern.compile("([A-Za-z0-9._-]{3,}@[A-Za-z]{2,})");
    private static final Pattern PARTY = Pattern.compile(
            "(?i)\\b(?:at|to|towards|from|by|info:?|trf to|transfer to)\\s+([A-Za-z][A-Za-z0-9&._ '-]{2,40}?)"
                    + "(?=\\s+(?:on|ref|via|upi|avl|avbl|bal|using|thru|through|for|txn|dated|is|has|a/c|ac)\\b|[.,;(]|$)");

    /** Returns null when the message is not a completed credit/debit. */
    static Txn parse(String sender, String body) {
        if (body == null || sender == null) return null;
        if (!sender.matches(".*[A-Za-z].*")) return null;          // banks send from IDs like AX-HDFCBK, not phone numbers
        if (Otp.extract(body) != null && body.toLowerCase(Locale.ROOT).contains("otp")) return null;
        if (NOT_TXN.matcher(body).find()) return null;
        Matcher cm = CREDIT.matcher(body), dm = DEBIT.matcher(body);
        int ci = cm.find() ? cm.start() : Integer.MAX_VALUE;
        int di = dm.find() ? dm.start() : Integer.MAX_VALUE;
        if (ci == Integer.MAX_VALUE && di == Integer.MAX_VALUE) return null;

        Txn t = new Txn();
        t.credit = ci < di;
        StringBuilder txt = new StringBuilder();
        t.amount = firstAmount(body, txt);
        t.amountText = txt.toString();
        if (t.amount <= 0) return null;

        Matcher bm = BALANCE.matcher(body);
        if (bm.find()) t.balance = bm.group(1);
        Matcher acm = ACCOUNT.matcher(body);
        if (acm.find()) {
            String a = acm.group(1) != null ? acm.group(1) : acm.group(2);
            t.account = "••" + a.replaceAll("[^0-9]", "");
        }
        Matcher vm = VPA.matcher(body);
        if (vm.find()) t.party = vm.group(1);
        else {
            Matcher pm = PARTY.matcher(body);
            int from = 0;
            while (from < body.length() && pm.find(from)) {
                from = pm.start() + 1;
                String p = pm.group(1).trim().replaceFirst("(?i)^(neft|imps|rtgs|upi)\\s+(from|to)\\s+", "");
                String pl = p.toLowerCase(Locale.ROOT);
                if (pl.startsWith("your") || pl.startsWith("a/c") || pl.startsWith("ac ") || pl.startsWith("acct")
                        || pl.startsWith("account") || pl.startsWith("card") || pl.startsWith("rs") || pl.startsWith("inr")) continue;
                t.party = p;
                break;
            }
        }
        t.bank = ForwardSettingsActivity.core(sender);
        t.body = body;
        t.address = sender;
        return t;
    }

    /** Bank messages plus the transactions you added yourself, newest first. */
    static List<Txn> load(Context c) {
        List<Txn> out = fromSms(c);
        out.addAll(Store.get(c).manualTxns());
        java.util.Collections.sort(out, (a, b) -> Long.compare(b.date, a.date));
        return out;
    }

    /** Newest bank credit/debit messages from the inbox (up to about 1000 checked). */
    private static List<Txn> fromSms(Context c) {
        List<Txn> out = new ArrayList<>();
        if (!Sms.canRead(c)) return out;
        String where = "type=1 AND (body LIKE '%credit%' OR body LIKE '%debit%' OR body LIKE '%spent%' OR body LIKE '%withdraw%'"
                + " OR body LIKE '%received%' OR body LIKE '%deposited%' OR body LIKE '%paid%' OR body LIKE '%sent%'"
                + " OR body LIKE '%deducted%' OR body LIKE '%transferred%' OR body LIKE '%refund%' OR body LIKE '%purchase%')";
        try (Cursor cur = c.getContentResolver().query(Sms.SMS, new String[]{"_id", "thread_id", "address", "body", "date"},
                where, null, "date DESC LIMIT 1000")) {
            java.util.Set<Long> seen = new java.util.HashSet<>();
            while (cur != null && cur.moveToNext()) {
                seen.add(cur.getLong(0));
                Txn t = withFix(c, cur.getLong(0), cur.getString(2), cur.getString(3));
                if (t == null) continue;
                t.smsId = cur.getLong(0);
                t.note = note(c, t.smsId);
                t.category = category(c, t.smsId);
                t.threadId = cur.getLong(1);
                t.date = cur.getLong(4);
                out.add(t);
            }
            // Messages you marked as a transaction that the keyword search above didn't pick up.
            for (String k : fixes(c).getAll().keySet()) {
                long id;
                try { id = Long.parseLong(k.substring(1)); } catch (Exception e) { continue; }
                if (seen.contains(id)) continue;
                try (Cursor one = c.getContentResolver().query(Sms.SMS, new String[]{"_id", "thread_id", "address", "body", "date"},
                        "_id=?", new String[]{"" + id}, null)) {
                    if (one == null || !one.moveToFirst()) continue;
                    Txn t = withFix(c, id, one.getString(2), one.getString(3));
                    if (t == null) continue;
                    t.smsId = id;
                    t.note = note(c, id);
                    t.category = category(c, id);
                    t.threadId = one.getLong(1);
                    t.date = one.getLong(4);
                    out.add(t);
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    /** parse() plus your correction for this message, if any. */
    static Txn withFix(Context c, long smsId, String sender, String body) {
        String f = fix(c, smsId);
        if (f.equals("ignore")) return null;
        Txn t = parse(sender, body);
        if (f.isEmpty()) return t;
        if (t == null) {
            if (body == null) return null;
            StringBuilder txt = new StringBuilder();
            double amt = firstAmount(body, txt);
            if (amt <= 0) return null;
            t = new Txn();
            t.amount = amt;
            t.amountText = txt.toString();
            t.bank = sender == null ? "" : ForwardSettingsActivity.core(sender);
            t.body = body;
            t.address = sender == null ? "" : sender;
            Matcher bm = BALANCE.matcher(body);
            if (bm.find()) t.balance = bm.group(1);
        }
        t.credit = f.equals("credit");
        t.corrected = true;
        return t;
    }

    static String money(double v) {
        java.text.NumberFormat f = java.text.NumberFormat.getNumberInstance(new Locale("en", "IN"));
        f.setMaximumFractionDigits(2);
        f.setMinimumFractionDigits(v == Math.floor(v) ? 0 : 2);
        return "₹" + f.format(v);
    }
}
