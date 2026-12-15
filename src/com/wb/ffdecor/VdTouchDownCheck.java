package com.wb.ffdecor;

/** Dispatches a Display 0 touch-down coordinate check onto the main looper. */
final class VdTouchDownCheck implements Runnable {

    private final VdManager mMgr;
    private final float mX;
    private final float mY;

    VdTouchDownCheck(VdManager mgr, float x, float y) {
        mMgr = mgr;
        mX = x;
        mY = y;
    }

    @Override
    public void run() {
        mMgr.handleDisplay0TouchDownOnMain(mX, mY);
    }
}
