package com.amit.otpforwarder;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;

import java.util.Locale;

/** Every screen extends this so the in-app language and text size apply everywhere. */
public class BaseActivity extends Activity {
    private String appliedLook;

    static String look(Context c) { return L.lang(c) + "|" + textScale(c); }

    static float textScale(Context c) { return Prefs.get(c).getFloat("text_scale", 1f); }

    @Override
    protected void attachBaseContext(Context base) {
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        float scale = Prefs.get(base).getFloat("text_scale", 1f);
        if (scale != 1f) cfg.fontScale = cfg.fontScale * scale;
        String lang = L.lang(base);
        if (!lang.isEmpty()) cfg.setLocale(new Locale(lang));
        super.attachBaseContext(base.createConfigurationContext(cfg));
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyRefreshRate(this);
        String now = look(this);
        if (appliedLook == null) appliedLook = now;
        else if (!appliedLook.equals(now)) { appliedLook = now; recreate(); }
    }

    /**
     * Ask for the screen's fastest mode (120Hz on most phones that have it) at the current resolution,
     * so scrolling and animations run at full speed. Can be turned off in Settings to save battery.
     */
    static void applyRefreshRate(Activity a) {
        try {
            android.view.Display d = android.os.Build.VERSION.SDK_INT >= 30 ? a.getDisplay() : a.getWindowManager().getDefaultDisplay();
            if (d == null) return;
            android.view.WindowManager.LayoutParams lp = a.getWindow().getAttributes();
            if (!Prefs.get(a).getBoolean("high_refresh", true)) {
                if (lp.preferredDisplayModeId == 0 && lp.preferredRefreshRate == 0) return;
                lp.preferredDisplayModeId = 0;
                lp.preferredRefreshRate = 0;
                a.getWindow().setAttributes(lp);
                return;
            }
            android.view.Display.Mode cur = d.getMode(), best = cur;
            for (android.view.Display.Mode m : d.getSupportedModes()) {
                if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight()
                        && m.getRefreshRate() > best.getRefreshRate()) best = m;
            }
            if (lp.preferredDisplayModeId == best.getModeId()) return;
            lp.preferredDisplayModeId = best.getModeId();
            lp.preferredRefreshRate = best.getRefreshRate();
            a.getWindow().setAttributes(lp);
        } catch (Exception ignored) { }
    }

    /** Translate a UI string into the chosen language (English is the default). */
    String t(String english) { return L.t(this, english); }
}
