package com.wb.ffdecor;

import android.content.Context;
import android.graphics.PixelFormat;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;

/**
 * Lightweight 1px x MATCH_PARENT transparent trusted overlay that listens for
 * Display 0 IME inset changes so floating windows can smoothly slide above the
 * soft keyboard and return when the keyboard closes.
 */
final class ImeWatcher extends View implements View.OnApplyWindowInsetsListener {

    private static final String TAG = "FFDECOR";

    private final WindowManager mWm;
    private final VdManager mMgr;
    private final WindowManager.LayoutParams mLp;
    private boolean mAttached;
    private boolean mHidden;
    private int mLastImeBottom = -1;

    ImeWatcher(Context ctx, WindowManager wm, VdManager mgr) {
        super(ctx);
        mWm = wm;
        mMgr = mgr;
        setOnApplyWindowInsetsListener(this);

        mLp = new WindowManager.LayoutParams();
        mLp.type = VdWindowUtil.overlayType();
        mLp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        mLp.gravity = Gravity.TOP | Gravity.LEFT;
        mLp.width = 1;
        mLp.height = WindowManager.LayoutParams.MATCH_PARENT;
        mLp.x = 0;
        mLp.y = 0;
        mLp.format = PixelFormat.TRANSLUCENT;
        mLp.setFitInsetsTypes(0);
        mLp.setTitle("ffdecor-ime-watcher");
        VdWindowUtil.setTrustedOverlay(mLp);
    }

    void attach() {
        if (mAttached) return;
        try {
            setVisibility(mHidden ? GONE : VISIBLE);
            mWm.addView(this, mLp);
            mAttached = true;
        } catch (Throwable e) {
            Log.w(TAG, "ImeWatcher attach failed: " + e);
        }
    }

    void setLockHidden(boolean hidden) {
        mHidden = hidden;
        if (mAttached) {
            setVisibility(hidden ? GONE : VISIBLE);
        }
    }

    void detach() {
        if (!mAttached) return;
        try {
            mWm.removeViewImmediate(this);
        } catch (Throwable ignored) { }
        mAttached = false;
    }

    int lastImeBottom() {
        return Math.max(0, mLastImeBottom);
    }

    @Override
    public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
        try {
            int imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
            if (imeBottom != mLastImeBottom) {
                mLastImeBottom = imeBottom;
                mMgr.onImeHeightChanged(imeBottom);
            }
        } catch (Throwable ignored) { }
        return insets;
    }
}
