package com.wb.ffdecor;

/** Moves a task onto a freshly created VirtualDisplay after it transitions to ON. */
final class VdDeferredMove implements Runnable {

    private final VdManager mMgr;
    private final VdWindow mWin;
    private final int mMoveId;
    private final int mDisplayId;
    private final int mBelowTaskId;
    private final boolean mBelowIsHome;

    VdDeferredMove(VdManager mgr, VdWindow win, int moveId, int displayId,
                   int belowTaskId, boolean belowIsHome) {
        mMgr = mgr;
        mWin = win;
        mMoveId = moveId;
        mDisplayId = displayId;
        mBelowTaskId = belowTaskId;
        mBelowIsHome = belowIsHome;
    }

    @Override
    public void run() {
        if (mWin != null && mWin.isClosed()) return;
        mMgr.execPullMoveToDisplay(mMoveId, mDisplayId, mBelowTaskId, mBelowIsHome);
    }
}
