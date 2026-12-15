package com.wb.ffdecor;

import android.view.MotionEvent;

import de.robv.android.xposed.XC_MethodHook;

/**
 * Observes real screen-coordinate ACTION_DOWN touches from EdgeBackGestureHandler's
 * Display 0 InputMonitor so tapping the main-screen app (e.g. Chrome) immediately
 * transfers system Back focus away from floating windows without being fooled by
 * Android zeroing coordinates on ACTION_OUTSIDE.
 */
final class SystemBackTouchHook extends XC_MethodHook {

    @Override
    protected void beforeHookedMethod(MethodHookParam param) {
        try {
            if (param.args == null || param.args.length == 0) return;
            Object arg = param.args[0];
            if (!(arg instanceof MotionEvent)) return;
            MotionEvent ev = (MotionEvent) arg;
            if (ev.getActionMasked() != MotionEvent.ACTION_DOWN) return;
            VdManager mgr = VdManager.instance();
            if (mgr != null) {
                mgr.onDisplay0TouchDown(ev.getRawX(), ev.getRawY());
            }
        } catch (Throwable ignored) { }
    }
}
