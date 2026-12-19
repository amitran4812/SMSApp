package com.amit.otpforwarder;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.BlockedNumberContract;
import android.provider.Telephony;
import android.telecom.TelecomManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Home screen with two sections: Conversations and OTP. Also used for the Archived list. */
public class MainActivity extends Activity {
    static final String EXTRA_TAB = "tab", EXTRA_ARCHIVED = "archived";
    static final int TAB_CHATS = 0, TAB_OTP = 1, TAB_TXN = 2;
    private static final int REQ_ROLE = 10, REQ_PERMS = 11;

    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean archivedMode;
    private int tab = TAB_CHATS;

    private LinearLayout banner;
    private TextView bannerText, tabChats, tabOtp, tabTxn, emptyView;
    private View tabChatsLine, tabOtpLine, tabTxnLine;
    private ListView list;
    private Button fab;
    private final List<Sms.Thread> threads = new ArrayList<>();
    private final List<Store.OtpRow> otps = new ArrayList<>();
    private final ThreadAdapter threadAdapter = new ThreadAdapter();
    private final OtpAdapter otpAdapter = new OtpAdapter();
    private final List<Txn> txns = new ArrayList<>();
    private final TxnAdapter txnAdapter = new TxnAdapter();
    private int txnFilter; // 0 all, 1 credited, 2 debited
    private ContentObserver observer;
    private boolean reloadQueued;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        archivedMode = getIntent().getBooleanExtra(EXTRA_ARCHIVED, false);
        tab = getIntent().getIntExtra(EXTRA_TAB, TAB_CHATS);
        setTitle(archivedMode ? "Archived" : getString(R.string.app_name));
        if (archivedMode && getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        Notifier.channels(this);
        CleanupJob.schedule(this);
        buildUi();
        observer = new ContentObserver(ui) {
            @Override public void onChange(boolean selfChange) { queueReload(); }
        };
        try {
            getContentResolver().registerContentObserver(Uri.parse("content://mms-sms/"), true, observer);
            getContentResolver().registerContentObserver(Sms.SMS, true, observer);
        } catch (Exception ignored) { }
        if (!archivedMode && b == null) firstRunChecks();
        if (!archivedMode && b == null) Updater.autoCheck(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.hasExtra(EXTRA_TAB)) selectTab(intent.getIntExtra(EXTRA_TAB, TAB_CHATS));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshBanner();
        reload();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try { getContentResolver().unregisterContentObserver(observer); } catch (Exception ignored) { }
        bg.shutdown();
    }

    // ------------------------------------------------------------------ UI
    private void buildUi() {
        int pad = Ui.dp(this, 16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.bg(this));

        banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 8));
        banner.setBackgroundColor(Ui.dark(this) ? 0xFF3A2E10 : 0xFFFFF4D6);
        bannerText = new TextView(this);
        bannerText.setTextColor(Ui.text(this));
        banner.addView(bannerText);
        Button set = new Button(this);
        set.setText("Set as default SMS app");
        set.setAllCaps(false);
        set.setOnClickListener(v -> requestDefault());
        banner.addView(set, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(banner);

        if (!archivedMode) {
            LinearLayout tabs = new LinearLayout(this);
            tabs.setOrientation(LinearLayout.HORIZONTAL);
            tabs.setBackgroundColor(Ui.bg(this));
            tabChats = new TextView(this);
            tabChatsLine = new View(this);
            tabs.addView(tabCell(tabChats, tabChatsLine, "Conversations", TAB_CHATS),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            tabOtp = new TextView(this);
            tabOtpLine = new View(this);
            tabs.addView(tabCell(tabOtp, tabOtpLine, "OTP", TAB_OTP),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f));
            tabTxn = new TextView(this);
            tabTxnLine = new View(this);
            tabs.addView(tabCell(tabTxn, tabTxnLine, "Transactions", TAB_TXN),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f));
            root.addView(tabs);
            View div = new View(this);
            div.setBackgroundColor(Ui.divider(this));
            root.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }

        FrameLayout frame = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setClipToPadding(false);
        list.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 88));
        frame.addView(list);
        emptyView = new TextView(this);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setTextColor(Ui.subtext(this));
        emptyView.setPadding(pad * 2, 0, pad * 2, 0);
        frame.addView(emptyView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        list.setEmptyView(emptyView);

        if (!archivedMode) {
            fab = new Button(this);
            fab.setText("+  Start chat");
            fab.setAllCaps(false);
            fab.setTextColor(0xFFFFFFFF);
            fab.setTypeface(null, Typeface.BOLD);
            fab.setBackground(Ui.rounded(Ui.PRIMARY, Ui.dp(this, 16)));
            fab.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
            fab.setElevation(Ui.dp(this, 6));
            fab.setOnClickListener(v -> startActivity(new Intent(this, NewConversationActivity.class)));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 56),
                    Gravity.BOTTOM | Gravity.END);
            lp.setMargins(0, 0, pad, pad);
            frame.addView(fab, lp);
        }
        root.addView(frame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);

        list.setOnItemClickListener((p, v, pos, id) -> {
            if (tab == TAB_OTP && !archivedMode) showOtp(otps.get(pos));
            else if (tab == TAB_TXN && !archivedMode) { if (pos > 0) showTxn(filteredTxns().get(pos - 1)); }
            else openThread(threads.get(pos));
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            if (tab == TAB_OTP && !archivedMode) showOtp(otps.get(pos));
            else if (tab == TAB_TXN && !archivedMode) { if (pos > 0) showTxn(filteredTxns().get(pos - 1)); }
            else threadMenu(threads.get(pos));
            return true;
        });
        selectTab(archivedMode ? TAB_CHATS : tab);
    }

    private View tabCell(TextView label, View line, String text, int which) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        label.setText(text);
        label.setGravity(Gravity.CENTER);
        label.setTextSize(14);
        label.setSingleLine();
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setTypeface(null, Typeface.BOLD);
        label.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 12));
        cell.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        line.setBackground(Ui.rounded(which == TAB_OTP ? Ui.OTP_ACCENT : which == TAB_TXN ? Ui.TXN_ACCENT : Ui.PRIMARY, Ui.dp(this, 2)));
        cell.addView(line, new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 3)));
        cell.setOnClickListener(v -> selectTab(which));
        return cell;
    }

    private void selectTab(int t) {
        tab = t;
        if (!archivedMode) {
            tabChats.setTextColor(t == TAB_CHATS ? Ui.PRIMARY : Ui.subtext(this));
            tabOtp.setTextColor(t == TAB_OTP ? Ui.OTP_ACCENT : Ui.subtext(this));
            tabChatsLine.setVisibility(t == TAB_CHATS ? View.VISIBLE : View.INVISIBLE);
            tabOtpLine.setVisibility(t == TAB_OTP ? View.VISIBLE : View.INVISIBLE);
            tabTxn.setTextColor(t == TAB_TXN ? Ui.TXN_ACCENT : Ui.subtext(this));
            tabTxnLine.setVisibility(t == TAB_TXN ? View.VISIBLE : View.INVISIBLE);
            fab.setVisibility(t == TAB_CHATS ? View.VISIBLE : View.GONE);
        }
        list.setAdapter(archivedMode || t == TAB_CHATS ? threadAdapter : t == TAB_OTP ? otpAdapter : txnAdapter);
        updateEmptyText();
    }

    private void updateEmptyText() {
        if (!Sms.canRead(this)) emptyView.setText("Set this app as your default SMS app to see your messages.");
        else if (archivedMode) emptyView.setText("No archived conversations");
        else if (tab == TAB_TXN) emptyView.setText("No bank credit or debit messages found yet.");
        else if (tab == TAB_OTP) emptyView.setText("No OTPs in the last 24 hours.\n\nOTP messages land here and are deleted automatically 24 hours after they arrive.");
        else emptyView.setText("No conversations yet");
    }

    private void refreshBanner() {
        boolean def = Sms.isDefault(this);
        banner.setVisibility(def ? View.GONE : View.VISIBLE);
        bannerText.setText("This app is not your default SMS app yet, so it cannot receive or send messages "
                + "or auto-delete OTPs. Auto-forwarding to your brother keeps working either way.");
        updateEmptyText();
    }

    // ------------------------------------------------------------------ data
    private void queueReload() {
        if (reloadQueued) return;
        reloadQueued = true;
        ui.postDelayed(() -> { reloadQueued = false; reload(); }, 400);
    }

    private void reload() {
        if (bg.isShutdown()) return;
        bg.execute(() -> {
            CleanupJob.cleanup(this);
            List<Sms.Thread> all = Sms.threads(this);
            Store st = Store.get(this);
            List<Sms.Thread> pinned = new ArrayList<>(), rest = new ArrayList<>();
            for (Sms.Thread t : all) {
                if (t.archived != archivedMode) continue;
                if (!archivedMode && st.otpCountInThread(t.id) >= t.count) continue; // OTP-only chats live in the OTP tab
                (t.pinned && !archivedMode ? pinned : rest).add(t);
            }
            pinned.addAll(rest);
            List<Txn> tx = archivedMode ? new ArrayList<>() : Txn.load(this);
            List<Store.OtpRow> o = st.otps("ts>=?", new String[]{"" + (System.currentTimeMillis() - Otp.LIFETIME_MS)});
            ui.post(() -> {
                threads.clear();
                threads.addAll(pinned);
                otps.clear();
                otps.addAll(o);
                txns.clear();
                txns.addAll(tx);
                txnAdapter.notifyDataSetChanged();
                if (tabOtp != null) tabOtp.setText(o.isEmpty() ? "OTP" : "OTP (" + o.size() + ")");
                threadAdapter.notifyDataSetChanged();
                otpAdapter.notifyDataSetChanged();
                int unread = 0;
                for (Sms.Thread t : threads) if (t.unread > 0) unread++;
                if (tabChats != null) tabChats.setText(unread == 0 ? "Conversations" : "Conversations (" + unread + ")");
            });
        });
    }

    private void openThread(Sms.Thread t) {
        startActivity(new Intent(this, ConversationActivity.class).putExtra(ConversationActivity.EXTRA_THREAD, t.id));
    }

    // ------------------------------------------------------------------ conversation actions
    private void threadMenu(Sms.Thread t) {
        List<String> items = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        Store st = Store.get(this);
        if (!archivedMode) {
            items.add(t.pinned ? "Unpin" : "Pin to top");
            acts.add(() -> { st.set(Store.PINNED, t.id, !t.pinned); reload(); });
        }
        items.add(t.archived ? "Unarchive" : "Archive");
        acts.add(() -> {
            st.set(Store.ARCHIVED, t.id, !t.archived);
            Toast.makeText(this, t.archived ? "Moved back to Conversations" : "Archived", Toast.LENGTH_SHORT).show();
            reload();
        });
        items.add(t.unread > 0 ? "Mark as read" : "Mark as unread");
        acts.add(() -> bg.execute(() -> { if (t.unread > 0) Sms.markRead(this, t.id); else Sms.markUnread(this, t.id); ui.post(this::reload); }));
        items.add(t.muted ? "Unmute notifications" : "Mute notifications");
        acts.add(() -> { st.set(Store.MUTED, t.id, !t.muted); reload(); });
        if (!t.isGroup() && !t.addresses.isEmpty()) {
            items.add("Block " + t.title);
            acts.add(() -> confirmBlock(this, t.addresses.get(0), t.id, this::reload));
        }
        items.add("Delete");
        acts.add(() -> new AlertDialog.Builder(this)
                .setTitle("Delete this conversation?")
                .setMessage("All messages with " + t.title + " move to Deleted messages, where they stay for "
                        + Store.TRASH_DAYS + " days before being removed for good.")
                .setPositiveButton("Delete", (d, w) -> bg.execute(() -> { Sms.trashThread(this, t.id); ui.post(this::reload); }))
                .setNegativeButton("Cancel", null).show());
        new AlertDialog.Builder(this).setTitle(t.title)
                .setItems(items.toArray(new String[0]), (d, w) -> {
                    String it = items.get(w);
                    boolean needsDefault = it.startsWith("Mark") || it.startsWith("Block") || it.equals("Delete");
                    if (needsDefault && !requireDefault()) return;
                    acts.get(w).run();
                })
                .show();
    }

    static void confirmBlock(Activity a, String address, long threadId, Runnable after) {
        new AlertDialog.Builder(a)
                .setTitle("Block " + Contacts.name(a, address) + "?")
                .setMessage("You won't get messages or calls from this number. The conversation is moved to Archived.")
                .setPositiveButton("Block", (d, w) -> {
                    try {
                        android.content.ContentValues v = new android.content.ContentValues();
                        v.put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, address);
                        a.getContentResolver().insert(BlockedNumberContract.BlockedNumbers.CONTENT_URI, v);
                        Store.get(a).set(Store.ARCHIVED, threadId, true);
                        Toast.makeText(a, "Blocked", Toast.LENGTH_SHORT).show();
                    } catch (Exception e) {
                        Toast.makeText(a, "Could not block. Set this app as default SMS app first.", Toast.LENGTH_LONG).show();
                    }
                    if (after != null) after.run();
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ------------------------------------------------------------------ OTP actions
    private void showOtp(Store.OtpRow r) {
        long left = r.ts + Otp.LIFETIME_MS - System.currentTimeMillis();
        new AlertDialog.Builder(this)
                .setTitle(Contacts.name(this, r.address))
                .setMessage(r.body + "\n\nReceived " + Ui.fullTime(this, r.ts) + "\nAuto-deletes in " + Ui.duration(left))
                .setPositiveButton("Copy " + r.code, (d, w) -> copy(r.code))
                .setNeutralButton("More", (d, w) -> otpMore(r))
                .setNegativeButton("Close", null)
                .show();
    }

    private void otpMore(Store.OtpRow r) {
        String[] items = {"Open conversation", "Keep this message (don't auto-delete)", "Delete now"};
        new AlertDialog.Builder(this).setItems(items, (d, w) -> {
            if (w == 0) {
                startActivity(new Intent(this, ConversationActivity.class).putExtra(ConversationActivity.EXTRA_THREAD, r.threadId));
            } else if (w == 1) {
                Store.get(this).untrackOtp(r.smsId);
                Toast.makeText(this, "Kept. It now lives in Conversations.", Toast.LENGTH_SHORT).show();
                reload();
            } else if (requireDefault()) {
                bg.execute(() -> {
                    Sms.deleteMessage(this, Uri.withAppendedPath(Sms.SMS, "" + r.smsId));
                    Store.get(this).untrackOtp(r.smsId);
                    Notifier.cancelOtp(this, r.smsId);
                    ui.post(this::reload);
                });
            }
        }).show();
    }

    private void copy(String code) {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("OTP", code));
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "Copied " + code, Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------------ default app + permissions
    private void firstRunChecks() {
        if (!Sms.isDefault(this) && !Prefs.get(this).getBoolean("asked_default", false)) {
            Prefs.get(this).edit().putBoolean("asked_default", true).apply();
            requestDefault();
        } else {
            requestMissingPerms();
        }
    }

    boolean requireDefault() {
        if (Sms.isDefault(this)) return true;
        new AlertDialog.Builder(this)
                .setMessage("Only the default SMS app can do this. Set this app as default?")
                .setPositiveButton("Set as default", (d, w) -> requestDefault())
                .setNegativeButton("Cancel", null).show();
        return false;
    }

    private void requestDefault() {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                RoleManager rm = getSystemService(RoleManager.class);
                startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_SMS), REQ_ROLE);
            } else {
                startActivityForResult(new Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                        .putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, getPackageName()), REQ_ROLE);
            }
        } catch (Exception e) {
            Toast.makeText(this, "Open Settings > Apps > Default apps > SMS app, and choose this app", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_ROLE) return;
        if (Sms.isDefault(this)) {
            bg.execute(() -> seedRecentOtps(this));
            requestMissingPerms();
        } else {
            new AlertDialog.Builder(this)
                    .setTitle("Not set as default")
                    .setMessage("If Android did not show the choice, it may be blocking this app because it was installed "
                            + "from a file. Open App info, tap ⋮ at the top right, choose \"Allow restricted settings\", "
                            + "then come back and tap \"Set as default SMS app\" again.")
                    .setPositiveButton("Open App info", (d, w) -> startActivity(new Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null))))
                    .setNegativeButton("Later", null).show();
        }
        refreshBanner();
        reload();
    }

    private void requestMissingPerms() {
        List<String> need = new ArrayList<>();
        String[] wanted = Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS,
                Manifest.permission.READ_CONTACTS, Manifest.permission.READ_PHONE_STATE, Manifest.permission.POST_NOTIFICATIONS}
                : new String[]{Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS,
                Manifest.permission.READ_CONTACTS, Manifest.permission.READ_PHONE_STATE};
        for (String p : wanted) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        Contacts.clearCache();
        refreshBanner();
        reload();
    }

    /** OTPs that arrived in the last 24 hours before this app became default also go to the OTP tab. */
    static void seedRecentOtps(Activity a) {
        long since = System.currentTimeMillis() - Otp.LIFETIME_MS;
        Store st = Store.get(a);
        java.util.Set<Long> known = st.otpSmsIds();
        try (Cursor c = a.getContentResolver().query(Sms.SMS, new String[]{"_id", "thread_id", "address", "body", "date"},
                "type=1 AND date>?", new String[]{"" + since}, null)) {
            while (c != null && c.moveToNext()) {
                if (known.contains(c.getLong(0))) continue;
                String code = Otp.extract(c.getString(3));
                if (code != null) st.trackOtp(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), code, c.getLong(4));
            }
        } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------ menu
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (archivedMode) return true;
        menu.add(0, 1, 0, "Search").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, 8, 0, "Sent messages");
        menu.add(0, 2, 0, "Starred messages");
        menu.add(0, 3, 0, "Archived");
        menu.add(0, 9, 0, "Deleted messages");
        menu.add(0, 4, 0, "Mark all as read");
        menu.add(0, 5, 0, "Blocked numbers");
        menu.add(0, 6, 0, "Auto-forward OTPs");
        menu.add(0, 7, 0, "Settings");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case android.R.id.home: finish(); return true;
            case 1: startActivity(new Intent(this, SearchActivity.class)); return true;
            case 2: startActivity(new Intent(this, SearchActivity.class).putExtra(SearchActivity.EXTRA_STARRED, true)); return true;
            case 3: startActivity(new Intent(this, MainActivity.class).putExtra(EXTRA_ARCHIVED, true)); return true;
            case 4: if (requireDefault()) bg.execute(() -> { Sms.markAllRead(this); ui.post(this::reload); }); return true;
            case 5:
                try {
                    startActivity(getSystemService(TelecomManager.class).createManageBlockedNumbersIntent());
                } catch (Exception e) {
                    Toast.makeText(this, "Not available on this phone", Toast.LENGTH_SHORT).show();
                }
                return true;
            case 6: startActivity(new Intent(this, ForwardSettingsActivity.class)); return true;
            case 7: startActivity(new Intent(this, SettingsActivity.class)); return true;
            case 9: startActivity(new Intent(this, TrashActivity.class)); return true;
            case 8: startActivity(new Intent(this, SearchActivity.class).putExtra(SearchActivity.EXTRA_SENT, true)); return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ------------------------------------------------------------------ adapters
    private class ThreadAdapter extends BaseAdapter {
        @Override public int getCount() { return threads.size(); }
        @Override public Object getItem(int i) { return threads.get(i); }
        @Override public long getItemId(int i) { return threads.get(i).id; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            Sms.Thread t = threads.get(pos);
            Row row = convert instanceof Row ? (Row) convert : new Row();
            row.bind(t);
            return row;
        }
    }

    private class Row extends LinearLayout {
        final FrameLayout avatarBox = new FrameLayout(MainActivity.this);
        final TextView title = new TextView(MainActivity.this), snippet = new TextView(MainActivity.this),
                time = new TextView(MainActivity.this), badge = new TextView(MainActivity.this), icons = new TextView(MainActivity.this);

        Row() {
            super(MainActivity.this);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            int p = Ui.dp(getContext(), 16);
            setPadding(p, Ui.dp(getContext(), 10), p, Ui.dp(getContext(), 10));
            addView(avatarBox, new LayoutParams(Ui.dp(getContext(), 48), Ui.dp(getContext(), 48)));
            LinearLayout mid = new LinearLayout(getContext());
            mid.setOrientation(VERTICAL);
            mid.setPadding(Ui.dp(getContext(), 14), 0, Ui.dp(getContext(), 8), 0);
            title.setTextSize(16);
            title.setSingleLine();
            title.setEllipsize(TextUtils.TruncateAt.END);
            snippet.setTextSize(14);
            snippet.setMaxLines(2);
            snippet.setEllipsize(TextUtils.TruncateAt.END);
            mid.addView(title);
            mid.addView(snippet);
            addView(mid, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout right = new LinearLayout(getContext());
            right.setOrientation(VERTICAL);
            right.setGravity(Gravity.END);
            time.setTextSize(12);
            icons.setTextSize(12);
            badge.setTextSize(11);
            badge.setTextColor(0xFFFFFFFF);
            badge.setTypeface(null, Typeface.BOLD);
            badge.setGravity(Gravity.CENTER);
            badge.setMinWidth(Ui.dp(getContext(), 20));
            badge.setPadding(Ui.dp(getContext(), 6), Ui.dp(getContext(), 1), Ui.dp(getContext(), 6), Ui.dp(getContext(), 1));
            badge.setBackground(Ui.rounded(Ui.PRIMARY, Ui.dp(getContext(), 10)));
            right.addView(time);
            LinearLayout r2 = new LinearLayout(getContext());
            r2.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            r2.addView(icons);
            r2.addView(badge);
            right.addView(r2);
            addView(right);
        }

        void bind(Sms.Thread t) {
            avatarBox.removeAllViews();
            avatarBox.addView(Ui.avatar(getContext(), t.isGroup() ? "👥" : t.title, t.key(), 48),
                    new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (t.isGroup()) ((TextView) avatarBox.getChildAt(0)).setText("👥");
            boolean unread = t.unread > 0;
            title.setText(t.title);
            title.setTextColor(Ui.text(getContext()));
            title.setTypeface(null, unread ? Typeface.BOLD : Typeface.NORMAL);
            snippet.setText(t.hasDraft ? "Draft: " + t.snippet : t.snippet);
            snippet.setTextColor(t.hasDraft ? Ui.DANGER : unread ? Ui.text(getContext()) : Ui.subtext(getContext()));
            snippet.setTypeface(null, unread ? Typeface.BOLD : Typeface.NORMAL);
            time.setText(Ui.shortTime(getContext(), t.date));
            time.setTextColor(unread ? Ui.PRIMARY : Ui.subtext(getContext()));
            String ic = (t.pinned ? "📌" : "") + (t.muted ? "🔕" : "");
            icons.setText(ic);
            icons.setVisibility(ic.isEmpty() ? GONE : VISIBLE);
            badge.setText(t.unread > 99 ? "99+" : String.valueOf(t.unread));
            badge.setVisibility(unread ? VISIBLE : GONE);
        }
    }

    // ------------------------------------------------------------------ transactions
    private List<Txn> filteredTxns() {
        if (txnFilter == 0) return txns;
        List<Txn> out = new ArrayList<>();
        for (Txn t : txns) if (t.credit == (txnFilter == 1)) out.add(t);
        return out;
    }

    private void showTxn(Txn t) {
        StringBuilder sb = new StringBuilder();
        sb.append(t.credit ? "Credited " : "Debited ").append(Txn.money(t.amount)).append('\n');
        if (!t.party.isEmpty()) sb.append(t.credit ? "From: " : "To: ").append(t.party).append('\n');
        if (!t.account.isEmpty()) sb.append("Account / card: ").append(t.account).append('\n');
        if (!t.balance.isEmpty()) sb.append("Balance after: ₹").append(t.balance).append('\n');
        sb.append("Date: ").append(Ui.fullTime(this, t.date)).append("\n\n").append(t.body);
        new AlertDialog.Builder(this).setTitle(t.bank)
                .setMessage(sb.toString())
                .setPositiveButton("Open conversation", (d, w) -> startActivity(new Intent(this, ConversationActivity.class)
                        .putExtra(ConversationActivity.EXTRA_THREAD, t.threadId)
                        .putExtra(ConversationActivity.EXTRA_SCROLL_TO, "s" + t.smsId)))
                .setNegativeButton("Close", null).show();
    }

    private class TxnAdapter extends BaseAdapter {
        @Override public int getCount() { return txns.isEmpty() ? 0 : filteredTxns().size() + 1; }
        @Override public Object getItem(int i) { return i; }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return i == 0 ? 0 : 1; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            Context c = MainActivity.this;
            int p = Ui.dp(c, 14);
            if (pos == 0) return summary();
            Txn t = filteredTxns().get(pos - 1);
            LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(c, 16), Ui.dp(c, 10), Ui.dp(c, 16), Ui.dp(c, 10));
            TextView icon = new TextView(c);
            icon.setText(t.credit ? "↓" : "↑");
            icon.setTextSize(20);
            icon.setGravity(Gravity.CENTER);
            icon.setTextColor(t.credit ? Ui.CREDIT : Ui.DEBIT);
            icon.setBackground(Ui.rounded(Ui.surface(c), Ui.dp(c, 22)));
            row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(c, 44), Ui.dp(c, 44)));
            LinearLayout mid = new LinearLayout(c);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setPadding(p, 0, Ui.dp(c, 8), 0);
            TextView title = new TextView(c);
            title.setText(!t.party.isEmpty() ? t.party : (t.credit ? "Money received" : "Money spent"));
            title.setTextSize(15);
            title.setSingleLine();
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setTextColor(Ui.text(c));
            mid.addView(title);
            TextView sub = new TextView(c);
            sub.setText(t.bank + (t.account.isEmpty() ? "" : " " + t.account) + "  ·  " + Ui.shortTime(c, t.date));
            sub.setTextSize(12);
            sub.setSingleLine();
            sub.setTextColor(Ui.subtext(c));
            mid.addView(sub);
            row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout right = new LinearLayout(c);
            right.setOrientation(LinearLayout.VERTICAL);
            right.setGravity(Gravity.END);
            TextView amt = new TextView(c);
            amt.setText((t.credit ? "+ " : "− ") + Txn.money(t.amount));
            amt.setTextSize(16);
            amt.setTypeface(null, Typeface.BOLD);
            amt.setTextColor(t.credit ? Ui.CREDIT : Ui.DEBIT);
            right.addView(amt);
            if (!t.balance.isEmpty()) {
                TextView bal = new TextView(c);
                bal.setText("Bal ₹" + t.balance);
                bal.setTextSize(11);
                bal.setTextColor(Ui.subtext(c));
                right.addView(bal);
            }
            row.addView(right);
            return row;
        }

        private View summary() {
            Context c = MainActivity.this;
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.set(java.util.Calendar.DAY_OF_MONTH, 1);
            cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
            cal.set(java.util.Calendar.MINUTE, 0);
            cal.set(java.util.Calendar.SECOND, 0);
            long monthStart = cal.getTimeInMillis();
            double in = 0, out = 0;
            for (Txn t : txns) if (t.date >= monthStart) { if (t.credit) in += t.amount; else out += t.amount; }

            LinearLayout box = new LinearLayout(c);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 4));
            LinearLayout card = new LinearLayout(c);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(Ui.dp(c, 16), Ui.dp(c, 12), Ui.dp(c, 16), Ui.dp(c, 12));
            card.setBackground(Ui.rounded(Ui.surface(c), Ui.dp(c, 16)));
            TextView h = new TextView(c);
            h.setText("This month (" + android.text.format.DateFormat.format("MMMM", monthStart) + ")");
            h.setTextColor(Ui.subtext(c));
            h.setTextSize(12);
            card.addView(h);
            LinearLayout nums = new LinearLayout(c);
            nums.addView(stat("Credited", "+ " + Txn.money(in), Ui.CREDIT), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            nums.addView(stat("Debited", "− " + Txn.money(out), Ui.DEBIT), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            card.addView(nums);
            box.addView(card);

            LinearLayout chips = new LinearLayout(c);
            chips.setPadding(0, Ui.dp(c, 8), 0, 0);
            String[] names = {"All", "Credited", "Debited"};
            for (int i = 0; i < 3; i++) {
                int which = i;
                TextView chip = new TextView(c);
                chip.setText(names[i]);
                chip.setTextSize(13);
                chip.setPadding(Ui.dp(c, 14), Ui.dp(c, 6), Ui.dp(c, 14), Ui.dp(c, 6));
                boolean on = txnFilter == i;
                chip.setTextColor(on ? 0xFFFFFFFF : Ui.text(c));
                chip.setBackground(Ui.rounded(on ? Ui.TXN_ACCENT : Ui.surface(c), Ui.dp(c, 16)));
                chip.setOnClickListener(v -> { txnFilter = which; notifyDataSetChanged(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 0, Ui.dp(c, 8), 0);
                chips.addView(chip, lp);
            }
            box.addView(chips);
            return box;
        }

        private View stat(String label, String value, int color) {
            Context c = MainActivity.this;
            LinearLayout l = new LinearLayout(c);
            l.setOrientation(LinearLayout.VERTICAL);
            l.setPadding(0, Ui.dp(c, 6), 0, 0);
            TextView v = new TextView(c);
            v.setText(value);
            v.setTextSize(18);
            v.setTypeface(null, Typeface.BOLD);
            v.setTextColor(color);
            TextView k = new TextView(c);
            k.setText(label);
            k.setTextSize(12);
            k.setTextColor(Ui.subtext(c));
            l.addView(v);
            l.addView(k);
            return l;
        }
    }

    private class OtpAdapter extends BaseAdapter {
        @Override public int getCount() { return otps.size(); }
        @Override public Object getItem(int i) { return otps.get(i); }
        @Override public long getItemId(int i) { return otps.get(i).smsId; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            Store.OtpRow r = otps.get(pos);
            int p = Ui.dp(MainActivity.this, 14);
            LinearLayout outer = new LinearLayout(MainActivity.this);
            outer.setPadding(Ui.dp(MainActivity.this, 12), Ui.dp(MainActivity.this, 6), Ui.dp(MainActivity.this, 12), Ui.dp(MainActivity.this, 6));
            LinearLayout card = new LinearLayout(MainActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(p, p, p, p);
            card.setBackground(Ui.rounded(Ui.otpBg(MainActivity.this), Ui.dp(MainActivity.this, 16)));
            outer.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LinearLayout top = new LinearLayout(MainActivity.this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView who = new TextView(MainActivity.this);
            who.setText(Contacts.name(MainActivity.this, r.address));
            who.setTypeface(null, Typeface.BOLD);
            who.setTextColor(Ui.text(MainActivity.this));
            top.addView(who, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView when = new TextView(MainActivity.this);
            when.setTextSize(12);
            when.setTextColor(Ui.subtext(MainActivity.this));
            when.setText(Ui.shortTime(MainActivity.this, r.ts));
            top.addView(when);
            card.addView(top);

            LinearLayout mid = new LinearLayout(MainActivity.this);
            mid.setGravity(Gravity.CENTER_VERTICAL);
            mid.setPadding(0, Ui.dp(MainActivity.this, 6), 0, Ui.dp(MainActivity.this, 4));
            TextView code = new TextView(MainActivity.this);
            code.setText(r.code);
            code.setTextSize(28);
            code.setLetterSpacing(0.12f);
            code.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            code.setTextColor(Ui.OTP_ACCENT);
            mid.addView(code, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            Button copy = new Button(MainActivity.this);
            copy.setText("Copy");
            copy.setAllCaps(false);
            copy.setTextColor(0xFFFFFFFF);
            copy.setBackground(Ui.rounded(Ui.OTP_ACCENT, Ui.dp(MainActivity.this, 18)));
            copy.setFocusable(false);
            copy.setOnClickListener(v -> copy(r.code));
            mid.addView(copy, new LinearLayout.LayoutParams(Ui.dp(MainActivity.this, 84), Ui.dp(MainActivity.this, 38)));
            card.addView(mid);

            TextView body = new TextView(MainActivity.this);
            body.setText(r.body);
            body.setMaxLines(2);
            body.setEllipsize(TextUtils.TruncateAt.END);
            body.setTextColor(Ui.subtext(MainActivity.this));
            body.setTextSize(13);
            card.addView(body);

            TextView exp = new TextView(MainActivity.this);
            long left = r.ts + Otp.LIFETIME_MS - System.currentTimeMillis();
            exp.setText("🕒 Auto-deletes in " + Ui.duration(left));
            exp.setTextSize(12);
            exp.setTextColor(Ui.subtext(MainActivity.this));
            exp.setPadding(0, Ui.dp(MainActivity.this, 6), 0, 0);
            card.addView(exp);
            outer.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            copy.setClickable(true);
            return outer;
        }
    }
}
