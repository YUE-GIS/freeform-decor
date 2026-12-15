package com.wb.ffdecor;

/** Named end-action runner for ViewPropertyAnimator transitions (d8 8.2 safe). */
final class VdAnimEnd implements Runnable {

    static final int OP_MINIMIZE_FINISH = 1;
    static final int OP_FULLSCREEN_DETACH = 2;
    static final int OP_CLOSE_DESTROY = 3;
    static final int OP_PICKER_DETACH = 4;

    private final Object mTarget;
    private final int mOp;

    VdAnimEnd(Object target, int op) {
        mTarget = target;
        mOp = op;
    }

    @Override
    public void run() {
        if (mTarget instanceof VdWindow) {
            VdWindow w = (VdWindow) mTarget;
            if (mOp == OP_MINIMIZE_FINISH) {
                w.finishMinimizeAfterAnim();
            } else if (mOp == OP_FULLSCREEN_DETACH) {
                w.finishFullscreenDetachAfterAnim();
            } else if (mOp == OP_CLOSE_DESTROY) {
                w.destroy(true);
            }
        } else if (mTarget instanceof PickerOverlay && mOp == OP_PICKER_DETACH) {
            ((PickerOverlay) mTarget).finishHideAfterAnim();
        }
    }
}
