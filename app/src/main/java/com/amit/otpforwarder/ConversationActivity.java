package com.amit.otpforwarder;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.SmsMessage;
import android.telephony.SubscriptionInfo;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.text.util.Linkify;
import android.util.LruCache;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One chat: message bubbles, reply box, pictures, SIM choice, scheduling, and per-message actions. */
public class ConversationActivity extends BaseActivity {
    static final String EXTRA_THREAD = "thread_id", EXTRA_ADDRESSES = "addresses", EXTRA_TEXT = "text",
            EXTRA_IMAGE = "image", EXTRA_SCROLL_TO = "scroll_to";
    private static final int REQ_IMAGE = 20;
    static volatile long visibleThread = -1;

    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private long threadId = -1;
    private List<String> addresses = new ArrayList<>();
    private String title = "";
    private int subId = -1;
    private Uri attachment;
    private String scrollTo;

    private SwipeListView list;
    private UndoBar undoBar;
    private final java.util.Set<String> hiddenMsgs = new java.util.HashSet<>();
    private EditText input;
    private TextView counter, attachLabel;
    private Button simButton, sendButton;
    private LinearLayout attachRow;
    private final List<Object> items = new ArrayList<>(); // String (day header) or Sms.Msg
    private final Adapter adapter = new Adapter();
    private Set<String> stars;
    private Set<Long> otpIds;
    private ContentObserver observer;
    private boolean reloadQueued;
    private final LruCache<String, Bitmap> images = new LruCache<>(24);

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        Intent in = getIntent();
        threadId = in.getLongExtra(EXTRA_THREAD, -1);
        String[] a = in.getStringArrayExtra(EXTRA_ADDRESSES);
        if (a != null) addresses = new ArrayList<>(Arrays.asList(a));
        Uri data = in.getData();
        if (addresses.isEmpty() && data != null && data.getSchemeSpecificPart() != null) {
            String ssp = data.getSchemeSpecificPart();
            String body = null;
            int q = ssp.indexOf('?');
            if (q >= 0) {
                for (String kv : ssp.substring(q + 1).split("&")) {
                    if (kv.startsWith("body=")) body = Uri.decode(kv.substring(5));
                }
                ssp = ssp.substring(0, q);
            }
            for (String s : ssp.split("[,;]")) if (!s.trim().isEmpty()) addresses.add(s.trim());
            if (body == null) body = in.getStringExtra("sms_body");
            if (body != null) in.putExtra(EXTRA_TEXT, body);
        }
        scrollTo = in.getStringExtra(EXTRA_SCROLL_TO);
        if (threadId < 0 && addresses.isEmpty()) {
            // "New message" from another app with no number yet: pick a contact first.
            String t = in.getStringExtra(EXTRA_TEXT);
            if (t == null) t = in.getStringExtra("sms_body");
            startActivity(new Intent(this, NewConversationActivity.class).putExtra(EXTRA_TEXT, t));
            finish();
            return;
        }
        buildUi();
        String text = in.getStringExtra(EXTRA_TEXT);
        if (text == null) text = in.getStringExtra("sms_body");
        Uri img = in.getParcelableExtra(EXTRA_IMAGE);
        String presetText = text;
        bg.execute(() -> {
            if (threadId < 0 && !addresses.isEmpty()) threadId = Sms.threadIdFor(this, addresses);
            if (addresses.isEmpty() && threadId >= 0) addresses = Sms.threadAddresses(this, threadId);
            String t = Contacts.names(this, addresses);
            String draft = threadId >= 0 ? Store.get(this).draft(threadId) : "";
            ui.post(() -> {
                title = t;
                setTitle(t);
                if (getActionBar() != null) {
                    getActionBar().setSubtitle(addresses.size() == 1 && !t.equals(addresses.get(0)) ? addresses.get(0)
                            : addresses.size() > 1 ? addresses.size() + " people" : null);
                }
                if (presetText != null) input.setText(presetText);
                else if (!draft.isEmpty()) input.setText(draft);
                input.setSelection(input.getText().length());
                if (img != null) setAttachment(img);
                invalidateOptionsMenu();
                reload();
            });
        });
        observer = new ContentObserver(ui) {
            @Override public void onChange(boolean selfChange) { queueReload(); }
        };
        try {
            getContentResolver().registerContentObserver(Uri.parse("content://mms-sms/"), true, observer);
            getContentResolver().registerContentObserver(Sms.SMS, true, observer);
        } catch (Exception ignored) { }
    }

    @Override
    protected void onResume() {
        super.onResume();
        visibleThread = threadId;
        if (threadId >= 0) reload();
    }

    @Override
    protected void onPause() {
        super.onPause();
        visibleThread = -1;
        if (undoBar != null) undoBar.flush();
        if (threadId >= 0 && input != null) Store.get(this).setDraft(threadId, input.getText().toString());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (observer != null) try { getContentResolver().unregisterContentObserver(observer); } catch (Exception ignored) { }
        bg.shutdown();
    }

    // ------------------------------------------------------------------ layout
    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.bg(this));

        list = new SwipeListView(this);
        list.setDivider(null);
        list.setStackFromBottom(true);
        list.setTranscriptMode(ListView.TRANSCRIPT_MODE_NORMAL);
        list.setAdapter(adapter);
        list.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        list.setClipToPadding(false);
        android.widget.FrameLayout listFrame = new android.widget.FrameLayout(this);
        listFrame.addView(list);
        undoBar = new UndoBar(this, listFrame);
        root.addView(listFrame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        list.setSwipeListener(new SwipeListView.Listener() {
            @Override public boolean canSwipe(int pos) { return pos < items.size() && items.get(pos) instanceof Sms.Msg; }
            @Override public void onSwiped(int pos) { swipeDelete(pos); }
        });
        list.setOnItemClickListener((p, v, pos, id) -> {
            Object o = items.get(pos);
            if (o instanceof Sms.Msg) onTap((Sms.Msg) o);
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            Object o = items.get(pos);
            if (o instanceof Sms.Msg) messageMenu((Sms.Msg) o);
            return true;
        });

        attachRow = new LinearLayout(this);
        attachRow.setGravity(Gravity.CENTER_VERTICAL);
        attachRow.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 8), 0);
        attachLabel = new TextView(this);
        attachLabel.setTextColor(Ui.text(this));
        attachRow.addView(attachLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button remove = smallButton("✕");
        remove.setOnClickListener(v -> setAttachment(null));
        attachRow.addView(remove);
        attachRow.setVisibility(View.GONE);
        root.addView(attachRow);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.BOTTOM);
        int p = Ui.dp(this, 8);
        bar.setPadding(p, p, p, p);

        Button attach = smallButton("＋");
        attach.setTextSize(22);
        attach.setOnClickListener(v -> pickImage());
        bar.addView(attach, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 48)));
        Button quick = smallButton("⚡");
        quick.setTextSize(18);
        quick.setOnClickListener(v -> quickReplies());
        bar.addView(quick, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 48)));

        LinearLayout field = new LinearLayout(this);
        field.setOrientation(LinearLayout.VERTICAL);
        field.setBackground(Ui.rounded(Ui.surface(this), Ui.dp(this, 24)));
        field.setPadding(Ui.dp(this, 16), Ui.dp(this, 2), Ui.dp(this, 12), Ui.dp(this, 2));
        input = new EditText(this);
        input.setHint(t("Text message"));
        input.setBackground(null);
        input.setMaxLines(6);
        input.setTextColor(Ui.text(this));
        input.setHintTextColor(Ui.subtext(this));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        field.addView(input);
        counter = new TextView(this);
        counter.setTextSize(11);
        counter.setTextColor(Ui.subtext(this));
        counter.setGravity(Gravity.END);
        counter.setVisibility(View.GONE);
        field.addView(counter);
        bar.addView(field, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        List<SubscriptionInfo> sims = Sender.sims(this);
        if (sims.size() > 1) {
            subId = Sender.fixedSim(this); // -1 = ask before each send
            simButton = smallButton(subId >= 0 ? Sender.simLabel(this, subId) : "SIM ?");
            simButton.setTextSize(12);
            simButton.setOnClickListener(v -> chooseSim());
            bar.addView(simButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48)));
        }

        sendButton = new Button(this);
        sendButton.setText("➤");
        sendButton.setTextSize(18);
        sendButton.setTextColor(0xFFFFFFFF);
        sendButton.setBackground(Ui.rounded(Ui.PRIMARY, Ui.dp(this, 24)));
        sendButton.setOnClickListener(v -> send(0));
        sendButton.setOnLongClickListener(v -> { pickScheduleTime(); return true; });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        slp.setMargins(Ui.dp(this, 6), 0, 0, 0);
        bar.addView(sendButton, slp);
        root.addView(bar);

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { updateCounter(); }
        });
        setContentView(root);
    }

    private Button smallButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setBackground(null);
        b.setTextColor(Ui.PRIMARY);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private void updateCounter() {
        String t = input.getText().toString();
        if (t.length() < 60 || attachment != null || addresses.size() > 1) { counter.setVisibility(View.GONE); return; }
        int[] r = SmsMessage.calculateLength(t, false);
        counter.setText(r[2] + " / " + r[0]);
        counter.setVisibility(View.VISIBLE);
    }

    private void chooseSim() {
        List<SubscriptionInfo> sims = Sender.sims(this);
        String[] names = new String[sims.size()];
        for (int i = 0; i < sims.size(); i++) {
            SubscriptionInfo s = sims.get(i);
            names[i] = "SIM " + (s.getSimSlotIndex() + 1) + "  ·  " + s.getDisplayName();
        }
        new AlertDialog.Builder(this).setTitle("Send from (this chat, until you leave it)").setItems(names, (d, w) -> {
            subId = sims.get(w).getSubscriptionId();
            simButton.setText(Sender.simLabel(this, subId));
        }).show();
    }

    /** "Ask every time": pick a SIM for this one message, then send. */
    private void askSimThen(java.util.function.IntConsumer then) {
        List<SubscriptionInfo> sims = Sender.sims(this);
        String[] names = new String[sims.size()];
        for (int i = 0; i < sims.size(); i++) names[i] = Sender.simName(sims.get(i));
        new AlertDialog.Builder(this).setTitle(t("Send from which SIM?"))
                .setItems(names, (d, w) -> then.accept(sims.get(w).getSubscriptionId()))
                .setNegativeButton("Cancel", null).show();
    }

    // ------------------------------------------------------------------ data
    private void queueReload() {
        if (reloadQueued) return;
        reloadQueued = true;
        ui.postDelayed(() -> { reloadQueued = false; reload(); }, 300);
    }

    private void reload() {
        if (threadId < 0 || bg.isShutdown()) return;
        bg.execute(() -> {
            List<Sms.Msg> msgs = Sms.messages(this, threadId, 800);
            for (Store.Sched s : Store.get(this).scheduled("thread_id=?", new String[]{"" + threadId})) {
                Sms.Msg m = new Sms.Msg();
                m.schedId = s.id;
                m.body = s.body;
                m.date = s.at;
                m.type = Telephony.Sms.MESSAGE_TYPE_QUEUED;
                m.subId = s.subId;
                m.threadId = threadId;
                msgs.add(m);
            }
            Set<String> st = Store.get(this).starKeys();
            Set<Long> otp = Store.get(this).otpSmsIds();
            List<Object> out = new ArrayList<>();
            long prev = 0;
            boolean unread = false;
            for (Sms.Msg m : msgs) {
                if (hiddenMsgs.contains(m.key()) && m.schedId == 0) continue;
                if (prev == 0 || !Ui.sameDay(prev, m.date)) out.add(Ui.dayHeader(this, m.date));
                prev = m.date;
                out.add(m);
                if (!m.read && m.incoming()) unread = true;
                if (m.subId >= 0 && !m.incoming() && m.schedId == 0) lastSub = m.subId;
            }
            if (unread && visibleThread == threadId && Sms.isDefault(this)) Sms.markRead(this, threadId);
            ui.post(() -> {
                stars = st;
                otpIds = otp;
                items.clear();
                items.addAll(out);
                adapter.notifyDataSetChanged();
                if (scrollTo != null) {
                    for (int i = 0; i < items.size(); i++) {
                        Object o = items.get(i);
                        if (o instanceof Sms.Msg && ((Sms.Msg) o).key().equals(scrollTo)) { list.setSelection(i); break; }
                    }
                    scrollTo = null;
                }
            });
        });
    }

    private int lastSub = -1;
    private boolean simPicked;

    // ------------------------------------------------------------------ sending
    private boolean ensureDefault() {
        if (Sms.isDefault(this)) return true;
        new AlertDialog.Builder(this)
                .setMessage("To send messages, set this app as your default SMS app first.")
                .setPositiveButton("OK", (d, w) -> startActivity(new Intent(this, MainActivity.class)))
                .setNegativeButton("Cancel", null).show();
        return false;
    }

    private void send(long scheduleAt) {
        String text = input.getText().toString().trim();
        if (text.isEmpty() && attachment == null) return;
        if (addresses.isEmpty()) { Toast.makeText(this, "No recipient", Toast.LENGTH_SHORT).show(); return; }
        if (!ensureDefault()) return;
        if (subId < 0 && Sender.dualSim(this)) { askSimThen(s -> send(scheduleAt, s)); return; }
        send(scheduleAt, subId);
    }

    private void send(long scheduleAt, int sub) {
        String text = input.getText().toString().trim();
        Uri img = attachment;
        List<String> to = new ArrayList<>(addresses);
        input.setText("");
        setAttachment(null);
        if (threadId >= 0) Store.get(this).setDraft(threadId, "");
        bg.execute(() -> {
            if (scheduleAt > 0) {
                long id = Store.get(this).schedule(threadId, TextUtils.join(";", to), text, sub, scheduleAt);
                Store.Sched s = new Store.Sched();
                s.id = id;
                s.at = scheduleAt;
                ScheduledReceiver.arm(this, s);
            } else if (img != null || to.size() > 1) {
                Mms.send(this, to, text, img, sub);
            } else {
                Sender.sendSms(this, to.get(0), text, sub);
            }
            ui.post(this::reload);
        });
    }

    private void pickScheduleTime() {
        if (attachment != null) { Toast.makeText(this, "Pictures can't be scheduled", Toast.LENGTH_SHORT).show(); return; }
        if (input.getText().toString().trim().isEmpty()) { Toast.makeText(this, "Type a message first, then hold Send to schedule it", Toast.LENGTH_LONG).show(); return; }
        Calendar c = Calendar.getInstance();
        c.add(Calendar.HOUR_OF_DAY, 1);
        new DatePickerDialog(this, (dp, y, m, d) -> new TimePickerDialog(this, (tp, h, min) -> {
            Calendar at = Calendar.getInstance();
            at.set(y, m, d, h, min, 0);
            if (at.getTimeInMillis() < System.currentTimeMillis() + 60_000) {
                Toast.makeText(this, "Pick a time in the future", Toast.LENGTH_SHORT).show();
                return;
            }
            send(at.getTimeInMillis());
            Toast.makeText(this, "Scheduled for " + Ui.fullTime(this, at.getTimeInMillis()), Toast.LENGTH_LONG).show();
        }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), DateFormat.is24HourFormat(this)).show(),
                c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    /** Quick-reply templates: tap one to put it in the text box. */
    private void quickReplies() {
        List<String> tpl = Store.get(this).templates();
        String[] items = new String[tpl.size() + 1];
        for (int i = 0; i < tpl.size(); i++) items[i] = tpl.get(i);
        items[tpl.size()] = "✎  " + t("Edit quick replies");
        new AlertDialog.Builder(this).setTitle(t("Quick replies")).setItems(items, (d, w) -> {
            if (w == tpl.size()) { editTemplates(this); return; }
            String cur = input.getText().toString();
            input.setText(cur.isEmpty() ? tpl.get(w) : cur + " " + tpl.get(w));
            input.setSelection(input.getText().length());
        }).show();
    }

    /** Add or remove quick replies. Shared with Settings. */
    static void editTemplates(BaseActivity a) {
        List<String> tpl = Store.get(a).templates();
        String[] items = new String[tpl.size() + 1];
        items[0] = "＋  Add a quick reply";
        for (int i = 0; i < tpl.size(); i++) items[i + 1] = "✕  " + tpl.get(i);
        new AlertDialog.Builder(a).setTitle(a.t("Edit quick replies")).setItems(items, (d, w) -> {
            if (w == 0) {
                EditText e = new EditText(a);
                e.setHint("e.g. Reached home");
                new AlertDialog.Builder(a).setTitle("New quick reply").setView(e)
                        .setPositiveButton("Add", (d2, w2) -> {
                            String v = e.getText().toString().replace('\n', ' ').trim();
                            if (!v.isEmpty()) { tpl.add(v); Store.get(a).setTemplates(tpl); }
                            editTemplates(a);
                        }).setNegativeButton(a.t("Cancel"), null).show();
            } else {
                tpl.remove(w - 1);
                Store.get(a).setTemplates(tpl);
                Toast.makeText(a, "Removed", Toast.LENGTH_SHORT).show();
                editTemplates(a);
            }
        }).setNegativeButton(a.t("Close"), null).show();
    }

    private void runSmart(Smart.Action a) {
        try {
            switch (a.kind) {
                case Smart.COPY: copy(a.value); Toast.makeText(this, "Copied " + a.value, Toast.LENGTH_SHORT).show(); break;
                case Smart.CALL: startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(a.value)))); break;
                case Smart.LINK: startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(a.value))); break;
                case Smart.MAP:
                    Uri u = a.value.matches("(?i)^https?://.*") ? Uri.parse(a.value) : Uri.parse("geo:0,0?q=" + Uri.encode(a.value));
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                    break;
                case Smart.EMAIL: startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + a.value))); break;
            }
        } catch (Exception e) {
            Toast.makeText(this, "No app found for this", Toast.LENGTH_SHORT).show();
        }
    }

    private void pickImage() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try { startActivityForResult(Intent.createChooser(i, "Attach a picture"), REQ_IMAGE); }
        catch (Exception e) { Toast.makeText(this, "No gallery app found", Toast.LENGTH_SHORT).show(); }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_IMAGE && resultCode == RESULT_OK && data != null && data.getData() != null) setAttachment(data.getData());
    }

    private void setAttachment(Uri u) {
        attachment = u;
        attachRow.setVisibility(u == null ? View.GONE : View.VISIBLE);
        attachLabel.setText("📷  Picture attached (sends as MMS)");
        input.setHint(u == null ? (addresses.size() > 1 ? "Group message (MMS)" : t("Text message")) : t("Add a caption"));
        updateCounter();
    }

    /** Swipe a message = move it to the Deleted messages bin, with a few seconds to undo. */
    private void swipeDelete(int pos) {
        if (pos >= items.size() || !(items.get(pos) instanceof Sms.Msg)) return;
        Sms.Msg m = (Sms.Msg) items.get(pos);
        if (m.schedId > 0) {
            items.remove(pos);
            adapter.notifyDataSetChanged();
            undoBar.show("Scheduled message cancelled", () -> {
                Store.get(this).unschedule(m.schedId);
                ScheduledReceiver.disarm(this, m.schedId);
                reload();
            }, this::reload);
            return;
        }
        if (!ensureDefault()) { reload(); return; }
        String key = m.key();
        hiddenMsgs.add(key);
        items.remove(pos);
        adapter.notifyDataSetChanged();
        undoBar.show("Message moved to bin", () -> bg.execute(() -> {
            Sms.trashMessage(this, m, addresses);
            Store.get(this).untrackOtp(m.id);
            Store.get(this).setStar(key, false, 0, null, null, 0);
            ui.post(() -> { hiddenMsgs.remove(key); reload(); });
        }), () -> { hiddenMsgs.remove(key); reload(); });
    }

    // ------------------------------------------------------------------ message actions
    private void onTap(Sms.Msg m) {
        if (m.schedId > 0) { scheduledMenu(m); return; }
        if (m.type == Telephony.Sms.MESSAGE_TYPE_FAILED) {
            new AlertDialog.Builder(this).setTitle("Message not sent")
                    .setItems(new String[]{"Retry", "Delete"}, (d, w) -> {
                        if (w == 0 && ensureDefault()) {
                        if (Sender.dualSim(this) && subId < 0) askSimThen(s -> { m.subId = s; bg.execute(() -> Sender.retry(this, m)); });
                        else { if (subId >= 0) m.subId = subId; bg.execute(() -> Sender.retry(this, m)); }
                    }
                        else if (w == 1) bg.execute(() -> Sms.trashMessage(this, m, addresses));
                    }).show();
        }
    }

    private void scheduledMenu(Sms.Msg m) {
        new AlertDialog.Builder(this).setTitle("Scheduled for " + Ui.fullTime(this, m.date))
                .setItems(new String[]{"Send now", "Edit (move to text box)", "Delete"}, (d, w) -> {
                    Store.get(this).unschedule(m.schedId);
                    ScheduledReceiver.disarm(this, m.schedId);
                    if (w == 0) bg.execute(() -> Sender.send(this, new ArrayList<>(addresses), m.body, m.subId));
                    else if (w == 1) input.setText(m.body);
                    reload();
                }).show();
    }

    private void messageMenu(Sms.Msg m) {
        if (m.schedId > 0) { scheduledMenu(m); return; }
        String code = Otp.extract(m.body);
        boolean starred = stars != null && stars.contains(m.key());
        List<String> names = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        if (code != null) { names.add("Copy code " + code); acts.add(() -> copy(code)); }
        names.add(t("Copy text")); acts.add(() -> copy(m.body));
        names.add(t("Forward")); acts.add(() -> startActivity(new Intent(this, NewConversationActivity.class)
                .putExtra(EXTRA_TEXT, m.body)
                .putExtra(EXTRA_IMAGE, m.images.isEmpty() ? null : m.images.get(0))));
        names.add(t("Share")); acts.add(() -> startActivity(Intent.createChooser(
                new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, m.body), "Share")));
        names.add(starred ? t("Unstar") : t("Star")); acts.add(() -> bg.execute(() -> {
            Store.get(this).setStar(m.key(), !starred, threadId, m.incoming() ? m.address : "", m.body, m.date);
            ui.post(this::reload);
        }));
        if (otpIds != null && otpIds.contains(m.id) && !m.mms) {
            names.add("Keep (don't auto-delete)");
            acts.add(() -> { Store.get(this).untrackOtp(m.id); reload(); Toast.makeText(this, "Kept", Toast.LENGTH_SHORT).show(); });
        }
        if (m.incoming() && !m.mms) {
            names.add("Transaction: mark as credit / debit / not one");
            acts.add(() -> MainActivity.fixTxn(this, m.id, null));
        }
        names.add(t("View details")); acts.add(() -> details(m));
        names.add(t("Delete")); acts.add(() -> {
            if (!ensureDefault()) return;
            new AlertDialog.Builder(this).setMessage("Delete this message?\n\nIt stays in Deleted messages for "
                            + Store.TRASH_DAYS + " days in case you want it back.")
                    .setPositiveButton("Delete", (d, w) -> bg.execute(() -> {
                        Sms.trashMessage(this, m, addresses);
                        Store.get(this).untrackOtp(m.id);
                        Store.get(this).setStar(m.key(), false, 0, null, null, 0);
                    }))
                    .setNegativeButton("Cancel", null).show();
        });
        new AlertDialog.Builder(this).setItems(names.toArray(new String[0]), (d, w) -> acts.get(w).run()).show();
    }

    private void details(Sms.Msg m) {
        StringBuilder sb = new StringBuilder();
        sb.append("Type: ").append(m.mms ? "MMS (picture/group)" : "SMS (text)").append('\n');
        sb.append(m.incoming() ? "From: " : "To: ").append(m.incoming() ? m.address : TextUtils.join(", ", addresses)).append('\n');
        sb.append(m.incoming() ? "Received: " : "Sent: ").append(Ui.fullTime(this, m.date)).append('\n');
        String sim = Sender.simLabel(this, m.subId);
        if (!sim.isEmpty()) sb.append("SIM: ").append(sim).append('\n');
        if (!m.incoming()) sb.append("Status: ").append(statusText(m)).append('\n');
        if (otpIds != null && otpIds.contains(m.id) && !m.mms) sb.append("OTP: auto-deletes 24h after it arrived\n");
        new AlertDialog.Builder(this).setTitle("Message details").setMessage(sb.toString()).setPositiveButton("OK", null).show();
    }

    private void copy(String s) {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("message", s));
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
    }

    private String statusText(Sms.Msg m) {
        if (m.schedId > 0) return "Scheduled " + Ui.fullTime(this, m.date);
        switch (m.type) {
            case Telephony.Sms.MESSAGE_TYPE_OUTBOX: case Telephony.Sms.MESSAGE_TYPE_QUEUED: return t("🕓 Sending…");
            case Telephony.Sms.MESSAGE_TYPE_FAILED: return t("⚠ Not sent. Tap to retry");
            default:
                if (m.status == Telephony.Sms.STATUS_COMPLETE) return t("✓✓ Delivered");
                if (m.status == Telephony.Sms.STATUS_FAILED) return "Not delivered";
                return t("✓ Sent");
        }
    }

    // ------------------------------------------------------------------ menu
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (addresses.size() == 1) menu.add(0, 1, 0, t("Call")).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        if (addresses.size() == 1) menu.add(0, 2, 0, Contacts.lookup(this, addresses.get(0))[1] != null ? t("View contact") : t("Add contact"));
        boolean muted = threadId >= 0 && Store.get(this).has(Store.MUTED, threadId);
        boolean archived = threadId >= 0 && Store.get(this).has(Store.ARCHIVED, threadId);
        menu.add(0, 3, 0, muted ? t("Unmute notifications") : t("Mute notifications"));
        menu.add(0, 4, 0, archived ? t("Unarchive") : t("Archive"));
        if (addresses.size() == 1) menu.add(0, 5, 0, t("Block number"));
        menu.add(0, 6, 0, t("Details"));
        menu.add(0, 7, 0, t("Delete conversation"));
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        Store st = Store.get(this);
        switch (item.getItemId()) {
            case android.R.id.home: finish(); return true;
            case 1: startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(addresses.get(0))))); return true;
            case 2: {
                String lookup = Contacts.lookup(this, addresses.get(0))[1];
                Intent i = lookup != null ? new Intent(Intent.ACTION_VIEW, Uri.parse(lookup))
                        : new Intent(Intent.ACTION_INSERT_OR_EDIT).setType(ContactsContract.Contacts.CONTENT_ITEM_TYPE)
                        .putExtra(ContactsContract.Intents.Insert.PHONE, addresses.get(0));
                try { startActivity(i); } catch (Exception e) { Toast.makeText(this, "No contacts app", Toast.LENGTH_SHORT).show(); }
                Contacts.clearCache();
                return true;
            }
            case 3: st.set(Store.MUTED, threadId, !st.has(Store.MUTED, threadId)); invalidateOptionsMenu(); return true;
            case 4: {
                boolean a = !st.has(Store.ARCHIVED, threadId);
                st.set(Store.ARCHIVED, threadId, a);
                Toast.makeText(this, a ? "Archived" : "Unarchived", Toast.LENGTH_SHORT).show();
                if (a) finish(); else invalidateOptionsMenu();
                return true;
            }
            case 5: if (ensureDefault()) MainActivity.confirmBlock(this, addresses.get(0), threadId, this::finish); return true;
            case 6:
                new AlertDialog.Builder(this).setTitle(title)
                        .setMessage(TextUtils.join("\n", addresses) + "\n\n" + items.size() + " items loaded")
                        .setPositiveButton("OK", null).show();
                return true;
            case 7:
                if (!ensureDefault()) return true;
                new AlertDialog.Builder(this).setTitle("Delete this conversation?")
                        .setMessage("Its messages stay in Deleted messages for " + Store.TRASH_DAYS + " days.")
                        .setPositiveButton("Delete", (d, w) -> bg.execute(() -> { Sms.trashThread(this, threadId); ui.post(this::finish); }))
                        .setNegativeButton("Cancel", null).show();
                return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ------------------------------------------------------------------ bubbles
    private class Adapter extends BaseAdapter {
        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return items.get(i) instanceof String ? 0 : 1; }
        @Override public boolean isEnabled(int i) { return items.get(i) instanceof Sms.Msg; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            Object o = items.get(pos);
            if (o instanceof String) {
                TextView h = convert instanceof TextView ? (TextView) convert : new TextView(ConversationActivity.this);
                h.setText((String) o);
                h.setGravity(Gravity.CENTER);
                h.setTextSize(12);
                h.setTextColor(Ui.subtext(ConversationActivity.this));
                h.setPadding(0, Ui.dp(ConversationActivity.this, 14), 0, Ui.dp(ConversationActivity.this, 6));
                return h;
            }
            return bubble((Sms.Msg) o, pos);
        }
    }

    private View bubble(Sms.Msg m, int pos) {
        boolean in = m.incoming();
        LinearLayout row = new LinearLayout(this);
        row.setGravity(in ? Gravity.START : Gravity.END);
        row.setPadding(Ui.dp(this, in ? 12 : 56), Ui.dp(this, 2), Ui.dp(this, in ? 56 : 12), Ui.dp(this, 2));
        row.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 12);
        box.setPadding(p, Ui.dp(this, 8), p, Ui.dp(this, 6));
        boolean isOtp = in && otpIds != null && otpIds.contains(m.id) && !m.mms;
        int bg = m.schedId > 0 ? Ui.surface(this) : in ? (isOtp ? Ui.otpBg(this) : Ui.bubbleIn(this)) : Ui.bubbleOut(this);
        box.setBackground(Ui.rounded(bg, Ui.dp(this, 18)));
        int fg = in ? Ui.text(this) : Ui.bubbleOutText(this);

        if (in && addresses.size() > 1 && !m.address.isEmpty()) {
            TextView who = new TextView(this);
            who.setText(Contacts.name(this, m.address));
            who.setTextSize(12);
            who.setTypeface(null, Typeface.BOLD);
            who.setTextColor(Ui.colorFor(m.address));
            box.addView(who);
        }
        for (Uri img : m.images) {
            ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            iv.setMaxHeight(Ui.dp(this, 260));
            iv.setScaleType(ImageView.ScaleType.FIT_START);
            loadImage(iv, img);
            iv.setOnClickListener(v -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(img, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
                catch (Exception e) { Toast.makeText(this, "No app to open pictures", Toast.LENGTH_SHORT).show(); }
            });
            box.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 220), ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        if (!m.body.isEmpty()) {
            TextView body = new TextView(this);
            body.setText(m.body);
            body.setTextSize(16);
            body.setTextColor(fg);
            body.setLinkTextColor(Ui.dark(this) ? 0xFF8AB4F8 : 0xFF1A56DB);
            Linkify.addLinks(body, Linkify.WEB_URLS | Linkify.EMAIL_ADDRESSES | Linkify.PHONE_NUMBERS);
            body.setLinksClickable(true);
            box.addView(body);
        }
        String code = in ? Otp.extract(m.body) : null;
        if (code != null) {
            Button chip = new Button(this);
            chip.setText("Copy " + code);
            chip.setAllCaps(false);
            chip.setTextSize(13);
            chip.setTextColor(0xFFFFFFFF);
            chip.setBackground(Ui.rounded(Ui.OTP_ACCENT, Ui.dp(this, 14)));
            chip.setFocusable(false);
            chip.setOnClickListener(v -> copy(code));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 34));
            lp.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 2));
            chip.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
            box.addView(chip, lp);
            row.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        }

        List<Smart.Action> smart = m.schedId > 0 ? new ArrayList<>() : Smart.find(m.body, code);
        if (!smart.isEmpty()) {
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout chips = new LinearLayout(this);
            for (Smart.Action a : smart) {
                TextView chip = new TextView(this);
                chip.setText(a.label);
                chip.setTextSize(13);
                chip.setSingleLine();
                chip.setTextColor(in ? Ui.PRIMARY : fg);
                chip.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
                chip.setBackground(Ui.rounded(Ui.dark(this) ? 0x33FFFFFF : 0x14000000, Ui.dp(this, 14)));
                chip.setOnClickListener(v -> runSmart(a));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 0, Ui.dp(this, 6), 0);
                chips.addView(chip, lp);
            }
            hs.addView(chips);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.setMargins(0, Ui.dp(this, 6), 0, 0);
            box.addView(hs, hlp);
            row.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        }

        TextView meta = new TextView(this);
        StringBuilder sb = new StringBuilder();
        if (stars != null && stars.contains(m.key())) sb.append("★ ");
        if (m.schedId > 0) sb.append("🕒 Scheduled · ").append(Ui.fullTime(this, m.date));
        else {
            sb.append(Ui.time(this, m.date));
            if (!in) sb.append(" · ").append(statusText(m));
        }
        String sim = Sender.sims(this).size() > 1 ? Sender.simLabel(this, m.subId) : "";
        if (!sim.isEmpty()) sb.append(" · ").append(sim);
        if (isOtp) sb.append(" · OTP, auto-deletes");
        meta.setText(sb.toString());
        meta.setTextSize(11);
        meta.setTextColor(m.type == Telephony.Sms.MESSAGE_TYPE_FAILED ? Ui.DANGER : in ? Ui.subtext(this) : (Ui.dark(this) ? 0xCCFFFFFF : 0xFF4A5A78));
        meta.setPadding(0, Ui.dp(this, 3), 0, 0);
        box.addView(meta);

        row.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // Let the long-press on the row still work when the chip button is present.
        if (code != null || !smart.isEmpty()) {
            box.setOnLongClickListener(v -> { messageMenu(m); return true; });
            box.setOnClickListener(v -> onTap(m));
        }
        return row;
    }

    private void loadImage(ImageView iv, Uri uri) {
        String k = uri.toString();
        Bitmap cached = images.get(k);
        iv.setTag(k);
        if (cached != null) { iv.setImageBitmap(cached); return; }
        iv.setMinimumHeight(Ui.dp(this, 120));
        iv.setBackgroundColor(Ui.surface(this));
        new Thread(() -> {
            Bitmap b = null;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (InputStream is = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(is, null, o); }
                int s = 1;
                while (o.outWidth / s > 800) s *= 2;
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = s;
                try (InputStream is = getContentResolver().openInputStream(uri)) { b = BitmapFactory.decodeStream(is, null, o2); }
            } catch (Exception ignored) { }
            Bitmap fb = b;
            ui.post(() -> {
                if (fb == null) return;
                images.put(k, fb);
                if (k.equals(iv.getTag())) { iv.setBackground(null); iv.setImageBitmap(fb); }
            });
        }).start();
    }
}
