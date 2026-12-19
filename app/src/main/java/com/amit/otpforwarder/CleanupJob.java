package com.amit.otpforwarder;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.net.Uri;

/** Deletes OTP messages 24 hours after they arrived. Runs about every hour, and whenever a new SMS arrives. */
public class CleanupJob extends JobService {
    private static final int JOB_ID = 4242;

    static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(JOB_ID) != null) return;
        js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, CleanupJob.class))
                .setPeriodic(60 * 60 * 1000L)
                .setPersisted(true)
                .build());
    }

    static boolean enabled(Context c) { return Prefs.get(c).getBoolean("otp_autodelete", true); }

    /** Returns how many OTP messages were deleted. Never deletes anything it did not record as an OTP. */
    static synchronized int cleanup(Context c) {
        try { Store.get(c).purgeTrash(); } catch (Exception ignored) { } // bin keeps items 20 days
        if (!enabled(c) || !Sms.isDefault(c)) return 0;
        Store st = Store.get(c);
        long cutoff = System.currentTimeMillis() - Otp.LIFETIME_MS;
        int deleted = 0;
        for (Store.OtpRow r : st.otps("ts<?", new String[]{"" + cutoff})) {
            Sms.Msg m = Sms.smsById(c, r.smsId);
            if (m != null && m.body.equals(r.body)) {
                if (Sms.deleteMessage(c, Uri.withAppendedPath(Sms.SMS, "" + r.smsId))) deleted++;
                else continue; // try again next run
            }
            st.untrackOtp(r.smsId);
            Notifier.cancelOtp(c, r.smsId);
        }
        return deleted;
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> { cleanup(this); jobFinished(params, false); }).start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) { return true; }
}
