package com.amit.otpforwarder;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Arrays;
import java.util.List;

/** Sends scheduled messages at their time, and restores schedules after a reboot. */
public class ScheduledReceiver extends BroadcastReceiver {
    static final String ACTION = "com.amit.otpforwarder.SEND_SCHEDULED";

    @Override
    public void onReceive(Context c, Intent intent) {
        PendingResult pr = goAsync();
        new Thread(() -> {
            try {
                CleanupJob.schedule(c);
                long now = System.currentTimeMillis();
                for (Store.Sched s : Store.get(c).scheduled(null, null)) {
                    if (s.at <= now + 30_000) {
                        Store.get(c).unschedule(s.id);
                        List<String> to = Arrays.asList(s.addresses.split(";"));
                        Sender.send(c, to, s.body, s.subId);
                    } else {
                        arm(c, s);
                    }
                }
            } finally {
                pr.finish();
            }
        }).start();
    }

    static void arm(Context c, Store.Sched s) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        Intent i = new Intent(c, ScheduledReceiver.class).setAction(ACTION).putExtra("id", s.id);
        PendingIntent pi = PendingIntent.getBroadcast(c, (int) s.id, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.at, pi);
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.at, pi);
        }
    }

    static void disarm(Context c, long id) {
        Intent i = new Intent(c, ScheduledReceiver.class).setAction(ACTION).putExtra("id", id);
        PendingIntent pi = PendingIntent.getBroadcast(c, (int) id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        c.getSystemService(AlarmManager.class).cancel(pi);
    }
}
