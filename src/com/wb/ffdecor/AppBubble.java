package com.wb.ffdecor;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.util.Collections;

/**
 * Circular floating app-icon bubble for a minimized VirtualDisplay window.
 *
 *   - Appears on whichever screen edge the user flung the floating window toward.
 *   - Tap -> restores the floating window smoothly from the bubble position.
 *   - Drag -> moves freely and glides smoothly to the nearest edge on release.
 */
public class AppBubble extends FrameLayout implements VdWindowAnim.Target {

    public interface Callback {
        void onBubbleTap(AppBubble bubble);
    }

    private static final String TAG = "FFDECOR";
    private static final int TYPE_PANEL = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
    private static final int SIZE_DP = 48;

    private final WindowManager mWm;
    private final Callback mCb;
    private final WindowManager.LayoutParams mLp;
    private final int mSize;
    private final int mTapSlop;

    private boolean mAttached;
    private boolean mOnRight;
    private boolean mDragging;
    private int mDownX;
    private int mDownY;
    private int mStartX;
    private int mStartY;
    private ValueAnimator mSnapAnim;
    private int mSnapStartX;
    private int mSnapEndX;

    public AppBubble(Context ctx, WindowManager wm, Callback cb, String pkg,
                     int initialY, boolean onRight) {
        super(ctx);
        mWm = wm;
        mCb = cb;
        mOnRight = onRight;
        mSize = dp(SIZE_DP);
        mTapSlop = dp(8);

        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.argb(0xEE, 0x20, 0x20, 0x26));
        bg.setStroke(Math.max(1, dp(1)), Color.argb(0x55, 0xFF, 0xFF, 0xFF));
        setBackground(bg);
        setElevation(dp(8));

        ImageView icon = new ImageView(ctx);
        if (pkg != null) {
            try {
                Drawable d = ctx.getPackageManager().getApplicationIcon(pkg);
                icon.setImageDrawable(d);
            } catch (Throwable e) {
                Log.w(TAG, "AppBubble icon failed for " + pkg + ": " + e);
            }
        }
        LayoutParams iconLp = new LayoutParams(dp(30), dp(30));
        iconLp.gravity = Gravity.CENTER;
        addView(icon, iconLp);

        mLp = new WindowManager.LayoutParams();
        mLp.type = TYPE_PANEL;
        mLp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        mLp.gravity = Gravity.TOP | Gravity.LEFT;
        mLp.width = mSize;
        mLp.height = mSize;
        mLp.x = onRight ? (curDisplayW() - mSize - dp(6)) : dp(6);
        mLp.y = clampY(initialY);
        mLp.format = PixelFormat.TRANSLUCENT;
        mLp.setTitle("ffdecor-bubble:" + pkg);
        VdWindowUtil.setTrustedOverlay(mLp);
    }

    public void setSideAndY(boolean onRight, int y) {
        mOnRight = onRight;
        mLp.x = onRight ? (curDisplayW() - mSize - dp(6)) : dp(6);
        mLp.y = clampY(y);
        if (mAttached) updateLayout();
    }

    public int y() {
        return mLp.y;
    }

    public float centerX() {
        return mLp.x + mSize * 0.5f;
    }

    public float centerY() {
        return mLp.y + mSize * 0.5f;
    }

    public void setLockHidden(boolean hidden) {
        setVisibility(hidden ? GONE : VISIBLE);
    }

    public void show() {
        if (mAttached) return;
        try {
            setScaleX(0.55f);
            setScaleY(0.55f);
            setAlpha(0f);
            mWm.addView(this, mLp);
            mAttached = true;
            animate().scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(180)
                    .setInterpolator(new OvershootInterpolator(1.5f))
                    .start();
        } catch (Throwable e) {
            Log.w(TAG, "AppBubble show failed: " + e);
        }
    }

    public void detach() {
        if (mSnapAnim != null) {
            mSnapAnim.cancel();
            mSnapAnim = null;
        }
        if (!mAttached) return;
        try {
            mWm.removeViewImmediate(this);
        } catch (Throwable e) {
            Log.w(TAG, "AppBubble detach failed: " + e);
        }
        mAttached = false;
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        setSystemGestureExclusionRects(Collections.singletonList(
                new Rect(0, 0, right - left, bottom - top)));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (mSnapAnim != null) {
                    mSnapAnim.cancel();
                    mSnapAnim = null;
                }
                mDownX = (int) e.getRawX();
                mDownY = (int) e.getRawY();
                mStartX = mLp.x;
                mStartY = mLp.y;
                mDragging = false;
                animate().scaleX(1.06f).scaleY(1.06f).setDuration(80).start();
                return true;

            case MotionEvent.ACTION_MOVE: {
                int dx = (int) e.getRawX() - mDownX;
                int dy = (int) e.getRawY() - mDownY;
                if (!mDragging && (Math.abs(dx) > mTapSlop || Math.abs(dy) > mTapSlop)) {
                    mDragging = true;
                }
                if (mDragging) {
                    mLp.x = clampX(mStartX + dx);
                    mLp.y = clampY(mStartY + dy);
                    updateLayout();
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                animate().scaleX(1f).scaleY(1f).setDuration(80).start();
                boolean wasDragging = mDragging;
                mDragging = false;
                if (wasDragging) {
                    snapToEdge();
                } else if (mCb != null) {
                    mCb.onBubbleTap(this);
                }
                return true;
            }

            case MotionEvent.ACTION_CANCEL:
                animate().scaleX(1f).scaleY(1f).setDuration(80).start();
                mDragging = false;
                snapToEdge();
                return true;
        }
        return super.onTouchEvent(e);
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!mAttached) return;
        mLp.x = mOnRight ? (curDisplayW() - mSize - dp(6)) : dp(6);
        mLp.y = clampY(mLp.y);
        updateLayout();
    }

    private void snapToEdge() {
        int dw = curDisplayW();
        mOnRight = (mLp.x + mSize / 2) >= (dw / 2);
        int targetX = mOnRight ? (dw - mSize - dp(6)) : dp(6);
        mLp.y = clampY(mLp.y);
        if (mSnapAnim != null) mSnapAnim.cancel();
        mSnapStartX = mLp.x;
        mSnapEndX = targetX;
        mSnapAnim = VdWindowAnim.start(this, 1, 180L);
    }

    @Override
    public void onAnimFrame(int tag, float f) {
        if (!mAttached) return;
        mLp.x = Math.round(mSnapStartX + (mSnapEndX - mSnapStartX) * f);
        updateLayout();
    }

    @Override
    public void onAnimEnd(int tag) {
        mSnapAnim = null;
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
        return Math.max(dp(4), Math.min(curDisplayW() - mSize - dp(4), x));
    }

    private int clampY(int y) {
        int dw = curDisplayW();
        int dh = curDisplayH();
        boolean landscape = dw > dh;
        android.view.WindowInsets wi = mWm.getMaximumWindowMetrics().getWindowInsets();
        int sbTop = landscape
                ? wi.getInsets(android.view.WindowInsets.Type.statusBars()).top
                : wi.getInsetsIgnoringVisibility(
                        android.view.WindowInsets.Type.statusBars()
                                | android.view.WindowInsets.Type.displayCutout()).top;
        int minTop = Math.max(sbTop, landscape ? dp(20) : dp(48)) + dp(4);
        int maxBot = Math.max(minTop, dh - mSize - (landscape ? dp(20) : dp(64)));
        return Math.max(minTop, Math.min(maxBot, y));
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}
