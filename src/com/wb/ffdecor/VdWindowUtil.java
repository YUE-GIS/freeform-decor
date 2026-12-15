package com.wb.ffdecor;

import android.util.Log;
import android.view.WindowManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Marks our SystemUI-owned TYPE_APPLICATION_OVERLAY windows with
 * PRIVATE_FLAG_TRUSTED_OVERLAY (SystemUI holds INTERNAL_SYSTEM_WINDOW) so
 * Android's tapjacking protection never flags touches on permission dialogs,
 * accessibility toggles, or package installers as obscured.
 */
final class VdWindowUtil {

    private static final String TAG = "FFDECOR";

    private VdWindowUtil() { }

    static void setTrustedOverlay(WindowManager.LayoutParams lp) {
        if (lp == null) return;
        try {
            Method m = WindowManager.LayoutParams.class.getMethod("setTrustedOverlay");
            m.invoke(lp);
            return;
        } catch (Throwable ignored) { }
        try {
            Field flagField = WindowManager.LayoutParams.class.getDeclaredField("PRIVATE_FLAG_TRUSTED_OVERLAY");
            flagField.setAccessible(true);
            int trustedBit = flagField.getInt(null);
            Field pf = WindowManager.LayoutParams.class.getDeclaredField("privateFlags");
            pf.setAccessible(true);
            pf.setInt(lp, pf.getInt(lp) | trustedBit);
        } catch (Throwable e) {
            Log.w(TAG, "setTrustedOverlay failed: " + e);
        }
    }
}
