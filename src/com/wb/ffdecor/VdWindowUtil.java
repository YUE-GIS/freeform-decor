package com.wb.ffdecor;

import android.os.Build;
import android.util.Log;
import android.view.WindowManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Selects the proper trusted overlay window type and private flags for SystemUI:
 *   - Android 12+ (API 31+): TYPE_APPLICATION_OVERLAY + PRIVATE_FLAG_TRUSTED_OVERLAY
 *   - Android 11 (API 30): TYPE_SYSTEM_DIALOG (2008, appop=NONE, above apps and below
 *     IME/StatusBar/NotificationShade) so tapjacking checks on LSPosed Manager and
 *     permission dialogs never flag touches as obscured.
 */
final class VdWindowUtil {

    private static final String TAG = "FFDECOR";
    private static final int TYPE_SYSTEM_DIALOG = 2008;

    private VdWindowUtil() { }

    static int overlayType() {
        return Build.VERSION.SDK_INT >= 31
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : TYPE_SYSTEM_DIALOG;
    }

    static void setTrustedOverlay(WindowManager.LayoutParams lp) {
        if (lp == null || Build.VERSION.SDK_INT < 31) return;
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
