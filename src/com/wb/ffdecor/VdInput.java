package com.wb.ffdecor;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.lang.reflect.Method;

/**
 * Injects coordinate-mapped multi-touch MotionEvents (including all batched
 * high-frequency historical samples for native fling inertia in Chrome/WebView
 * and RecyclerView) and KeyEvents into a VirtualDisplay via InputManagerGlobal.
 */
public final class VdInput {

    private static final String TAG = "FFDECOR";
    private static final int INJECT_ASYNC = 0;

    private final Object mInjector;
    private final Method mInject;
    private final Method mSetDisplayId;
    private boolean mForceZeroDeviceId;

    // Lightweight per-gesture diagnostics (printed once on ACTION_UP)
    private int mMoveCount;
    private int mHistCount;
    private float mDownY;

    private VdInput(Object injector, Method inject, Method setDisplayId) {
        mInjector = injector;
        mInject = inject;
        mSetDisplayId = setDisplayId;
    }

    public static VdInput create(Context ctx) {
        try {
            Object injector;
            Method inject;
            try {
                Class<?> img = Class.forName("android.hardware.input.InputManagerGlobal");
                injector = img.getMethod("getInstance").invoke(null);
                inject = injector.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
            } catch (Throwable ignored) {
                injector = ctx.getSystemService(Context.INPUT_SERVICE);
                inject = injector.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
            }
            Method setDisplayId = InputEvent.class.getMethod("setDisplayId", int.class);
            return new VdInput(injector, inject, setDisplayId);
        } catch (Throwable e) {
            Log.e(TAG, "VdInput.create failed: " + e, e);
            return null;
        }
    }

    /**
     * Scales a touch MotionEvent (and all of its batched historical samples on
     * ACTION_MOVE) from view coordinates (viewW x viewH) to virtual display
     * coordinates (vdW x vdH) and injects them chronologically into displayId.
     *
     * Note: InputDispatcher::injectInputEvent only reads the latest sample of
     * each injected MotionEvent, so historical samples MUST be replayed as
     * individual chronologically-timestamped ACTION_MOVE injections to preserve
     * full 240Hz velocity curves for Chrome/WebView & Android VelocityTracker.
     */
    public boolean injectTouch(int displayId, MotionEvent src,
                               int viewW, int viewH, int vdW, int vdH) {
        if (displayId <= 0 || viewW <= 0 || viewH <= 0) return false;
        int count = src.getPointerCount();
        if (count <= 0) return false;

        float sx = (float) vdW / (float) viewW;
        float sy = (float) vdH / (float) viewH;
        int action = src.getAction();
        int masked = src.getActionMasked();

        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[count];
        for (int i = 0; i < count; i++) {
            MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
            src.getPointerProperties(i, p);
            p.toolType = MotionEvent.TOOL_TYPE_FINGER;
            props[i] = p;
        }

        if (masked == MotionEvent.ACTION_DOWN) {
            mMoveCount = 0;
            mHistCount = 0;
            mDownY = src.getY(0) * sy;
        }

        // Replay all batched historical samples first on ACTION_MOVE
        if (masked == MotionEvent.ACTION_MOVE) {
            mMoveCount++;
            int histSize = src.getHistorySize();
            if (histSize > 0) {
                mHistCount += histSize;
                for (int h = 0; h < histSize; h++) {
                    MotionEvent.PointerCoords[] hCoords = new MotionEvent.PointerCoords[count];
                    for (int i = 0; i < count; i++) {
                        MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
                        src.getHistoricalPointerCoords(i, h, c);
                        scaleCoords(c, sx, sy, vdW, vdH);
                        hCoords[i] = c;
                    }
                    injectOne(displayId, src, src.getHistoricalEventTime(h),
                            action, count, props, hCoords, sx, sy);
                }
            }
        }

        // Inject the current (latest) sample
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
            src.getPointerCoords(i, c);
            scaleCoords(c, sx, sy, vdW, vdH);
            coords[i] = c;
        }
        boolean ok = injectOne(displayId, src, src.getEventTime(),
                action, count, props, coords, sx, sy);

        if (masked == MotionEvent.ACTION_UP && mMoveCount >= 2) {
            long dt = src.getEventTime() - src.getDownTime();
            float dy = coords[0].y - mDownY;
            Log.i(TAG, "vd-touch displayId=" + displayId
                    + " moves=" + mMoveCount + " hist=" + mHistCount
                    + " dt=" + dt + "ms dy=" + Math.round(dy)
                    + " dev=" + (mForceZeroDeviceId ? 0 : src.getDeviceId())
                    + " ok=" + ok);
        }
        return ok;
    }

    private boolean injectOne(int displayId, MotionEvent src, long eventTime,
                              int action, int count,
                              MotionEvent.PointerProperties[] props,
                              MotionEvent.PointerCoords[] coords,
                              float sx, float sy) {
        int devId = mForceZeroDeviceId ? 0 : src.getDeviceId();
        boolean ok = dispatchObtained(displayId, src, eventTime, action, count,
                props, coords, sx, sy, devId);
        if (!ok && !mForceZeroDeviceId && devId != 0) {
            mForceZeroDeviceId = true;
            ok = dispatchObtained(displayId, src, eventTime, action, count,
                    props, coords, sx, sy, 0);
        }
        return ok;
    }

    private boolean dispatchObtained(int displayId, MotionEvent src, long eventTime,
                                     int action, int count,
                                     MotionEvent.PointerProperties[] props,
                                     MotionEvent.PointerCoords[] coords,
                                     float sx, float sy, int deviceId) {
        float xPrec = src.getXPrecision() > 0f ? src.getXPrecision() * sx : 1f;
        float yPrec = src.getYPrecision() > 0f ? src.getYPrecision() * sy : 1f;
        MotionEvent mapped = MotionEvent.obtain(
                src.getDownTime(),
                eventTime,
                action,
                count,
                props,
                coords,
                src.getMetaState(),
                src.getButtonState(),
                xPrec,
                yPrec,
                deviceId,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0);
        try {
            mSetDisplayId.invoke(mapped, displayId);
            Object r = mInject.invoke(mInjector, mapped, INJECT_ASYNC);
            return Boolean.TRUE.equals(r);
        } catch (Throwable e) {
            Log.w(TAG, "injectTouch failed: " + e);
            return false;
        } finally {
            mapped.recycle();
        }
    }

    private static void scaleCoords(MotionEvent.PointerCoords c,
                                    float sx, float sy, int vdW, int vdH) {
        c.x = clamp(c.x * sx, 0f, vdW - 1f);
        c.y = clamp(c.y * sy, 0f, vdH - 1f);
        c.touchMajor *= sx;
        c.touchMinor *= sy;
        c.toolMajor *= sx;
        c.toolMinor *= sy;
        if (c.pressure <= 0f) c.pressure = 1f;
        if (c.size <= 0f) c.size = 1f;
    }

    /** Sends KEYCODE_BACK (down + up) to the given VirtualDisplay. */
    public void injectBack(int displayId) {
        if (displayId <= 0) return;
        long now = SystemClock.uptimeMillis();
        KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK,
                0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD);
        KeyEvent up = new KeyEvent(now, now + 15, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK,
                0, 0, -1, 0, 0, InputDevice.SOURCE_KEYBOARD);
        try {
            mSetDisplayId.invoke(down, displayId);
            mSetDisplayId.invoke(up, displayId);
            mInject.invoke(mInjector, down, INJECT_ASYNC);
            mInject.invoke(mInjector, up, INJECT_ASYNC);
        } catch (Throwable e) {
            Log.w(TAG, "injectBack failed: " + e);
        }
    }

    private static float clamp(float v, float lo, float hi) {
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }
}
