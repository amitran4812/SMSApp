package com.amit.otpforwarder;

import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import java.util.List;

/** Handles notification buttons: Reply, Mark as read, Copy code. */
public class NotificationActionReceiver extends BroadcastReceiver {
    static final String REPLY = "com.amit.otpforwarder.REPLY", MARK_READ = "com.amit.otpforwarder.MARK_READ",
            COPY = "com.amit.otpforwarder.COPY", KEY_TEXT = "text";

    @Override
    public void onReceive(Context c, Intent intent) {
        long thread = intent.getLongExtra("thread", -1);
        String action = intent.getAction();
        if (COPY.equals(action)) {
            String code = intent.getStringExtra("code");
            ClipboardManager cm = c.getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("OTP", code));
            Toast.makeText(c, "Copied " + code, Toast.LENGTH_SHORT).show();
            Notifier.cancelOtp(c, intent.getLongExtra("sms", -1));
            PendingResult pr = goAsync();
            new Thread(() -> { try { Sms.markRead(c, thread); } finally { pr.finish(); } }).start();
            return;
        }
        if (thread < 0) return;
        PendingResult pr = goAsync();
        new Thread(() -> {
            try {
                if (REPLY.equals(action)) {
                    Bundle in = RemoteInput.getResultsFromIntent(intent);
                    CharSequence text = in == null ? null : in.getCharSequence(KEY_TEXT);
                    if (text != null && text.toString().trim().length() > 0) {
                        List<String> to = Sms.threadAddresses(c, thread);
                        if (!to.isEmpty()) Sender.send(c, to, text.toString().trim(), Sender.resolveSim(c, -1, thread));
                    }
                }
                Sms.markRead(c, thread);
            } finally {
                pr.finish();
            }
        }).start();
    }
}
