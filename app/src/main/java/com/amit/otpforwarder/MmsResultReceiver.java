package com.amit.otpforwarder;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Telephony;

import java.io.File;

/** Called by the phone when an MMS finished sending or downloading. */
public class MmsResultReceiver extends BroadcastReceiver {
    static final String ACTION_SENT = "com.amit.otpforwarder.MMS_SENT";
    static final String ACTION_DOWNLOADED = "com.amit.otpforwarder.MMS_DOWNLOADED";

    @Override
    public void onReceive(Context c, Intent intent) {
        String file = intent.getStringExtra("file");
        boolean ok = getResultCode() == Activity.RESULT_OK;
        if (ACTION_SENT.equals(intent.getAction())) {
            String row = intent.getStringExtra("row");
            if (row != null) Mms.setBox(c, Uri.parse(row), ok ? Telephony.Mms.MESSAGE_BOX_SENT : Telephony.Mms.MESSAGE_BOX_FAILED);
            if (!ok) Notifier.failed(c, "a picture / group message");
            if (file != null) //noinspection ResultOfMethodCallIgnored
                new File(file).delete();
        } else if (ACTION_DOWNLOADED.equals(intent.getAction()) && file != null) {
            if (!ok) {
                //noinspection ResultOfMethodCallIgnored
                new File(file).delete();
                Notifier.failed(c, "picture message could not be downloaded (check mobile data)");
                return;
            }
            PendingResult pr = goAsync();
            String from = intent.getStringExtra("from");
            int sub = intent.getIntExtra("sub", -1);
            new Thread(() -> {
                try { Mms.onDownloaded(c, new File(file), from, sub); } finally { pr.finish(); }
            }).start();
        }
    }
}
