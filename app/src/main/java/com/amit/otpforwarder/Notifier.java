package com.amit.otpforwarder;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.drawable.Icon;
import android.os.Build;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** All notifications: new messages (with inline reply), OTPs (with Copy code) and send failures. */
final class Notifier {
    private Notifier() {}

    static final String CH_MSG = "messages", CH_OTP = "otp", CH_ALERT = "alerts";
    static final String TAG_THREAD = "t", TAG_OTP = "otp";

    static void channels(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel m = new NotificationChannel(CH_MSG, "Messages", NotificationManager.IMPORTANCE_HIGH);
        m.setDescription("New messages in your conversations");
        NotificationChannel o = new NotificationChannel(CH_OTP, "OTP codes", NotificationManager.IMPORTANCE_HIGH);
        o.setDescription("One-time passwords, with a Copy code button");
        NotificationChannel a = new NotificationChannel(CH_ALERT, "Send failures", NotificationManager.IMPORTANCE_DEFAULT);
        nm.createNotificationChannel(m);
        nm.createNotificationChannel(o);
        nm.createNotificationChannel(a);
    }

    private static boolean allowed(Context c) {
        return Build.VERSION.SDK_INT < 33
                || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private static Notification.Builder builder(Context c, String channel) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, channel) : new Notification.Builder(c);
        b.setSmallIcon(R.drawable.ic_notify).setColor(Ui.PRIMARY).setAutoCancel(true);
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
        return b;
    }

    private static int flags(boolean mutable) {
        return PendingIntent.FLAG_UPDATE_CURRENT
                | (mutable ? (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0) : PendingIntent.FLAG_IMMUTABLE);
    }

    static void message(Context c, long threadId, String from, String body, boolean group) {
        if (!allowed(c)) return;
        channels(c);
        String name = Contacts.name(c, from);
        List<String> members = Sms.threadAddresses(c, threadId);
        String title = members.size() > 1 ? Contacts.names(c, members) : name;

        Intent open = new Intent(c, ConversationActivity.class).putExtra(ConversationActivity.EXTRA_THREAD, threadId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(c, (int) threadId, open, flags(false));

        Notification.Builder b = builder(c, CH_MSG)
                .setContentIntent(openPi)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setLargeIcon(Ui.avatarBitmap(c, title, members.isEmpty() ? from : members.get(0)))
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true);

        if (Build.VERSION.SDK_INT >= 28) {
            Person me = new Person.Builder().setName("You").build();
            Notification.MessagingStyle style = new Notification.MessagingStyle(me);
            if (members.size() > 1) { style.setConversationTitle(title); style.setGroupConversation(true); }
            List<String[]> unread = unreadIn(c, threadId);
            if (unread.isEmpty()) unread.add(new String[]{from, body, "" + System.currentTimeMillis()});
            for (String[] u : unread) {
                Person p = new Person.Builder().setName(Contacts.name(c, u[0])).setKey(u[0]).build();
                style.addMessage(u[1], Long.parseLong(u[2]), p);
            }
            b.setStyle(style);
        } else {
            b.setContentTitle(title).setContentText(body).setStyle(new Notification.BigTextStyle().bigText(body));
        }

        Intent reply = new Intent(c, NotificationActionReceiver.class).setAction(NotificationActionReceiver.REPLY)
                .putExtra("thread", threadId);
        PendingIntent replyPi = PendingIntent.getBroadcast(c, (int) threadId, reply, flags(true));
        RemoteInput ri = new RemoteInput.Builder(NotificationActionReceiver.KEY_TEXT).setLabel("Reply").build();
        Notification.Action.Builder replyAction = new Notification.Action.Builder(
                Icon.createWithResource(c, R.drawable.ic_notify), "Reply", replyPi).addRemoteInput(ri);
        if (Build.VERSION.SDK_INT >= 28) replyAction.setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY);
        b.addAction(replyAction.build());

        Intent read = new Intent(c, NotificationActionReceiver.class).setAction(NotificationActionReceiver.MARK_READ)
                .putExtra("thread", threadId);
        b.addAction(new Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ic_notify), "Mark as read",
                PendingIntent.getBroadcast(c, (int) threadId + 7, read, flags(false))).build());

        c.getSystemService(NotificationManager.class).notify(TAG_THREAD, (int) threadId, b.build());
    }

    /** Up to 6 newest unread incoming SMS in a thread: {address, body, date}. */
    private static List<String[]> unreadIn(Context c, long threadId) {
        List<String[]> out = new ArrayList<>();
        try (Cursor cur = c.getContentResolver().query(Sms.SMS, new String[]{"address", "body", "date"},
                "thread_id=? AND read=0 AND type=1", new String[]{"" + threadId}, "date DESC LIMIT 6")) {
            while (cur != null && cur.moveToNext()) out.add(new String[]{Sms.nz(cur.getString(0)), Sms.nz(cur.getString(1)), "" + cur.getLong(2)});
        } catch (Exception ignored) { }
        Collections.reverse(out);
        return out;
    }

    static void otp(Context c, long smsId, long threadId, String from, String code, String body) {
        if (!allowed(c)) return;
        channels(c);
        Intent open = new Intent(c, MainActivity.class).putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_OTP)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        Intent copy = new Intent(c, NotificationActionReceiver.class).setAction(NotificationActionReceiver.COPY)
                .putExtra("code", code).putExtra("sms", smsId).putExtra("thread", threadId);
        Notification n = builder(c, CH_OTP)
                .setContentTitle(code + "  ·  " + Contacts.name(c, from))
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setSubText("OTP, auto-deletes in 24h")
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setContentIntent(PendingIntent.getActivity(c, (int) smsId, open, flags(false)))
                .addAction(new Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ic_notify),
                        "Copy " + code, PendingIntent.getBroadcast(c, (int) smsId, copy, flags(false))).build())
                .build();
        c.getSystemService(NotificationManager.class).notify(TAG_OTP, (int) smsId, n);
    }

    static void failed(Context c, String who) {
        if (!allowed(c)) return;
        channels(c);
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Notification n = builder(c, CH_ALERT)
                .setContentTitle("Message not sent")
                .setContentText((who == null || who.isEmpty() ? "" : "To " + Contacts.name(c, who) + ". ")
                        + "Open the chat and tap the message to retry.")
                .setContentIntent(PendingIntent.getActivity(c, 3, open, flags(false)))
                .build();
        c.getSystemService(NotificationManager.class).notify("fail", 1, n);
    }

    /** Tells you when an auto-forward did not go out, instead of only noting it in the activity log. */
    static void forwardFailed(Context c, String from) {
        if (!allowed(c)) return;
        channels(c);
        Intent open = new Intent(c, ForwardSettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Notification n = builder(c, CH_ALERT)
                .setContentTitle("Not forwarded")
                .setContentText("A message from " + Contacts.name(c, from) + " could not be forwarded. Tap to see why.")
                .setContentIntent(PendingIntent.getActivity(c, 4, open, flags(false)))
                .build();
        c.getSystemService(NotificationManager.class).notify("fail", 2, n);
    }

    static void cancel(Context c, long threadId) {
        c.getSystemService(NotificationManager.class).cancel(TAG_THREAD, (int) threadId);
        for (Store.OtpRow r : Store.get(c).otps("thread_id=?", new String[]{"" + threadId})) cancelOtp(c, r.smsId);
    }

    static void cancelOtp(Context c, long smsId) { c.getSystemService(NotificationManager.class).cancel(TAG_OTP, (int) smsId); }

    static void cancelAll(Context c) { c.getSystemService(NotificationManager.class).cancelAll(); }
}
