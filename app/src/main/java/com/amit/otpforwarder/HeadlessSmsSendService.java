package com.amit.otpforwarder;

import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.IBinder;
import android.telephony.TelephonyManager;

import java.util.ArrayList;
import java.util.List;

/** "Reply with a message" when you reject a call. Required for a default SMS app. */
public class HeadlessSmsSendService extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && TelephonyManager.ACTION_RESPOND_VIA_MESSAGE.equals(intent.getAction())) {
            String text = intent.getStringExtra(Intent.EXTRA_TEXT);
            Uri data = intent.getData();
            List<String> to = new ArrayList<>();
            if (data != null && data.getSchemeSpecificPart() != null) {
                for (String s : data.getSchemeSpecificPart().split("[,;]")) if (!s.trim().isEmpty()) to.add(s.trim());
            }
            if (text != null && !text.isEmpty() && !to.isEmpty()) {
                new Thread(() -> { Sender.send(this, to, text, -1); stopSelf(startId); }).start();
                return START_NOT_STICKY;
            }
        }
        stopSelf(startId);
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
