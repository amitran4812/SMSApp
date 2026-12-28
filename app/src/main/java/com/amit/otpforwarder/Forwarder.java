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

    /**
     * Forwards one incoming message if it matches. Android announces each SMS up to twice (SMS_DELIVER to the
     * default SMS app, then SMS_RECEIVED), and both call this, so one missed or failed attempt is covered by the
     * other. Each message is still forwarded only once. Read/unread state plays no part.
     */
    static void onIncoming(Context c, String from, String body, long sentAt, boolean lastChance) {
        if (!Prefs.enabled(c)) return;
        String target = Prefs.target(c);
        if (target.isEmpty()) return;
        // Never forward something that came from the target itself (avoids loops).
        if (SmsReceiver.sameNumber(from, target)) return;
        if (!matches(from, body, Prefs.senders(c), Prefs.keywords(c))) return;
        String key = sentAt + ":" + (from + "\n" + body).hashCode();
        if (!Prefs.claimForward(c, key)) return; // the other broadcast already forwarded it
        try {
            send(c, target, "[" + from + "] " + body, from);
            Prefs.log(c, "Forwarding from " + from + " to " + target);
        } catch (Exception ex) {
            Prefs.releaseForward(c, key);
            Prefs.log(c, "FAILED from " + from + ": " + ex.getMessage());
            if (lastChance) Notifier.forwardFailed(c, from);
        }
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
