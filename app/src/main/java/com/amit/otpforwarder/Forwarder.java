package com.amit.otpforwarder;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.telephony.SmsManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Decides whether an SMS matches the rules and sends a copy to the target number. */
final class Forwarder {
    private Forwarder() {}

    /** A message matches when its sender (or text) contains one of the sender filters,
     *  and, if keywords are set, the text contains at least one keyword. */
    static boolean matches(String sender, String body, String senderFilters, String keywordFilters) {
        String s = sender == null ? "" : sender.toUpperCase(Locale.ROOT);
        String b = body == null ? "" : body.toUpperCase(Locale.ROOT);
        List<String> senders = Prefs.tokens(senderFilters);
        List<String> keywords = Prefs.tokens(keywordFilters);
        if (senders.isEmpty()) return false;

        boolean senderOk = false;
        for (String f : senders) {
            if (s.contains(f) || b.contains(f)) { senderOk = true; break; }
        }
        if (!senderOk) return false;
        if (keywords.isEmpty()) return true;
        for (String k : keywords) {
            if (b.contains(k)) return true;
        }
        return false;
    }

    static void send(Context c, String target, String text, String label) {
        // Forwarding happens on its own, so it can't ask: it uses the SIM chosen in Auto-forward settings.
        int fs = Prefs.get(c).getInt("forward_sim", -1);
        SmsManager sms = Sender.manager(c, Sender.resolveSim(c, Sender.simExists(c, fs) ? fs : -1, -1));
        ArrayList<String> parts = sms.divideMessage(text);
        ArrayList<PendingIntent> sentIntents = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            Intent i2 = new Intent(c, SentReceiver.class)
                    .putExtra(SentReceiver.EXTRA_LABEL, label)
                    .putExtra(SentReceiver.EXTRA_PART, i);
            sentIntents.add(PendingIntent.getBroadcast(c, (int) System.nanoTime() + i, i2,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }
        sms.sendMultipartTextMessage(target, null, parts, sentIntents, null);
    }
}
