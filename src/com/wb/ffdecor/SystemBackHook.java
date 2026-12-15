package com.wb.ffdecor;

import android.util.Log;

import java.lang.reflect.Method;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Hooks SystemUI's native EdgeBackGestureHandler + BackAnimationController so
 * Android's physical screen-edge Back gesture routes cleanly to whichever window
 * was last touched (a floating VdWindow or the main screen app on Display 0).
 */
public final class SystemBackHook {

    static final String TAG = "FFDECOR";
    private static boolean sInstalled;
    private static volatile boolean sTouchHooked;

    private SystemBackHook() { }

    static boolean isTouchMonitorHooked() {
        return sTouchHooked;
    }

    public static synchronized void install(ClassLoader cl) {
        if (sInstalled) return;
        sInstalled = true;

        String[] ebghBases = {
                "com.android.systemui.navigationbar.gestural.EdgeBackGestureHandler",
                "com.android.systemui.statusbar.phone.EdgeBackGestureHandler"
        };
        String foundEbgh = null;

        // 1. Find & hook the EdgeBackGestureHandler inner BackCallback class that declares triggerBack()
        int triggerHooked = 0;
        for (int b = 0; b < ebghBases.length && triggerHooked == 0; b++) {
            String base = ebghBases[b];
            try {
                Class.forName(base, false, cl);
                foundEbgh = base;
            } catch (Throwable ignored) {
                continue;
            }
            for (int i = 1; i <= 12; i++) {
                String name = base + "$" + i;
                try {
                    Class<?> c = Class.forName(name, false, cl);
                    Method m = c.getDeclaredMethod("triggerBack");
                    if (m != null) {
                        Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(
                                c, "triggerBack", new SystemBackTriggerHook());
                        triggerHooked = hooks == null ? 0 : hooks.size();
                        Log.i(TAG, "hooked " + name + ".triggerBack count=" + triggerHooked);
                        break;
                    }
                } catch (Throwable ignored) { }
            }
        }
        if (triggerHooked == 0) {
            Log.w(TAG, "SystemBackHook: failed to locate EdgeBackGestureHandler BackCallback.triggerBack");
        }

        // 2. Hook EdgeBackGestureHandler.onMotionEvent / onInputEvent to observe real Display 0
        // touch coordinates so tapping the main-screen app transfers Back focus reliably.
        if (foundEbgh != null) {
            try {
                Class<?> ebgh = Class.forName(foundEbgh, false, cl);
                SystemBackTouchHook touchHook = new SystemBackTouchHook();
                Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(
                        ebgh, "onMotionEvent", touchHook);
                int count = hooks == null ? 0 : hooks.size();
                String hookedMethod = "onMotionEvent";
                if (count == 0) {
                    hooks = XposedBridge.hookAllMethods(ebgh, "onInputEvent", touchHook);
                    count = hooks == null ? 0 : hooks.size();
                    hookedMethod = "onInputEvent";
                }
                sTouchHooked = count > 0;
                Log.i(TAG, "hooked " + foundEbgh + "." + hookedMethod + " count=" + count);
            } catch (Throwable e) {
                Log.w(TAG, "hook EdgeBackGestureHandler touch failed: " + e);
            }
        }

        // 3. Hook BackAnimationController$BackAnimationImpl.onBackMotion so predictive back
        // does not animate or fire on Display 0 while a floating window owns back focus.
        try {
            Class<?> impl = Class.forName(
                    "com.android.wm.shell.back.BackAnimationController$BackAnimationImpl",
                    false, cl);
            Set<XC_MethodHook.Unhook> hooks = XposedBridge.hookAllMethods(
                    impl, "onBackMotion", new SystemBackMotionHook());
            Log.i(TAG, "hooked BackAnimationImpl.onBackMotion count="
                    + (hooks == null ? 0 : hooks.size()));
        } catch (Throwable e) {
            Log.w(TAG, "hook BackAnimationImpl.onBackMotion failed: " + e);
        }
    }
}
