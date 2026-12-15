package com.wb.ffdecor;

import android.graphics.SurfaceTexture;
import android.hardware.display.VirtualDisplay;
import android.util.Log;
import android.view.Surface;

/**
 * Releases a VirtualDisplay after WindowManager finishes moving its task to
 * Display 0, then schedules a post-disconnect refocus so Display 0 cleanly
 * delivers onWindowFocusChanged(true) to the restored Activity.
 */
final class VdDelayedRelease implements Runnable {

    private static final String TAG = "FFDECOR";

    private final VdManager mMgr;
    private final int mTaskId;
    private final VirtualDisplay mVd;
    private final Surface mDummySurface;
    private final SurfaceTexture mDummySt;

    VdDelayedRelease(VdManager mgr, int taskId, VirtualDisplay vd,
                     Surface dummySurface, SurfaceTexture dummySt) {
        mMgr = mgr;
        mTaskId = taskId;
        mVd = vd;
        mDummySurface = dummySurface;
        mDummySt = dummySt;
    }

    @Override
    public void run() {
        if (mVd != null) {
            try { mVd.setSurface(null); } catch (Throwable ignored) { }
            try { mVd.release(); } catch (Throwable ignored) { }
        }
        if (mDummySurface != null) {
            try { mDummySurface.release(); } catch (Throwable ignored) { }
        }
        if (mDummySt != null) {
            try { mDummySt.release(); } catch (Throwable ignored) { }
        }
        if (mTaskId > 0) {
            long postDelay = android.os.Build.VERSION.SDK_INT < 31 ? 90L : 60L;
            mMgr.schedulePostFocus(mTaskId, postDelay);
        }
        Log.i(TAG, "vd-released-delayed taskId=" + mTaskId);
    }
}
