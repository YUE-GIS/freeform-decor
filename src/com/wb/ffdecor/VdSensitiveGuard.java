package com.wb.ffdecor;

import android.os.Build;
import android.os.Handler;
import android.util.Log;

/**
 * Android 11 (API 30) only: InputDispatcher on API 30 predates PRIVATE_FLAG_TRUSTED_OVERLAY
 * and stamps FLAG_WINDOW_IS_PARTIALLY_OBSCURED whenever ANY visible SystemUI overlay overlaps
 * tapjacking-protected UIs (LSPosed Manager including parasitic com.android.shell host,
 * PermissionController, PackageInstaller, etc.).
 *
 * This lightweight watcher hides our overlays strictly while such a protected Activity is
 * foreground on Display 0, and pauses completely while the screen is locked/off.
 * On Android 12+ (API 31+), PRIVATE_FLAG_TRUSTED_OVERLAY handles this natively and this guard
 * never runs.
 */
final class VdSensitiveGuard implements Runnable {

    private static final String TAG = "FFDECOR";
    private static final long POLL_MS = 350L;

    private final VdManager mMgr;
    private final Handler mHandler;
    private boolean mRunning;
    private boolean mLastSensitive;

    VdSensitiveGuard(VdManager mgr, Handler handler) {
        mMgr = mgr;
        mHandler = handler;
    }

    void start() {
        if (Build.VERSION.SDK_INT >= 31 || mRunning) return;
        mRunning = true;
        Log.i(TAG, "api30-sensitive-guard started");
        mHandler.post(this);
    }

    void pause() {
        if (!mRunning) return;
        mRunning = false;
        mHandler.removeCallbacks(this);
    }

    @Override
    public void run() {
        if (!mRunning) return;
        try {
            String desc = mMgr.topDisplay0TaskDesc();
            boolean sensitive = isProtectedDesc(desc);
            if (sensitive != mLastSensitive) {
                mLastSensitive = sensitive;
                mMgr.setSecurityHidden(sensitive);
                Log.i(TAG, "api30-sensitive=" + sensitive + " top=" + desc);
            }
        } catch (Throwable ignored) { }
        if (mRunning) {
            mHandler.postDelayed(this, POLL_MS);
        }
    }

    private boolean isProtectedDesc(String desc) {
        if (desc == null || desc.isEmpty()) return false;
        String s = desc.toLowerCase();
        if (s.contains("com.android.shell")
                || s.contains("lsposed")
                || s.contains("permissioncontroller")
                || s.contains("packageinstaller")
                || s.contains("vpndialogs")
                || s.contains("grantpermissions")
                || s.contains("mediaprojection")
                || s.contains("deviceadmin")
                || s.contains("confirmdevicecredential")
                || s.contains("manageoverlaypermission")) {
            return true;
        }
        VdPrefs prefs = mMgr.prefs();
        return prefs != null && prefs.matchesSensitive(s);
    }
}
