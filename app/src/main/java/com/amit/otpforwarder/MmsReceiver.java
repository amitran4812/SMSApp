package com.amit.otpforwarder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Incoming picture/group message notice (WAP push). Starts the download. */
public class MmsReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        if (!"application/vnd.wap.mms-message".equals(intent.getType())) return;
        byte[] data = intent.getByteArrayExtra("data");
        int sub = intent.getIntExtra("subscription", intent.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", -1));
        Mms.download(c, data, sub);
    }
}
