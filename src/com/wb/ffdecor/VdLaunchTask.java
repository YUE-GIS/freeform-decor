package com.wb.ffdecor;

import android.content.Context;

/** Background runner for on-demand VirtualDisplay launch round-trip probe. */
final class VdLaunchTask implements Runnable {

    private final Context mCtx;
    private final String mPkg;

    VdLaunchTask(Context ctx, String pkg) {
        mCtx = ctx;
        mPkg = pkg;
    }

    @Override
    public void run() {
        VdProbe.runLaunchTest(mCtx, mPkg);
    }
}
