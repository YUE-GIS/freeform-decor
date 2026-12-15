package com.wb.ffdecor;

/** Triggers the real-bounds shrink-from-fullscreen entrance animation after task migration. */
final class VdShrinkInRunner implements Runnable {

    private final VdWindow mWin;

    VdShrinkInRunner(VdWindow win) {
        mWin = win;
    }

    @Override
    public void run() {
        mWin.playShrinkFromFullscreen();
    }
}
