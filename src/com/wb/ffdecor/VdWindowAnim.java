package com.wb.ffdecor;

import android.animation.Animator;
import android.animation.ValueAnimator;
import android.view.animation.DecelerateInterpolator;

/**
 * Reusable ValueAnimator helper for WindowManager LayoutParams animations
 * (real-bounds expand/shrink transitions, normal <-> mini resize, bounce-back,
 * bubble edge snap) without anonymous inner classes (d8 8.2 safe).
 */
final class VdWindowAnim implements ValueAnimator.AnimatorUpdateListener, Animator.AnimatorListener {

    interface Target {
        void onAnimFrame(int tag, float fraction);
        void onAnimEnd(int tag);
    }

    private final Target mTarget;
    private final int mTag;
    private boolean mCanceled;

    private VdWindowAnim(Target target, int tag) {
        mTarget = target;
        mTag = tag;
    }

    static ValueAnimator start(Target target, int tag, long durationMs) {
        ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
        va.setDuration(durationMs);
        va.setInterpolator(new DecelerateInterpolator(2.2f));
        VdWindowAnim listener = new VdWindowAnim(target, tag);
        va.addUpdateListener(listener);
        va.addListener(listener);
        va.start();
        return va;
    }

    @Override
    public void onAnimationUpdate(ValueAnimator animation) {
        Object v = animation.getAnimatedValue();
        if (v instanceof Float) {
            mTarget.onAnimFrame(mTag, ((Float) v).floatValue());
        }
    }

    @Override
    public void onAnimationStart(Animator animation) { }

    @Override
    public void onAnimationEnd(Animator animation) {
        if (!mCanceled) {
            mTarget.onAnimEnd(mTag);
        }
    }

    @Override
    public void onAnimationCancel(Animator animation) {
        mCanceled = true;
    }

    @Override
    public void onAnimationRepeat(Animator animation) { }
}
