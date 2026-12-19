package com.amit.otpforwarder;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Start a chat: search contacts or type a number. "Create group" lets you pick several people. */
public class NewConversationActivity extends BaseActivity {
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<String[]> all = new ArrayList<>();   // {name, number}
    private final List<String[]> shown = new ArrayList<>();
    private final Map<String, String> picked = new LinkedHashMap<>(); // number -> name
    private boolean groupMode;
    private EditText to;
    private TextView pickedView;
    private Button groupButton, nextButton;
    private final Adapter adapter = new Adapter();
    private String shareText;
    private Uri shareImage;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("New conversation");
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        Intent in = getIntent();
        shareText = in.getStringExtra(ConversationActivity.EXTRA_TEXT);
        shareImage = in.getParcelableExtra(ConversationActivity.EXTRA_IMAGE);
        if (Intent.ACTION_SEND.equals(in.getAction())) {
            shareText = in.getStringExtra(Intent.EXTRA_TEXT);
            shareImage = in.getParcelableExtra(Intent.EXTRA_STREAM);
            setTitle("Send to…");
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.bg(this));
        int p = Ui.dp(this, 16);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(p, Ui.dp(this, 8), Ui.dp(this, 8), 0);
        TextView toLabel = new TextView(this);
        toLabel.setText("To");
        toLabel.setTextColor(Ui.subtext(this));
        top.addView(toLabel);
        to = new EditText(this);
        to.setHint("Type a name, phone number or email");
        to.setSingleLine();
        to.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME);
        to.setTextColor(Ui.text(this));
        to.setHintTextColor(Ui.subtext(this));
        top.addView(to, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button dial = new Button(this);
        dial.setText("123");
        dial.setAllCaps(false);
        dial.setBackground(null);
        dial.setTextColor(Ui.PRIMARY);
        dial.setOnClickListener(v -> {
            boolean phone = (to.getInputType() & InputType.TYPE_CLASS_PHONE) == InputType.TYPE_CLASS_PHONE;
            to.setInputType(phone ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PERSON_NAME : InputType.TYPE_CLASS_PHONE);
            dial.setText(phone ? "123" : "ABC");
        });
        top.addView(dial);
        root.addView(top);

        pickedView = new TextView(this);
        pickedView.setPadding(p, 0, p, 0);
        pickedView.setTextColor(Ui.PRIMARY);
        pickedView.setVisibility(View.GONE);
        root.addView(pickedView);

        LinearLayout actions = new LinearLayout(this);
        actions.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        groupButton = new Button(this);
        groupButton.setText("👥  Create group");
        groupButton.setAllCaps(false);
        groupButton.setBackground(null);
        groupButton.setTextColor(Ui.PRIMARY);
        groupButton.setOnClickListener(v -> { groupMode = !groupMode; refreshGroupUi(); });
        actions.addView(groupButton);
        nextButton = new Button(this);
        nextButton.setText("Next  →");
        nextButton.setAllCaps(false);
        nextButton.setTextColor(0xFFFFFFFF);
        nextButton.setBackground(Ui.rounded(Ui.PRIMARY, Ui.dp(this, 18)));
        nextButton.setOnClickListener(v -> openChat(new ArrayList<>(picked.keySet())));
        nextButton.setVisibility(View.GONE);
        actions.addView(nextButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 40)));
        root.addView(actions);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        list.setOnItemClickListener((pa, v, pos, id) -> {
            String[] c = shown.get(pos);
            if (groupMode) {
                if (picked.containsKey(c[1])) picked.remove(c[1]); else picked.put(c[1], c[0]);
                to.setText("");
                refreshGroupUi();
            } else {
                List<String> one = new ArrayList<>();
                one.add(c[1]);
                openChat(one);
            }
        });
        setContentView(root);

        to.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c) { }
            @Override public void afterTextChanged(Editable s) { filter(); }
        });
        to.setOnEditorActionListener((v, actionId, e) -> {
            String t = to.getText().toString().trim();
            if (looksLikeNumber(t)) {
                if (groupMode) { picked.put(t, t); to.setText(""); refreshGroupUi(); }
                else { List<String> one = new ArrayList<>(); one.add(t); openChat(one); }
                return true;
            }
            return false;
        });
        to.requestFocus();
        loadContacts();
    }

    private void refreshGroupUi() {
        groupButton.setText(groupMode ? "Cancel group" : "👥  Create group");
        nextButton.setVisibility(groupMode && !picked.isEmpty() ? View.VISIBLE : View.GONE);
        pickedView.setVisibility(picked.isEmpty() ? View.GONE : View.VISIBLE);
        pickedView.setText(TextUtils.join(", ", picked.values()));
        adapter.notifyDataSetChanged();
    }

    private static boolean looksLikeNumber(String s) {
        return s.replaceAll("[^0-9]", "").length() >= 3 && s.matches("[0-9+()\\-\\s*#]+");
    }

    private void loadContacts() {
        if (!Contacts.allowed(this)) { filter(); return; }
        bg.execute(() -> {
            List<String[]> out = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            try (Cursor c = getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                    null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC")) {
                while (c != null && c.moveToNext()) {
                    String name = c.getString(0), num = c.getString(1);
                    if (num == null) continue;
                    if (!seen.add((name + "|" + Contacts.key(num)))) continue;
                    out.add(new String[]{name == null ? num : name, num});
                }
            } catch (Exception ignored) { }
            ui.post(() -> { all.clear(); all.addAll(out); filter(); });
        });
    }

    private void filter() {
        String q = to.getText().toString().trim().toLowerCase(Locale.ROOT);
        String digits = q.replaceAll("[^0-9]", "");
        shown.clear();
        if (looksLikeNumber(q)) shown.add(new String[]{"Send to " + to.getText().toString().trim(), to.getText().toString().trim()});
        for (String[] c : all) {
            if (q.isEmpty() || c[0].toLowerCase(Locale.ROOT).contains(q)
                    || (!digits.isEmpty() && c[1].replaceAll("[^0-9]", "").contains(digits))) shown.add(c);
            if (shown.size() > 400) break;
        }
        adapter.notifyDataSetChanged();
    }

    private void openChat(List<String> numbers) {
        if (numbers.isEmpty()) return;
        Intent i = new Intent(this, ConversationActivity.class)
                .putExtra(ConversationActivity.EXTRA_ADDRESSES, numbers.toArray(new String[0]));
        if (shareText != null) i.putExtra(ConversationActivity.EXTRA_TEXT, shareText);
        if (shareImage != null) {
            i.putExtra(ConversationActivity.EXTRA_IMAGE, shareImage);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        startActivity(i);
        finish();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) { finish(); return true; }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onDestroy() { super.onDestroy(); bg.shutdown(); }

    private class Adapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            String[] c = shown.get(pos);
            LinearLayout row = new LinearLayout(NewConversationActivity.this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            int p = Ui.dp(NewConversationActivity.this, 16);
            row.setPadding(p, Ui.dp(NewConversationActivity.this, 8), p, Ui.dp(NewConversationActivity.this, 8));
            FrameLayout av = new FrameLayout(NewConversationActivity.this);
            av.addView(Ui.avatar(NewConversationActivity.this, c[0], c[1], 40));
            row.addView(av, new LinearLayout.LayoutParams(Ui.dp(NewConversationActivity.this, 40), Ui.dp(NewConversationActivity.this, 40)));
            LinearLayout col = new LinearLayout(NewConversationActivity.this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(Ui.dp(NewConversationActivity.this, 14), 0, 0, 0);
            TextView name = new TextView(NewConversationActivity.this);
            name.setText(c[0]);
            name.setTextSize(16);
            name.setTextColor(Ui.text(NewConversationActivity.this));
            TextView num = new TextView(NewConversationActivity.this);
            num.setText(c[1]);
            num.setTextColor(Ui.subtext(NewConversationActivity.this));
            col.addView(name);
            col.addView(num);
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (groupMode && picked.containsKey(c[1])) {
                TextView tick = new TextView(NewConversationActivity.this);
                tick.setText("✓");
                tick.setTextSize(20);
                tick.setTypeface(null, Typeface.BOLD);
                tick.setTextColor(Ui.PRIMARY);
                row.addView(tick);
            }
            return row;
        }
    }
}
