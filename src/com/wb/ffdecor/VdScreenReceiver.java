package com.wb.ffdecor;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Hides floating overlays while the screen is off / keyguard is locked and
 * restores them cleanly once the user unlocks the device.
 */
final class VdScreenReceiver extends BroadcastReceiver {

    private final VdManager mMgr;

    VdScreenReceiver(VdManager mgr) {
        mMgr = mgr;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_SCREEN_OFF.equals(action)) {
            mMgr.setLockHidden(true);
        } else if (Intent.ACTION_USER_PRESENT.equals(action)) {
            mMgr.setLockHidden(false);
        } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
            KeyguardManager km = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
            if (km == null || !km.isKeyguardLocked()) {
                mMgr.setLockHidden(false);
            }
        }
    }
}
