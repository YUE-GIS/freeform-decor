package com.wb.ffdecor;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.VelocityTracker;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/**
 * VirtualDisplay-backed floating window with flagship gesture ergonomics:
 *
 *   - Top bar (22dp):
 *       * Drag gently -> 120fps move; docks cleanly flush against screen edges (never hidden off-screen)
 *       * Fling (甩) fast to left or right edge -> smoothly shrinks into circular AppBubble on that edge
 *       * Double-tap -> smoothly animates between Normal <-> Mini window (132dp)
 *   - Middle: hardware-accelerated TextureView rendering native-DPI 9:14 VirtualDisplay proportionally.
 *   - Bottom bar (24dp):
 *       * Bottom-left / bottom-right curved corners -> proportional resize (opposite corner anchored)
 *       * Center white pill:
 *           - Pull DOWN (>= 42dp, pill turns blue) -> real-bounds zoom-to-fullscreen animation
 *           - Pull UP   (<= -42dp, pill turns red) -> smooth shrink-up close
 */
public class VdWindow extends LinearLayout
        implements View.OnTouchListener, TextureView.SurfaceTextureListener,
        AppBubble.Callback, VdWindowAnim.Target {

    private static final String TAG = "FFDECOR";
    private static final int ANIM_RESIZE = 1;
    private static final int ANIM_BOUNCE_Y = 2;
    private static final int ANIM_EXPAND = 3;
    private static final int ANIM_SHRINK_IN = 4;
    private static final int ANIM_ORIENT = 5;

    /** Layer below Notification Shade, Lock Screen, and IME, above all apps. */
    private static final int TYPE_PANEL = VdWindowUtil.overlayType();

    private static final float ASPECT_H_OVER_W = 14f / 9f;

    private static final int DEFAULT_WIDTH_DP = 216;
    private static final int LANDSCAPE_WIDTH_DP = 304;
    private static final int MINI_WIDTH_DP = 132;
    private static final int MIN_WIDTH_DP = 112;
    private static final int TOP_BAR_DP = 22;
    private static final int BOTTOM_BAR_DP = 24;
    private static final int PULL_THRESHOLD_DP = 42;
    private static final int SYS_BACK_EDGE_DP = 36;
    private static final int FLING_VELOCITY_DP = 780;
    private static final long ORIENT_COOLDOWN_MS = 700L;
    private static final long ORIENT_SETTLE_MS = 90L;

    private final VdManager mMgr;
    private final WindowManager mWm;
    private final VdInput mInput;
    private final String mPkg;
    private final int mPhysShort;
    private final int mPhysLong;
    private int mVdW;
    private int mVdH;
    private boolean mVdLandscape;
    private final int mVdDpi;
    private final int mTopH;
    private final int mBottomH;
    private final int mPullThreshold;

    private VirtualDisplay mVd;
    private int mVdId = -1;
    private SurfaceTexture mDummySt;
    private Surface mDummySurface;
    private Surface mRealSurface;

    private final FrameLayout mTopBar;
    private final View mTopPill;
    private final GradientDrawable mTopPillBg;
    private final FrameLayout mContentBox;
    private final TextureView mTexture;
    private final LinearLayout mBottomBar;
    private final CornerArcView mGripLeft;
    private final CornerArcView mGripRight;
    private final FrameLayout mBottomPillZone;
    private final View mBottomPill;
    private final GradientDrawable mBottomPillBg;

    private final WindowManager.LayoutParams mLp;
    private AppBubble mBubble;
    private boolean mAttached;
    private boolean mMinimized;
    private boolean mClosed;
    private boolean mMini;
    private int mNormalWidthPx;
    private int mLandscapeWidthPx;
    private int mPreImeY = Integer.MIN_VALUE;
    private long mLastOrientResizeAt;
    private boolean mOrientCheckPending;
    private boolean mLockHidden;

    // Top-bar drag, fling-to-bubble, and double-tap state
    private VelocityTracker mVelTracker;
    private int mDragDownX;
    private int mDragDownY;
    private int mDragStartX;
    private int mDragStartY;
    private boolean mHeaderMoved;
    private long mLastHeaderTap;

    // Corner resize state
    private int mResizeDownX;
    private int mResizeDownY;
    private int mResizeStartW;
    private int mResizeStartRight;

    // Bottom white pill pull state (down = fullscreen, up = close)
    private int mPullDownY;
    private int mPullStartY;
    private int mPullState; // 0 = neutral, 1 = arm fullscreen (down), -1 = arm close (up)

    // LayoutParams transition animation state
    private ValueAnimator mActiveAnim;
    private int mAnimStartX;
    private int mAnimEndX;
    private int mAnimStartY;
    private int mAnimEndY;
    private int mAnimStartW;
    private int mAnimEndW;
    private int mAnimStartH;
    private int mAnimEndH;
    private boolean mAnimatingOut;
    private boolean mBackFocused;

    // Saved final target rect when doing shrink-from-fullscreen entrance
    private int mTargetX;
    private int mTargetY;
    private int mTargetW;
    private int mTargetH;

    public VdWindow(Context ctx, VdManager mgr, VdInput input, String pkg,
                    int initialX, int initialY, int preferredPortraitWidthPx) {
        super(ctx);
        mMgr = mgr;
        mWm = mgr.wm();
        mInput = input;
        mPkg = pkg;
        int dw = curDisplayW();
        int dh = curDisplayH();
        mPhysShort = Math.min(dw, dh);
        mPhysLong = Math.round(mPhysShort * ASPECT_H_OVER_W);
        mVdW = mPhysShort;
        mVdH = mPhysLong;
        mVdDpi = getResources().getDisplayMetrics().densityDpi;
        mTopH = dp(TOP_BAR_DP);
        mBottomH = dp(BOTTOM_BAR_DP);
        mPullThreshold = dp(PULL_THRESHOLD_DP);
        boolean shortScreen = ((float) Math.max(dw, dh) / (float) Math.max(1, mPhysShort)) < 1.85f;
        int defaultW = dp(shortScreen ? 196 : DEFAULT_WIDTH_DP);
        mNormalWidthPx = preferredPortraitWidthPx > 0 ? preferredPortraitWidthPx : defaultW;
        mLandscapeWidthPx = dp(shortScreen ? 284 : LANDSCAPE_WIDTH_DP);

        setOrientation(VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.argb(0xF2, 0x18, 0x18, 0x1D));
        cardBg.setCornerRadius(dp(18));
        cardBg.setStroke(Math.max(1, dp(1)), Color.argb(0x30, 0xFF, 0xFF, 0xFF));
        setBackground(cardBg);
        setElevation(dp(12));
        setOutlineProvider(new VdOutlineProvider(dp(18)));
        setClipToOutline(true);

        // --- Minimal top drag bar (drag to move, fling to side -> bubble, double-tap -> mini) ---
        mTopBar = new FrameLayout(ctx);
        mTopBar.setBackgroundColor(Color.argb(0xFF, 0x1E, 0x1E, 0x24));
        mTopBar.setOnTouchListener(this);

        mTopPill = new View(ctx);
        mTopPillBg = new GradientDrawable();
        mTopPillBg.setCornerRadius(dp(2));
        mTopPillBg.setColor(Color.argb(0x70, 0xFF, 0xFF, 0xFF));
        mTopPill.setBackground(mTopPillBg);
        FrameLayout.LayoutParams topPillLp = new FrameLayout.LayoutParams(dp(36), dp(4));
        topPillLp.gravity = Gravity.CENTER;
        mTopBar.addView(mTopPill, topPillLp);

        addView(mTopBar, new LayoutParams(LayoutParams.MATCH_PARENT, mTopH));

        // --- Content area (full-bleed TextureView) ---
        mContentBox = new FrameLayout(ctx);
        mContentBox.setBackgroundColor(Color.BLACK);

        mTexture = new TextureView(ctx);
        mTexture.setSurfaceTextureListener(this);
        mTexture.setOnTouchListener(this);
        mContentBox.addView(mTexture, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        int initW = clampWidth(mNormalWidthPx);
        int initContentH = contentHeightForWidth(initW);
        addView(mContentBox, new LayoutParams(LayoutParams.MATCH_PARENT, initContentH));

        // --- Bottom bar: left corner resize | center white pill | right corner resize ---
        mBottomBar = new LinearLayout(ctx);
        mBottomBar.setOrientation(HORIZONTAL);
        mBottomBar.setGravity(Gravity.CENTER_VERTICAL);
        mBottomBar.setBackgroundColor(Color.argb(0xFF, 0x1E, 0x1E, 0x24));

        mGripLeft = new CornerArcView(ctx, true);
        mGripLeft.setOnTouchListener(this);
        mBottomBar.addView(mGripLeft, new LayoutParams(dp(40), LayoutParams.MATCH_PARENT));

        mBottomPillZone = new FrameLayout(ctx);
        mBottomPillZone.setOnTouchListener(this);
        mBottomPill = new View(ctx);
        mBottomPillBg = new GradientDrawable();
        mBottomPillBg.setCornerRadius(dp(3));
        mBottomPillBg.setColor(Color.argb(0xDD, 0xFF, 0xFF, 0xFF));
        mBottomPill.setBackground(mBottomPillBg);
        FrameLayout.LayoutParams bPillLp = new FrameLayout.LayoutParams(dp(48), dp(4));
        bPillLp.gravity = Gravity.CENTER;
        mBottomPillZone.addView(mBottomPill, bPillLp);
        mBottomBar.addView(mBottomPillZone, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));

        mGripRight = new CornerArcView(ctx, false);
        mGripRight.setOnTouchListener(this);
        mBottomBar.addView(mGripRight, new LayoutParams(dp(40), LayoutParams.MATCH_PARENT));

        addView(mBottomBar, new LayoutParams(LayoutParams.MATCH_PARENT, mBottomH));

        mTargetW = initW;
        mTargetH = mTopH + initContentH + mBottomH;
        mTargetX = clampX(initialX, mTargetW);
        mTargetY = clampY(initialY, mTargetH);

        mLp = new WindowManager.LayoutParams();
        mLp.type = TYPE_PANEL;
        mLp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        mLp.gravity = Gravity.TOP | Gravity.LEFT;
        mLp.width = mTargetW;
        mLp.height = mTargetH;
        mLp.x = mTargetX;
        mLp.y = mTargetY;
        mLp.format = PixelFormat.TRANSLUCENT;
        mLp.setTitle("ffdecor-vd:" + pkg);
        VdWindowUtil.setTrustedOverlay(mLp);
    }

    /** Creates the underlying VirtualDisplay using an offscreen dummy surface first. */
    public boolean createDisplay(DisplayManager dm, int flags) {
        try {
            mDummySt = new SurfaceTexture(0);
            mDummySt.setDefaultBufferSize(mVdW, mVdH);
            mDummySurface = new Surface(mDummySt);
            mVd = dm.createVirtualDisplay("ffdecor-vd-" + mPkg, mVdW, mVdH, mVdDpi,
                    mDummySurface, flags);
            if (mVd == null || mVd.getDisplay() == null) {
                Log.w(TAG, "createVirtualDisplay returned null for " + mPkg);
                return false;
            }
            mVdId = mVd.getDisplay().getDisplayId();
            mMgr.applyImeFallbackPolicy(mVdId);
            Log.i(TAG, "vd+ displayId=" + mVdId + " " + mVdW + "x" + mVdH + "@" + mVdDpi + " pkg=" + mPkg);
            return true;
        } catch (Throwable e) {
            Log.e(TAG, "createDisplay failed: " + e, e);
            return false;
        }
    }

    public int displayId() {
        return mVdId;
    }

    public String pkg() {
        return mPkg;
    }

    public boolean isMinimized() {
        return mMinimized;
    }

    public boolean isClosed() {
        return mClosed;
    }

    /** Attaches invisibly at near-fullscreen bounds so TextureView binds before shrink-in plays. */
    public void showHiddenForShrink() {
        if (mClosed || mAttached) return;
        mAnimatingOut = false;
        int dw = curDisplayW();
        int dh = curDisplayH();
        int startW = Math.round(dw * 0.90f);
        int startH = Math.round(dh * 0.88f);
        mLp.width = startW;
        mLp.height = startH;
        mLp.x = (dw - startW) / 2;
        mLp.y = (dh - startH) / 2;
        setContentHeightPx(Math.max(dp(120), startH - mTopH - mBottomH));
        setAlpha(0f);
        try {
            mWm.addView(this, mLp);
            mAttached = true;
        } catch (Throwable e) {
            Log.e(TAG, "showHiddenForShrink failed: " + e, e);
        }
    }

    /** Plays the real-bounds shrink-from-fullscreen animation once the pulled app is live. */
    public void playShrinkFromFullscreen() {
        if (mClosed || !mAttached) return;
        cancelLayoutAnim();
        int dw = curDisplayW();
        int dh = curDisplayH();
        mAnimStartW = Math.round(dw * 0.90f);
        mAnimStartH = Math.round(dh * 0.88f);
        mAnimStartX = (dw - mAnimStartW) / 2;
        mAnimStartY = (dh - mAnimStartH) / 2;

        mAnimEndW = mTargetW;
        mAnimEndH = mTargetH;
        mAnimEndX = mTargetX;
        mAnimEndY = mTargetY;

        setAlpha(0.35f);
        mActiveAnim = VdWindowAnim.start(this, ANIM_SHRINK_IN, 260L);
    }

    public void show() {
        showWithOrigin(Float.NaN, Float.NaN);
    }

    private void showWithOrigin(float originX, float originY) {
        if (mClosed || mAttached) return;
        mAnimatingOut = false;
        try {
            animate().cancel();
            setAlpha(0f);
            if (!Float.isNaN(originX) && !Float.isNaN(originY)) {
                float cx = mLp.x + mLp.width * 0.5f;
                float cy = mLp.y + mLp.height * 0.5f;
                setTranslationX((originX - cx) * 0.35f);
                setTranslationY((originY - cy) * 0.35f);
                setScaleX(0.48f);
                setScaleY(0.48f);
            } else {
                setTranslationX(0f);
                setTranslationY(dp(14));
                setScaleX(0.86f);
                setScaleY(0.86f);
            }
            mWm.addView(this, mLp);
            mAttached = true;
            animate().alpha(1f).translationX(0f).translationY(0f)
                    .scaleX(1f).scaleY(1f)
                    .setDuration(220)
                    .setInterpolator(new DecelerateInterpolator(2.2f))
                    .start();
        } catch (Throwable e) {
            Log.e(TAG, "VdWindow.show failed: " + e, e);
        }
    }

    /** Moves this overlay above sibling floating windows when tapped. */
    void raiseWindowLayer() {
        if (mClosed || !mAttached || mMinimized) return;
        try {
            mWm.removeViewImmediate(this);
            mAttached = false;
            mWm.addView(this, mLp);
            mAttached = true;
        } catch (Throwable e) {
            Log.w(TAG, "raiseWindowLayer failed: " + e);
        }
    }

    /** Updates subtle top-bar highlight to indicate whether system Back targets this window. */
    void setBackFocused(boolean focused) {
        mBackFocused = focused;
        mTopPillBg.setColor(focused
                ? Color.argb(0xB8, 0xFF, 0xFF, 0xFF)
                : Color.argb(0x48, 0xFF, 0xFF, 0xFF));
    }

    /** Returns true if screen point (x, y) falls inside this visible floating card. */
    boolean containsScreenPoint(float x, float y) {
        if (mClosed || mMinimized || !mAttached) return false;
        return x >= mLp.x && x <= (mLp.x + mLp.width)
                && y >= mLp.y && y <= (mLp.y + mLp.height);
    }

    /** Hides or restores this window (and its bubble) when the device locks/unlocks. */
    void setLockHidden(boolean hidden) {
        mLockHidden = hidden;
        if (mClosed) return;
        if (mMinimized && mBubble != null) {
            mBubble.setLockHidden(hidden);
        } else if (mAttached) {
            setVisibility(hidden ? GONE : VISIBLE);
        }
    }

    /** Slides the card smoothly above Display 0's soft keyboard and returns when it hides. */
    void onImeHeightChanged(int imeBottomPx) {
        if (mClosed || mMinimized || !mAttached || mAnimatingOut) {
            if (imeBottomPx <= 0) mPreImeY = Integer.MIN_VALUE;
            return;
        }
        if (imeBottomPx > 0) {
            int dh = curDisplayH();
            int imeTop = dh - imeBottomPx - dp(10);
            int curBottom = mLp.y + mLp.height;
            if (curBottom > imeTop) {
                if (mPreImeY == Integer.MIN_VALUE) {
                    mPreImeY = mLp.y;
                }
                int targetY = clampY(imeTop - mLp.height, mLp.height);
                if (targetY < mLp.y) {
                    animateBounceY(targetY);
                }
            }
        } else if (mPreImeY != Integer.MIN_VALUE) {
            int restoreY = clampY(mPreImeY, mLp.height);
            mPreImeY = Integer.MIN_VALUE;
            animateBounceY(restoreY);
        }
    }

    /** Called by DisplayListener when the VirtualDisplay rotation/metrics change. */
    void onVirtualDisplayChanged() {
        if (mClosed || mVd == null || mVd.getDisplay() == null) return;
        int rot = mVd.getDisplay().getRotation();
        if (rot != Surface.ROTATION_90 && rot != Surface.ROTATION_270) return;
        long now = SystemClock.uptimeMillis();
        if (now - mLastOrientResizeAt < ORIENT_COOLDOWN_MS) return;
        if (mOrientCheckPending) return;
        mOrientCheckPending = true;
        mMgr.handler().postDelayed(new VdOrientCheck(this), ORIENT_SETTLE_MS);
    }

    void checkOrientationSettle() {
        mOrientCheckPending = false;
        if (mClosed || mVd == null || mVd.getDisplay() == null) return;
        int rot = mVd.getDisplay().getRotation();
        if (rot != Surface.ROTATION_90 && rot != Surface.ROTATION_270) return;
        long now = SystemClock.uptimeMillis();
        if (now - mLastOrientResizeAt < ORIENT_COOLDOWN_MS) return;
        applyOrientationFlip();
    }

    private void applyOrientationFlip() {
        mLastOrientResizeAt = SystemClock.uptimeMillis();
        mVdLandscape = !mVdLandscape;
        mVdW = mVdLandscape ? mPhysLong : mPhysShort;
        mVdH = mVdLandscape ? mPhysShort : mPhysLong;

        try {
            if (mDummySt != null) {
                mDummySt.setDefaultBufferSize(mVdW, mVdH);
            }
            SurfaceTexture st = mTexture.getSurfaceTexture();
            if (st != null) {
                st.setDefaultBufferSize(mVdW, mVdH);
            }
            mVd.resize(mVdW, mVdH, mVdDpi);
        } catch (Throwable e) {
            Log.w(TAG, "vd resize orientation failed: " + e);
            return;
        }

        if (mAttached && !mMinimized && !mAnimatingOut) {
            int cx = mLp.x + mLp.width / 2;
            int cy = mLp.y + mLp.height / 2;
            int prefW = mMini ? dp(MINI_WIDTH_DP) : (mVdLandscape ? mLandscapeWidthPx : mNormalWidthPx);
            int targetW = clampWidth(prefW);
            int targetContentH = contentHeightForWidth(targetW);
            int targetH = mTopH + targetContentH + mBottomH;
            int targetX = clampX(cx - targetW / 2, targetW);
            int targetY = clampY(cy - targetH / 2, targetH);

            cancelLayoutAnim();
            mAnimStartX = mLp.x;
            mAnimStartY = mLp.y;
            mAnimStartW = mLp.width;
            mAnimStartH = mLp.height;
            mAnimEndX = targetX;
            mAnimEndY = targetY;
            mAnimEndW = targetW;
            mAnimEndH = targetH;
            mPreImeY = Integer.MIN_VALUE;
            mActiveAnim = VdWindowAnim.start(this, ANIM_ORIENT, 220L);
        }
        Log.i(TAG, "vd-orient landscape=" + mVdLandscape + " vd=" + mVdW + "x" + mVdH
                + " displayId=" + mVdId + " pkg=" + mPkg);
    }

    /** Minimizes the window by flying into an AppBubble on the chosen screen edge. */
    public void minimizeToSide(boolean onRight) {
        if (mClosed || mMinimized || mAnimatingOut) return;
        mMinimized = true;
        mAnimatingOut = true;
        mMgr.clearBackFocusIfMatches(mVdId);
        cancelLayoutAnim();

        int targetY = mMgr.allocBubbleY(mLp.y + dp(36));
        if (mBubble == null) {
            mBubble = new AppBubble(getContext(), mWm, this, mPkg, targetY, onRight);
        } else {
            mBubble.setSideAndY(onRight, targetY);
        }

        if (mAttached) {
            float targetX = mBubble.centerX();
            float targetCY = mBubble.centerY();
            float cx = mLp.x + mLp.width * 0.5f;
            float cy = mLp.y + mLp.height * 0.5f;
            animate().cancel();
            animate().alpha(0f)
                    .scaleX(0.32f).scaleY(0.32f)
                    .translationX((targetX - cx) * 0.55f)
                    .translationY((targetCY - cy) * 0.55f)
                    .setDuration(180)
                    .setInterpolator(new AccelerateDecelerateInterpolator())
                    .withEndAction(new VdAnimEnd(this, VdAnimEnd.OP_MINIMIZE_FINISH))
                    .start();
        } else {
            finishMinimizeAfterAnim();
        }
        Log.i(TAG, "vd-min side=" + (onRight ? "R" : "L") + " displayId=" + mVdId + " pkg=" + mPkg);
    }

    void finishMinimizeAfterAnim() {
        mAnimatingOut = false;
        if (mClosed || !mMinimized) return;
        switchToDummySurface();
        detachCard();
        resetVisualTransform();
        if (mBubble != null) {
            mBubble.show();
            if (mLockHidden) mBubble.setLockHidden(true);
        }
    }

    /** Current bubble Y coordinate (used to stagger multiple minimized bubbles). */
    int bubbleY() {
        return (mMinimized && mBubble != null) ? mBubble.y() : -9999;
    }

    /** Restores the window from floating bubble with a smooth zoom-out transition. */
    public void restoreFromBubble() {
        if (mClosed || !mMinimized) return;
        mMinimized = false;
        float bx = Float.NaN;
        float by = Float.NaN;
        if (mBubble != null) {
            bx = mBubble.centerX();
            by = mBubble.centerY();
            mBubble.detach();
        }
        showWithOrigin(bx, by);
        if (mLockHidden) setVisibility(GONE);
        mMgr.markWindowFocusedForBack(this);
        Log.i(TAG, "vd-restore displayId=" + mVdId + " pkg=" + mPkg);
    }

    /**
     * Real-bounds unclipped zoom-to-fullscreen animation: grows mLp smoothly from
     * current card rect all the way to (0, 0, displayW, displayH) while Display 0
     * reparenting runs concurrently underneath.
     */
    public void expandToFullscreen() {
        if (mClosed || mAnimatingOut) return;
        mClosed = true;
        mAnimatingOut = true;
        mMgr.clearBackFocusIfMatches(mVdId);
        cancelLayoutAnim();
        int vdId = mVdId;
        if (mBubble != null) {
            mBubble.detach();
            mBubble = null;
        }

        switchToDummySurface();
        int movedTaskId = mMgr.moveTasksToMainDisplay(vdId);
        VirtualDisplay vd = mVd;
        Surface dummySurface = mDummySurface;
        SurfaceTexture dummySt = mDummySt;
        mVd = null;
        mDummySurface = null;
        mDummySt = null;
        mMgr.onWindowClosed(this);

        if (movedTaskId > 0) {
            mMgr.scheduleFastFocus(movedTaskId, 90L);
        }
        long releaseDelay = android.os.Build.VERSION.SDK_INT < 31 ? 160L : 520L;
        mMgr.scheduleDelayedRelease(movedTaskId, vd, dummySurface, dummySt, releaseDelay);

        if (mAttached) {
            mTopBar.animate().alpha(0f).setDuration(80).start();
            mBottomBar.animate().alpha(0f).setDuration(80).start();
            mAnimStartX = mLp.x;
            mAnimStartY = mLp.y;
            mAnimStartW = mLp.width;
            mAnimStartH = mLp.height;
            mAnimEndX = 0;
            mAnimEndY = 0;
            mAnimEndW = curDisplayW();
            mAnimEndH = curDisplayH();
            mActiveAnim = VdWindowAnim.start(this, ANIM_EXPAND, 220L);
        } else {
            finishFullscreenDetachAfterAnim();
        }
        Log.i(TAG, "vd-fullscreen displayId=" + vdId + " taskId=" + movedTaskId + " pkg=" + mPkg);
    }

    void finishFullscreenDetachAfterAnim() {
        mAnimatingOut = false;
        detachCard();
        releaseRealSurface();
    }

    private void animateClose() {
        if (mClosed || mAnimatingOut) return;
        mAnimatingOut = true;
        cancelLayoutAnim();
        if (mAttached) {
            animate().cancel();
            animate().alpha(0f).scaleX(0.55f).scaleY(0.55f)
                    .translationY(-dp(36))
                    .setDuration(160)
                    .setInterpolator(new AccelerateDecelerateInterpolator())
                    .withEndAction(new VdAnimEnd(this, VdAnimEnd.OP_CLOSE_DESTROY))
                    .start();
        } else {
            destroy(true);
        }
    }

    /**
     * Closes the floating window and releases its VirtualDisplay.
     *
     * Instead of calling IActivityTaskManager.removeTask() (which swipes the app out of
     * Recents and triggers Service.onTaskRemoved(), killing YouTube Music / media playback),
     * we let REMOVE_CONTENT_MODE_MOVE_TO_PRIMARY reparent the task quietly to the background
     * of Display 0 and push its token to the bottom so media/background services stay alive
     * without disturbing the current foreground app.
     */
    public void destroy(boolean sendToBackground) {
        if (mClosed) return;
        mClosed = true;
        cancelLayoutAnim();
        recycleVelocity();
        int vdId = mVdId;
        if (mBubble != null) {
            mBubble.detach();
            mBubble = null;
        }
        switchToDummySurface();
        detachCard();
        releaseRealSurface();
        if (sendToBackground && vdId > 0) {
            mMgr.sendDisplayTasksToBackground(vdId);
        }
        if (mVd != null) {
            try { mVd.setSurface(null); } catch (Throwable ignored) { }
            try { mVd.release(); } catch (Throwable ignored) { }
            mVd = null;
        }
        if (mDummySurface != null) {
            try { mDummySurface.release(); } catch (Throwable ignored) { }
            mDummySurface = null;
        }
        if (mDummySt != null) {
            try { mDummySt.release(); } catch (Throwable ignored) { }
            mDummySt = null;
        }
        mMgr.onWindowClosed(this);
        Log.i(TAG, "vd-closed bg=" + sendToBackground + " displayId=" + vdId + " pkg=" + mPkg);
    }

    // --------------------------------------------------- SurfaceTextureListener

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        if (mClosed || mVd == null) return;
        releaseRealSurface();
        st.setDefaultBufferSize(mVdW, mVdH);
        mRealSurface = new Surface(st);
        try {
            mVd.setSurface(mRealSurface);
        } catch (Throwable e) {
            Log.w(TAG, "setSurface(real) failed: " + e);
        }
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
        st.setDefaultBufferSize(mVdW, mVdH);
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        switchToDummySurface();
        releaseRealSurface();
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) { }

    // -------------------------------------------------------- AppBubble.Callback

    @Override
    public void onBubbleTap(AppBubble bubble) {
        restoreFromBubble();
    }

    // --------------------------------------------------------------- input

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
            // Note: Android zeroes (rawX, rawY) on ACTION_OUTSIDE for security.
            // Primary focus tracking uses EdgeBackGestureHandler's InputMonitor;
            // only fall back to ACTION_OUTSIDE if that hook is unavailable.
            if (!SystemBackHook.isTouchMonitorHooked()) {
                mMgr.onOutsideTouch();
            }
            return false;
        }
        return super.onTouchEvent(e);
    }

    @Override
    public boolean onTouch(View v, MotionEvent e) {
        if (mAnimatingOut) return true;
        if (v == mTexture) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                mMgr.bringToFront(this);
            }
            return mInput.injectTouch(mVdId, e, v.getWidth(), v.getHeight(), mVdW, mVdH);
        }
        if (v == mTopBar) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                mMgr.bringToFront(this);
            }
            return handleTopDrag(e);
        }
        if (v == mBottomPillZone) {
            return handleBottomPillPull(e);
        }
        if (v == mGripLeft) {
            return handleCornerResize(e, true);
        }
        if (v == mGripRight) {
            return handleCornerResize(e, false);
        }
        return false;
    }

    private boolean handleTopDrag(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelLayoutAnim();
                recycleVelocity();
                mVelTracker = VelocityTracker.obtain();
                addRawVelocityEvent(e);
                mDragDownX = (int) e.getRawX();
                mDragDownY = (int) e.getRawY();
                mDragStartX = mLp.x;
                mDragStartY = mLp.y;
                mHeaderMoved = false;
                mTopPillBg.setColor(Color.argb(0xEE, 0xFF, 0xFF, 0xFF));
                return true;

            case MotionEvent.ACTION_MOVE: {
                addRawVelocityEvent(e);
                int dx = (int) e.getRawX() - mDragDownX;
                int dy = (int) e.getRawY() - mDragDownY;
                if (!mHeaderMoved && (Math.abs(dx) > dp(4) || Math.abs(dy) > dp(4))) {
                    mHeaderMoved = true;
                }
                if (mHeaderMoved) {
                    mPreImeY = Integer.MIN_VALUE;
                    mLp.x = clampX(mDragStartX + dx, mLp.width);
                    mLp.y = clampY(mDragStartY + dy, mLp.height);
                    updateCardLayout();
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                setBackFocused(mBackFocused);
                addRawVelocityEvent(e);
                float vx = 0f;
                float vy = 0f;
                if (mVelTracker != null) {
                    mVelTracker.computeCurrentVelocity(1000);
                    vx = mVelTracker.getXVelocity();
                    vy = mVelTracker.getYVelocity();
                    recycleVelocity();
                }
                int dx = (int) e.getRawX() - mDragDownX;
                float flingThresh = dp(FLING_VELOCITY_DP);
                if (mHeaderMoved && Math.abs(vx) >= flingThresh
                        && Math.abs(vx) > Math.abs(vy) * 1.15f
                        && Math.abs(dx) >= dp(36)) {
                    // Fast fling (甩) toward left or right edge -> minimize into AppBubble
                    boolean toRight = vx > 0f;
                    minimizeToSide(toRight);
                    return true;
                }
                if (!mHeaderMoved) {
                    long now = SystemClock.uptimeMillis();
                    if (now - mLastHeaderTap < 320L) {
                        mLastHeaderTap = 0;
                        toggleMiniMode();
                    } else {
                        mLastHeaderTap = now;
                    }
                }
                return true;
            }

            case MotionEvent.ACTION_CANCEL:
                setBackFocused(mBackFocused);
                recycleVelocity();
                return true;
        }
        return false;
    }

    private void addRawVelocityEvent(MotionEvent src) {
        if (mVelTracker == null) return;
        MotionEvent copy = MotionEvent.obtain(src);
        copy.setLocation(src.getRawX(), src.getRawY());
        mVelTracker.addMovement(copy);
        copy.recycle();
    }

    private void recycleVelocity() {
        if (mVelTracker != null) {
            mVelTracker.recycle();
            mVelTracker = null;
        }
    }

    private boolean handleBottomPillPull(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelLayoutAnim();
                mPullDownY = (int) e.getRawY();
                mPullStartY = mLp.y;
                mPullState = 0;
                updateBottomPillVisual(0);
                return true;

            case MotionEvent.ACTION_MOVE: {
                int dy = (int) e.getRawY() - mPullDownY;
                int damped = Math.max(-dp(34), Math.min(dp(34), (int) (dy * 0.35f)));
                mLp.y = clampY(mPullStartY + damped, mLp.height);
                updateCardLayout();

                int state = 0;
                if (dy >= mPullThreshold) state = 1;        // pull down -> fullscreen
                else if (dy <= -mPullThreshold) state = -1; // pull up -> close
                if (state != mPullState) {
                    mPullState = state;
                    updateBottomPillVisual(state);
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                int action = mPullState;
                mPullState = 0;
                updateBottomPillVisual(0);
                if (action == 1) {
                    expandToFullscreen();
                } else if (action == -1) {
                    animateClose();
                } else {
                    animateBounceY(mPullStartY);
                }
                return true;
            }

            case MotionEvent.ACTION_CANCEL:
                mPullState = 0;
                updateBottomPillVisual(0);
                animateBounceY(mPullStartY);
                return true;
        }
        return false;
    }

    private void updateBottomPillVisual(int state) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mBottomPill.getLayoutParams();
        if (state == 1) {
            // Armed for fullscreen (pull down)
            mBottomPillBg.setColor(Color.argb(0xFF, 0x7C, 0xC4, 0xFF));
            lp.width = dp(64);
        } else if (state == -1) {
            // Armed for close (pull up)
            mBottomPillBg.setColor(Color.argb(0xFF, 0xFF, 0x6B, 0x6B));
            lp.width = dp(32);
        } else {
            mBottomPillBg.setColor(Color.argb(0xDD, 0xFF, 0xFF, 0xFF));
            lp.width = dp(48);
        }
        mBottomPill.setLayoutParams(lp);
    }

    private boolean handleCornerResize(MotionEvent e, boolean isLeft) {
        CornerArcView grip = isLeft ? mGripLeft : mGripRight;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelLayoutAnim();
                mResizeDownX = (int) e.getRawX();
                mResizeDownY = (int) e.getRawY();
                mResizeStartW = mLp.width;
                mResizeStartRight = mLp.x + mLp.width;
                grip.setActive(true);
                return true;

            case MotionEvent.ACTION_MOVE: {
                int dx = (int) e.getRawX() - mResizeDownX;
                int dy = (int) e.getRawY() - mResizeDownY;
                int outwardX = isLeft ? -dx : dx;
                int delta = (outwardX + (int) (dy * ((float) mVdW / (float) mVdH))) / 2;
                int newW = clampWidth(mResizeStartW + delta);
                mPreImeY = Integer.MIN_VALUE;
                applyCardWidth(newW, isLeft ? (mResizeStartRight - newW) : mLp.x);
                mMini = newW <= dp(MINI_WIDTH_DP + 16);
                if (!mMini) {
                    if (mVdLandscape) {
                        mLandscapeWidthPx = newW;
                    } else if (curDisplayW() <= curDisplayH()) {
                        mNormalWidthPx = newW;
                        mMgr.rememberPortraitWidth(newW);
                    }
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                grip.setActive(false);
                return true;
        }
        return false;
    }

    /** Smoothly animates between Normal small window and Mini window (第三态). */
    public void toggleMiniMode() {
        int targetW;
        if (mMini) {
            mMini = false;
            targetW = clampWidth(mVdLandscape ? mLandscapeWidthPx : mNormalWidthPx);
        } else {
            if (mVdLandscape) mLandscapeWidthPx = mLp.width;
            else mNormalWidthPx = mLp.width;
            mMini = true;
            targetW = clampWidth(dp(MINI_WIDTH_DP));
        }
        cancelLayoutAnim();
        mAnimStartW = mLp.width;
        mAnimEndW = targetW;
        mAnimStartX = mLp.x;
        mActiveAnim = VdWindowAnim.start(this, ANIM_RESIZE, 200L);
        Log.i(TAG, "vd-mini=" + mMini + " targetW=" + targetW + " displayId=" + mVdId);
    }

    private void animateBounceY(int targetY) {
        if (mLp.y == targetY) return;
        cancelLayoutAnim();
        mAnimStartY = mLp.y;
        mAnimEndY = targetY;
        mActiveAnim = VdWindowAnim.start(this, ANIM_BOUNCE_Y, 160L);
    }

    private void cancelLayoutAnim() {
        if (mActiveAnim != null) {
            mActiveAnim.cancel();
            mActiveAnim = null;
        }
    }

    private void resetVisualTransform() {
        setAlpha(1f);
        setScaleX(1f);
        setScaleY(1f);
        setTranslationX(0f);
        setTranslationY(0f);
        mTopBar.setAlpha(1f);
        mBottomBar.setAlpha(1f);
    }

    @Override
    public void onAnimFrame(int tag, float f) {
        if (!mAttached) return;
        if (tag == ANIM_RESIZE) {
            if (mClosed) return;
            int w = Math.round(mAnimStartW + (mAnimEndW - mAnimStartW) * f);
            applyCardWidth(w, mAnimStartX);
        } else if (tag == ANIM_BOUNCE_Y) {
            if (mClosed) return;
            mLp.y = Math.round(mAnimStartY + (mAnimEndY - mAnimStartY) * f);
            updateCardLayout();
        } else if (tag == ANIM_EXPAND) {
            int x = Math.round(mAnimStartX + (mAnimEndX - mAnimStartX) * f);
            int y = Math.round(mAnimStartY + (mAnimEndY - mAnimStartY) * f);
            int w = Math.round(mAnimStartW + (mAnimEndW - mAnimStartW) * f);
            int h = Math.round(mAnimStartH + (mAnimEndH - mAnimStartH) * f);
            mLp.x = x;
            mLp.y = y;
            mLp.width = w;
            mLp.height = h;
            setContentHeightPx(Math.max(dp(80), h - mTopH - mBottomH));
            if (f > 0.50f) {
                float fade = 1f - ((f - 0.50f) / 0.50f);
                setAlpha(Math.max(0f, fade));
            }
            updateCardLayout();
        } else if (tag == ANIM_SHRINK_IN) {
            if (mClosed) return;
            int x = Math.round(mAnimStartX + (mAnimEndX - mAnimStartX) * f);
            int y = Math.round(mAnimStartY + (mAnimEndY - mAnimStartY) * f);
            int w = Math.round(mAnimStartW + (mAnimEndW - mAnimStartW) * f);
            int h = Math.round(mAnimStartH + (mAnimEndH - mAnimStartH) * f);
            mLp.x = x;
            mLp.y = y;
            mLp.width = w;
            mLp.height = h;
            setContentHeightPx(Math.max(dp(80), h - mTopH - mBottomH));
            setAlpha(Math.min(1f, 0.35f + f * 0.90f));
            updateCardLayout();
        } else if (tag == ANIM_ORIENT) {
            if (mClosed) return;
            int x = Math.round(mAnimStartX + (mAnimEndX - mAnimStartX) * f);
            int y = Math.round(mAnimStartY + (mAnimEndY - mAnimStartY) * f);
            int w = Math.round(mAnimStartW + (mAnimEndW - mAnimStartW) * f);
            int h = Math.round(mAnimStartH + (mAnimEndH - mAnimStartH) * f);
            mLp.x = x;
            mLp.y = y;
            mLp.width = w;
            mLp.height = h;
            setContentHeightPx(Math.max(dp(80), h - mTopH - mBottomH));
            updateCardLayout();
        }
    }

    @Override
    public void onAnimEnd(int tag) {
        mActiveAnim = null;
        if (tag == ANIM_EXPAND) {
            finishFullscreenDetachAfterAnim();
        } else if (tag == ANIM_SHRINK_IN && !mClosed) {
            setAlpha(1f);
            applyCardWidth(mTargetW, mTargetX);
            mLp.y = mTargetY;
            updateCardLayout();
        } else if (tag == ANIM_ORIENT && !mClosed) {
            mLp.y = mAnimEndY;
            applyCardWidth(mAnimEndW, mAnimEndX);
        }
    }

    private void setContentHeightPx(int contentH) {
        LayoutParams cp = (LayoutParams) mContentBox.getLayoutParams();
        if (cp.height != contentH) {
            cp.height = contentH;
            mContentBox.setLayoutParams(cp);
        }
    }

    private void applyCardWidth(int widthPx, int targetX) {
        int contentH = contentHeightForWidth(widthPx);
        setContentHeightPx(contentH);
        mLp.width = widthPx;
        mLp.height = mTopH + contentH + mBottomH;
        mLp.x = clampX(targetX, mLp.width);
        mLp.y = clampY(mLp.y, mLp.height);
        updateCardLayout();
    }

    // ------------------------------------------------------------- helpers

    private void switchToDummySurface() {
        if (mVd != null && mDummySurface != null && mDummySurface.isValid()) {
            try {
                mVd.setSurface(mDummySurface);
            } catch (Throwable ignored) { }
        }
    }

    private void releaseRealSurface() {
        if (mRealSurface != null) {
            try { mRealSurface.release(); } catch (Throwable ignored) { }
            mRealSurface = null;
        }
    }

    private void detachCard() {
        if (!mAttached) return;
        try {
            mWm.removeViewImmediate(this);
        } catch (Throwable e) {
            Log.w(TAG, "detachCard failed: " + e);
        }
        mAttached = false;
    }

    private void updateCardLayout() {
        if (!mAttached) return;
        try {
            mWm.updateViewLayout(this, mLp);
        } catch (Throwable ignored) { }
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!mAttached || mClosed || mAnimatingOut) return;
        int prefW = mMini ? dp(MINI_WIDTH_DP) : (mVdLandscape ? mLandscapeWidthPx : mNormalWidthPx);
        int targetW = clampWidth(prefW);
        applyCardWidth(targetW, mLp.x);
    }

    private int curDisplayW() {
        return mWm.getMaximumWindowMetrics().getBounds().width();
    }

    private int curDisplayH() {
        return mWm.getMaximumWindowMetrics().getBounds().height();
    }

    private int contentHeightForWidth(int widthPx) {
        return Math.round(widthPx * ((float) mVdH / (float) mVdW));
    }

    private int clampWidth(int w) {
        int dw = curDisplayW();
        int dh = curDisplayH();
        boolean landscape = dw > dh;
        int minW = dp(MIN_WIDTH_DP);
        int topSafe = topSafeInset();
        int botSafe = bottomSafeInset();
        int marginH = topSafe + botSafe + (landscape ? dp(16) : dp(36));
        int maxContentH = Math.max(dp(120), dh - mTopH - mBottomH - marginH);
        int maxWByHeight = Math.round(maxContentH * ((float) mVdW / (float) mVdH));
        int maxW = Math.max(minW, Math.min(dw - dp(12), maxWByHeight));
        return Math.max(minW, Math.min(maxW, w));
    }

    /** Docks cleanly flush against left/right screen edges (6dp margin, never hides off-screen). */
    private int clampX(int x, int w) {
        int dw = curDisplayW();
        android.graphics.Insets cutout = mWm.getMaximumWindowMetrics()
                .getWindowInsets().getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout());
        int pad = dp(6);
        int minX = cutout.left + pad;
        int maxX = Math.max(minX, dw - cutout.right - w - pad);
        return Math.max(minX, Math.min(maxX, x));
    }

    private int clampY(int y, int h) {
        int dh = curDisplayH();
        int minTop = topSafeInset();
        int maxTop = Math.max(minTop, dh - bottomSafeInset() - mTopH - dp(16));
        return Math.max(minTop, Math.min(maxTop, y));
    }

    private int topSafeInset() {
        int dw = curDisplayW();
        int dh = curDisplayH();
        boolean landscape = dw > dh;
        WindowInsets wi = mWm.getMaximumWindowMetrics().getWindowInsets();
        android.graphics.Insets sb = landscape
                ? wi.getInsets(WindowInsets.Type.statusBars())
                : wi.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout());
        int fallback = landscape ? dp(20) : statusBarDimen();
        return Math.max(sb.top, fallback) + dp(4);
    }

    private int bottomSafeInset() {
        WindowInsets wi = mWm.getMaximumWindowMetrics().getWindowInsets();
        android.graphics.Insets nav = wi.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars());
        return Math.max(nav.bottom, dp(24));
    }

    private int statusBarDimen() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(36);
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}
