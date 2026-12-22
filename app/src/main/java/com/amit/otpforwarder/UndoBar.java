package com.amit.otpforwarder;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * "Moved to bin · UNDO" bar. The delete runs after a few seconds unless Undo is tapped,
 * or right away when the screen is left (flush()).
 */
final class UndoBar {
    private final LinearLayout bar;
    private final TextView text;
    private final Handler h = new Handler(Looper.getMainLooper());
    private Runnable commit, undo;
    private final Runnable timeout = this::flush;
    private View hideWhileShown;

    UndoBar(Context c, FrameLayout parent) {
        bar = new LinearLayout(c);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(c, 16), Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6));
        bar.setBackground(Ui.rounded(0xFF323232, Ui.dp(c, 10)));
        bar.setElevation(Ui.dp(c, 8));
        text = new TextView(c);
        text.setTextColor(0xFFFFFFFF);
        bar.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView u = new TextView(c);
        u.setText("UNDO");
        u.setTypeface(null, Typeface.BOLD);
        u.setTextColor(0xFF8AB4F8);
        u.setPadding(Ui.dp(c, 16), Ui.dp(c, 10), Ui.dp(c, 16), Ui.dp(c, 10));
        u.setOnClickListener(v -> doUndo());
        bar.addView(u);
        bar.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        lp.setMargins(Ui.dp(c, 12), 0, Ui.dp(c, 12), Ui.dp(c, 12));
        parent.addView(bar, lp);
    }

    void hideWhileShown(View v) { hideWhileShown = v; }

    /** Shows the bar; commit runs after 4 seconds unless undone. */
    void show(String message, Runnable commit, Runnable undo) {
        flush(); // finish any earlier pending delete first
        this.commit = commit;
        this.undo = undo;
        text.setText(message);
        bar.setVisibility(View.VISIBLE);
        if (hideWhileShown != null && hideWhileShown.getVisibility() == View.VISIBLE) hideWhileShown.setVisibility(View.INVISIBLE);
        h.postDelayed(timeout, 4000);
    }

    void flush() {
        h.removeCallbacks(timeout);
        Runnable c = commit;
        commit = null;
        undo = null;
        hide();
        if (c != null) c.run();
    }

    private void doUndo() {
        h.removeCallbacks(timeout);
        Runnable u = undo;
        commit = null;
        undo = null;
        hide();
        if (u != null) u.run();
    }

    private void hide() {
        bar.setVisibility(View.GONE);
        // Only bring back what show() hid: on some tabs the button is meant to stay gone.
        if (hideWhileShown != null && hideWhileShown.getVisibility() == View.INVISIBLE) hideWhileShown.setVisibility(View.VISIBLE);
    }
}
