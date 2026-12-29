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
import android.widget.EditText;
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
public class MainActivity extends BaseActivity {
    static final String EXTRA_TAB = "tab", EXTRA_ARCHIVED = "archived";
    static final int TAB_CHATS = 0, TAB_OTP = 1, TAB_TXN = 2, TAB_SPAM = 3;
    private static final int REQ_CSV = 12;
    private static final int REQ_ROLE = 10, REQ_PERMS = 11;

    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean archivedMode;
    private int tab = TAB_CHATS;

    private LinearLayout banner;
    private TextView bannerText, tabChats, tabOtp, tabTxn, tabSpam, emptyView;
    private View tabChatsLine, tabOtpLine, tabTxnLine, tabSpamLine;
    private LinearLayout txnPanel;
    private int txnMonth; // 0 = this month, -1 = last month, ...
    private String txnQuery = "";
    private SwipeListView list;
    private UndoBar undoBar;
    private final java.util.Set<Long> hiddenThreads = new java.util.HashSet<>(), hiddenOtps = new java.util.HashSet<>();
    private Button fab;
    private final List<Sms.Thread> threads = new ArrayList<>();
    private final List<Sms.Thread> spamThreads = new ArrayList<>();
    private final List<Store.OtpRow> otps = new ArrayList<>();
    private final ThreadAdapter threadAdapter = new ThreadAdapter(threads);
    private final ThreadAdapter spamAdapter = new ThreadAdapter(spamThreads);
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
        setTitle(archivedMode ? t("Archived") : getString(R.string.app_name));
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
        root.addView(buildHeader());

        banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPadding(pad, Ui.dp(this, 12), pad, Ui.dp(this, 8));
        banner.setBackgroundColor(Ui.dark(this) ? 0xFF3A2E10 : 0xFFFFF4D6);
        bannerText = new TextView(this);
        bannerText.setTextColor(Ui.text(this));
        banner.addView(bannerText);
        Button set = new Button(this);
        set.setText(t("Set as default SMS app"));
        set.setAllCaps(false);
        set.setOnClickListener(v -> requestDefault());
        banner.addView(set, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(banner);

        if (!archivedMode) {
            android.widget.HorizontalScrollView hs = tabScroll = new android.widget.HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            hs.setFillViewport(false);
            LinearLayout tabs = new LinearLayout(this);
            tabs.setOrientation(LinearLayout.HORIZONTAL);
            tabs.setBackgroundColor(Ui.bg(this));
            tabs.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
            int minW = 0;
            tabChats = new TextView(this); tabChatsLine = new View(this);
            tabOtp = new TextView(this); tabOtpLine = new View(this);
            tabTxn = new TextView(this); tabTxnLine = new View(this);
            tabSpam = new TextView(this); tabSpamLine = new View(this);
            tabs.addView(tabCell(tabChats, tabChatsLine, t("Conversations"), TAB_CHATS, minW));
            tabs.addView(tabCell(tabOtp, tabOtpLine, t("OTP"), TAB_OTP, minW));
            tabs.addView(tabCell(tabTxn, tabTxnLine, t("Transactions"), TAB_TXN, minW));
            tabs.addView(tabCell(tabSpam, tabSpamLine, t("Spam"), TAB_SPAM, minW));
            hs.addView(tabs);
            root.addView(hs);
            txnPanel = new LinearLayout(this);
            txnPanel.setOrientation(LinearLayout.VERTICAL);
            txnPanel.setVisibility(View.GONE);
            root.addView(txnPanel);
        }

        PagerFrame frame = new PagerFrame(this);
        list = new SwipeListView(this);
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
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(android.widget.AbsListView v, int state) {
                if (state == SCROLL_STATE_IDLE) snapHeader();
            }
            @Override public void onScroll(android.widget.AbsListView v, int first, int visible, int total) { applyCollapse(); }
        });

        if (!archivedMode) {
            fab = new Button(this);
            fab.setText(t("+  Start chat"));
            fab.setAllCaps(false);
            fab.setTextColor(0xFFFFFFFF);
            fab.setTypeface(null, Typeface.BOLD);
            fab.setBackground(Ui.rounded(Ui.PRIMARY, Ui.dp(this, 28)));
            fab.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
            fab.setElevation(Ui.dp(this, 6));
            fab.setOnClickListener(v -> {
                if (tab == TAB_TXN) editManualTxn(null);
                else startActivity(new Intent(this, NewConversationActivity.class));
            });
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 56),
                    Gravity.BOTTOM | Gravity.END);
            lp.setMargins(0, 0, pad, pad);
            frame.addView(fab, lp);
        }
        undoBar = new UndoBar(this, frame);
        if (fab != null) undoBar.hideWhileShown(fab);
        list.setSwipeListener(new SwipeListView.Listener() {
            @Override public boolean canSwipe(int pos) { return archivedMode || (!swipeSwitchesTabs() && tab != TAB_TXN); }
            @Override public void onSwiped(int pos) { swipeDelete(pos); }
        });
        frame.setPager(new PagerFrame.Listener() {
            @Override public boolean canPage() { return !archivedMode && swipeSwitchesTabs(); }
            @Override public void onPage(int dir) {
                int next = tab + dir;
                if (next < TAB_CHATS || next > TAB_SPAM) return;
                buzz();
                selectTab(next);
                list.setTranslationX(dir * list.getWidth() * 0.25f);
                list.setAlpha(0.4f);
                list.animate().translationX(0).alpha(1f).setDuration(180).start();
            }
        }, list);
        // The header floats over the list and slides up as the list scrolls, frame by frame, instead of
        // resizing the list (which made the shrink jumpy). The list starts below it via top padding.
        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(Ui.bg(this));
        screen.addView(frame, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        screen.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        topStack = root;
        root.addOnLayoutChangeListener((v, l, tp, r, b, ol, ot, or, ob) -> {
            if (b - tp != headerHeight) v.post(this::updateListTop);
        });
        setContentView(screen);

        list.setOnItemClickListener((p, v, pos, id) -> {
            if (tab == TAB_OTP && !archivedMode) showOtp(otps.get(pos));
            else if (tab == TAB_TXN && !archivedMode) showTxn(filteredTxns().get(pos));
            else if (tab == TAB_SPAM && !archivedMode) openThread(spamThreads.get(pos));
            else openThread(threads.get(pos));
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            if (tab == TAB_OTP && !archivedMode) showOtp(otps.get(pos));
            else if (tab == TAB_TXN && !archivedMode) showTxn(filteredTxns().get(pos));
            else if (tab == TAB_SPAM && !archivedMode) threadMenu(spamThreads.get(pos));
            else threadMenu(threads.get(pos));
            return true;
        });
        selectTab(archivedMode ? TAB_CHATS : tab);
    }

    private View tabCell(TextView label, View line, String text, int which, int minWidth) {
        LinearLayout cell = new LinearLayout(this);
        cell.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        label.setText(text);
        label.setGravity(Gravity.CENTER);
        label.setTextSize(14);
        label.setSingleLine();
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        // Full name, never cut with "...": the tab bar scrolls sideways if the names don't fit.
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.setMargins(0, Ui.dp(this, 6), 0, Ui.dp(this, 10));
        cell.addView(label, llp);
        line.setVisibility(View.GONE); // pill tabs: the selected one is filled instead of underlined
        cell.setOnClickListener(v -> { if (tab != which) buzz(); selectTab(which); });
        tabCells[which] = cell;
        return cell;
    }

    private final View[] tabCells = new View[4];
    private android.widget.HorizontalScrollView tabScroll;

    /** Home-screen swipe: change tab (default) or delete the chat, chosen in Settings. */
    private boolean swipeSwitchesTabs() { return !"delete".equals(Prefs.get(this).getString("home_swipe", "tabs")); }

    /** Short vibration, like other apps give when you change tab. */
    private void buzz() {
        if (!Prefs.get(this).getBoolean("haptics", true)) return;
        View v = getWindow().getDecorView();
        v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY,
                android.view.HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
    }

    private int tabColor(int which) {
        return which == TAB_OTP ? Ui.OTP_ACCENT : which == TAB_TXN ? Ui.TXN_ACCENT : which == TAB_SPAM ? Ui.SPAM_ACCENT : Ui.PRIMARY;
    }

    private void selectTab(int t) {
        tab = t;
        if (!archivedMode) {
            stylePill(tabChats, TAB_CHATS, t);
            stylePill(tabOtp, TAB_OTP, t);
            stylePill(tabTxn, TAB_TXN, t);
            stylePill(tabSpam, TAB_SPAM, t);
            txnPanel.setVisibility(t == TAB_TXN ? View.VISIBLE : View.GONE);
            View cell = tabCells[t];
            if (cell != null && tabScroll != null) tabScroll.post(() ->
                    tabScroll.smoothScrollTo(Math.max(0, cell.getLeft() - (tabScroll.getWidth() - cell.getWidth()) / 2), 0));
            fab.setVisibility(t == TAB_CHATS || t == TAB_TXN ? View.VISIBLE : View.GONE);
            styleFab(t);
        }
        list.setAdapter(archivedMode || t == TAB_CHATS ? threadAdapter : t == TAB_OTP ? otpAdapter : t == TAB_SPAM ? spamAdapter : txnAdapter);
        updateEmptyText();
        if (!archivedMode && t == TAB_TXN) buildTxnPanel();
        updateListTop();
        if (topStack != null) topStack.setTranslationY(0);
        applyCollapse();
    }

    /** Conversations: wide "+  Start chat" button. Transactions: just a small round "+". */
    private void styleFab(int which) {
        boolean plus = which == TAB_TXN;
        int h = Ui.dp(this, plus ? 48 : 56);
        fab.setText(plus ? "+" : t("+  Start chat"));
        fab.setContentDescription(plus ? t("Add transaction") : null);
        fab.setTextSize(plus ? 26 : 14);
        fab.setTypeface(null, plus ? Typeface.NORMAL : Typeface.BOLD);
        fab.setIncludeFontPadding(!plus);
        fab.setMinWidth(plus ? 0 : Ui.dp(this, 88));
        fab.setMinimumWidth(plus ? 0 : Ui.dp(this, 88));
        int side = plus ? 0 : Ui.dp(this, 20);
        fab.setPadding(side, 0, side, 0);
        fab.setBackground(Ui.rounded(tabColor(which), h / 2));
        ViewGroup.LayoutParams lp = fab.getLayoutParams();
        lp.width = plus ? h : ViewGroup.LayoutParams.WRAP_CONTENT;
        lp.height = h;
        fab.setLayoutParams(lp);
    }

    /** Selected tab = filled pill in its colour; others = soft grey pill. */
    private void stylePill(TextView label, int which, int selected) {
        boolean on = which == selected;
        label.setTextColor(on ? 0xFFFFFFFF : Ui.text(this));
        label.setBackground(Ui.rounded(on ? tabColor(which) : Ui.surface(this), Ui.dp(this, 20)));
    }

    // ------------------------------------------------------------------ big-title header (Samsung One UI style)
    private LinearLayout bigTitle;
    private TextView bigSub, smallTitle;

    private View buildHeader() {
        int pad = Ui.dp(this, 16);
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);

        // Big title area: the app name in large type, with a status line under it.
        bigTitle = new LinearLayout(this);
        bigTitle.setOrientation(LinearLayout.VERTICAL);
        bigTitle.setGravity(Gravity.CENTER);
        int h = getResources().getDisplayMetrics().heightPixels;
        bigTitle.setMinimumHeight(Math.min(Ui.dp(this, 200), h / 4));
        bigTitle.setPadding(pad, Ui.dp(this, 24), pad, Ui.dp(this, 8));
        TextView big = new TextView(this);
        big.setText(archivedMode ? t("Archived") : getString(R.string.app_name));
        big.setTextSize(archivedMode ? 34 : 44);
        big.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        big.setTextColor(Ui.text(this));
        big.setGravity(Gravity.CENTER);
        bigTitle.addView(big);
        bigSub = new TextView(this);
        bigSub.setTextSize(14);
        bigSub.setTextColor(Ui.subtext(this));
        bigSub.setGravity(Gravity.CENTER);
        bigSub.setPadding(0, Ui.dp(this, 6), 0, 0);
        bigTitle.addView(bigSub);
        header.addView(bigTitle, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Tool row: back (archived), small title (shown once the list scrolls), search, menu.
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        if (archivedMode) row.addView(iconButton("←", t("Back"), v -> finish()));
        smallTitle = new TextView(this);
        smallTitle.setText(archivedMode ? t("Archived") : getString(R.string.app_name));
        smallTitle.setTextSize(20);
        smallTitle.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        smallTitle.setTextColor(Ui.text(this));
        smallTitle.setPadding(Ui.dp(this, 12), 0, 0, 0);
        smallTitle.setAlpha(0f);
        row.addView(smallTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (!archivedMode) {
            row.addView(iconButton("🔍", t("Search"), v -> startActivity(new Intent(this, SearchActivity.class))));
            row.addView(iconButton("⋮", t("More options"), this::showOverflow));
        }
        header.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 52)));
        return header;
    }

    private TextView iconButton(String glyph, String desc, View.OnClickListener l) {
        TextView b = new TextView(this);
        b.setText(glyph);
        b.setTextSize(20);
        b.setTextColor(Ui.text(this));
        b.setGravity(Gravity.CENTER);
        b.setContentDescription(desc);
        android.util.TypedValue tv = new android.util.TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)) b.setBackgroundResource(tv.resourceId);
        b.setOnClickListener(l);
        int s = Ui.dp(this, 48);
        b.setLayoutParams(new LinearLayout.LayoutParams(s, s));
        return b;
    }

    private void showOverflow(View anchor) {
        android.widget.PopupMenu pm = new android.widget.PopupMenu(this, anchor);
        onCreateOptionsMenu(pm.getMenu());
        pm.getMenu().removeItem(1); // search has its own button
        pm.setOnMenuItemClickListener(this::onOptionsItemSelected);
        pm.show();
    }

    private View topStack;
    private int headerHeight = -1;

    /**
     * Puts the list's first row right under the header in the same frame the header changes height
     * (e.g. the Transactions summary appearing), so rows never flash underneath it.
     */
    private void updateListTop() {
        if (topStack == null || list == null) return;
        int w = topStack.getWidth() > 0 ? topStack.getWidth() : getResources().getDisplayMetrics().widthPixels;
        topStack.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int h = topStack.getMeasuredHeight();
        if (h == headerHeight) return;
        headerHeight = h;
        list.setPadding(0, h + Ui.dp(this, 4), 0, Ui.dp(this, 88));
        int pad = Ui.dp(this, 16);
        emptyView.setPadding(pad * 2, h, pad * 2, 0);
        applyCollapse();
    }

    /** How far the list has scrolled into the big-title range (0 = fully open). */
    private int headerOffset() {
        int range = bigTitle == null ? 0 : bigTitle.getHeight();
        if (range <= 0 || list.getChildCount() == 0) return 0;
        if (list.getFirstVisiblePosition() > 0) return range;
        int scrolled = list.getPaddingTop() - list.getChildAt(0).getTop();
        return Math.max(0, Math.min(range, scrolled));
    }

    /** Slides the header with the list's own scroll, so the title shrinks in step with your finger. */
    private void applyCollapse() {
        if (topStack == null || bigTitle == null) return;
        int range = bigTitle.getHeight();
        if (range <= 0) return;
        int off = headerOffset();
        topStack.setTranslationY(-off);
        float f = off / (float) range;
        bigTitle.setAlpha(Math.max(0f, 1f - f * 1.6f));
        bigTitle.setScaleX(1f - 0.08f * f);
        bigTitle.setScaleY(1f - 0.08f * f);
        smallTitle.setAlpha(Math.max(0f, Math.min(1f, (f - 0.6f) / 0.4f)));
    }

    /** When you lift your finger half-way, finish opening or closing the title, like Samsung apps. */
    private void snapHeader() {
        if (bigTitle == null || list.getFirstVisiblePosition() > 0) return;
        int range = bigTitle.getHeight(), off = headerOffset();
        if (off <= 0 || off >= range) return;
        // Only close if the list really has room to scroll that far; otherwise it would bounce back and forth.
        boolean close = off >= range / 2 && list.canScrollVertically(1);
        list.smoothScrollBy(close ? range - off : -off, 220);
    }

    private void updateHeaderStatus(int unread) {
        if (bigSub == null) return;
        if (archivedMode) bigSub.setText(threads.size() + " " + t("conversations"));
        else if (!Sms.canRead(this)) bigSub.setText("");
        else bigSub.setText(unread == 0 ? t("No unread messages") : unread == 1 ? t("1 unread conversation") : unread + " " + t("unread conversations"));
    }

    private void updateEmptyText() {
        if (!Sms.canRead(this)) emptyView.setText("Set this app as your default SMS app to see your messages.");
        else if (archivedMode) emptyView.setText(t("No archived conversations"));
        else if (tab == TAB_TXN) emptyView.setText(t("No bank credit or debit messages found yet."));
        else if (tab == TAB_SPAM) emptyView.setText(t("No promotional messages") + "\n\nAds and offers from business senders land here, without notifications.");
        else if (tab == TAB_OTP) emptyView.setText(t("No OTPs in the last 24 hours.\n\nOTP messages land here and are deleted automatically 24 hours after they arrive."));
        else emptyView.setText(t("No conversations yet"));
    }

    private void refreshBanner() {
        boolean def = Sms.isDefault(this);
        banner.setVisibility(def ? View.GONE : View.VISIBLE);
        bannerText.setText("This app is not your default SMS app yet, so it cannot receive or send messages "
                + "or auto-delete OTPs. Auto-forwarding to your brother keeps working either way.");
        updateEmptyText();
        updateListTop();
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
            List<Sms.Thread> pinned = new ArrayList<>(), rest = new ArrayList<>(), spam = new ArrayList<>();
            for (Sms.Thread t : all) {
                if (t.archived != archivedMode) continue;
                if (!archivedMode && st.otpCountInThread(t.id) >= t.count) continue; // OTP-only chats live in the OTP tab
                if (!archivedMode && !t.pinned && Promo.isSpamThread(st, t)) { spam.add(t); continue; }
                (t.pinned && !archivedMode ? pinned : rest).add(t);
            }
            pinned.addAll(rest);
            List<Txn> tx = archivedMode ? new ArrayList<>() : Txn.load(this);
            List<Store.OtpRow> o = st.otps("ts>=?", new String[]{"" + (System.currentTimeMillis() - Otp.LIFETIME_MS)});
            ui.post(() -> {
                threads.clear();
                for (Sms.Thread x : pinned) if (!hiddenThreads.contains(x.id)) threads.add(x);
                spamThreads.clear();
                for (Sms.Thread x : spam) if (!hiddenThreads.contains(x.id)) spamThreads.add(x);
                spamAdapter.notifyDataSetChanged();
                if (tabSpam != null) tabSpam.setText(spam.isEmpty() ? t("Spam") : t("Spam") + " (" + spam.size() + ")");
                otps.clear();
                for (Store.OtpRow x : o) if (!hiddenOtps.contains(x.smsId)) otps.add(x);
                txns.clear();
                txns.addAll(tx);
                txnAdapter.notifyDataSetChanged();
                if (tab == TAB_TXN && txnPanel != null) buildTxnPanel();
                if (tabOtp != null) tabOtp.setText(o.isEmpty() ? t("OTP") : t("OTP") + " (" + o.size() + ")");
                threadAdapter.notifyDataSetChanged();
                otpAdapter.notifyDataSetChanged();
                int unread = 0;
                for (Sms.Thread t : threads) if (t.unread > 0) unread++;
                if (tabChats != null) tabChats.setText(unread == 0 ? t("Conversations") : t("Conversations") + " (" + unread + ")");
                updateHeaderStatus(unread);
            });
        });
    }

    /** Swipe = move to the Deleted messages bin, with a few seconds to undo. */
    private void swipeDelete(int pos) {
        if (!Sms.isDefault(this)) { requireDefault(); return; }
        if (!archivedMode && tab == TAB_OTP) {
            if (pos >= otps.size()) return;
            Store.OtpRow r = otps.remove(pos);
            hiddenOtps.add(r.smsId);
            otpAdapter.notifyDataSetChanged();
            undoBar.show("OTP moved to bin", () -> bg.execute(() -> {
                Sms.Msg m = Sms.smsById(this, r.smsId);
                if (m != null) Sms.trashMessage(this, m, null);
                Store.get(this).untrackOtp(r.smsId);
                Notifier.cancelOtp(this, r.smsId);
                ui.post(() -> { hiddenOtps.remove(r.smsId); reload(); });
            }), () -> { hiddenOtps.remove(r.smsId); reload(); });
            return;
        }
        List<Sms.Thread> src = !archivedMode && tab == TAB_SPAM ? spamThreads : threads;
        if (pos >= src.size()) return;
        Sms.Thread th = src.remove(pos);
        hiddenThreads.add(th.id);
        threadAdapter.notifyDataSetChanged();
        spamAdapter.notifyDataSetChanged();
        undoBar.show("Chat with " + th.title + " moved to bin", () -> bg.execute(() -> {
            Sms.trashThread(this, th.id);
            ui.post(() -> { hiddenThreads.remove(th.id); reload(); });
        }), () -> { hiddenThreads.remove(th.id); reload(); });
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (undoBar != null) undoBar.flush();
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
            items.add(t.pinned ? t("Unpin") : t("Pin to top"));
            acts.add(() -> { st.set(Store.PINNED, t.id, !t.pinned); reload(); });
        }
        boolean inSpam = Promo.isSpamThread(st, t);
        items.add(inSpam ? t("Not spam") : t("Mark as spam"));
        acts.add(() -> {
            st.set(Store.SPAM, t.id, !inSpam);
            st.set(Store.NOT_SPAM, t.id, inSpam);
            Toast.makeText(this, inSpam ? "Moved to Conversations" : "Moved to Spam", Toast.LENGTH_SHORT).show();
            reload();
        });
        items.add(t.archived ? t("Unarchive") : t("Archive"));
        acts.add(() -> {
            st.set(Store.ARCHIVED, t.id, !t.archived);
            Toast.makeText(this, t.archived ? "Moved back to Conversations" : "Archived", Toast.LENGTH_SHORT).show();
            reload();
        });
        items.add(t.unread > 0 ? t("Mark as read") : t("Mark as unread"));
        acts.add(() -> bg.execute(() -> { if (t.unread > 0) Sms.markRead(this, t.id); else Sms.markUnread(this, t.id); ui.post(this::reload); }));
        items.add(t.muted ? t("Unmute notifications") : t("Mute notifications"));
        acts.add(() -> { st.set(Store.MUTED, t.id, !t.muted); reload(); });
        if (!t.isGroup() && !t.addresses.isEmpty()) {
            items.add("Block " + t.title);
            acts.add(() -> confirmBlock(this, t.addresses.get(0), t.id, this::reload));
        }
        items.add(t("Delete"));
        acts.add(() -> new AlertDialog.Builder(this)
                .setTitle(t("Delete this conversation?"))
                .setMessage("All messages with " + t.title + " move to Deleted messages, where they stay for "
                        + Store.TRASH_DAYS + " days before being removed for good.")
                .setPositiveButton("Delete", (d, w) -> bg.execute(() -> { Sms.trashThread(this, t.id); ui.post(this::reload); }))
                .setNegativeButton("Cancel", null).show());
        new AlertDialog.Builder(this).setTitle(t.title)
                .setItems(items.toArray(new String[0]), (d, w) -> {
                    String it = items.get(w);
                    boolean needsDefault = it.equals(t("Mark as read")) || it.equals(t("Mark as unread"))
                            || it.startsWith("Block") || it.equals(t("Delete"));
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
        if (requestCode == REQ_CSV) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) writeCsv(data.getData());
            return;
        }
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
        menu.add(0, 1, 0, t("Search")).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, 8, 0, t("Sent messages"));
        menu.add(0, 2, 0, t("Starred messages"));
        menu.add(0, 3, 0, t("Archived"));
        menu.add(0, 9, 0, t("Deleted messages"));
        menu.add(0, 4, 0, t("Mark all as read"));
        menu.add(0, 10, 0, t("Export transactions (CSV)"));
        menu.add(0, 5, 0, t("Blocked numbers"));
        menu.add(0, 6, 0, t("Auto-forward OTPs"));
        menu.add(0, 7, 0, t("Settings"));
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
            case 10: exportCsv(); return true;
            case 8: startActivity(new Intent(this, SearchActivity.class).putExtra(SearchActivity.EXTRA_SENT, true)); return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ------------------------------------------------------------------ adapters
    private class ThreadAdapter extends BaseAdapter {
        private final List<Sms.Thread> threads;
        ThreadAdapter(List<Sms.Thread> data) { threads = data; }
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
    private long[] monthRange() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.DAY_OF_MONTH, 1);
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        cal.add(java.util.Calendar.MONTH, txnMonth);
        long start = cal.getTimeInMillis();
        cal.add(java.util.Calendar.MONTH, 1);
        return new long[]{start, cal.getTimeInMillis()};
    }

    private boolean matchesQuery(Txn x) {
        if (txnQuery.isEmpty()) return true;
        String q = txnQuery.toLowerCase(java.util.Locale.ROOT);
        String digits = q.replaceAll("[^0-9.]", "");
        if (x.note.toLowerCase(java.util.Locale.ROOT).contains(q) || x.category.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        if (x.party.toLowerCase(java.util.Locale.ROOT).contains(q) || x.bank.toLowerCase(java.util.Locale.ROOT).contains(q)
                || x.account.contains(q) || x.body.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        return !digits.isEmpty() && (x.amountText.replace(",", "").startsWith(digits)
                || String.valueOf((long) x.amount).equals(digits));
    }

    /** Transactions in the chosen month (or all months while searching), filtered by All / Credited / Debited. */
    private List<Txn> filteredTxns() {
        // The list asks for this many times per redraw, so the result is kept until the data or search changes
        // (TxnAdapter.notifyDataSetChanged). Searching every message each time made typing and deleting lag.
        if (txnShown != null) return txnShown;
        long[] r = monthRange();
        List<Txn> out = new ArrayList<>();
        for (Txn x : txns) {
            if (txnQuery.isEmpty() && (x.date < r[0] || x.date >= r[1])) continue;
            if (!matchesQuery(x)) continue;
            if (txnFilter != 0 && x.credit != (txnFilter == 1)) continue;
            out.add(x);
        }
        txnShown = out;
        return out;
    }

    private List<Txn> txnShown;
    private EditText txnSearch;
    private LinearLayout txnSummary, txnChips; // rebuilt on every change; txnSearch between them stays put

    /** Month switcher, totals, top spends, search box and filter chips above the transaction list. */
    private void buildTxnPanel() {
        Context c = this;
        if (txnSearch == null) {
            txnSearch = new EditText(c);
            txnSearch.setHint(t("Search amount, name or bank"));
            txnSearch.setSingleLine();
            txnSearch.setTextSize(14);
            txnSearch.setTextColor(Ui.text(c));
            txnSearch.setHintTextColor(Ui.subtext(c));
            txnSearch.setBackground(Ui.rounded(Ui.surface(c), Ui.dp(c, 20)));
            txnSearch.setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 8));
            txnSearch.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
                @Override public void onTextChanged(CharSequence s, int a, int b, int d) { }
                @Override public void afterTextChanged(android.text.Editable e) {
                    txnQuery = e.toString().trim();
                    buildTxnPanel();
                }
            });
            // The search box is added once and never removed: taking it out of the screen while typing
            // closes the keyboard and cuts off the current edit.
            txnSummary = new LinearLayout(c);
            txnSummary.setOrientation(LinearLayout.VERTICAL);
            txnChips = new LinearLayout(c);
            txnChips.setPadding(0, Ui.dp(c, 8), 0, 0);
            txnPanel.setPadding(Ui.dp(c, 12), Ui.dp(c, 8), Ui.dp(c, 12), Ui.dp(c, 4));
            txnPanel.addView(txnSummary);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.setMargins(0, Ui.dp(c, 8), 0, 0);
            txnPanel.addView(txnSearch, slp);
            txnPanel.addView(txnChips);
        }
        txnSummary.removeAllViews();
        txnChips.removeAllViews();
        long[] r = monthRange();

        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 14), Ui.dp(c, 10));
        card.setBackground(Ui.rounded(Ui.surface(c), Ui.dp(c, 16)));
        LinearLayout nav = new LinearLayout(c);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        TextView prev = navButton("◀");
        prev.setOnClickListener(v -> { txnMonth--; buildTxnPanel(); });
        TextView month = new TextView(c);
        month.setText(txnQuery.isEmpty() ? android.text.format.DateFormat.format("MMMM yyyy", r[0]) : "Search results (all months)");
        month.setGravity(Gravity.CENTER);
        month.setTypeface(null, Typeface.BOLD);
        month.setTextColor(Ui.text(c));
        TextView next = navButton("▶");
        next.setAlpha(txnMonth < 0 ? 1f : 0.3f);
        next.setOnClickListener(v -> { if (txnMonth < 0) { txnMonth++; buildTxnPanel(); } });
        nav.addView(prev);
        nav.addView(month, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        nav.addView(next);
        TextView csvBtn = navButton("⬇ CSV");
        csvBtn.setTextSize(13);
        csvBtn.setOnClickListener(v -> saveCsv(txnQuery.isEmpty() ? monthTxns() : filteredTxnsAllTypes(),
                txnQuery.isEmpty() ? android.text.format.DateFormat.format("yyyy-MM", r[0]).toString() : "search"));
        nav.addView(csvBtn);
        card.addView(nav);

        double in = 0, out = 0;
        java.util.Map<String, Double> spends = new java.util.HashMap<>();
        for (Txn x : txns) {
            if (txnQuery.isEmpty() ? (x.date < r[0] || x.date >= r[1]) : !matchesQuery(x)) continue;
            if (x.credit) in += x.amount;
            else {
                out += x.amount;
                String k = x.party.isEmpty() ? x.bank : x.party;
                spends.put(k, (spends.containsKey(k) ? spends.get(k) : 0) + x.amount);
            }
        }
        LinearLayout nums = new LinearLayout(c);
        nums.addView(stat(t("Credited"), "+ " + Txn.money(in), Ui.CREDIT), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        nums.addView(stat(t("Debited"), "− " + Txn.money(out), Ui.DEBIT), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        card.addView(nums);
        if (!spends.isEmpty()) {
            List<java.util.Map.Entry<String, Double>> top = new ArrayList<>(spends.entrySet());
            java.util.Collections.sort(top, (a, b) -> Double.compare(b.getValue(), a.getValue()));
            StringBuilder sb = new StringBuilder(t("Top spends")).append(": ");
            for (int i = 0; i < Math.min(3, top.size()); i++) {
                if (i > 0) sb.append("  ·  ");
                sb.append(top.get(i).getKey()).append(' ').append(Txn.money(top.get(i).getValue()));
            }
            TextView tv = new TextView(c);
            tv.setText(sb.toString());
            tv.setTextSize(12);
            tv.setTextColor(Ui.subtext(c));
            tv.setPadding(0, Ui.dp(c, 6), 0, 0);
            card.addView(tv);
        }
        txnSummary.addView(card);

        String[] names = {t("All"), t("Credited"), t("Debited")};
        for (int i = 0; i < 3; i++) {
            int which = i;
            TextView chip = new TextView(c);
            chip.setText(names[i]);
            chip.setTextSize(13);
            chip.setPadding(Ui.dp(c, 14), Ui.dp(c, 6), Ui.dp(c, 14), Ui.dp(c, 6));
            boolean on = txnFilter == i;
            chip.setTextColor(on ? 0xFFFFFFFF : Ui.text(c));
            chip.setBackground(Ui.rounded(on ? Ui.TXN_ACCENT : Ui.surface(c), Ui.dp(c, 16)));
            chip.setOnClickListener(v -> { txnFilter = which; buildTxnPanel(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, Ui.dp(c, 8), 0);
            txnChips.addView(chip, lp);
        }
        txnAdapter.notifyDataSetChanged();
        emptyView.setText((txns.isEmpty() ? t("No bank credit or debit messages found yet.") : t("No transactions here"))
                + "\n\n" + t("Paid in cash or offline? Tap + to add it."));
        updateListTop();
    }

    private TextView navButton(String s) {
        TextView b = new TextView(this);
        b.setText(s);
        b.setTextColor(Ui.TXN_ACCENT);
        b.setTextSize(16);
        b.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        return b;
    }

    private View stat(String label, String value, int color) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(0, Ui.dp(this, 4), 0, 0);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(18);
        v.setTypeface(null, Typeface.BOLD);
        v.setTextColor(color);
        TextView k = new TextView(this);
        k.setText(label);
        k.setTextSize(12);
        k.setTextColor(Ui.subtext(this));
        l.addView(v);
        l.addView(k);
        return l;
    }

    private void showTxn(Txn x) {
        if (x.manual) { showManualTxn(x); return; }
        StringBuilder sb = new StringBuilder();
        sb.append(x.credit ? t("Credited") : t("Debited")).append(' ').append(Txn.money(x.amount)).append('\n');
        if (!x.party.isEmpty()) sb.append(x.credit ? "From: " : "To: ").append(x.party).append('\n');
        if (!x.account.isEmpty()) sb.append("Account / card: ").append(x.account).append('\n');
        if (!x.balance.isEmpty()) sb.append("Balance after: ₹").append(x.balance).append('\n');
        sb.append("Date: ").append(Ui.fullTime(this, x.date)).append('\n');
        if (!x.category.isEmpty()) sb.append("Category: ").append(x.category).append('\n');
        if (!x.note.isEmpty()) sb.append("Note: ").append(x.note).append('\n');
        sb.append('\n').append(x.body);
        String[] actions = {x.note.isEmpty() && x.category.isEmpty() ? "✎  Add note / category" : "✎  Edit note / category",
                "💬  " + t("Open conversation"), "⚠  Wrong? Fix it"};
        TextView msg = new TextView(this);
        msg.setText(sb.toString());
        msg.setTextIsSelectable(true);
        msg.setTextColor(Ui.text(this));
        int p = Ui.dp(this, 20);
        msg.setPadding(p, Ui.dp(this, 8), p, 0);
        new AlertDialog.Builder(this).setTitle(x.bank)
                .setView(msg)
                .setItems(actions, (d, w) -> {
                    if (w == 0) editNote(x);
                    else if (w == 1) startActivity(new Intent(this, ConversationActivity.class)
                            .putExtra(ConversationActivity.EXTRA_THREAD, x.threadId)
                            .putExtra(ConversationActivity.EXTRA_SCROLL_TO, "s" + x.smsId));
                    else fixTxn(this, x.smsId, this::reload);
                })
                .setNegativeButton(t("Close"), null).show();
    }

    /** One sideways-scrolling row of choices. picked[0] holds the chosen option; canClear lets a second tap unpick it. */
    private View chipRow(String[] options, String[] picked, boolean canClear) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        List<TextView> chipViews = new ArrayList<>();
        Runnable paint = () -> {
            for (TextView c : chipViews) {
                boolean on = c.getTag().equals(picked[0]);
                c.setTextColor(on ? 0xFFFFFFFF : Ui.text(this));
                c.setBackground(Ui.rounded(on ? Ui.TXN_ACCENT : Ui.surface(this), Ui.dp(this, 16)));
            }
        };
        for (String o : options) {
            TextView c = new TextView(this);
            c.setText(t(o));
            c.setTag(o);
            c.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
            c.setOnClickListener(v -> { picked[0] = canClear && o.equals(picked[0]) ? "" : o; paint.run(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
            chips.addView(c, lp);
            chipViews.add(c);
        }
        paint.run();
        hs.addView(chips);
        return hs;
    }

    private TextView formLabel(String s) {
        TextView l = new TextView(this);
        l.setText(s);
        l.setTextSize(13);
        l.setTextColor(Ui.subtext(this));
        l.setPadding(0, Ui.dp(this, 8), 0, 0);
        return l;
    }

    private EditText formField(String hint, String value, int inputType) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(inputType);
        e.setText(value);
        e.setTextColor(Ui.text(this));
        e.setHintTextColor(Ui.subtext(this));
        return e;
    }

    /** Form for a cash or offline payment that has no bank SMS. old = the manual entry to change, or null to add one. */
    private void editManualTxn(Txn old) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 20);
        box.setPadding(p, Ui.dp(this, 8), p, Ui.dp(this, 8));
        String[] type = {old != null && old.credit ? "Received" : "Spent"};
        box.addView(chipRow(new String[]{"Spent", "Received"}, type, false));
        int text = android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
        EditText amount = formField(t("Amount") + " (₹)", old == null ? "" : old.amountText,
                android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amount.setTextSize(24);
        box.addView(amount);
        EditText party = formField(t("Paid to / received from"), old == null ? "" : old.party, text);
        box.addView(party);

        box.addView(formLabel(t("Date and time")));
        java.util.Calendar when = java.util.Calendar.getInstance();
        if (old != null) when.setTimeInMillis(old.date);
        TextView date = new TextView(this);
        date.setTextSize(16);
        date.setTextColor(Ui.TXN_ACCENT);
        date.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        date.setText("📅  " + Ui.fullTime(this, when.getTimeInMillis()));
        date.setOnClickListener(v -> pickPastTime(when, () -> date.setText("📅  " + Ui.fullTime(this, when.getTimeInMillis()))));
        box.addView(date);

        box.addView(formLabel(t("Paid by")));
        String[] mode = {old == null ? Txn.MODES[0] : old.bank};
        box.addView(chipRow(Txn.MODES, mode, false));
        box.addView(formLabel(t("Category")));
        String[] category = {old == null ? "" : old.category};
        box.addView(chipRow(Txn.CATEGORIES, category, true));
        EditText note = formField(t("Note (optional)"), old == null ? "" : old.note, text);
        box.addView(note);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(box);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(old == null ? t("Add transaction") : t("Edit transaction"))
                .setView(scroll)
                .setPositiveButton(t("Save"), null) // set below, so a missing amount doesn't close the form
                .setNegativeButton(t("Cancel"), null).create();
        d.setCanceledOnTouchOutside(false);
        d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | (old == null ? android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE : 0));
        d.show();
        amount.requestFocus();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            Txn x = new Txn();
            x.manual = true;
            x.smsId = old == null ? 0 : old.smsId;
            x.credit = type[0].equals("Received");
            x.amount = Txn.typedAmount(amount.getText().toString());
            x.party = party.getText().toString().trim();
            x.bank = mode[0];
            x.date = when.getTimeInMillis();
            x.category = category[0];
            x.note = note.getText().toString().trim();
            if (x.amount <= 0) { amount.setError(t("Enter an amount")); amount.requestFocus(); return; }
            Runnable save = () -> { saveManualTxn(x); d.dismiss(); };
            Txn sms = old == null ? Txn.sameFromSms(txns, x) : null;
            if (sms == null) { save.run(); return; }
            new AlertDialog.Builder(this).setTitle(t("Already in your list?"))
                    .setMessage("A bank message already shows " + (sms.credit ? "+ " : "− ") + Txn.money(sms.amount)
                            + (sms.party.isEmpty() ? "" : ", " + sms.party) + ", " + Ui.fullTime(this, sms.date)
                            + ".\n\nIf it's the same payment, adding it again will count it twice.")
                    .setPositiveButton(t("Add anyway"), (dd, w) -> save.run())
                    .setNegativeButton(t("Cancel"), null).show();
        });
    }

    /** Date, then time. Nothing later than now, because the payment has already happened. */
    private void pickPastTime(java.util.Calendar when, Runnable changed) {
        android.app.DatePickerDialog dp = new android.app.DatePickerDialog(this, (v, y, m, day) ->
                new android.app.TimePickerDialog(this, (tv, h, min) -> {
                    when.set(y, m, day, h, min, 0);
                    if (when.getTimeInMillis() > System.currentTimeMillis()) when.setTimeInMillis(System.currentTimeMillis());
                    changed.run();
                }, when.get(java.util.Calendar.HOUR_OF_DAY), when.get(java.util.Calendar.MINUTE),
                        android.text.format.DateFormat.is24HourFormat(this)).show(),
                when.get(java.util.Calendar.YEAR), when.get(java.util.Calendar.MONTH), when.get(java.util.Calendar.DAY_OF_MONTH));
        dp.getDatePicker().setMaxDate(System.currentTimeMillis());
        dp.show();
    }

    /** Saves, then shows the month the entry belongs to with nothing filtering it out. */
    private void saveManualTxn(Txn x) {
        Store.get(this).saveManualTxn(x);
        java.util.Calendar now = java.util.Calendar.getInstance(), then = java.util.Calendar.getInstance();
        then.setTimeInMillis(x.date);
        txnMonth = Math.min(0, (then.get(java.util.Calendar.YEAR) - now.get(java.util.Calendar.YEAR)) * 12
                + then.get(java.util.Calendar.MONTH) - now.get(java.util.Calendar.MONTH));
        if (txnFilter != 0 && x.credit != (txnFilter == 1)) txnFilter = 0;
        if (txnSearch != null && !txnQuery.isEmpty()) txnSearch.setText("");
        reload();
    }

    private void showManualTxn(Txn x) {
        StringBuilder sb = new StringBuilder();
        sb.append(x.credit ? t("Received") : t("Spent")).append(' ').append(Txn.money(x.amount)).append('\n');
        if (!x.party.isEmpty()) sb.append(x.credit ? "From: " : "To: ").append(x.party).append('\n');
        sb.append(t("Paid by")).append(": ").append(t(x.bank)).append('\n');
        sb.append("Date: ").append(Ui.fullTime(this, x.date)).append('\n');
        if (!x.category.isEmpty()) sb.append(t("Category")).append(": ").append(x.category).append('\n');
        if (!x.note.isEmpty()) sb.append("Note: ").append(x.note).append('\n');
        new AlertDialog.Builder(this).setTitle(t("Added by you"))
                .setMessage(sb.toString().trim())
                .setPositiveButton(t("Edit"), (d, w) -> editManualTxn(x))
                .setNeutralButton(t("Delete"), (d, w) -> {
                    Store.get(this).deleteManualTxn(x.smsId);
                    reload();
                    undoBar.show(t("Transaction deleted"), null, () -> { Store.get(this).saveManualTxn(x); reload(); });
                })
                .setNegativeButton(t("Close"), null).show();
    }

    /** Your own note and category for a transaction (e.g. "Investment", "Mom's medicine"). Goes into the CSV. */
    private void editNote(Txn x) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 20);
        box.setPadding(p, Ui.dp(this, 8), p, 0);
        TextView cl = new TextView(this);
        cl.setText("Category");
        cl.setTextColor(Ui.subtext(this));
        box.addView(cl);
        String[] picked = {x.category};
        box.addView(chipRow(Txn.CATEGORIES, picked, true));
        EditText note = new EditText(this);
        note.setHint("Note, e.g. SIP investment, groceries, gift for Mom");
        note.setText(x.note);
        note.setTextColor(Ui.text(this));
        note.setHintTextColor(Ui.subtext(this));
        box.addView(note);
        new AlertDialog.Builder(this).setTitle("Note for " + (x.credit ? "+ " : "− ") + Txn.money(x.amount))
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    Txn.setNote(this, x.smsId, picked[0], note.getText().toString());
                    x.note = Txn.note(this, x.smsId);
                    x.category = Txn.category(this, x.smsId);
                    txnAdapter.notifyDataSetChanged();
                    buildTxnPanel();
                })
                .setNeutralButton("Clear", (d, w) -> {
                    Txn.setNote(this, x.smsId, "", "");
                    x.note = "";
                    x.category = "";
                    txnAdapter.notifyDataSetChanged();
                })
                .setNegativeButton(t("Cancel"), null).show();
    }

    /** Correct a detected transaction: it's really a credit, a debit, or not a transaction at all. */
    static void fixTxn(Activity a, long smsId, Runnable after) {
        String cur = Txn.fix(a, smsId);
        String[] items = {"It's a credit (money in)", "It's a debit (money out)", "Not a transaction (hide it)",
                cur.isEmpty() ? null : "Undo my correction"};
        String[] shown = cur.isEmpty() ? java.util.Arrays.copyOf(items, 3) : items;
        new AlertDialog.Builder(a).setTitle("Correct this transaction").setItems(shown, (d, w) -> {
            Txn.setFix(a, smsId, w == 0 ? "credit" : w == 1 ? "debit" : w == 2 ? "ignore" : "");
            Toast.makeText(a, "Saved. It will show this way from now on, and in CSV exports.", Toast.LENGTH_SHORT).show();
            if (after != null) after.run();
        }).show();
    }

    /** All transactions (credit and debit) in the month on screen. */
    private List<Txn> monthTxns() {
        long[] r = monthRange();
        List<Txn> out = new ArrayList<>();
        for (Txn x : txns) if (x.date >= r[0] && x.date < r[1]) out.add(x);
        return out;
    }

    private List<Txn> filteredTxnsAllTypes() {
        List<Txn> out = new ArrayList<>();
        for (Txn x : txns) if (matchesQuery(x)) out.add(x);
        return out;
    }

    /** Menu > Export: pick the month on screen or everything. */
    private void exportCsv() {
        if (txns.isEmpty()) { Toast.makeText(this, t("No bank credit or debit messages found yet."), Toast.LENGTH_SHORT).show(); return; }
        long[] r = monthRange();
        String monthName = android.text.format.DateFormat.format("MMMM yyyy", r[0]).toString();
        new AlertDialog.Builder(this).setTitle(t("Export transactions (CSV)"))
                .setItems(new String[]{monthName + " only", "All months"}, (d, w) -> {
                    if (w == 0) saveCsv(monthTxns(), android.text.format.DateFormat.format("yyyy-MM", r[0]).toString());
                    else saveCsv(new ArrayList<>(txns), "all");
                }).show();
    }

    private static String csv(String v) { return "\"" + (v == null ? "" : v.replace("\"", "\"\"").replace('\n', ' ')) + "\""; }

    private static String buildCsv(List<Txn> list) {
        StringBuilder sb = new StringBuilder("Date,Type,Amount (INR),Paid to / received from,Category,Your note,Bank,Account,Balance after,Corrected by you,Message\n");
        for (Txn x : list) {
            sb.append(csv(android.text.format.DateFormat.format("yyyy-MM-dd HH:mm", x.date).toString())).append(',')
                    .append(csv(x.credit ? "Credit" : "Debit")).append(',')
                    .append(String.format(java.util.Locale.ROOT, "%.2f", x.amount)).append(',')
                    .append(csv(x.party)).append(',').append(csv(x.category)).append(',').append(csv(x.note)).append(',')
                    .append(csv(x.bank)).append(',')
                    .append(csv(x.account.replace("••", "XX"))).append(',')
                    .append(csv(x.balance.replace(",", ""))).append(',')
                    .append(csv(x.corrected ? "Yes" : "")).append(',').append(csv(x.manual ? "Added manually" : x.body)).append('\n');
        }
        return sb.toString();
    }

    private byte[] pendingCsv;

    /** Saves straight into Downloads (Android 10+); older phones get a "Save as" screen. */
    private void saveCsv(List<Txn> list, String label) {
        if (list.isEmpty()) { Toast.makeText(this, "No transactions to export here", Toast.LENGTH_SHORT).show(); return; }
        String name = "SMS-transactions-" + label + ".csv";
        byte[] data;
        try {
            byte[] body = buildCsv(list).getBytes("UTF-8");
            data = new byte[body.length + 3];
            data[0] = (byte) 0xEF; data[1] = (byte) 0xBB; data[2] = (byte) 0xBF; // so Excel reads ₹ and Hindi correctly
            System.arraycopy(body, 0, data, 3, body.length);
        } catch (Exception e) { return; }
        if (Build.VERSION.SDK_INT >= 29) {
            bg.execute(() -> {
                Uri saved = null;
                try {
                    android.content.ContentValues v = new android.content.ContentValues();
                    v.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
                    v.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/csv");
                    v.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS);
                    saved = getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (saved != null) try (java.io.OutputStream os = getContentResolver().openOutputStream(saved)) { os.write(data); }
                } catch (Exception e) { saved = null; }
                Uri fs = saved;
                ui.post(() -> {
                    if (fs == null) { pendingCsv = data; askWhereToSave(name); return; }
                    csvSaved(fs, name, list.size());
                });
            });
        } else {
            pendingCsv = data;
            askWhereToSave(name);
        }
    }

    private void askWhereToSave(String name) {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv")
                .putExtra(Intent.EXTRA_TITLE, name);
        try { startActivityForResult(i, REQ_CSV); }
        catch (Exception e) { Toast.makeText(this, "No file app found to save the CSV", Toast.LENGTH_LONG).show(); }
    }

    private void writeCsv(Uri dest) {
        byte[] data = pendingCsv;
        pendingCsv = null;
        if (data == null) return;
        bg.execute(() -> {
            boolean ok = false;
            try (java.io.OutputStream os = getContentResolver().openOutputStream(dest)) { if (os != null) { os.write(data); ok = true; } }
            catch (Exception ignored) { }
            boolean fok = ok;
            ui.post(() -> Toast.makeText(this, fok ? "CSV saved" : "Couldn't save the file", Toast.LENGTH_LONG).show());
        });
    }

    private void csvSaved(Uri uri, String name, int count) {
        new AlertDialog.Builder(this).setTitle("CSV saved")
                .setMessage(count + " transactions saved to Downloads as\n" + name)
                .setPositiveButton("Open", (d, w) -> {
                    try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/csv").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
                    catch (Exception e) { Toast.makeText(this, "No app to open CSV files. Try Share.", Toast.LENGTH_LONG).show(); }
                })
                .setNeutralButton("Share", (d, w) -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/csv")
                        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share CSV")))
                .setNegativeButton("Done", null).show();
    }

    private class TxnAdapter extends BaseAdapter {
        @Override public void notifyDataSetChanged() { txnShown = null; super.notifyDataSetChanged(); }
        @Override public int getCount() { return filteredTxns().size(); }
        @Override public Object getItem(int i) { return i; }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            Context c = MainActivity.this;
            List<Txn> list = filteredTxns();
            if (pos >= list.size()) return new View(c);
            Txn x = list.get(pos);
            LinearLayout row = new LinearLayout(c);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(c, 16), Ui.dp(c, 10), Ui.dp(c, 16), Ui.dp(c, 10));
            TextView icon = new TextView(c);
            icon.setText(x.credit ? "↓" : "↑");
            icon.setTextSize(20);
            icon.setGravity(Gravity.CENTER);
            icon.setTextColor(x.credit ? Ui.CREDIT : Ui.DEBIT);
            icon.setBackground(Ui.rounded(Ui.surface(c), Ui.dp(c, 22)));
            row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(c, 44), Ui.dp(c, 44)));
            LinearLayout mid = new LinearLayout(c);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setPadding(Ui.dp(c, 14), 0, Ui.dp(c, 8), 0);
            TextView title = new TextView(c);
            title.setText(!x.party.isEmpty() ? x.party : (x.credit ? t("Money received") : t("Money spent")));
            title.setTextSize(15);
            title.setSingleLine();
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setTextColor(Ui.text(c));
            mid.addView(title);
            TextView sub = new TextView(c);
            sub.setText(x.bank + (x.account.isEmpty() ? "" : " " + x.account) + "  ·  " + Ui.shortTime(c, x.date)
                    + (x.corrected ? "  ·  ✎ corrected" : x.manual ? "  ·  ✎ " + t("added by you") : ""));
            if (!x.category.isEmpty() || !x.note.isEmpty()) {
                TextView nt = new TextView(c);
                nt.setText((x.category.isEmpty() ? "" : "🏷 " + x.category + (x.note.isEmpty() ? "" : "  ·  ")) + x.note);
                nt.setTextSize(12);
                nt.setSingleLine();
                nt.setEllipsize(TextUtils.TruncateAt.END);
                nt.setTextColor(Ui.TXN_ACCENT);
                mid.addView(nt);
            }
            sub.setTextSize(12);
            sub.setSingleLine();
            sub.setTextColor(Ui.subtext(c));
            mid.addView(sub, 1);
            row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout right = new LinearLayout(c);
            right.setOrientation(LinearLayout.VERTICAL);
            right.setGravity(Gravity.END);
            TextView amt = new TextView(c);
            amt.setText((x.credit ? "+ " : "− ") + Txn.money(x.amount));
            amt.setTextSize(16);
            amt.setTypeface(null, Typeface.BOLD);
            amt.setTextColor(x.credit ? Ui.CREDIT : Ui.DEBIT);
            right.addView(amt);
            if (!x.balance.isEmpty()) {
                TextView bal = new TextView(c);
                bal.setText("Bal ₹" + x.balance);
                bal.setTextSize(11);
                bal.setTextColor(Ui.subtext(c));
                right.addView(bal);
            }
            row.addView(right);
            return row;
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
