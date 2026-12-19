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
        String now = look(this);
        if (appliedLook == null) appliedLook = now;
        else if (!appliedLook.equals(now)) { appliedLook = now; recreate(); }
    }

    /** Translate a UI string into the chosen language (English is the default). */
    String t(String english) { return L.t(this, english); }
}
