package com.wb.ffdecor;

/** Debounced orientation settle check for a floating VirtualDisplay. */
final class VdOrientCheck implements Runnable {

    private final VdWindow mWin;

    VdOrientCheck(VdWindow win) {
        mWin = win;
    }

    @Override
    public void run() {
        mWin.checkOrientationSettle();
    }
}
