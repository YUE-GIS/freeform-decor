package com.wb.ffdecor;

/** Post-disconnect refocus runner so Display 0 cleanly delivers window focus. */
final class VdPostFocus implements Runnable {

    private final VdManager mMgr;
    private final int mTaskId;

    VdPostFocus(VdManager mgr, int taskId) {
        mMgr = mgr;
        mTaskId = taskId;
    }

    @Override
    public void run() {
        mMgr.refocusTaskOnMainDisplay(mTaskId);
    }
}
