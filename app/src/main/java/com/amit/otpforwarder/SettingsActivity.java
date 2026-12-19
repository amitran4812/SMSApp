package com.amit.otpforwarder;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.view.MenuItem;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** App settings: OTP auto-delete, delivery reports, notifications, blocked numbers, default SMS app. */
public class SettingsActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Settings");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.bg(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 18);
        root.setPadding(p, Ui.dp(this, 8), p, p);
        scroll.addView(root);

        header(root, "OTP section");
        Switch auto = toggle(root, "Auto-delete OTP messages 24 hours after they arrive", "otp_autodelete", true);
        auto.setOnCheckedChangeListener((v, on) -> Prefs.get(this).edit().putBoolean("otp_autodelete", on).apply());
        hint(root, "Only messages this app recognised as OTPs are deleted. Use \"Keep\" on an OTP to save it.");
        button(root, "Also delete older OTPs already on this phone…", v -> cleanOld());

        if (Sender.dualSim(this)) {
            header(root, "SIM cards");
            Button simBtn = new Button(this);
            simBtn.setAllCaps(false);
            simBtn.setText(simText());
            simBtn.setOnClickListener(v -> chooseSim(simBtn));
            root.addView(simBtn);
            hint(root, "With \"Ask every time\", the app asks which SIM before each message. You can also change the SIM "
                    + "for one chat with the SIM button next to Send. Notification replies use the SIM last used in that chat.");
        }

        header(root, "Messages");
        Switch dr = toggle(root, "Ask for delivery reports", "delivery_reports", true);
        dr.setOnCheckedChangeListener((v, on) -> Prefs.get(this).edit().putBoolean("delivery_reports", on).apply());
        button(root, "Notification settings", v -> {
            Intent i = Build.VERSION.SDK_INT >= 26
                    ? new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                    : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null));
            startActivity(i);
        });
        button(root, "Blocked numbers", v -> {
            try { startActivity(getSystemService(TelecomManager.class).createManageBlockedNumbersIntent()); }
            catch (Exception e) { Toast.makeText(this, "Not available", Toast.LENGTH_SHORT).show(); }
        });
        button(root, "Auto-forward OTPs to another number", v -> startActivity(new Intent(this, ForwardSettingsActivity.class)));

        header(root, "Default SMS app");
        TextView st = hint(root, Sms.isDefault(this) ? "This app is your default SMS app." : "This app is NOT your default SMS app.");
        st.setTextColor(Sms.isDefault(this) ? Ui.OTP_ACCENT : Ui.DANGER);
        button(root, "Change default SMS app", v -> {
            try { startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)); }
            catch (Exception e) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
        });
        hint(root, "To go back to your old messaging app, pick it here. Your messages stay on the phone and show up in either app.");

        header(root, "Updates");
        hint(root, "Installed version: " + Updater.installedVersion(this) + ". Updates come from github.com/" + Updater.REPO + " releases.");
        button(root, "Check for updates", v -> Updater.check(this, true));
        Switch au = toggle(root, "Check for updates automatically (once a day)", "auto_update_check", true);
        au.setOnCheckedChangeListener((v, on) -> Prefs.get(this).edit().putBoolean("auto_update_check", on).apply());

        header(root, "Reliability");
        button(root, "Battery settings for this app", v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null))));
        hint(root, "Set Battery to Unrestricted. On Xiaomi, Realme, Oppo and Vivo phones also turn on Autostart.");
        setContentView(scroll);
    }

    private String simText() {
        int s = Sender.fixedSim(this);
        return "Send messages from: " + (s < 0 ? "Ask every time" : Sender.simDescription(this, s));
    }

    private void chooseSim(Button b) {
        java.util.List<android.telephony.SubscriptionInfo> sims = Sender.sims(this);
        String[] names = new String[sims.size() + 1];
        names[0] = "Ask every time";
        for (int i = 0; i < sims.size(); i++) names[i + 1] = Sender.simName(sims.get(i));
        new AlertDialog.Builder(this).setTitle("Send messages from")
                .setItems(names, (d, w) -> {
                    Sender.setSimSetting(this, w == 0 ? -1 : sims.get(w - 1).getSubscriptionId());
                    b.setText(simText());
                }).show();
    }

    private void cleanOld() {
        if (!Sms.isDefault(this)) { Toast.makeText(this, "Set this app as default SMS app first", Toast.LENGTH_LONG).show(); return; }
        long cutoff = System.currentTimeMillis() - Otp.LIFETIME_MS;
        int n = 0;
        try (Cursor c = getContentResolver().query(Sms.SMS, new String[]{"_id", "body"}, "type=1 AND date<?", new String[]{"" + cutoff}, null)) {
            while (c != null && c.moveToNext()) if (Otp.isOtp(c.getString(1))) n++;
        } catch (Exception ignored) { }
        if (n == 0) { Toast.makeText(this, "No older OTP messages found", Toast.LENGTH_SHORT).show(); return; }
        int count = n;
        new AlertDialog.Builder(this)
                .setTitle("Delete " + count + " old OTP messages?")
                .setMessage("These are received messages older than 24 hours that look like OTPs. This can't be undone.")
                .setPositiveButton("Delete", (d, w) -> new Thread(() -> {
                    int deleted = 0;
                    try (Cursor c = getContentResolver().query(Sms.SMS, new String[]{"_id", "body"}, "type=1 AND date<?", new String[]{"" + cutoff}, null)) {
                        while (c != null && c.moveToNext()) {
                            if (Otp.isOtp(c.getString(1)) && Sms.deleteMessage(this, Uri.withAppendedPath(Sms.SMS, "" + c.getLong(0)))) deleted++;
                        }
                    } catch (Exception ignored) { }
                    int fd = deleted;
                    runOnUiThread(() -> Toast.makeText(this, "Deleted " + fd + " messages", Toast.LENGTH_LONG).show());
                }).start())
                .setNegativeButton("Cancel", null).show();
    }

    private void header(LinearLayout root, String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTypeface(null, Typeface.BOLD);
        v.setTextColor(Ui.PRIMARY);
        v.setPadding(0, Ui.dp(this, 22), 0, Ui.dp(this, 6));
        root.addView(v);
    }

    private TextView hint(LinearLayout root, String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(12);
        v.setTextColor(Ui.subtext(this));
        root.addView(v);
        return v;
    }

    private Switch toggle(LinearLayout root, String text, String key, boolean def) {
        Switch s = new Switch(this);
        s.setText(text);
        s.setTextColor(Ui.text(this));
        s.setChecked(Prefs.get(this).getBoolean(key, def));
        s.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        root.addView(s);
        return s;
    }

    private void button(LinearLayout root, String text, android.view.View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        root.addView(b);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) { finish(); return true; }
        return super.onOptionsItemSelected(item);
    }
}
