package com.amit.otpforwarder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;

import java.util.LinkedHashMap;
import java.util.Map;

/** Runs on every incoming SMS. Your normal SMS app still gets the message; this only sends a copy. */
public class SmsReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) return;
        SmsMessage[] msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (msgs == null) return;

        // Long SMS arrive in several parts: join them per sender.
        Map<String, StringBuilder> bySender = new LinkedHashMap<>();
        for (SmsMessage m : msgs) {
            if (m == null) continue;
            String from = m.getDisplayOriginatingAddress();
            if (from == null) from = "";
            StringBuilder sb = bySender.get(from);
            if (sb == null) { sb = new StringBuilder(); bySender.put(from, sb); }
            String body = m.getDisplayMessageBody();
            if (body != null) sb.append(body);
        }

        for (String from : bySender.keySet()) Prefs.rememberSender(context, from);
        if (!Prefs.enabled(context)) return;
        String target = Prefs.target(context);
        if (target.isEmpty()) return;

        String senders = Prefs.senders(context);
        String keywords = Prefs.keywords(context);
        for (Map.Entry<String, StringBuilder> e : bySender.entrySet()) {
            String from = e.getKey();
            String body = e.getValue().toString();
            // Never forward something that came from the target itself (avoids loops).
            if (sameNumber(from, target)) continue;
            if (!Forwarder.matches(from, body, senders, keywords)) continue;
            try {
                Forwarder.send(context, target, "[" + from + "] " + body, from);
                Prefs.log(context, "Forwarding from " + from + " to " + target);
            } catch (Exception ex) {
                Prefs.log(context, "FAILED from " + from + ": " + ex.getMessage());
            }
        }
    }

    static boolean sameNumber(String a, String b) {
        String da = a.replaceAll("[^0-9]", "");
        String db = b.replaceAll("[^0-9]", "");
        if (da.length() < 7 || db.length() < 7) return false;
        int n = Math.min(10, Math.min(da.length(), db.length()));
        return da.endsWith(db.substring(db.length() - n)) || db.endsWith(da.substring(da.length() - n));
    }
}
