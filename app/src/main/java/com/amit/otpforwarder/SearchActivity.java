package com.amit.otpforwarder;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Search all messages and contacts, or (with EXTRA_STARRED) list starred messages. */
public class SearchActivity extends BaseActivity {
    static final String EXTRA_STARRED = "starred", EXTRA_SENT = "sent";
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Object[]> results = new ArrayList<>(); // {threadId(Long), title, body, date(Long), key}
    private final Adapter adapter = new Adapter();
    private TextView empty;
    private boolean starred, sent;
    private int generation;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        starred = getIntent().getBooleanExtra(EXTRA_STARRED, false);
        sent = getIntent().getBooleanExtra(EXTRA_SENT, false);
        setTitle(sent ? "Sent messages" : starred ? "Starred messages" : "Search");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.bg(this));
        int p = Ui.dp(this, 16);
        if (!starred && !sent) {
            EditText q = new EditText(this);
            q.setHint("Search messages and people");
            q.setSingleLine();
            q.setTextColor(Ui.text(this));
            q.setHintTextColor(Ui.subtext(this));
            q.setBackground(Ui.rounded(Ui.surface(this), Ui.dp(this, 24)));
            q.setPadding(p, Ui.dp(this, 10), p, Ui.dp(this, 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 6));
            root.addView(q, lp);
            q.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c) { }
                @Override public void onTextChanged(CharSequence s, int a, int b2, int c) { }
                @Override public void afterTextChanged(Editable s) { search(s.toString().trim()); }
            });
            q.requestFocus();
        }
        empty = new TextView(this);
        empty.setPadding(p, p, p, p);
        empty.setTextColor(Ui.subtext(this));
        root.addView(empty);
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setDivider(null);
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        list.setOnItemClickListener((pa, v, pos, id) -> {
            Object[] r = results.get(pos);
            startActivity(new Intent(this, ConversationActivity.class)
                    .putExtra(ConversationActivity.EXTRA_THREAD, (Long) r[0])
                    .putExtra(ConversationActivity.EXTRA_SCROLL_TO, (String) r[4]));
        });
        setContentView(root);
        if (sent) loadSent(); else if (starred) loadStarred(); else empty.setText("Type to search");
    }

    @Override
    protected void onResume() { super.onResume(); if (sent) loadSent(); else if (starred) loadStarred(); }

    /** Everything you sent, newest first, with its delivery status. */
    private void loadSent() {
        bg.execute(() -> {
            List<Object[]> out = new ArrayList<>();
            try (Cursor c = getContentResolver().query(Sms.SMS, new String[]{"_id", "thread_id", "address", "body", "date", "type", "status"},
                    "type IN (2,4,5,6)", null, "date DESC LIMIT 1000")) {
                while (c != null && c.moveToNext()) {
                    int type = c.getInt(5);
                    int status = c.isNull(6) ? -1 : c.getInt(6);
                    String tick = type == 5 ? "  ⚠ Not sent" : type != 2 ? "  🕓" : status == 0 ? "  ✓✓" : "  ✓";
                    out.add(new Object[]{c.getLong(1), "To " + Contacts.name(this, c.getString(2)) + tick, c.getString(3),
                            c.getLong(4), "s" + c.getLong(0)});
                }
            } catch (Exception ignored) { }
            ui.post(() -> show(out, "You haven't sent any messages from this phone yet."));
        });
    }

    private void loadStarred() {
        bg.execute(() -> {
            List<Object[]> out = new ArrayList<>();
            try (Cursor c = Store.get(this).stars()) {
                while (c.moveToNext()) {
                    String addr = c.getString(c.getColumnIndexOrThrow("address"));
                    long t = c.getLong(c.getColumnIndexOrThrow("thread_id"));
                    String who = addr == null || addr.isEmpty() ? "You → " + Contacts.names(this, Sms.threadAddresses(this, t)) : Contacts.name(this, addr);
                    out.add(new Object[]{t, who, c.getString(c.getColumnIndexOrThrow("body")),
                            c.getLong(c.getColumnIndexOrThrow("ts")), c.getString(c.getColumnIndexOrThrow("msg_key"))});
                }
            }
            ui.post(() -> show(out, "No starred messages. Long-press a message and tap Star to keep it here."));
        });
    }

    private void search(String q) {
        int gen = ++generation;
        if (q.length() < 2) { show(new ArrayList<>(), "Type to search"); return; }
        bg.execute(() -> {
            if (gen != generation) return;
            List<Object[]> out = new ArrayList<>();
            String lq = q.toLowerCase(Locale.ROOT);
            for (Sms.Thread t : Sms.threads(this)) {
                if (t.title.toLowerCase(Locale.ROOT).contains(lq) || TextUtils.join(" ", t.addresses).contains(q)) {
                    out.add(new Object[]{t.id, t.title, "Conversation", t.date, null});
                }
            }
            for (Sms.Msg m : Sms.search(this, q, 200)) {
                String who = m.incoming() ? Contacts.name(this, m.address) : "You → " + Contacts.name(this, m.address);
                out.add(new Object[]{m.threadId, who, m.body, m.date, m.key()});
            }
            ui.post(() -> { if (gen == generation) show(out, "No results for \"" + q + "\""); });
        });
    }

    private void show(List<Object[]> out, String emptyText) {
        results.clear();
        results.addAll(out);
        adapter.notifyDataSetChanged();
        empty.setText(emptyText);
        empty.setVisibility(out.isEmpty() ? View.VISIBLE : View.GONE);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) { finish(); return true; }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onDestroy() { super.onDestroy(); bg.shutdown(); }

    private class Adapter extends BaseAdapter {
        @Override public int getCount() { return results.size(); }
        @Override public Object getItem(int i) { return results.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            Object[] r = results.get(pos);
            LinearLayout row = new LinearLayout(SearchActivity.this);
            row.setOrientation(LinearLayout.VERTICAL);
            int p = Ui.dp(SearchActivity.this, 16);
            row.setPadding(p, Ui.dp(SearchActivity.this, 10), p, Ui.dp(SearchActivity.this, 10));
            LinearLayout top = new LinearLayout(SearchActivity.this);
            TextView who = new TextView(SearchActivity.this);
            who.setText((String) r[1]);
            who.setTypeface(null, Typeface.BOLD);
            who.setTextColor(Ui.text(SearchActivity.this));
            top.addView(who, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView when = new TextView(SearchActivity.this);
            when.setText(Ui.shortTime(SearchActivity.this, (Long) r[3]));
            when.setTextSize(12);
            when.setTextColor(Ui.subtext(SearchActivity.this));
            top.addView(when);
            row.addView(top);
            TextView body = new TextView(SearchActivity.this);
            body.setText((String) r[2]);
            body.setMaxLines(3);
            body.setEllipsize(TextUtils.TruncateAt.END);
            body.setTextColor(Ui.subtext(SearchActivity.this));
            row.addView(body);
            return row;
        }
    }
}
