package com.amit.otpforwarder;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

/** Catches left/right swipes over the home lists and turns them into "next / previous tab". */
public class PagerFrame extends FrameLayout {
    interface Listener { boolean canPage(); void onPage(int direction); }

    private Listener listener;
    private View content;
    private final int slop;
    private float downX, downY;
    private boolean paging;

    public PagerFrame(Context c) {
        super(c);
        slop = ViewConfiguration.get(c).getScaledTouchSlop() * 2;
    }

    void setPager(Listener l, View content) { listener = l; this.content = content; }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (listener == null || !listener.canPage()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY(); paging = false;
                break;
            case MotionEvent.ACTION_MOVE:
                float dx = e.getX() - downX, dy = e.getY() - downY;
                if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                    paging = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                break;
            default: break;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (listener == null || !listener.canPage()) return super.onTouchEvent(e);
        float dx = e.getX() - downX;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!paging && Math.abs(dx) > slop) paging = true;
                if (paging && content != null) content.setTranslationX(dx * 0.4f);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean go = paging && e.getActionMasked() == MotionEvent.ACTION_UP && Math.abs(dx) > getWidth() * 0.18f;
                paging = false;
                if (content != null) content.animate().translationX(0).setDuration(120).start();
                if (go) listener.onPage(dx < 0 ? 1 : -1);
                return true;
        }
        return true;
    }
}
