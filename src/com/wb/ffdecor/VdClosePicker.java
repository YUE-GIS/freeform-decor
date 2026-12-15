package com.wb.ffdecor;

/** Main-thread helper to close PickerOverlay when system Back is triggered. */
final class VdClosePicker implements Runnable {

    private final VdManager mMgr;

    VdClosePicker(VdManager mgr) {
        mMgr = mgr;
    }

    @Override
    public void run() {
        mMgr.hidePickerIfOpen();
    }
}
