package com.amit.otpforwarder;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Records whether each forwarded SMS actually left the phone. The network can refuse a send for a moment
 * (weak signal, or the radio waking up while the phone is idle), so a refused copy is tried again.
 */
public class SentReceiver extends BroadcastReceiver {
    static final String EXTRA_LABEL = "label";
    static final String EXTRA_PART = "part";
    static final String EXTRA_TARGET = "target";
    static final String EXTRA_TEXT = "text";
    static final String EXTRA_ATTEMPT = "attempt";
    static final String EXTRA_BATCH = "batch";

    @Override
    public void onReceive(Context context, Intent intent) {
        String label = intent.getStringExtra(EXTRA_LABEL);
        int code = getResultCode();
        if (code == Activity.RESULT_OK) {
            if (intent.getIntExtra(EXTRA_PART, 0) == 0) // log once per message
                Prefs.log(context, "Sent OK (" + label + ")");
            return;
        }
        // A long message reports each part separately: act on the first failed part only.
        if (!Prefs.claimForward(context, "failed:" + intent.getStringExtra(EXTRA_BATCH))) return;
        int attempt = intent.getIntExtra(EXTRA_ATTEMPT, Forwarder.MAX_TRIES);
        String target = intent.getStringExtra(EXTRA_TARGET), text = intent.getStringExtra(EXTRA_TEXT);
        if (attempt >= Forwarder.MAX_TRIES || target == null || text == null) {
            giveUp(context, label, "error code " + code);
            return;
        }
        long wait = Forwarder.RETRY_WAIT_MS[attempt - 1];
        Prefs.log(context, "Send failed (" + label + "), error code " + code + ". Trying again in " + wait / 1000 + "s");
        PendingResult pr = goAsync();
        new Thread(() -> {
            try {
                Thread.sleep(wait);
                Forwarder.send(context, target, text, label, attempt + 1);
            } catch (Exception ex) {
                giveUp(context, label, String.valueOf(ex.getMessage()));
            } finally {
                if (pr != null) pr.finish();
            }
        }).start();
    }

    private static void giveUp(Context c, String label, String why) {
        Prefs.log(c, "Send FAILED (" + label + "), " + why + ". Check balance / SMS pack / default SIM.");
        Notifier.forwardFailed(c, label);
    }
}
