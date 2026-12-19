package com.amit.otpforwarder;

import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Sends text messages (SMS) and picture/group messages (MMS), and records them in the message database. */
final class Sender {
    private Sender() {}

    static SmsManager manager(Context c, int subId) {
        if (subId >= 0) {
            if (Build.VERSION.SDK_INT >= 31) return c.getSystemService(SmsManager.class).createForSubscriptionId(subId);
            return SmsManager.getSmsManagerForSubscriptionId(subId);
        }
        return Build.VERSION.SDK_INT >= 31 ? c.getSystemService(SmsManager.class) : SmsManager.getDefault();
    }

    /** Active SIMs, or an empty list if there is only one / the permission is missing. */
    static List<SubscriptionInfo> sims(Context c) {
        try {
            SubscriptionManager sm = c.getSystemService(SubscriptionManager.class);
            List<SubscriptionInfo> l = sm.getActiveSubscriptionInfoList();
            if (l != null) return l;
        } catch (SecurityException ignored) { }
        return Collections.emptyList();
    }

    static String simLabel(Context c, int subId) {
        for (SubscriptionInfo s : sims(c)) {
            if (s.getSubscriptionId() == subId) return "SIM " + (s.getSimSlotIndex() + 1);
        }
        return "";
    }

    // ---------------- SIM choice ----------------
    /** Settings value: -1 = ask every time, otherwise the subscription id of the chosen SIM. */
    static int simSetting(Context c) { return Prefs.get(c).getInt("send_sim", -1); }

    static void setSimSetting(Context c, int subId) { Prefs.get(c).edit().putInt("send_sim", subId).apply(); }

    static boolean dualSim(Context c) { return sims(c).size() > 1; }

    static boolean simExists(Context c, int subId) {
        for (SubscriptionInfo s : sims(c)) if (s.getSubscriptionId() == subId) return true;
        return false;
    }

    /** SIM fixed in Settings, or -1 when the user wants to be asked (or the SIM was removed). */
    static int fixedSim(Context c) {
        int s = simSetting(c);
        return s >= 0 && simExists(c, s) ? s : -1;
    }

    static String simName(SubscriptionInfo s) {
        CharSequence n = s.getDisplayName();
        return "SIM " + (s.getSimSlotIndex() + 1) + (n == null || n.length() == 0 ? "" : " · " + n);
    }

    static String simDescription(Context c, int subId) {
        for (SubscriptionInfo s : sims(c)) if (s.getSubscriptionId() == subId) return simName(s);
        return "Phone's default SIM";
    }

    /** SIM used last time you sent in this chat, or -1. */
    static int lastSubInThread(Context c, long threadId) {
        try (android.database.Cursor cur = c.getContentResolver().query(Sms.SMS, new String[]{"sub_id"},
                "thread_id=? AND type=2", new String[]{"" + threadId}, "date DESC LIMIT 1")) {
            if (cur != null && cur.moveToFirst() && !cur.isNull(0)) {
                int s = cur.getInt(0);
                if (simExists(c, s)) return s;
            }
        } catch (Exception ignored) { }
        return -1;
    }

    /**
     * For sends where nobody can be asked (notification reply, call reply, scheduled, forwarding):
     * the SIM from Settings, else the one last used in this chat, else the phone's default, else SIM 1.
     */
    static int resolveSim(Context c, int requested, long threadId) {
        if (requested >= 0 && simExists(c, requested)) return requested;
        List<SubscriptionInfo> sims = sims(c);
        if (sims.size() <= 1) return -1;
        int f = fixedSim(c);
        if (f >= 0) return f;
        if (threadId >= 0) { int l = lastSubInThread(c, threadId); if (l >= 0) return l; }
        int d = SmsManager.getDefaultSmsSubscriptionId();
        if (d >= 0 && simExists(c, d)) return d;
        return sims.get(0).getSubscriptionId();
    }

    static boolean deliveryReports(Context c) { return Prefs.get(c).getBoolean("delivery_reports", true); }

    /** Sends to one or more recipients. Several recipients go as one group MMS, like other messaging apps. */
    static void send(Context c, List<String> to, String body, int subId) {
        if (to.size() > 1) {
            Mms.send(c, to, body, null, subId);
        } else {
            sendSms(c, to.get(0), body, subId);
        }
    }

    static Uri sendSms(Context c, String address, String body, int subId) {
        subId = resolveSim(c, subId, -1);
        ContentValues v = new ContentValues();
        v.put("address", address);
        v.put("body", body);
        v.put("date", System.currentTimeMillis());
        v.put("read", 1);
        v.put("seen", 1);
        v.put("type", Telephony.Sms.MESSAGE_TYPE_OUTBOX);
        if (deliveryReports(c)) v.put("status", Telephony.Sms.STATUS_PENDING);
        if (subId >= 0) v.put("sub_id", subId);
        Uri uri = null;
        try {
            uri = c.getContentResolver().insert(Telephony.Sms.Outbox.CONTENT_URI, v);
        } catch (Exception e) {
            v.remove("sub_id");
            try { uri = c.getContentResolver().insert(Telephony.Sms.Outbox.CONTENT_URI, v); } catch (Exception ignored) { }
        }
        transmit(c, uri, address, body, subId);
        return uri;
    }

    static void transmit(Context c, Uri uri, String address, String body, int subId) {
        try {
            SmsManager sm = manager(c, subId);
            ArrayList<String> parts = sm.divideMessage(body);
            ArrayList<PendingIntent> sent = new ArrayList<>();
            ArrayList<PendingIntent> delivered = deliveryReports(c) ? new ArrayList<>() : null;
            for (int i = 0; i < parts.size(); i++) {
                sent.add(statusIntent(c, StatusReceiver.ACTION_SENT, uri, i, parts.size()));
                if (delivered != null) delivered.add(statusIntent(c, StatusReceiver.ACTION_DELIVERED, uri, i, parts.size()));
            }
            sm.sendMultipartTextMessage(address, null, parts, sent, delivered);
        } catch (Exception e) {
            if (uri != null) setType(c, uri, Telephony.Sms.MESSAGE_TYPE_FAILED);
            Notifier.failed(c, address);
        }
    }

    private static int reqCode = (int) (System.currentTimeMillis() & 0xFFFFFF);

    private static synchronized PendingIntent statusIntent(Context c, String action, Uri uri, int part, int total) {
        Intent i = new Intent(c, StatusReceiver.class).setAction(action)
                .putExtra(StatusReceiver.EXTRA_URI, uri == null ? null : uri.toString())
                .putExtra(StatusReceiver.EXTRA_PART, part)
                .putExtra(StatusReceiver.EXTRA_TOTAL, total);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        return PendingIntent.getBroadcast(c, reqCode++, i, flags);
    }

    static void setType(Context c, Uri uri, int type) {
        ContentValues v = new ContentValues();
        v.put("type", type);
        try { c.getContentResolver().update(uri, v, null, null); } catch (Exception ignored) { }
    }

    /** Re-sends a failed SMS from the same row. */
    static void retry(Context c, Sms.Msg m) {
        if (m.mms) {
            Sms.deleteMessage(c, m.uri());
            List<String> to = Sms.threadAddresses(c, m.threadId);
            if (!to.isEmpty()) Mms.send(c, to, m.body, null, m.subId);
            return;
        }
        ContentValues v = new ContentValues();
        v.put("type", Telephony.Sms.MESSAGE_TYPE_OUTBOX);
        v.put("date", System.currentTimeMillis());
        try { c.getContentResolver().update(m.uri(), v, null, null); } catch (Exception ignored) { }
        transmit(c, m.uri(), m.address, m.body, resolveSim(c, m.subId, m.threadId));
    }
}
