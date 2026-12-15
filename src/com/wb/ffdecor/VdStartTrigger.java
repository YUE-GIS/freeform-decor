package com.wb.ffdecor;

/** Main-thread initializer for VdManager's subtle edge trigger pill. */
final class VdStartTrigger implements Runnable {

    private final VdManager mMgr;

    VdStartTrigger(VdManager mgr) {
        mMgr = mgr;
    }

    @Override
    public void run() {
        mMgr.initTriggerOnMain();
    }
}
