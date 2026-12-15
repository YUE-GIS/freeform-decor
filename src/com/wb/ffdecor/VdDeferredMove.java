package com.wb.ffdecor;

/** Moves a task onto a freshly created VirtualDisplay after it transitions to ON. */
final class VdDeferredMove implements Runnable {

    private final VdManager mMgr;
    private final int mTaskId;
    private final int mDisplayId;

    VdDeferredMove(VdManager mgr, int taskId, int displayId) {
        mMgr = mgr;
        mTaskId = taskId;
        mDisplayId = displayId;
    }

    @Override
    public void run() {
        mMgr.execMoveTaskToDisplay(mTaskId, mDisplayId);
    }
}
