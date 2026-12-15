package com.wb.ffdecor;

import android.hardware.display.DisplayManager;

/**
 * Listens for VirtualDisplay configuration/rotation changes so floating windows
 * can automatically morph between portrait (9:14) and landscape (14:9) when a
 * video player or game switches orientation.
 */
final class VdDisplayListener implements DisplayManager.DisplayListener {

    private final VdManager mMgr;

    VdDisplayListener(VdManager mgr) {
        mMgr = mgr;
    }

    @Override
    public void onDisplayAdded(int displayId) { }

    @Override
    public void onDisplayRemoved(int displayId) { }

    @Override
    public void onDisplayChanged(int displayId) {
        mMgr.onVirtualDisplayChanged(displayId);
    }
}
