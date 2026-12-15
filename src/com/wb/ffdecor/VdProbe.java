package com.wb.ffdecor;

import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.graphics.SurfaceTexture;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Phase 0 live capability probe for the VirtualDisplay floating window route on
 * Pixel 8 / Android 16 (API 36) inside com.android.systemui.
 *
 * Tests:
 *   1. DisplayManager.createVirtualDisplay with TRUSTED / OWN_CONTENT_ONLY / SUPPORTS_TOUCH (+ SECURE)
 *   2. IWindowManager.setDisplayImePolicy(vdId, DISPLAY_IME_POLICY_FALLBACK_DISPLAY)
 *   3. InputManager / InputManagerGlobal injectInputEvent with setDisplayId(vdId)
 *   4. IActivityTaskManager moveRootTaskToDisplay / focusTopTask availability
 *   5. WindowOrganizer / WindowContainerTransaction availability
 *   6. Optional on-demand app launch + moveRootTaskToDisplay round-trip via broadcast:
 *      adb shell am broadcast -a com.wb.ffdecor.DUMP --es vd_test <pkg>
 */
public final class VdProbe {

    private static final String TAG = "FFDECOR";

    private VdProbe() { }

    public static void runAll(Context ctx) {
        Log.i(TAG, "=== VD_PROBE START ===");
        probeDisplayFlags();
        probeWindowOrganizer();

        DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
        if (dm == null) {
            Log.w(TAG, "VD_PROBE: DisplayManager is null");
            return;
        }

        int baseFlags = flag("VIRTUAL_DISPLAY_FLAG_PUBLIC", 1)
                | flag("VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY", 8)
                | flag("VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH", 64)
                | flag("VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL", 256)
                | flag("VIRTUAL_DISPLAY_FLAG_TRUSTED", 1024)
                | flag("VIRTUAL_DISPLAY_FLAG_OWN_FOCUS", 16384);

        // Probe optional flags individually so we know exactly which ones SystemUI allows
        testFlagCombo(dm, "TRUSTED+OWN_FOCUS", baseFlags);
        testFlagCombo(dm, "TRUSTED+OWN_GROUP", baseFlags | flag("VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP", 2048));
        testFlagCombo(dm, "TRUSTED+ROTATE", baseFlags | flag("VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT", 128));
        testFlagCombo(dm, "TRUSTED+NO_STEAL_FOCUS", baseFlags | flag("VIRTUAL_DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED", 65536));

        SurfaceTexture st = null;
        Surface surface = null;
        VirtualDisplay vd = null;
        try {
            st = new SurfaceTexture(0);
            st.setDefaultBufferSize(540, 1200);
            surface = new Surface(st);

            vd = dm.createVirtualDisplay("ffdecor-probe", 540, 1200, 210, surface, baseFlags);
            if (vd == null || vd.getDisplay() == null) {
                Log.w(TAG, "VD_PROBE: createVirtualDisplay(TRUSTED) returned null");
            } else {
                int vdId = vd.getDisplay().getDisplayId();
                Log.i(TAG, "VD_PROBE: createVirtualDisplay(TRUSTED) OK displayId=" + vdId
                        + " flags=0x" + Integer.toHexString(baseFlags));
                probeImePolicy(vdId);
                probeInputInject(ctx, vdId);
            }
        } catch (Throwable e) {
            Log.e(TAG, "VD_PROBE: createVirtualDisplay(TRUSTED) FAILED: " + e, e);
        } finally {
            if (vd != null) {
                try { vd.release(); } catch (Throwable ignored) { }
            }
            if (surface != null) {
                try { surface.release(); } catch (Throwable ignored) { }
            }
            if (st != null) {
                try { st.release(); } catch (Throwable ignored) { }
            }
        }

        probeAtmExtra();
        Log.i(TAG, "=== VD_PROBE END ===");
    }

    private static void testFlagCombo(DisplayManager dm, String label, int flags) {
        SurfaceTexture st = null;
        Surface surface = null;
        VirtualDisplay vd = null;
        try {
            st = new SurfaceTexture(0);
            st.setDefaultBufferSize(200, 200);
            surface = new Surface(st);
            vd = dm.createVirtualDisplay("ffdecor-f-" + label, 200, 200, 160, surface, flags);
            int id = (vd != null && vd.getDisplay() != null) ? vd.getDisplay().getDisplayId() : -1;
            Log.i(TAG, "VD_PROBE combo [" + label + "] OK displayId=" + id);
        } catch (Throwable e) {
            Log.w(TAG, "VD_PROBE combo [" + label + "] FAILED: " + e.getMessage());
        } finally {
            if (vd != null) try { vd.release(); } catch (Throwable ignored) { }
            if (surface != null) try { surface.release(); } catch (Throwable ignored) { }
            if (st != null) try { st.release(); } catch (Throwable ignored) { }
        }
    }

    /**
     * Live round-trip test: create VirtualDisplay, launch pkg onto it, verify task appears
     * on that displayId, then clean up.
     */
    public static void runLaunchTest(Context ctx, String pkg) {
        Log.i(TAG, "=== VD_LAUNCH_TEST pkg=" + pkg + " ===");
        DisplayManager dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
        if (dm == null) return;
        int flags = flag("VIRTUAL_DISPLAY_FLAG_PUBLIC", 1)
                | flag("VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY", 8)
                | flag("VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH", 64)
                | flag("VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL", 256)
                | flag("VIRTUAL_DISPLAY_FLAG_TRUSTED", 1024)
                | flag("VIRTUAL_DISPLAY_FLAG_OWN_FOCUS", 16384);
        SurfaceTexture st = null;
        Surface surface = null;
        VirtualDisplay vd = null;
        try {
            st = new SurfaceTexture(0);
            st.setDefaultBufferSize(1080, 2400);
            surface = new Surface(st);
            vd = dm.createVirtualDisplay("ffdecor-launch", 1080, 2400, 420, surface, flags);
            int vdId = vd.getDisplay().getDisplayId();
            Log.i(TAG, "VD_LAUNCH_TEST: created vdId=" + vdId);

            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) {
                Log.w(TAG, "VD_LAUNCH_TEST: no launch intent for " + pkg);
                return;
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ActivityOptions opts = ActivityOptions.makeBasic();
            opts.setLaunchDisplayId(vdId);
            ctx.startActivity(i, opts.toBundle());
            Log.i(TAG, "VD_LAUNCH_TEST: startActivity issued on displayId=" + vdId);

            Thread.sleep(1500);

            Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            Method getTasks = atm.getClass().getMethod("getTasks",
                    int.class, boolean.class, boolean.class, int.class);
            java.util.List<?> tasks = (java.util.List<?>) getTasks.invoke(atm, 50, false, false, vdId);
            Log.i(TAG, "VD_LAUNCH_TEST: tasks on vdId=" + vdId + " count="
                    + (tasks == null ? -1 : tasks.size()));
            int foundTaskId = -1;
            if (tasks != null) {
                for (Object t : tasks) {
                    int tid = intField(t, "taskId");
                    int did = intField(t, "displayId");
                    Object top = field(t, "topActivity");
                    Log.i(TAG, "  VD_TASK id=" + tid + " displayId=" + did + " top=" + top);
                    if (did == vdId && foundTaskId < 0) foundTaskId = tid;
                }
            }
            if (foundTaskId > 0) {
                Method move = atm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class);
                move.invoke(atm, foundTaskId, 0);
                Log.i(TAG, "VD_LAUNCH_TEST: moveRootTaskToDisplay(" + foundTaskId + ", 0) OK");
                Thread.sleep(500);
                Method remove = atm.getClass().getMethod("removeTask", int.class);
                remove.invoke(atm, foundTaskId);
                Log.i(TAG, "VD_LAUNCH_TEST: cleaned up task " + foundTaskId);
            }
        } catch (Throwable e) {
            Log.e(TAG, "VD_LAUNCH_TEST FAILED: " + e, e);
        } finally {
            if (vd != null) {
                try { vd.release(); } catch (Throwable ignored) { }
            }
            if (surface != null) {
                try { surface.release(); } catch (Throwable ignored) { }
            }
            if (st != null) {
                try { st.release(); } catch (Throwable ignored) { }
            }
        }
        Log.i(TAG, "=== VD_LAUNCH_TEST END ===");
    }

    private static void probeDisplayFlags() {
        String[] names = {
                "VIRTUAL_DISPLAY_FLAG_PUBLIC",
                "VIRTUAL_DISPLAY_FLAG_SECURE",
                "VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY",
                "VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH",
                "VIRTUAL_DISPLAY_FLAG_ROTATES_WITH_CONTENT",
                "VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL",
                "VIRTUAL_DISPLAY_FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS",
                "VIRTUAL_DISPLAY_FLAG_TRUSTED",
                "VIRTUAL_DISPLAY_FLAG_OWN_DISPLAY_GROUP",
                "VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED",
                "VIRTUAL_DISPLAY_FLAG_TOUCH_FEEDBACK_DISABLED",
                "VIRTUAL_DISPLAY_FLAG_OWN_FOCUS",
                "VIRTUAL_DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED"
        };
        StringBuilder sb = new StringBuilder("VD_PROBE flags:");
        for (String n : names) {
            try {
                Field f = DisplayManager.class.getDeclaredField(n);
                f.setAccessible(true);
                sb.append(' ').append(n.replace("VIRTUAL_DISPLAY_FLAG_", ""))
                        .append("=0x").append(Integer.toHexString(f.getInt(null)));
            } catch (Throwable e) {
                sb.append(' ').append(n.replace("VIRTUAL_DISPLAY_FLAG_", "")).append("=MISSING");
            }
        }
        Log.i(TAG, sb.toString());
    }

    private static void probeImePolicy(int vdId) {
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Object iwm = wmg.getMethod("getWindowManagerService").invoke(null);
            Method setPolicy = iwm.getClass().getMethod("setDisplayImePolicy", int.class, int.class);
            Method getPolicy = iwm.getClass().getMethod("getDisplayImePolicy", int.class);
            Object before = getPolicy.invoke(iwm, vdId);
            setPolicy.invoke(iwm, vdId, 1); // DISPLAY_IME_POLICY_FALLBACK_DISPLAY
            Object after = getPolicy.invoke(iwm, vdId);
            Log.i(TAG, "VD_PROBE: setDisplayImePolicy OK before=" + before + " after=" + after);
        } catch (Throwable e) {
            Log.w(TAG, "VD_PROBE: setDisplayImePolicy FAILED: " + e);
        }
    }

    private static void probeInputInject(Context ctx, int vdId) {
        try {
            Object injector = null;
            Method injectMethod = null;
            try {
                Class<?> img = Class.forName("android.hardware.input.InputManagerGlobal");
                injector = img.getMethod("getInstance").invoke(null);
                injectMethod = injector.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
                Log.i(TAG, "VD_PROBE: using InputManagerGlobal.injectInputEvent");
            } catch (Throwable e1) {
                injector = ctx.getSystemService(Context.INPUT_SERVICE);
                injectMethod = injector.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
                Log.i(TAG, "VD_PROBE: using InputManager.injectInputEvent");
            }

            Method setDisplayId = InputEvent.class.getMethod("setDisplayId", int.class);
            long now = SystemClock.uptimeMillis();
            MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 50f, 50f, 0);
            MotionEvent up = MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_UP, 50f, 50f, 0);
            setDisplayId.invoke(down, vdId);
            setDisplayId.invoke(up, vdId);
            Object r1 = injectMethod.invoke(injector, down, 0);
            Object r2 = injectMethod.invoke(injector, up, 0);
            down.recycle();
            up.recycle();

            KeyEvent kDown = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0);
            KeyEvent kUp = new KeyEvent(now, now + 10, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0);
            setDisplayId.invoke(kDown, vdId);
            setDisplayId.invoke(kUp, vdId);
            Object r3 = injectMethod.invoke(injector, kDown, 0);
            Object r4 = injectMethod.invoke(injector, kUp, 0);

            Log.i(TAG, "VD_PROBE: injectInputEvent OK touch=(" + r1 + "," + r2
                    + ") back=(" + r3 + "," + r4 + ")");
        } catch (Throwable e) {
            Log.e(TAG, "VD_PROBE: injectInputEvent FAILED: " + e, e);
        }
    }

    private static void probeAtmExtra() {
        try {
            Object atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
            StringBuilder sb = new StringBuilder("VD_PROBE ATM:");
            String[] want = {"moveRootTaskToDisplay", "focusTopTask", "setFocusedRootTask",
                    "moveTaskToFront", "removeTask", "getAllRootTaskInfosOnDisplay"};
            for (String w : want) {
                boolean found = false;
                for (Method m : atm.getClass().getMethods()) {
                    if (m.getName().equals(w)) {
                        found = true;
                        sb.append(' ').append(w).append('(').append(m.getParameterTypes().length).append(')');
                    }
                }
                if (!found) sb.append(' ').append(w).append("=NO");
            }
            Log.i(TAG, sb.toString());
        } catch (Throwable e) {
            Log.w(TAG, "VD_PROBE ATM probe failed: " + e);
        }
    }

    private static void probeWindowOrganizer() {
        try {
            Class<?> wo = Class.forName("android.window.WindowOrganizer");
            Class<?> wct = Class.forName("android.window.WindowContainerTransaction");
            Class<?> token = Class.forName("android.window.WindowContainerToken");
            Method reorder = wct.getMethod("reorder", token, boolean.class);
            Method apply = wo.getMethod("applyTransaction", wct);
            Log.i(TAG, "VD_PROBE: WindowOrganizer OK apply=" + apply.getName()
                    + " reorder=" + reorder.getName());
        } catch (Throwable e) {
            Log.w(TAG, "VD_PROBE: WindowOrganizer check failed: " + e);
        }
    }

    private static int flag(String name, int fallback) {
        try {
            Field f = DisplayManager.class.getDeclaredField(name);
            f.setAccessible(true);
            return f.getInt(null);
        } catch (Throwable e) {
            return fallback;
        }
    }

    private static Object field(Object o, String name) throws Exception {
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

    private static int intField(Object o, String name) {
        try {
            Object v = field(o, name);
            return v instanceof Integer ? (Integer) v : -1;
        } catch (Throwable e) {
            return -1;
        }
    }
}
