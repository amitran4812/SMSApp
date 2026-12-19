package com.amit.otpforwarder;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/** Auto-forward setup: copies matching SMS (e.g. Pluxee OTPs) to another number automatically. */
public class ForwardSettingsActivity extends BaseActivity {
    private static final int REQ_PERMS = 1;
    private static final int REQ_CONTACT = 2;

    private Switch enabledSwitch;
    private EditText targetEdit, sendersEdit, keywordsEdit;
    private TextView targetNameView, statusView, logView;
    private String targetName = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("Auto-forward OTPs");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        buildUi();
        loadPrefs();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private TextView label(LinearLayout root, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTypeface(null, Typeface.BOLD);
        t.setPadding(0, dp(18), 0, dp(4));
        root.addView(t);
        return t;
    }

    private TextView hint(LinearLayout root, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setAlpha(0.7f);
        root.addView(t);
        return t;
    }

    private Button button(LinearLayout root, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        root.addView(b);
        return b;
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(8), dp(18), dp(24));
        scroll.addView(root);

        statusView = new TextView(this);
        statusView.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(statusView);

        enabledSwitch = new Switch(this);
        enabledSwitch.setText("Forward matching messages automatically");
        enabledSwitch.setPadding(0, dp(14), 0, 0);
        root.addView(enabledSwitch);

        label(root, "1. Send copies to");
        button(root, "Pick contact", v -> pickContact());
        targetNameView = new TextView(this);
        root.addView(targetNameView);
        targetEdit = new EditText(this);
        targetEdit.setHint("or type number, e.g. +91 98xxxxxxxx");
        targetEdit.setInputType(InputType.TYPE_CLASS_PHONE);
        root.addView(targetEdit);

        label(root, "2. Forward messages from these senders");
        sendersEdit = new EditText(this);
        sendersEdit.setHint("e.g. PLUXEE, SODEXO");
        root.addView(sendersEdit);
        hint(root, "Comma separated. A message is forwarded if its sender name contains any of these "
                + "(so PLUXEE matches VM-PLUXEE, JD-PLUXEE-S, etc.). Not case sensitive.");
        button(root, "Pick from recent senders", v -> pickRecentSender());

        label(root, "3. Only if the message contains (optional)");
        keywordsEdit = new EditText(this);
        keywordsEdit.setHint("e.g. OTP   (leave empty to forward everything from those senders)");
        root.addView(keywordsEdit);

        if (Sender.dualSim(this)) {
            label(root, "4. Send forwards from");
            Button sim = new Button(this);
            sim.setAllCaps(false);
            sim.setText(forwardSimText());
            sim.setOnClickListener(v -> {
                java.util.List<android.telephony.SubscriptionInfo> sims = Sender.sims(this);
                String[] names = new String[sims.size() + 1];
                names[0] = "Phone's default SIM";
                for (int i = 0; i < sims.size(); i++) names[i + 1] = Sender.simName(sims.get(i));
                new AlertDialog.Builder(this).setTitle("Send forwards from")
                        .setItems(names, (d, w) -> {
                            Prefs.get(this).edit().putInt("forward_sim", w == 0 ? -1 : sims.get(w - 1).getSubscriptionId()).apply();
                            sim.setText(forwardSimText());
                        }).show();
            });
            root.addView(sim);
            hint(root, "Forwarding happens automatically, so it can't ask. Pick the SIM that has an SMS pack.");
        }

        button(root, "Save", v -> save());
        button(root, "Send a test message to this contact", v -> sendTest());

        label(root, "Make it reliable (do once)");
        hint(root, "Some phones stop background apps. Allow this app to run unrestricted in battery settings, "
                + "and on Xiaomi/Redmi/Realme/Oppo/Vivo also turn on Autostart.");
        button(root, "Open battery settings for this app", v -> openAppSettings());

        label(root, "Activity");
        logView = new TextView(this);
        logView.setTextSize(12);
        logView.setTextIsSelectable(true);
        root.addView(logView);
        button(root, "Refresh", v -> refreshStatus());

        scroll.setBackgroundColor(Ui.bg(this));
        setContentView(scroll);
    }

    private String forwardSimText() {
        int s = Prefs.get(this).getInt("forward_sim", -1);
        return Sender.simExists(this, s) ? Sender.simDescription(this, s) : "Phone's default SIM";
    }

    private void loadPrefs() {
        enabledSwitch.setChecked(Prefs.enabled(this));
        targetEdit.setText(Prefs.target(this));
        targetName = Prefs.get(this).getString(Prefs.KEY_TARGET_NAME, "");
        sendersEdit.setText(Prefs.senders(this));
        keywordsEdit.setText(Prefs.keywords(this));
        showTargetName();
    }

    private void showTargetName() {
        targetNameView.setText(targetName.isEmpty() ? "" : "Selected: " + targetName);
    }

    private boolean hasPerms() {
        return checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    private void refreshStatus() {
        String status;
        int color;
        if (!hasPerms()) {
            status = "SMS permission not granted yet. Tap Save to grant it.";
            color = 0xFFFFE0E0;
        } else if (!Prefs.enabled(this)) {
            status = "Forwarding is OFF.";
            color = 0xFFFFF4D6;
        } else if (Prefs.target(this).isEmpty()) {
            status = "Choose who to send copies to.";
            color = 0xFFFFF4D6;
        } else {
            String who = targetName.isEmpty() ? Prefs.target(this) : targetName;
            status = "ON: messages from " + Prefs.senders(this) + " are copied to " + who
                    + ". You can close this app.";
            color = 0xFFDFF5E1;
        }
        statusView.setText(status);
        statusView.setBackgroundColor(color);
        statusView.setTextColor(0xFF1F1F1F);
        String log = Prefs.log(this);
        logView.setText(log.isEmpty() ? "Nothing forwarded yet." : log);
    }

    private void save() {
        String target = targetEdit.getText().toString().trim();
        String senders = sendersEdit.getText().toString().trim();
        if (enabledSwitch.isChecked() && target.isEmpty()) {
            Toast.makeText(this, "Pick a contact or type a number first", Toast.LENGTH_LONG).show();
            return;
        }
        if (enabledSwitch.isChecked() && Prefs.tokens(senders).isEmpty()) {
            Toast.makeText(this, "Add at least one sender, e.g. PLUXEE", Toast.LENGTH_LONG).show();
            return;
        }
        if (!target.equals(Prefs.target(this))) {
            // Number was typed by hand: drop the old contact name unless it came from the picker.
            if (!targetName.isEmpty() && !target.equals(Prefs.get(this).getString("picked_number", ""))) {
                targetName = "";
            }
        }
        Prefs.get(this).edit()
                .putBoolean(Prefs.KEY_ENABLED, enabledSwitch.isChecked())
                .putString(Prefs.KEY_TARGET, target)
                .putString(Prefs.KEY_TARGET_NAME, targetName)
                .putString(Prefs.KEY_SENDERS, senders)
                .putString(Prefs.KEY_KEYWORDS, keywordsEdit.getText().toString().trim())
                .apply();
        showTargetName();
        if (!hasPerms()) {
            requestPermissions(new String[]{Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS}, REQ_PERMS);
        } else {
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        }
        refreshStatus();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMS) return;
        if (hasPerms()) {
            Toast.makeText(this, "Saved. Forwarding is ready.", Toast.LENGTH_SHORT).show();
        } else {
            new AlertDialog.Builder(this)
                    .setTitle("SMS permission needed")
                    .setMessage("If Android did not show a permission prompt, open App info, tap the ⋮ menu "
                            + "at the top right, choose \"Allow restricted settings\", then come back and tap Save.")
                    .setPositiveButton("Open App info", (d, w) -> openAppSettings())
                    .setNegativeButton("Later", null)
                    .show();
        }
        refreshStatus();
    }

    private void pickContact() {
        Intent i = new Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
        try {
            startActivityForResult(i, REQ_CONTACT);
        } catch (Exception e) {
            Toast.makeText(this, "No contacts app found, type the number instead", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CONTACT || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        String[] cols = {ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME};
        try (Cursor c = getContentResolver().query(data.getData(), cols, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String number = c.getString(0);
                targetName = c.getString(1) + " (" + number + ")";
                targetEdit.setText(number);
                Prefs.get(this).edit().putString("picked_number", number).apply();
                showTargetName();
                Toast.makeText(this, "Now tap Save", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Could not read contact, type the number instead", Toast.LENGTH_LONG).show();
        }
    }

    private void pickRecentSender() {
        List<String> recent = Prefs.recentSenders(this);
        if (recent.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setMessage("No messages seen yet. After you save once and receive any SMS, "
                            + "its sender will show up here. For Sodexo/Pluxee, PLUXEE and SODEXO are already filled in.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        String[] items = recent.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle("Add a sender")
                .setItems(items, (d, which) -> {
                    String picked = core(items[which]);
                    String cur = sendersEdit.getText().toString().trim();
                    if (!Prefs.tokens(cur).contains(picked.toUpperCase(Locale.ROOT))) {
                        sendersEdit.setText(cur.isEmpty() ? picked : cur + ", " + picked);
                    }
                    Toast.makeText(this, "Added " + picked + ". Now tap Save", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    /** "VM-PLUXEE-S" -> "PLUXEE": strips the operator prefix and suffix Indian sender IDs carry. */
    static String core(String sender) {
        String s = sender.trim();
        if (s.matches("^[A-Za-z]{2}-.+")) s = s.substring(3);
        if (s.matches(".+-[A-Za-z]$")) s = s.substring(0, s.length() - 2);
        return s;
    }

    private void sendTest() {
        if (!hasPerms()) { save(); return; }
        String target = targetEdit.getText().toString().trim();
        if (target.isEmpty()) {
            Toast.makeText(this, "Pick a contact first", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Forwarder.send(this, target, "Test from my SMS app: your OTP messages will arrive here.", "test");
            Prefs.log(this, "Test message to " + target);
            Toast.makeText(this, "Test sent", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
        refreshStatus();
    }

    @Override
    public boolean onOptionsItemSelected(android.view.MenuItem item) {
        if (item.getItemId() == android.R.id.home) { finish(); return true; }
        return super.onOptionsItemSelected(item);
    }

    private void openAppSettings() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null)));
    }
}
