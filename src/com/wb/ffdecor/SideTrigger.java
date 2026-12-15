package com.wb.ffdecor;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.util.Collections;

/**
 * Smart-sidebar style edge trigger handle:
 *
 *   - Swipe inward from screen edge (>= 24dp during drag, or >= 14dp on release) -> opens picker
 *   - Tap -> also opens picker
 *   - Drag vertically -> repositions along the screen edge (or drag across to snap to opposite edge)
 *   - Registers system gesture exclusion rect so Android's edge Back gesture never steals swipes
 */
public class SideTrigger extends FrameLayout implements Runnable {

    public interface Callback {
        void onSideTriggerOpen();
        void onSideTriggerMoved(boolean onRight, float yRatio);
    }

    private static final String TAG = "FFDECOR";
    private static final int TYPE_PANEL = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
    private static final long IDLE_FADE_MS = 2200L;

    private final WindowManager mWm;
    private final Callback mCb;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final WindowManager.LayoutParams mLp;
    private final View mBar;
    private final int mTouchW;
    private final int mTouchH;
    private final int mSwipeTriggerPx;
    private final int mSwipeReleasePx;
    private final int mMoveSlopPx;

    private boolean mAttached;
    private boolean mOnRight = true;
    private boolean mFired;
    private int mMode; // 0 = undecided, 1 = inward swipe, 2 = reposition drag
    private int mDownX;
    private int mDownY;
    private int mStartX;
    private int mStartY;

    public SideTrigger(Context ctx, WindowManager wm, Callback cb, int initialY, boolean onRight) {
        super(ctx);
        mWm = wm;
        mCb = cb;
        mOnRight = onRight;
        mTouchW = dp(28);
        mTouchH = dp(88);
        mSwipeTriggerPx = dp(28);
        mSwipeReleasePx = dp(14);
        mMoveSlopPx = dp(10);

        mBar = new View(ctx);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(4));
        bg.setColor(Color.argb(0xCC, 0xFF, 0xFF, 0xFF));
        bg.setStroke(Math.max(1, dp(1)), Color.argb(0x40, 0x00, 0x00, 0x00));
        mBar.setBackground(bg);
        mBar.setElevation(dp(3));

        LayoutParams barLp = new LayoutParams(dp(5), dp(60));
        if (mOnRight) {
            barLp.gravity = Gravity.CENTER_VERTICAL | Gravity.RIGHT;
            barLp.rightMargin = dp(3);
        } else {
            barLp.gravity = Gravity.CENTER_VERTICAL | Gravity.LEFT;
            barLp.leftMargin = dp(3);
        }
        addView(mBar, barLp);

        mLp = new WindowManager.LayoutParams();
        mLp.type = TYPE_PANEL;
        mLp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        mLp.gravity = Gravity.TOP | Gravity.LEFT;
        mLp.width = mTouchW;
        mLp.height = mTouchH;
        mLp.x = mOnRight ? (curDisplayW() - mTouchW) : 0;
        mLp.y = clampY(initialY);
        mLp.format = PixelFormat.TRANSLUCENT;
        mLp.setTitle("ffdecor-side-trigger");
        VdWindowUtil.setTrustedOverlay(mLp);
    }

    public int y() {
        return mLp.y;
    }

    public boolean isOnRight() {
        return mOnRight;
    }

    public void show() {
        if (mAttached) return;
        try {
            setAlpha(0.85f);
            mWm.addView(this, mLp);
            mAttached = true;
            scheduleFade();
        } catch (Throwable e) {
            Log.w(TAG, "SideTrigger show failed: " + e);
        }
    }

    public void detach() {
        mHandler.removeCallbacks(this);
        if (!mAttached) return;
        try {
            mWm.removeViewImmediate(this);
        } catch (Throwable ignored) { }
        mAttached = false;
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        setSystemGestureExclusionRects(Collections.singletonList(
                new Rect(0, 0, right - left, bottom - top)));
    }

    @Override
    public void run() {
        if (mAttached && mMode == 0) {
            animate().alpha(0.36f).setDuration(260).start();
        }
    }

    private void scheduleFade() {
        mHandler.removeCallbacks(this);
        mHandler.postDelayed(this, IDLE_FADE_MS);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mHandler.removeCallbacks(this);
                animate().alpha(1f).setDuration(80).start();
                mDownX = (int) e.getRawX();
                mDownY = (int) e.getRawY();
                mStartX = mLp.x;
                mStartY = mLp.y;
                mMode = 0;
                mFired = false;
                return true;

            case MotionEvent.ACTION_MOVE: {
                if (mFired) return true;
                int dx = (int) e.getRawX() - mDownX;
                int dy = (int) e.getRawY() - mDownY;
                int inward = mOnRight ? -dx : dx;

                if (mMode == 0) {
                    if (inward >= mMoveSlopPx && inward >= Math.abs(dy)) {
                        mMode = 1; // inward swipe to open
                    } else if (Math.abs(dy) >= dp(18) && Math.abs(dy) > Math.abs(dx) * 1.4f) {
                        mMode = 2; // vertical reposition
                    }
                }

                if (mMode == 1) {
                    float pull = Math.max(0f, Math.min(dp(12), inward * 0.4f));
                    mBar.setTranslationX(mOnRight ? -pull : pull);
                    if (inward >= mSwipeTriggerPx) {
                        mFired = true;
                        mBar.animate().translationX(0f).setDuration(120).start();
                        scheduleFade();
                        if (mCb != null) mCb.onSideTriggerOpen();
                    }
                } else if (mMode == 2) {
                    mLp.y = clampY(mStartY + dy);
                    if (Math.abs(dx) > curDisplayW() / 3) {
                        mLp.x = clampX(mStartX + dx);
                    }
                    updateLayout();
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                mBar.animate().translationX(0f).setDuration(120).start();
                int dx = (int) e.getRawX() - mDownX;
                int dy = (int) e.getRawY() - mDownY;
                int inward = mOnRight ? -dx : dx;
                int prevMode = mMode;
                mMode = 0;

                if (!mFired) {
                    if (prevMode == 2) {
                        snapToEdge();
                    } else if (inward >= mSwipeReleasePx
                            || (Math.abs(dx) < mMoveSlopPx && Math.abs(dy) < mMoveSlopPx)) {
                        if (mCb != null) mCb.onSideTriggerOpen();
                    }
                }
                scheduleFade();
                return true;
            }

            case MotionEvent.ACTION_CANCEL:
                mBar.animate().translationX(0f).setDuration(120).start();
                if (mMode == 2) snapToEdge();
                mMode = 0;
                scheduleFade();
                return true;
        }
        return super.onTouchEvent(e);
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!mAttached) return;
        mLp.x = mOnRight ? (curDisplayW() - mTouchW) : 0;
        mLp.y = clampY(mLp.y);
        updateLayout();
    }

    private void snapToEdge() {
        int dw = curDisplayW();
        mOnRight = (mLp.x + mTouchW / 2) >= (dw / 2);
        mLp.x = mOnRight ? (dw - mTouchW) : 0;
        mLp.y = clampY(mLp.y);
        LayoutParams barLp = (LayoutParams) mBar.getLayoutParams();
        if (mOnRight) {
            barLp.gravity = Gravity.CENTER_VERTICAL | Gravity.RIGHT;
            barLp.leftMargin = 0;
            barLp.rightMargin = dp(3);
        } else {
            barLp.gravity = Gravity.CENTER_VERTICAL | Gravity.LEFT;
            barLp.leftMargin = dp(3);
            barLp.rightMargin = 0;
        }
        mBar.setLayoutParams(barLp);
        updateLayout();
        if (mCb != null) {
            int dh = curDisplayH();
            float ratio = dh > 0 ? ((float) mLp.y / (float) dh) : 0.36f;
            mCb.onSideTriggerMoved(mOnRight, ratio);
        }
    }

    public void setLockHidden(boolean hidden) {
        setVisibility(hidden ? GONE : VISIBLE);
    }

    private void updateLayout() {
        if (!mAttached) return;
        try {
            mWm.updateViewLayout(this, mLp);
        } catch (Throwable ignored) { }
    }

    private int curDisplayW() {
        return mWm.getMaximumWindowMetrics().getBounds().width();
    }

    private int curDisplayH() {
        return mWm.getMaximumWindowMetrics().getBounds().height();
    }

    private int clampX(int x) {
        return Math.max(0, Math.min(curDisplayW() - mTouchW, x));
    }

    private int clampY(int y) {
        int dh = curDisplayH();
        boolean landscape = curDisplayW() > dh;
        int minTop = landscape ? dp(24) : dp(84);
        int maxBot = Math.max(minTop, dh - mTouchH - (landscape ? dp(24) : dp(100)));
        return Math.max(minTop, Math.min(maxBot, y));
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}
