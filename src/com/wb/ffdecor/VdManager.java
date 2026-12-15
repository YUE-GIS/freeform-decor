package com.wb.ffdecor;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ResolveInfo;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.WindowManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Coordinates VirtualDisplay floating windows, app launching / cross-display task
 * migration (moveRootTaskToDisplay), fallback IME policy, and the subtle edge
 * launcher trigger pill.
 */
public class VdManager implements SideTrigger.Callback, Runnable {

    public static final String TAG = "FFDECOR";
    private static final int MAX_WINDOWS = 3;
    private static final long WATCH_MS = 1200L;

    private static VdManager sInstance;

    private final Context mCtx;
    private final WindowManager mWm;
    private final DisplayManager mDm;
    private final VdInput mInput;
    private final VdPrefs mPrefs;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final List<VdWindow> mWindows = new ArrayList<VdWindow>();
    private final int mVdFlags;

    private Object mAtm;
    private Method mGetTasks;
    private Method mRemoveTask;
    private Method mMoveRootTaskToDisplay;
    private Method mSetFocusedRootTask;
    private Method mFocusTopTask;
    private Method mStartFromRecents;
    private Object mIwm;
    private Method mSetImePolicy;
    private Method mSetRemoveContentMode;
    private int mRemoveModeMoveToPrimary = 1;
    private Object mWindowOrganizer;
    private Method mApplyTransaction;
    private Class<?> mWctClass;
    private Method mWctReorder;

    private SideTrigger mTrigger;
    private PickerOverlay mPicker;
    private ImeWatcher mImeWatcher;
    private VdScreenReceiver mScreenReceiver;
    private VdDisplayListener mDisplayListener;
    private boolean mLockHidden;
    private volatile boolean mPickerOpen;
    private volatile int mActiveBackVdId;
    private long mLastInsideTouchAt;
    private volatile long mLastEdgeBackAt;
    private List<AppEntry> mCachedApps;
    private int mPreferredPortraitWidthPx;
    private String mHomePkg;
    private boolean mWatching;

    private VdManager(Context ctx) {
        mCtx = ctx;
        mWm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        mDm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
        mInput = VdInput.create(ctx);
        mPrefs = new VdPrefs(ctx);
        mPreferredPortraitWidthPx = mPrefs.portraitWidthPx();
        // Do NOT set VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL so closing a floating
        // window sends its task quietly to the background on Display 0 instead of firing
        // onTaskRemoved() (which kills YouTube Music / media playback & background downloads).
        mVdFlags = displayFlag("VIRTUAL_DISPLAY_FLAG_PUBLIC", 1)
                | displayFlag("VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY", 8)
                | displayFlag("VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH", 64)
                | displayFlag("VIRTUAL_DISPLAY_FLAG_TRUSTED", 1024)
                | displayFlag("VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP", 2048)
                | displayFlag("VIRTUAL_DISPLAY_FLAG_OWN_FOCUS", 16384);
    }

    public static synchronized VdManager start(Context ctx) {
        if (sInstance != null) return sInstance;
        VdManager m = new VdManager(ctx);
        if (!m.bind()) {
            Log.e(TAG, "VdManager bind failed");
            return null;
        }
        sInstance = m;
        m.mHandler.post(new VdStartTrigger(m));
        Log.i(TAG, "VdManager started (flags=0x" + Integer.toHexString(m.mVdFlags) + ")");
        return m;
    }

    public static VdManager instance() {
        return sInstance;
    }

    private boolean bind() {
        try {
            mAtm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            mGetTasks = mAtm.getClass().getMethod("getTasks",
                    int.class, boolean.class, boolean.class, int.class);
            mRemoveTask = mAtm.getClass().getMethod("removeTask", int.class);
            mMoveRootTaskToDisplay = mAtm.getClass().getMethod("moveRootTaskToDisplay",
                    int.class, int.class);
            try {
                mSetFocusedRootTask = mAtm.getClass().getMethod("setFocusedRootTask", int.class);
            } catch (Throwable ignored) { }
            try {
                mFocusTopTask = mAtm.getClass().getMethod("focusTopTask", int.class);
            } catch (Throwable ignored) { }
            try {
                mStartFromRecents = mAtm.getClass().getMethod("startActivityFromRecents",
                        int.class, android.os.Bundle.class);
            } catch (Throwable ignored) { }
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            mIwm = wmg.getMethod("getWindowManagerService").invoke(null);
            mSetImePolicy = mIwm.getClass().getMethod("setDisplayImePolicy", int.class, int.class);
            try {
                mSetRemoveContentMode = mIwm.getClass().getMethod("setRemoveContentMode", int.class, int.class);
                Field f = WindowManager.class.getDeclaredField("REMOVE_CONTENT_MODE_MOVE_TO_PRIMARY");
                f.setAccessible(true);
                mRemoveModeMoveToPrimary = f.getInt(null);
            } catch (Throwable ignored) { }
            try {
                Class<?> woCls = Class.forName("android.window.WindowOrganizer");
                mWctClass = Class.forName("android.window.WindowContainerTransaction");
                Class<?> tokenCls = Class.forName("android.window.WindowContainerToken");
                mWindowOrganizer = woCls.getDeclaredConstructor().newInstance();
                mApplyTransaction = woCls.getMethod("applyTransaction", mWctClass);
                mWctReorder = mWctClass.getMethod("reorder", tokenCls, boolean.class);
            } catch (Throwable ignored) { }
            return mDm != null && mWm != null && mInput != null;
        } catch (Throwable e) {
            Log.e(TAG, "VdManager.bind failed: " + e, e);
            return false;
        }
    }

    void initTriggerOnMain() {
        if (mTrigger != null) return;
        int h = mCtx.getResources().getDisplayMetrics().heightPixels;
        int initY = Math.round(h * mPrefs.triggerYRatio());
        boolean onRight = mPrefs.isTriggerOnRight();
        mTrigger = new SideTrigger(mCtx, mWm, this, initY, onRight);
        mTrigger.show();

        mImeWatcher = new ImeWatcher(mCtx, mWm, this);
        mImeWatcher.attach();

        try {
            mDisplayListener = new VdDisplayListener(this);
            mDm.registerDisplayListener(mDisplayListener, mHandler);
        } catch (Throwable e) {
            Log.w(TAG, "registerDisplayListener failed: " + e);
        }

        try {
            mScreenReceiver = new VdScreenReceiver(this);
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_USER_PRESENT);
            mCtx.registerReceiver(mScreenReceiver, f);
            android.app.KeyguardManager km = (android.app.KeyguardManager)
                    mCtx.getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && km.isKeyguardLocked()) {
                setLockHidden(true);
            }
        } catch (Throwable e) {
            Log.w(TAG, "registerReceiver(screen) failed: " + e);
        }
    }

    WindowManager wm() {
        return mWm;
    }

    Context context() {
        return mCtx;
    }

    VdPrefs prefs() {
        return mPrefs;
    }

    Handler handler() {
        return mHandler;
    }

    // ------------------------------------------------------ SideTrigger.Callback

    @Override
    public void onSideTriggerOpen() {
        togglePicker();
    }

    @Override
    public void onSideTriggerMoved(boolean onRight, float yRatio) {
        mPrefs.saveTriggerPos(onRight, yRatio);
    }

    void onImeHeightChanged(int imeBottom) {
        if (mWindows.isEmpty()) return;
        Log.i(TAG, "ime-height=" + imeBottom);
        for (int i = 0; i < mWindows.size(); i++) {
            mWindows.get(i).onImeHeightChanged(imeBottom);
        }
    }

    void setLockHidden(boolean hidden) {
        if (mLockHidden == hidden) return;
        mLockHidden = hidden;
        if (hidden) {
            hidePickerIfOpen();
        }
        if (mTrigger != null) {
            mTrigger.setLockHidden(hidden);
        }
        for (int i = 0; i < mWindows.size(); i++) {
            mWindows.get(i).setLockHidden(hidden);
        }
    }

    void onVirtualDisplayChanged(int displayId) {
        if (displayId <= 0 || mWindows.isEmpty()) return;
        for (int i = 0; i < mWindows.size(); i++) {
            VdWindow w = mWindows.get(i);
            if (w.displayId() == displayId) {
                w.onVirtualDisplayChanged();
                return;
            }
        }
    }

    // ------------------------------------------------------------- public ops

    public void togglePicker() {
        if (mPicker != null) {
            mPicker.hide();
            mPicker = null;
            return;
        }
        boolean onRight = mTrigger == null || mTrigger.isOnRight();
        PickerOverlay p = new PickerOverlay(mCtx, this, onRight);
        if (mCachedApps != null && !mCachedApps.isEmpty()) {
            p.setItems(mCachedApps);
        }
        p.show();
        mPicker = p;
        mPickerOpen = true;
        Thread t = new Thread(new AppLoader(mCtx, p, mHandler), "ffdecor-apps");
        t.setDaemon(true);
        t.start();
    }

    void hidePickerIfOpen() {
        if (mPicker != null) {
            mPicker.hide();
            mPicker = null;
        }
        mPickerOpen = false;
    }

    void cacheApps(List<AppEntry> items) {
        mCachedApps = items;
    }

    void rememberPortraitWidth(int widthPx) {
        mPreferredPortraitWidthPx = widthPx;
        mPrefs.savePortraitWidthPx(widthPx);
    }

    void bringToFront(VdWindow win) {
        markWindowFocusedForBack(win);
        int idx = mWindows.indexOf(win);
        if (idx < 0 || idx == mWindows.size() - 1) return;
        mWindows.remove(idx);
        mWindows.add(win);
        win.raiseWindowLayer();
    }

    void markWindowFocusedForBack(VdWindow win) {
        if (win == null || win.isClosed() || win.isMinimized()) return;
        mLastInsideTouchAt = SystemClock.uptimeMillis();
        int id = win.displayId();
        if (id > 0) {
            mActiveBackVdId = id;
            updateBackFocusIndicators(win);
        }
    }

    void clearBackFocusIfMatches(int vdId) {
        if (vdId > 0 && mActiveBackVdId == vdId) {
            mActiveBackVdId = 0;
            updateBackFocusIndicators(null);
        }
    }

    void noteEdgeBackMotion() {
        mLastEdgeBackAt = SystemClock.uptimeMillis();
    }

    /** Called from EdgeBackGestureHandler InputMonitor on every Display 0 ACTION_DOWN. */
    void onDisplay0TouchDown(float x, float y) {
        if (mActiveBackVdId <= 0 || mPickerOpen) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            handleDisplay0TouchDownOnMain(x, y);
        } else {
            mHandler.post(new VdTouchDownCheck(this, x, y));
        }
    }

    void handleDisplay0TouchDownOnMain(float x, float y) {
        if (mActiveBackVdId <= 0 || mPickerOpen) return;
        android.graphics.Rect b = mWm.getMaximumWindowMetrics().getBounds();
        int dw = b.width();
        int dh = b.height();
        int edge = dp(36);
        // Ignore touches starting inside the left/right Back gesture strip or bottom gesture bar
        if (x < edge || x > dw - edge || y > dh - dp(32)) return;
        // Ignore touches landing inside any visible floating window
        for (int i = 0; i < mWindows.size(); i++) {
            if (mWindows.get(i).containsScreenPoint(x, y)) return;
        }
        mActiveBackVdId = 0;
        updateBackFocusIndicators(null);
        Log.i(TAG, "back-focus -> main touch=(" + Math.round(x) + "," + Math.round(y) + ")");
    }

    void onOutsideTouch() {
        if (mActiveBackVdId <= 0) return;
        long now = SystemClock.uptimeMillis();
        mHandler.postDelayed(new VdOutsideCheck(this, now), 55L);
    }

    void confirmOutsideTouch(long touchAt) {
        if (mLastInsideTouchAt >= touchAt - 15L) return;
        if (mLastEdgeBackAt >= touchAt - 15L) return;
        if (mActiveBackVdId > 0) {
            mActiveBackVdId = 0;
            updateBackFocusIndicators(null);
            Log.i(TAG, "back-focus -> main (outside fallback)");
        }
    }

    private void updateBackFocusIndicators(VdWindow focused) {
        for (int i = 0; i < mWindows.size(); i++) {
            VdWindow w = mWindows.get(i);
            w.setBackFocused(w == focused);
        }
    }

    /** Thread-safe check called by SystemBackMotionHook (may run on ShellMain thread). */
    public boolean shouldInterceptSystemBack() {
        return mPickerOpen || mActiveBackVdId > 0;
    }

    /** Thread-safe handler called by SystemBackTriggerHook when system edge-back commits. */
    public boolean interceptSystemBack() {
        if (mPickerOpen) {
            mHandler.post(new VdClosePicker(this));
            return true;
        }
        int vdId = mActiveBackVdId;
        if (vdId > 0) {
            mInput.injectBack(vdId);
            Log.i(TAG, "sys-back -> displayId=" + vdId);
            return true;
        }
        return false;
    }

    void onPickerClosed(PickerOverlay p) {
        if (mPicker == p) {
            mPicker = null;
            mPickerOpen = false;
        }
    }

    /** Launches an app into a fresh VirtualDisplay floating window (or restores if already open). */
    public void openApp(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        for (int i = 0; i < mWindows.size(); i++) {
            VdWindow w = mWindows.get(i);
            if (pkg.equals(w.pkg()) && !w.isClosed()) {
                if (w.isMinimized()) w.restoreFromBubble();
                return;
            }
        }
        enforceWindowLimit();

        int offset = mWindows.size() * dp(28);
        android.graphics.Rect maxB = mWm.getMaximumWindowMetrics().getBounds();
        int dw = maxB.width();
        int dh = maxB.height();
        boolean landscape = dw > dh;
        int x = (landscape ? dp(48) : dp(76)) + offset;
        int y = (landscape ? dp(28) : dp(110)) + offset;
        VdWindow win = new VdWindow(mCtx, this, mInput, pkg, x, y, mPreferredPortraitWidthPx);
        if (!win.createDisplay(mDm, mVdFlags)) {
            win.destroy(false);
            return;
        }
        mWindows.add(win);
        win.show();
        markWindowFocusedForBack(win);

        try {
            Intent intent = mCtx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (intent == null) {
                Log.w(TAG, "openApp: no launch intent for " + pkg);
                win.destroy(false);
                return;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            ActivityOptions opts = ActivityOptions.makeBasic();
            opts.setLaunchDisplayId(win.displayId());
            mCtx.startActivity(intent, opts.toBundle());
            mPrefs.recordRecent(pkg);
            Log.i(TAG, "openApp launched " + pkg + " on displayId=" + win.displayId());
            ensureWatcher();
        } catch (Throwable e) {
            Log.e(TAG, "openApp failed for " + pkg + ": " + e, e);
            win.destroy(false);
        }
    }

    /** Pulls the currently focused non-home fullscreen app on display 0 into a floating window. */
    public void pullForegroundApp() {
        try {
            List<?> tasks = (List<?>) mGetTasks.invoke(mAtm, 20, false, false, 0);
            if (tasks == null) return;
            for (int i = 0; i < tasks.size(); i++) {
                Object t = tasks.get(i);
                int did = intField(t, "displayId", -1);
                if (did != 0) continue;
                if (!Boolean.TRUE.equals(field(t, "isVisible"))) continue;
                if (isHome(t)) continue;

                int taskId = intField(t, "taskId", -1);
                ComponentName top = (ComponentName) field(t, "topActivity");
                String pkg = top == null ? null : top.getPackageName();
                if (taskId <= 0 || pkg == null || "com.android.systemui".equals(pkg)) continue;

                enforceWindowLimit();
                int offset = mWindows.size() * dp(28);
                android.graphics.Rect maxB = mWm.getMaximumWindowMetrics().getBounds();
                int dw = maxB.width();
                int dh = maxB.height();
                boolean landscape = dw > dh;
                int x = (landscape ? dp(48) : dp(76)) + offset;
                int y = (landscape ? dp(28) : dp(110)) + offset;
                VdWindow win = new VdWindow(mCtx, this, mInput, pkg, x, y, mPreferredPortraitWidthPx);
                if (!win.createDisplay(mDm, mVdFlags)) {
                    win.destroy(false);
                    return;
                }
                mWindows.add(win);
                win.showHiddenForShrink();
                markWindowFocusedForBack(win);
                // Move task onto VD after UNKNOWN -> ON (60ms), then shrink smoothly from fullscreen (115ms)
                mHandler.postDelayed(new VdDeferredMove(this, taskId, win.displayId()), 60L);
                mHandler.postDelayed(new VdShrinkInRunner(win), 115L);
                mPrefs.recordRecent(pkg);
                Log.i(TAG, "pullForegroundApp scheduled taskId=" + taskId + " pkg=" + pkg
                        + " -> displayId=" + win.displayId());
                ensureWatcher();
                return;
            }
            Log.i(TAG, "pullForegroundApp: no foreground app on display 0");
        } catch (Throwable e) {
            Log.e(TAG, "pullForegroundApp failed: " + e, e);
        }
    }

    void execMoveTaskToDisplay(int taskId, int displayId) {
        try {
            mMoveRootTaskToDisplay.invoke(mAtm, taskId, displayId);
            Log.i(TAG, "execMoveTaskToDisplay taskId=" + taskId + " -> displayId=" + displayId);
        } catch (Throwable e) {
            Log.e(TAG, "execMoveTaskToDisplay failed: " + e, e);
        }
    }

    public void closeAll() {
        List<VdWindow> copy = new ArrayList<VdWindow>(mWindows);
        for (int i = 0; i < copy.size(); i++) {
            copy.get(i).destroy(true);
        }
    }

    // --------------------------------------------------- display / task helpers

    void applyImeFallbackPolicy(int displayId) {
        try {
            // 1 = WindowManager.DISPLAY_IME_POLICY_FALLBACK_DISPLAY (show keyboard on main screen)
            mSetImePolicy.invoke(mIwm, displayId, 1);
        } catch (Throwable e) {
            Log.w(TAG, "setDisplayImePolicy failed: " + e);
        }
        try {
            if (mSetRemoveContentMode != null) {
                mSetRemoveContentMode.invoke(mIwm, displayId, mRemoveModeMoveToPrimary);
            }
        } catch (Throwable e) {
            Log.w(TAG, "setRemoveContentMode failed: " + e);
        }
    }

    /**
     * Moves tasks off vdId straight to the BOTTOM (background) of Display 0 so
     * media playback / foreground services (e.g. YouTube Music) stay alive without
     * firing Service.onTaskRemoved() and without popping up over Display 0's app.
     */
    void sendDisplayTasksToBackground(int vdId) {
        if (vdId <= 0) return;
        try {
            // Capture Display 0's current top visible task before moving anything
            Object prevTopToken = null;
            int prevTopTaskId = -1;
            List<?> mainTasks = (List<?>) mGetTasks.invoke(mAtm, 10, false, false, 0);
            if (mainTasks != null) {
                for (int i = 0; i < mainTasks.size(); i++) {
                    Object t = mainTasks.get(i);
                    if (intField(t, "displayId", -1) != 0) continue;
                    if (Boolean.TRUE.equals(field(t, "isVisible"))) {
                        prevTopToken = field(t, "token");
                        prevTopTaskId = intField(t, "taskId", -1);
                        break;
                    }
                }
            }

            List<?> vdTasks = (List<?>) mGetTasks.invoke(mAtm, 20, false, false, vdId);
            if (vdTasks == null || vdTasks.isEmpty()) return;

            List<Object> movedTokens = new ArrayList<Object>();
            for (int i = 0; i < vdTasks.size(); i++) {
                Object t = vdTasks.get(i);
                if (intField(t, "displayId", -1) != vdId) continue;
                int tid = intField(t, "taskId", -1);
                Object tok = field(t, "token");
                if (tid > 0) {
                    mMoveRootTaskToDisplay.invoke(mAtm, tid, 0);
                    if (tok != null) movedTokens.add(tok);
                }
            }

            if (!movedTokens.isEmpty() && mWindowOrganizer != null
                    && mWctClass != null && mWctReorder != null && mApplyTransaction != null) {
                Object wct = mWctClass.getDeclaredConstructor().newInstance();
                for (int i = 0; i < movedTokens.size(); i++) {
                    mWctReorder.invoke(wct, movedTokens.get(i), Boolean.FALSE);
                }
                if (prevTopToken != null) {
                    mWctReorder.invoke(wct, prevTopToken, Boolean.TRUE);
                }
                mApplyTransaction.invoke(mWindowOrganizer, wct);
                Log.i(TAG, "vd-sent-to-bg count=" + movedTokens.size() + " prevTop=" + prevTopTaskId);
            }
            if (prevTopTaskId > 0) {
                focusTaskOnMainDisplay(prevTopTaskId);
            }
        } catch (Throwable e) {
            Log.w(TAG, "sendDisplayTasksToBackground failed: " + e);
        }
    }

    int moveTasksToMainDisplay(int vdId) {
        int lastMoved = -1;
        if (vdId <= 0) return lastMoved;
        try {
            List<?> tasks = (List<?>) mGetTasks.invoke(mAtm, 20, false, false, vdId);
            if (tasks == null) return lastMoved;
            for (int i = 0; i < tasks.size(); i++) {
                Object t = tasks.get(i);
                if (intField(t, "displayId", -1) != vdId) continue;
                int tid = intField(t, "taskId", -1);
                if (tid > 0) {
                    mMoveRootTaskToDisplay.invoke(mAtm, tid, 0);
                    lastMoved = tid;
                }
            }
            if (lastMoved > 0) {
                focusTaskOnMainDisplay(lastMoved);
            }
        } catch (Throwable e) {
            Log.w(TAG, "moveTasksToMainDisplay failed: " + e);
        }
        return lastMoved;
    }

    void focusTaskOnMainDisplay(int taskId) {
        try {
            if (mSetFocusedRootTask != null && taskId > 0) {
                mSetFocusedRootTask.invoke(mAtm, taskId);
            }
            if (mFocusTopTask != null) {
                mFocusTopTask.invoke(mAtm, 0);
            }
        } catch (Throwable e) {
            Log.w(TAG, "focusTaskOnMainDisplay failed: " + e);
        }
    }

    void scheduleFastFocus(int taskId, long delayMs) {
        mHandler.postDelayed(new VdFastFocus(this, taskId), delayMs);
    }

    void scheduleDelayedRelease(int taskId, android.hardware.display.VirtualDisplay vd,
                                android.view.Surface dummySurface,
                                android.graphics.SurfaceTexture dummySt, long delayMs) {
        mHandler.postDelayed(new VdDelayedRelease(this, taskId, vd, dummySurface, dummySt), delayMs);
    }

    void schedulePostFocus(int taskId, long delayMs) {
        mHandler.postDelayed(new VdPostFocus(this, taskId), delayMs);
    }

    void refocusTaskOnMainDisplay(int taskId) {
        try {
            if (mStartFromRecents != null && taskId > 0) {
                mStartFromRecents.invoke(mAtm, taskId, (Object) null);
            }
        } catch (Throwable ignored) { }
        focusTaskOnMainDisplay(taskId);
        Log.i(TAG, "vd-post-focus taskId=" + taskId);
    }

    void removeTasksOnDisplay(int vdId) {
        if (vdId <= 0) return;
        try {
            List<?> tasks = (List<?>) mGetTasks.invoke(mAtm, 20, false, false, vdId);
            if (tasks == null) return;
            for (int i = 0; i < tasks.size(); i++) {
                Object t = tasks.get(i);
                if (intField(t, "displayId", -1) != vdId) continue;
                int tid = intField(t, "taskId", -1);
                if (tid > 0) {
                    mRemoveTask.invoke(mAtm, tid);
                }
            }
        } catch (Throwable e) {
            Log.w(TAG, "removeTasksOnDisplay failed: " + e);
        }
    }

    void onWindowClosed(VdWindow win) {
        clearBackFocusIfMatches(win.displayId());
        mWindows.remove(win);
        if (mWindows.isEmpty()) {
            mActiveBackVdId = 0;
            mWatching = false;
            mHandler.removeCallbacks(this);
        }
    }

    int allocBubbleY(int base) {
        int step = dp(60);
        int h = mCtx.getResources().getDisplayMetrics().heightPixels;
        int y = Math.max(dp(120), Math.min(h - dp(150), base));
        int triggerY = mTrigger == null ? -9999 : mTrigger.y();
        for (int i = 0; i < 8; i++) {
            boolean clash = Math.abs(triggerY - y) < dp(72);
            if (!clash) {
                for (int j = 0; j < mWindows.size(); j++) {
                    int by = mWindows.get(j).bubbleY();
                    if (by > 0 && Math.abs(by - y) < dp(56)) {
                        clash = true;
                        break;
                    }
                }
            }
            if (!clash) return y;
            y += step;
            if (y > h - dp(150)) y = dp(120) + (i % 5) * step;
        }
        return y;
    }

    private void enforceWindowLimit() {
        while (mWindows.size() >= MAX_WINDOWS) {
            VdWindow oldest = mWindows.get(0);
            oldest.destroy(true);
        }
    }

    // --------------------------------------------------- lightweight empty-VD watcher

    private void ensureWatcher() {
        if (mWatching) return;
        mWatching = true;
        mHandler.postDelayed(this, WATCH_MS);
    }

    @Override
    public void run() {
        if (mWindows.isEmpty()) {
            mWatching = false;
            return;
        }
        try {
            List<VdWindow> copy = new ArrayList<VdWindow>(mWindows);
            for (int i = 0; i < copy.size(); i++) {
                VdWindow w = copy.get(i);
                if (w.isClosed() || w.displayId() <= 0) continue;
                List<?> tasks = (List<?>) mGetTasks.invoke(mAtm, 10, false, false, w.displayId());
                int count = 0;
                if (tasks != null) {
                    for (int j = 0; j < tasks.size(); j++) {
                        if (intField(tasks.get(j), "displayId", -1) == w.displayId()) count++;
                    }
                }
                if (count == 0) {
                    Log.i(TAG, "auto-close empty displayId=" + w.displayId() + " pkg=" + w.pkg());
                    w.destroy(false);
                }
            }
        } catch (Throwable e) {
            Log.w(TAG, "watcher failed: " + e);
        }
        if (!mWindows.isEmpty()) {
            mHandler.postDelayed(this, WATCH_MS);
        } else {
            mWatching = false;
        }
    }

    // ------------------------------------------------------------- helpers

    private boolean isHome(Object task) {
        try {
            if (mHomePkg == null) {
                Intent home = new Intent(Intent.ACTION_MAIN);
                home.addCategory(Intent.CATEGORY_HOME);
                ResolveInfo ri = mCtx.getPackageManager().resolveActivity(home, 0);
                mHomePkg = ri == null || ri.activityInfo == null ? "" : ri.activityInfo.packageName;
            }
            ComponentName top = (ComponentName) field(task, "topActivity");
            return top != null && mHomePkg.equals(top.getPackageName());
        } catch (Throwable e) {
            return false;
        }
    }

    private static int displayFlag(String name, int fallback) {
        try {
            Field f = DisplayManager.class.getDeclaredField(name);
            f.setAccessible(true);
            return f.getInt(null);
        } catch (Throwable e) {
            return fallback;
        }
    }

    private Object field(Object o, String name) throws Exception {
        if (o == null) return null;
        Class<?> c = o.getClass();
        while (c != null && c != Object.class) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private int intField(Object o, String name, int def) {
        try {
            Object v = field(o, name);
            return v instanceof Integer ? (Integer) v : def;
        } catch (Throwable e) {
            return def;
        }
    }

    private int dp(int v) {
        return Math.round(mCtx.getResources().getDisplayMetrics().density * v);
    }
}
