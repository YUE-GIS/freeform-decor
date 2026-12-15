package com.wb.ffdecor;

import java.util.List;

/** Hops the loaded app list back onto the UI thread. */
public class ApplyItems implements Runnable {

    private final PickerOverlay mPicker;
    private final List<AppEntry> mItems;

    public ApplyItems(PickerOverlay picker, List<AppEntry> items) {
        mPicker = picker;
        mItems = items;
    }

    @Override
    public void run() {
        mPicker.setItems(mItems);
    }
}
