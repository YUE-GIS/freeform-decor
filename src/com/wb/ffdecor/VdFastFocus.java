package com.wb.ffdecor;

/** Early Display 0 focus kick during fullscreen restore so ad timers resume fast. */
final class VdFastFocus implements Runnable {

    private final VdManager mMgr;
    private final int mTaskId;

    VdFastFocus(VdManager mgr, int taskId) {
        mMgr = mgr;
        mTaskId = taskId;
    }

    @Override
    public void run() {
        mMgr.focusTaskOnMainDisplay(mTaskId);
    }
}
