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
        Map<String, Long> sentAt = new LinkedHashMap<>();
        for (SmsMessage m : msgs) {
            if (m == null) continue;
            String from = m.getDisplayOriginatingAddress();
            if (from == null) from = "";
            StringBuilder sb = bySender.get(from);
            if (sb == null) { sb = new StringBuilder(); bySender.put(from, sb); sentAt.put(from, m.getTimestampMillis()); }
            String body = m.getDisplayMessageBody();
            if (body != null) sb.append(body);
        }

        for (Map.Entry<String, StringBuilder> e : bySender.entrySet()) {
            Prefs.rememberSender(context, e.getKey());
            Forwarder.onIncoming(context, e.getKey(), e.getValue().toString(), sentAt.get(e.getKey()), true);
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
