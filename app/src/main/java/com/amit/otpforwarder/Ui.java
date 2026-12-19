package com.amit.otpforwarder;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.widget.TextView;

import java.util.Calendar;

/** Small UI helpers shared by every screen: sizes, colours (light and dark), avatars, time labels. */
final class Ui {
    private Ui() {}

    static final int PRIMARY = 0xFF2563EB;
    static final int OTP_ACCENT = 0xFF0F9D74;
    static final int DANGER = 0xFFD93025;
    static final int TXN_ACCENT = 0xFF7C3AED;
    static final int SPAM_ACCENT = 0xFFB45309;
    static final int CREDIT = 0xFF13894A;
    static final int DEBIT = 0xFFD93025;
    private static final int[] AVATAR_COLORS = {
            0xFF2563EB, 0xFF0F9D74, 0xFFE8710A, 0xFF9334E6, 0xFFD01884,
            0xFF1A8E9E, 0xFF5F6368, 0xFFB06000, 0xFF3F51B5, 0xFF00897B};

    static int dp(Context c, float v) { return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f); }

    static boolean dark(Context c) {
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    static int bg(Context c) { return dark(c) ? 0xFF121417 : 0xFFFFFFFF; }
    static int surface(Context c) { return dark(c) ? 0xFF1E2227 : 0xFFF1F4F9; }
    static int text(Context c) { return dark(c) ? 0xFFE8EAED : 0xFF1F1F1F; }
    static int subtext(Context c) { return dark(c) ? 0xFF9AA0A6 : 0xFF5F6368; }
    static int divider(Context c) { return dark(c) ? 0xFF2C3036 : 0xFFE3E6EA; }
    static int bubbleIn(Context c) { return dark(c) ? 0xFF2A2F36 : 0xFFE9EEF6; }
    static int bubbleOut(Context c) { return dark(c) ? 0xFF1E4FB8 : 0xFFD3E3FD; }
    static int bubbleOutText(Context c) { return dark(c) ? 0xFFFFFFFF : 0xFF0B1E3F; }
    static int otpBg(Context c) { return dark(c) ? 0xFF15362D : 0xFFE3F5EE; }

    static GradientDrawable rounded(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    static int colorFor(String key) {
        int h = key == null ? 0 : key.hashCode();
        return AVATAR_COLORS[Math.abs(h % AVATAR_COLORS.length)];
    }

    static String initial(String name) {
        if (name == null) return "#";
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (Character.isLetter(ch)) return String.valueOf(Character.toUpperCase(ch));
        }
        return "#";
    }

    /** Round coloured avatar with the first letter of the name. */
    static TextView avatar(Context c, String name, String key, int sizeDp) {
        TextView t = new TextView(c);
        t.setText(initial(name));
        t.setTextColor(Color.WHITE);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextSize(sizeDp * 0.42f);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(colorFor(key));
        t.setBackground(g);
        return t;
    }

    static Bitmap avatarBitmap(Context c, String name, String key) {
        int size = dp(c, 64);
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(colorFor(key));
        cv.drawCircle(size / 2f, size / 2f, size / 2f, p);
        p.setColor(Color.WHITE);
        p.setTextSize(size * 0.45f);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = p.getFontMetrics();
        cv.drawText(initial(name), size / 2f, size / 2f - (fm.ascent + fm.descent) / 2f, p);
        return b;
    }

    /** "14:05" today, "Mon" this week, "12 Dec" this year, "12/12/25" otherwise. */
    static String shortTime(Context c, long ms) {
        if (DateUtils.isToday(ms)) return DateFormat.getTimeFormat(c).format(ms);
        Calendar now = Calendar.getInstance();
        Calendar t = Calendar.getInstance();
        t.setTimeInMillis(ms);
        long diff = System.currentTimeMillis() - ms;
        if (diff < 6L * DateUtils.DAY_IN_MILLIS && diff > 0) return DateFormat.format("EEE", ms).toString();
        if (now.get(Calendar.YEAR) == t.get(Calendar.YEAR)) return DateFormat.format("d MMM", ms).toString();
        return DateFormat.getDateFormat(c).format(ms);
    }

    static String time(Context c, long ms) { return DateFormat.getTimeFormat(c).format(ms); }

    static String dayHeader(Context c, long ms) {
        if (DateUtils.isToday(ms)) return L.t(c, "Today");
        if (DateUtils.isToday(ms + DateUtils.DAY_IN_MILLIS)) return L.t(c, "Yesterday");
        Calendar now = Calendar.getInstance();
        Calendar t = Calendar.getInstance();
        t.setTimeInMillis(ms);
        if (now.get(Calendar.YEAR) == t.get(Calendar.YEAR)) return DateFormat.format("EEEE, d MMMM", ms).toString();
        return DateFormat.format("d MMMM yyyy", ms).toString();
    }

    static String fullTime(Context c, long ms) {
        return DateFormat.format("d MMM yyyy, ", ms) + DateFormat.getTimeFormat(c).format(ms);
    }

    static boolean sameDay(long a, long b) {
        Calendar x = Calendar.getInstance();
        x.setTimeInMillis(a);
        Calendar y = Calendar.getInstance();
        y.setTimeInMillis(b);
        return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR);
    }

    /** "3h 20m" style countdown. */
    static String duration(long ms) {
        if (ms < 0) ms = 0;
        long m = ms / 60000;
        if (m < 60) return m + "m";
        return (m / 60) + "h " + (m % 60) + "m";
    }
}
