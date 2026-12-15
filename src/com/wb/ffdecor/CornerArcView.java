package com.wb.ffdecor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Draws a crisp, anti-aliased rounded corner arc for the bottom-left or
 * bottom-right proportional resize handle.
 */
public final class CornerArcView extends View {

    private final boolean mLeft;
    private final Paint mPaint;
    private final RectF mArc = new RectF();

    public CornerArcView(Context ctx, boolean isLeft) {
        super(ctx);
        mLeft = isLeft;
        mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        mPaint.setStyle(Paint.Style.STROKE);
        mPaint.setStrokeCap(Paint.Cap.ROUND);
        mPaint.setStrokeWidth(dp(2.5f));
        mPaint.setColor(Color.argb(0x99, 0xFF, 0xFF, 0xFF));
    }

    public void setActive(boolean active) {
        mPaint.setColor(active
                ? Color.argb(0xFF, 0x7C, 0xC4, 0xFF)
                : Color.argb(0x99, 0xFF, 0xFF, 0xFF));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float pad = dp(6f);
        float r = dp(10f);
        if (mLeft) {
            float cx = pad + r;
            float cy = h - pad - r;
            mArc.set(cx - r, cy - r, cx + r, cy + r);
            canvas.drawArc(mArc, 95f, 80f, false, mPaint);
        } else {
            float cx = w - pad - r;
            float cy = h - pad - r;
            mArc.set(cx - r, cy - r, cx + r, cy + r);
            canvas.drawArc(mArc, 5f, 80f, false, mPaint);
        }
    }

    private float dp(float v) {
        return getResources().getDisplayMetrics().density * v;
    }
}
