package com.wb.ffdecor;

/** Main-thread dispatch for broadcast commands into VdManager. */
final class VdBroadcastAction implements Runnable {

    static final int OP_OPEN = 1;
    static final int OP_PULL_TOP = 2;
    static final int OP_PICKER = 3;
    static final int OP_CLOSE_ALL = 4;
    static final int OP_EXPAND = 5;

    private final VdManager mMgr;
    private final int mOp;
    private final String mPkg;

    VdBroadcastAction(VdManager mgr, int op, String pkg) {
        mMgr = mgr;
        mOp = op;
        mPkg = pkg;
    }

    @Override
    public void run() {
        if (mMgr == null) return;
        if (mOp == OP_OPEN) {
            mMgr.openApp(mPkg);
        } else if (mOp == OP_PULL_TOP) {
            mMgr.pullForegroundApp();
        } else if (mOp == OP_PICKER) {
            mMgr.togglePicker();
        } else if (mOp == OP_CLOSE_ALL) {
            mMgr.closeAll();
        } else if (mOp == OP_EXPAND) {
            mMgr.expandTopWindow();
        }
    }
}
