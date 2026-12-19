package com.amit.otpforwarder;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsMessage;

/** Updates a sent SMS to Sent / Failed / Delivered when the network reports back. */
public class StatusReceiver extends BroadcastReceiver {
    static final String ACTION_SENT = "com.amit.otpforwarder.SMS_SENT";
    static final String ACTION_DELIVERED = "com.amit.otpforwarder.SMS_DELIVERED";
    static final String EXTRA_URI = "uri", EXTRA_PART = "part", EXTRA_TOTAL = "total";

    @Override
    public void onReceive(Context c, Intent intent) {
        String u = intent.getStringExtra(EXTRA_URI);
        if (u == null) return;
        Uri uri = Uri.parse(u);
        int part = intent.getIntExtra(EXTRA_PART, 0);
        int total = intent.getIntExtra(EXTRA_TOTAL, 1);
        if (ACTION_SENT.equals(intent.getAction())) {
            if (getResultCode() != Activity.RESULT_OK) {
                Sender.setType(c, uri, Telephony.Sms.MESSAGE_TYPE_FAILED);
                Notifier.failed(c, addressOf(c, uri));
            } else if (part == total - 1 && currentType(c, uri) != Telephony.Sms.MESSAGE_TYPE_FAILED) {
                Sender.setType(c, uri, Telephony.Sms.MESSAGE_TYPE_SENT);
            }
        } else if (ACTION_DELIVERED.equals(intent.getAction())) {
            if (part != total - 1) return;
            byte[] pdu = intent.getByteArrayExtra("pdu");
            String format = intent.getStringExtra("format");
            int status = Telephony.Sms.STATUS_COMPLETE;
            if (pdu != null) {
                try {
                    SmsMessage sm = SmsMessage.createFromPdu(pdu, format);
                    int s = sm.getStatus();
                    if (s >= Telephony.Sms.STATUS_FAILED) status = Telephony.Sms.STATUS_FAILED;
                    else if (s >= Telephony.Sms.STATUS_PENDING) status = Telephony.Sms.STATUS_PENDING;
                } catch (Exception ignored) { }
            }
            ContentValues v = new ContentValues();
            v.put("status", status);
            try { c.getContentResolver().update(uri, v, null, null); } catch (Exception ignored) { }
        }
    }

    private static int currentType(Context c, Uri uri) {
        try (Cursor cur = c.getContentResolver().query(uri, new String[]{"type"}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getInt(0);
        } catch (Exception ignored) { }
        return -1;
    }

    private static String addressOf(Context c, Uri uri) {
        try (Cursor cur = c.getContentResolver().query(uri, new String[]{"address"}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (Exception ignored) { }
        return "";
    }
}
