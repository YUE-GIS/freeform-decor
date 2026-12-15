package com.wb.ffdecor;

/** Deferred outside-touch check so tapping sibling floating window B is not cleared by A's ACTION_OUTSIDE. */
final class VdOutsideCheck implements Runnable {

    private final VdManager mMgr;
    private final long mTouchAt;

    VdOutsideCheck(VdManager mgr, long touchAt) {
        mMgr = mgr;
        mTouchAt = touchAt;
    }

    @Override
    public void run() {
        mMgr.confirmOutsideTouch(mTouchAt);
    }
}
