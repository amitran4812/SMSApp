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

    private static final Pattern CREDIT = Pattern.compile(
            "(?i)\\b(credited|received|deposited|refunded|refund of|cashback of|reversed)\\b");
    private static final Pattern DEBIT = Pattern.compile(
            "(?i)\\b(debited|spent|withdrawn|withdrawal|deducted|paid|sent|transferred|purchase|purchased|charged|dr\\.?)\\b");
    private static final Pattern NOT_TXN = Pattern.compile(
            "(?i)(\\boffer|pre-?approved|eligible|apply now|\\bwin\\b|will be (debited|credited)|is due|due (on|date)|"
                    + "reminder|scheduled|request(ed)? (of|for)|requesting|failed|declined|unsuccessful|kindly pay|"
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
        String lower = body.toLowerCase(Locale.ROOT);
        Matcher am = AMOUNT.matcher(body);
        while (am.find()) {
            String before = lower.substring(Math.max(0, am.start() - 14), am.start());
            if (before.matches(".*(bal|balance|limit|lmt)\\W*(is)?\\W*$")) continue;
            t.amountText = am.group(1);
            try { t.amount = Double.parseDouble(am.group(1).replace(",", "")); } catch (NumberFormatException ignored) { }
            break;
        }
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

    /** Newest bank credit/debit messages from the inbox (up to about 1000 checked). */
    static List<Txn> load(Context c) {
        List<Txn> out = new ArrayList<>();
        if (!Sms.canRead(c)) return out;
        String where = "type=1 AND (body LIKE '%credit%' OR body LIKE '%debit%' OR body LIKE '%spent%' OR body LIKE '%withdraw%'"
                + " OR body LIKE '%received%' OR body LIKE '%deposited%' OR body LIKE '%paid%' OR body LIKE '%sent%'"
                + " OR body LIKE '%deducted%' OR body LIKE '%transferred%' OR body LIKE '%refund%' OR body LIKE '%purchase%')";
        try (Cursor cur = c.getContentResolver().query(Sms.SMS, new String[]{"_id", "thread_id", "address", "body", "date"},
                where, null, "date DESC LIMIT 1000")) {
            while (cur != null && cur.moveToNext()) {
                Txn t = parse(cur.getString(2), cur.getString(3));
                if (t == null) continue;
                t.smsId = cur.getLong(0);
                t.threadId = cur.getLong(1);
                t.date = cur.getLong(4);
                out.add(t);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static String money(double v) {
        java.text.NumberFormat f = java.text.NumberFormat.getNumberInstance(new Locale("en", "IN"));
        f.setMaximumFractionDigits(2);
        f.setMinimumFractionDigits(v == Math.floor(v) ? 0 : 2);
        return "₹" + f.format(v);
    }
}
