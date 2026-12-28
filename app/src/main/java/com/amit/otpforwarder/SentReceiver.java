package com.amit.otpforwarder;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Records whether each forwarded SMS actually left the phone. */
public class SentReceiver extends BroadcastReceiver {
    static final String EXTRA_LABEL = "label";
    static final String EXTRA_PART = "part";

    @Override
    public void onReceive(Context context, Intent intent) {
        String label = intent.getStringExtra(EXTRA_LABEL);
        int code = getResultCode();
        if (code == Activity.RESULT_OK) {
            if (intent.getIntExtra(EXTRA_PART, 0) == 0) // log once per message
                Prefs.log(context, "Sent OK (" + label + ")");
        } else {
            Prefs.log(context, "Send FAILED (" + label + "), error code " + code
                    + ". Check balance / SMS pack / default SIM.");
            Notifier.forwardFailed(context, label);
        }
    }
}
