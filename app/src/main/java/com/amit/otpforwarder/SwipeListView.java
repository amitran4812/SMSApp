package com.amit.otpforwarder;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.ListView;

/** A ListView whose rows can be swiped left or right to delete them. */
public class SwipeListView extends ListView {
    interface Listener {
        boolean canSwipe(int position);
        void onSwiped(int position);
    }

    private Listener listener;
    private final int slop;
    private float downX, downY;
    private int downPos = INVALID_POSITION;
    private View swipeView;
    private boolean swiping;
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG), textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public SwipeListView(Context c) {
        super(c);
        slop = ViewConfiguration.get(c).getScaledTouchSlop() * 2;
        bgPaint.setColor(Ui.DANGER);
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTextSize(Ui.dp(c, 15));
        textPaint.setFakeBoldText(true);
    }

    void setSwipeListener(Listener l) { listener = l; }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        track(e);
        if (swiping) return true;
        return super.onInterceptTouchEvent(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        boolean wasSwiping = swiping;
        track(e);
        if (swiping) {
            if (!wasSwiping) { // stop the list's own scroll / press handling
                MotionEvent cancel = MotionEvent.obtain(e);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.onTouchEvent(cancel);
                cancel.recycle();
            }
            handleSwipe(e);
            return true;
        }
        return super.onTouchEvent(e);
    }

    private void track(MotionEvent e) {
        if (listener == null) return;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                downPos = pointToPosition((int) downX, (int) downY);
                swiping = false;
                swipeView = null;
                break;
            case MotionEvent.ACTION_MOVE:
                if (swiping || downPos == INVALID_POSITION) break;
                float dx = e.getX() - downX, dy = e.getY() - downY;
                if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.6f && listener.canSwipe(downPos)) {
                    swipeView = getChildAt(downPos - getFirstVisiblePosition());
                    if (swipeView != null) {
                        swiping = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                }
                break;
            default:
                break;
        }
    }

    private void handleSwipe(MotionEvent e) {
        if (swipeView == null) { swiping = false; return; }
        float dx = e.getX() - downX;
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_MOVE) {
            swipeView.setTranslationX(dx);
            swipeView.setAlpha(Math.max(0.3f, 1f - Math.abs(dx) / getWidth()));
            invalidate();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            View v = swipeView;
            int pos = downPos;
            swiping = false;
            swipeView = null;
            if (action == MotionEvent.ACTION_UP && Math.abs(dx) > getWidth() * 0.33f) {
                v.animate().translationX(Math.signum(dx) * getWidth()).alpha(0f).setDuration(160)
                        .withEndAction(() -> {
                            v.setTranslationX(0);
                            v.setAlpha(1f);
                            invalidate();
                            listener.onSwiped(pos);
                        }).start();
            } else {
                v.animate().translationX(0).alpha(1f).setDuration(150).withEndAction(this::invalidate).start();
            }
        }
    }

    /** Red "Delete" strip behind the row being swiped. */
    @Override
    protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
        float tx = child.getTranslationX();
        if (tx != 0) {
            canvas.drawRect(0, child.getTop(), getWidth(), child.getBottom(), bgPaint);
            String label = "🗑 Delete";
            float w = textPaint.measureText(label);
            float y = (child.getTop() + child.getBottom()) / 2f + textPaint.getTextSize() / 3f;
            float x = tx > 0 ? Ui.dp(getContext(), 20) : getWidth() - w - Ui.dp(getContext(), 20);
            canvas.drawText(label, x, y, textPaint);
        }
        return super.drawChild(canvas, child, drawingTime);
    }
}
