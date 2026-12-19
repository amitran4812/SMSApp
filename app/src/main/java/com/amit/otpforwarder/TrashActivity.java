package com.amit.otpforwarder;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Telephony;
import android.text.TextUtils;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Deleted messages bin: items stay 20 days, then are removed for good. Restore or delete forever. */
public class TrashActivity extends BaseActivity {
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Store.Trashed> items = new ArrayList<>();
    private final Adapter adapter = new Adapter();
    private TextView empty;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Deleted messages");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.bg(this));
        int p = Ui.dp(this, 16);
        TextView info = new TextView(this);
        info.setText("Deleted messages stay here for " + Store.TRASH_DAYS + " days, then are removed for good. "
                + "Tap one to restore it. (OTPs removed by the 24-hour auto-delete don't come here.)");
        info.setTextSize(12);
        info.setTextColor(Ui.subtext(this));
        info.setPadding(p, Ui.dp(this, 10), p, Ui.dp(this, 6));
        root.addView(info);
        empty = new TextView(this);
        empty.setText("Nothing deleted in the last " + Store.TRASH_DAYS + " days");
        empty.setTextColor(Ui.subtext(this));
        empty.setPadding(p, p, p, p);
        root.addView(empty);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setAdapter(adapter);
        list.setOnItemClickListener((pa, v, pos, id) -> itemMenu(items.get(pos)));
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        load();
    }

    private void load() {
        bg.execute(() -> {
            Store.get(this).purgeTrash();
            List<Store.Trashed> t = Store.get(this).trash();
            ui.post(() -> {
                items.clear();
                items.addAll(t);
                adapter.notifyDataSetChanged();
                empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
            });
        });
    }

    private boolean needDefault() {
        if (Sms.isDefault(this)) return false;
        Toast.makeText(this, "Set this app as default SMS app first", Toast.LENGTH_LONG).show();
        return true;
    }

    private void itemMenu(Store.Trashed t) {
        new AlertDialog.Builder(this).setTitle(Contacts.name(this, t.address))
                .setMessage(t.body)
                .setPositiveButton("Restore", (d, w) -> {
                    if (needDefault()) return;
                    bg.execute(() -> {
                        boolean ok = Sms.restore(this, t);
                        ui.post(() -> { Toast.makeText(this, ok ? "Restored to its chat" : "Couldn't restore", Toast.LENGTH_SHORT).show(); load(); });
                    });
                })
                .setNeutralButton("Delete forever", (d, w) -> bg.execute(() -> { Store.get(this).removeTrash(t.id); ui.post(this::load); }))
                .setNegativeButton("Close", null).show();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, "Restore all");
        menu.add(0, 2, 0, "Empty bin");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case android.R.id.home: finish(); return true;
            case 1:
                if (needDefault() || items.isEmpty()) return true;
                bg.execute(() -> {
                    int n = 0;
                    for (Store.Trashed t : Store.get(this).trash()) if (Sms.restore(this, t)) n++;
                    int fn = n;
                    ui.post(() -> { Toast.makeText(this, "Restored " + fn + " messages", Toast.LENGTH_SHORT).show(); load(); });
                });
                return true;
            case 2:
                if (items.isEmpty()) return true;
                new AlertDialog.Builder(this).setTitle("Empty the bin?")
                        .setMessage(items.size() + " messages will be removed for good.")
                        .setPositiveButton("Empty", (d, w) -> bg.execute(() -> { Store.get(this).emptyTrash(); ui.post(this::load); }))
                        .setNegativeButton("Cancel", null).show();
                return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onDestroy() { super.onDestroy(); bg.shutdown(); }

    private class Adapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return items.get(i).id; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            Store.Trashed t = items.get(pos);
            LinearLayout row = new LinearLayout(TrashActivity.this);
            row.setOrientation(LinearLayout.VERTICAL);
            int p = Ui.dp(TrashActivity.this, 16);
            row.setPadding(p, Ui.dp(TrashActivity.this, 10), p, Ui.dp(TrashActivity.this, 10));
            LinearLayout top = new LinearLayout(TrashActivity.this);
            TextView who = new TextView(TrashActivity.this);
            boolean in = t.type == Telephony.Sms.MESSAGE_TYPE_INBOX;
            who.setText((in ? "" : "You → ") + Contacts.name(TrashActivity.this, t.address));
            who.setTypeface(null, Typeface.BOLD);
            who.setTextColor(Ui.text(TrashActivity.this));
            top.addView(who, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView when = new TextView(TrashActivity.this);
            when.setText(Ui.shortTime(TrashActivity.this, t.date));
            when.setTextSize(12);
            when.setTextColor(Ui.subtext(TrashActivity.this));
            top.addView(when);
            row.addView(top);
            TextView body = new TextView(TrashActivity.this);
            body.setText(t.body);
            body.setMaxLines(2);
            body.setEllipsize(TextUtils.TruncateAt.END);
            body.setTextColor(Ui.subtext(TrashActivity.this));
            row.addView(body);
            long daysLeft = Math.max(0, (t.deletedAt + Store.TRASH_MS - System.currentTimeMillis()) / (24L * 60 * 60 * 1000));
            TextView left = new TextView(TrashActivity.this);
            left.setText("🗑 Removed for good in " + (daysLeft == 0 ? "less than a day" : daysLeft + (daysLeft == 1 ? " day" : " days")));
            left.setTextSize(11);
            left.setTextColor(Ui.DANGER);
            row.addView(left);
            return row;
        }
    }
}
