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
public class SettingsActivity extends BaseActivity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle(t("Settings"));
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.bg(this));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 18);
        root.setPadding(p, Ui.dp(this, 8), p, p);
        scroll.addView(root);

        header(root, t("Language & text size"));
        Button langBtn = new Button(this);
        langBtn.setAllCaps(false);
        langBtn.setText(t("Language") + ": " + L.NAMES[java.util.Arrays.asList(L.CODES).indexOf(L.lang(this))]);
        langBtn.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle(t("Language"))
                .setItems(L.NAMES, (d, w) -> { Prefs.get(this).edit().putString("lang", L.CODES[w]).apply(); recreate(); }).show());
        root.addView(langBtn);
        String[] sizeNames = {"Small", "Normal", "Large", "Extra large", "Huge"};
        float[] sizes = {0.9f, 1f, 1.15f, 1.3f, 1.5f};
        int cur = 1;
        for (int i = 0; i < sizes.length; i++) if (Math.abs(sizes[i] - BaseActivity.textScale(this)) < 0.01f) cur = i;
        Button sizeBtn = new Button(this);
        sizeBtn.setAllCaps(false);
        sizeBtn.setText(t("Text size") + ": " + sizeNames[cur]);
        sizeBtn.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle(t("Text size"))
                .setItems(sizeNames, (d, w) -> { Prefs.get(this).edit().putFloat("text_scale", sizes[w]).apply(); recreate(); }).show());
        root.addView(sizeBtn);
        hint(root, "Hindi covers the main screens and buttons; a few rarely seen messages stay in English. "
                + "Text size adds to your phone's own font size setting. Messages in any language display and send normally.");

        header(root, t("OTP section"));
        Switch auto = toggle(root, "Auto-delete OTP messages 24 hours after they arrive", "otp_autodelete", true);
        auto.setOnCheckedChangeListener((v, on) -> Prefs.get(this).edit().putBoolean("otp_autodelete", on).apply());
        hint(root, "Only messages this app recognised as OTPs are deleted. Use \"Keep\" on an OTP to save it.");
        button(root, "Also delete older OTPs already on this phone…", v -> cleanOld());

        if (Sender.dualSim(this)) {
            header(root, t("SIM cards"));
            Button simBtn = new Button(this);
            simBtn.setAllCaps(false);
            simBtn.setText(simText());
            simBtn.setOnClickListener(v -> chooseSim(simBtn));
            root.addView(simBtn);
            hint(root, "With \"Ask every time\", the app asks which SIM before each message. You can also change the SIM "
                    + "for one chat with the SIM button next to Send. Notification replies use the SIM last used in that chat.");
        }

        header(root, t("Spam filter"));
        Switch np = toggle(root, "Notify me for promotional messages", "notify_promos", false);
        np.setOnCheckedChangeListener((v, on) -> Prefs.get(this).edit().putBoolean("notify_promos", on).apply());
        Switch bp = toggle(root, "Block all promotional senders", "block_promos", false);
        bp.setOnCheckedChangeListener((v, on) -> Prefs.get(this).edit().putBoolean("block_promos", on).apply());
        hint(root, "Ads and offers from business senders go to the Spam tab without a notification. With blocking on, new ones "
                + "go straight to Deleted messages (kept 20 days). OTPs and bank transactions are never treated as spam. "
                + "Long-press a chat to mark it Spam or Not spam.");
        button(root, "Move all current spam to Deleted messages…", v -> clearSpam());

        header(root, "Swipe & vibration");
        Button swipeBtn = new Button(this);
        swipeBtn.setAllCaps(false);
        String[] swipeNames = {"Switch tabs", "Delete the chat (to bin)"};
        swipeBtn.setText("Swipe on home screen: " + ("delete".equals(Prefs.get(this).getString("home_swipe", "tabs")) ? swipeNames[1] : swipeNames[0]));
        swipeBtn.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Swipe left/right on the home screen")
                .setItems(swipeNames, (d, w) -> {
                    Prefs.get(this).edit().putString("home_swipe", w == 0 ? "tabs" : "delete").apply();
                    swipeBtn.setText("Swipe on home screen: " + swipeNames[w]);
                }).show());
        root.addView(swipeBtn);
        hint(root, "Inside a chat, swiping a message always moves it to Deleted messages (with Undo). "
                + "Long-press a chat to delete it from the home screen.");
        Switch hp = toggle(root, "Vibrate when changing tabs", "haptics", true);
        hp.setOnCheckedChangeListener((v, on) -> Prefs.get(this).edit().putBoolean("haptics", on).apply());
        Switch hr = toggle(root, "Highest refresh rate (120Hz) for smoother scrolling", "high_refresh", true);
        hr.setOnCheckedChangeListener((v, on) -> { Prefs.get(this).edit().putBoolean("high_refresh", on).apply(); applyRefreshRate(this); });

        header(root, t("Messages"));
        button(root, t("Edit quick replies"), v -> ConversationActivity.editTemplates(this));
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

        header(root, t("Updates"));
        hint(root, "Installed version: " + Updater.installedVersion(this) + ". Updates come from github.com/" + Updater.REPO + " releases.");
        button(root, t("Check for updates"), v -> Updater.check(this, true));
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

    private void clearSpam() {
        if (!Sms.isDefault(this)) { Toast.makeText(this, "Set this app as default SMS app first", Toast.LENGTH_LONG).show(); return; }
        new Thread(() -> {
            Store st = Store.get(this);
            java.util.List<Sms.Thread> spam = new java.util.ArrayList<>();
            for (Sms.Thread th : Sms.threads(this)) if (!th.pinned && Promo.isSpamThread(st, th)) spam.add(th);
            runOnUiThread(() -> {
                if (spam.isEmpty()) { Toast.makeText(this, "No spam chats found", Toast.LENGTH_SHORT).show(); return; }
                new AlertDialog.Builder(this).setTitle("Move " + spam.size() + " spam chats to Deleted messages?")
                        .setMessage("You can restore them from Deleted messages for 20 days.")
                        .setPositiveButton("Move", (d, w) -> new Thread(() -> {
                            for (Sms.Thread th : spam) Sms.trashThread(this, th.id);
                            runOnUiThread(() -> Toast.makeText(this, "Done", Toast.LENGTH_SHORT).show());
                        }).start())
                        .setNegativeButton("Cancel", null).show();
            });
        }).start();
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
