package com.wb.ffdecor;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * Briefly attaches and removes a 1x1 transparent focusable window on Display 0
 * (40ms) after VirtualDisplay teardown so WindowManagerService transitions
 * focus away and back to the restored Activity, guaranteeing ViewRootImpl
 * receives MSG_WINDOW_FOCUS_CHANGED(true) and never drops KEYCODE_BACK.
 */
final class VdFocusKick implements Runnable {

    private static final String TAG = "FFDECOR";

    private final WindowManager mWm;
    private final View mView;
    private boolean mAttached;

    private VdFocusKick(WindowManager wm, View view) {
        mWm = wm;
        mView = view;
    }

    static void pulse(Context ctx, WindowManager wm, Handler handler) {
        if (ctx == null || wm == null || handler == null) return;
        try {
            View v = new View(ctx);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams();
            lp.type = VdWindowUtil.overlayType();
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            lp.width = 1;
            lp.height = 1;
            lp.x = 0;
            lp.y = 0;
            lp.format = PixelFormat.TRANSLUCENT;
            lp.setTitle("ffdecor-focus-kick");
            VdWindowUtil.setTrustedOverlay(lp);

            VdFocusKick kick = new VdFocusKick(wm, v);
            wm.addView(v, lp);
            kick.mAttached = true;
            handler.postDelayed(kick, 45L);
        } catch (Throwable e) {
            Log.w(TAG, "VdFocusKick attach failed: " + e);
        }
    }

    @Override
    public void run() {
        if (!mAttached) return;
        mAttached = false;
        try {
            mWm.removeViewImmediate(mView);
        } catch (Throwable ignored) { }
    }
}
