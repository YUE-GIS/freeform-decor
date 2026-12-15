package com.wb.ffdecor;

import android.graphics.Outline;
import android.view.View;
import android.view.ViewOutlineProvider;

/** Named ViewOutlineProvider to avoid anonymous inner classes (d8 8.2 safety). */
final class VdOutlineProvider extends ViewOutlineProvider {

    private final float mRadius;

    VdOutlineProvider(float radiusPx) {
        mRadius = radiusPx;
    }

    @Override
    public void getOutline(View view, Outline outline) {
        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), mRadius);
    }
}
