package com.amit.otpforwarder;

import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsMessage;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Every incoming SMS arrives here once this is the default SMS app. It is saved to the phone's
 * message database, sorted into Conversations or OTP, and a notification is shown.
 * Auto-forwarding is tried here first, before anything else, and again by SmsReceiver, which also covers
 * the case where this is not the default app. Forwarder makes sure each message is sent only once.
 */
public class SmsDeliverReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_DELIVER_ACTION.equals(intent.getAction())) return;
        SmsMessage[] msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (msgs == null || msgs.length == 0) return;
        int sub = intent.getIntExtra("subscription", intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1));

        Map<String, StringBuilder> bySender = new LinkedHashMap<>();
        Map<String, Long> sentAt = new LinkedHashMap<>();
        for (SmsMessage m : msgs) {
            if (m == null) continue;
            String from = Sms.nz(m.getDisplayOriginatingAddress());
            StringBuilder sb = bySender.get(from);
            if (sb == null) { sb = new StringBuilder(); bySender.put(from, sb); sentAt.put(from, m.getTimestampMillis()); }
            if (m.getDisplayMessageBody() != null) sb.append(m.getDisplayMessageBody());
        }

        PendingResult pr = goAsync();
        new Thread(() -> {
            try {
                for (Map.Entry<String, StringBuilder> e : bySender.entrySet()) {
                    Forwarder.onIncoming(c, e.getKey(), e.getValue().toString(), sentAt.get(e.getKey()), false);
                }
                for (Map.Entry<String, StringBuilder> e : bySender.entrySet()) {
                    // An error with one message must not crash the app: SmsReceiver runs right after this.
                    try {
                        handle(c, e.getKey(), e.getValue().toString(), sentAt.get(e.getKey()), sub);
                    } catch (Exception ex) {
                        Prefs.log(c, "Error handling message from " + e.getKey() + ": " + ex);
                    }
                }
                CleanupJob.cleanup(c);
            } catch (Exception ex) {
                Prefs.log(c, "Error handling incoming message: " + ex);
            } finally {
                pr.finish();
            }
        }).start();
    }

    static void handle(Context c, String from, String body, Long sent, int sub) {
        Uri uri = Sms.insertInbox(c, from, body, sent == null ? System.currentTimeMillis() : sent, sub);
        if (uri == null) return;
        long threadId = Sms.threadOf(c, uri);
        String code = Otp.extract(body);
        if (code != null) {
            long id = ContentUris.parseId(uri);
            Store.get(c).trackOtp(id, threadId, from, body, code, System.currentTimeMillis());
            Notifier.otp(c, id, threadId, from, code, body);
            return;
        }
        Store st = Store.get(c);
        boolean promo = !st.has(Store.NOT_SPAM, threadId) && (st.has(Store.SPAM, threadId) || Promo.looksPromo(from, body));
        if (promo && Prefs.get(c).getBoolean("block_promos", false)) {
            // "Block all promotional senders": straight to the Deleted messages bin, no notification.
            st.addTrash(from, body, System.currentTimeMillis(), Telephony.Sms.MESSAGE_TYPE_INBOX, sub, false);
            Sms.deleteMessage(c, uri);
            return;
        }
        if (promo && !Prefs.get(c).getBoolean("notify_promos", false)) return; // ads arrive quietly in the Spam tab
        if (ConversationActivity.visibleThread == threadId) return; // chat is open on screen
        if (!Store.get(c).has(Store.MUTED, threadId)) Notifier.message(c, threadId, from, body, false);
    }
}
