package com.wb.ffdecor;

import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Minimal, surgical system_server patch scoped exclusively to our own
 * "ffdecor-vd-*" VirtualDisplays so moving a running app (rewarded ads, videos,
 * games, forms) between Display 0 and a floating window never destroys and
 * recreates the Activity:
 *
 *   1. DisplayConfigHook: aligns touchscreen / colorMode / screenLayout-long
 *      of ffdecor-vd-* displays with Display 0.
 *   2. RelaunchGuardHook: suppresses geometry/hardware config relaunch during
 *      cross-display migration to/from ffdecor-vd-* displays.
 *
 * Every hook call is strictly guarded by try/catch and no-ops immediately for
 * all non-ffdecor displays/tasks.
 */
public final class SystemServerHook {

    static final String TAG = "FFDECOR_SYS";
    static final String VD_PREFIX = "ffdecor-vd-";

    /** Tasks currently residing on a ffdecor-vd-* display (no timeout while on VD). */
    static final ConcurrentHashMap<Integer, Boolean> sActiveVdTasks =
            new ConcurrentHashMap<Integer, Boolean>();
    /** Tasks currently returning from a ffdecor-vd-* display back to Display 0. */
    static final ConcurrentHashMap<Integer, Long> sReturningVdTasks =
            new ConcurrentHashMap<Integer, Long>();

    private static boolean sInstalled;

    private SystemServerHook() { }

    public static synchronized void install(ClassLoader cl) {
        if (sInstalled) return;
        sInstalled = true;
        try {
            Class<?> dcCls = Class.forName("com.android.server.wm.DisplayContent", false, cl);
            Set<XC_MethodHook.Unhook> dcHooks = XposedBridge.hookAllMethods(
                    dcCls, "computeScreenConfiguration", new DisplayConfigHook());
            Log.i(TAG, "hooked DisplayContent.computeScreenConfiguration count="
                    + (dcHooks == null ? 0 : dcHooks.size()));
        } catch (Throwable e) {
            Log.e(TAG, "hook DisplayContent failed: " + e, e);
        }

        try {
            Class<?> arCls = Class.forName("com.android.server.wm.ActivityRecord", false, cl);
            Set<XC_MethodHook.Unhook> arHooks = XposedBridge.hookAllMethods(
                    arCls, "shouldRelaunchLocked", new RelaunchGuardHook());
            Log.i(TAG, "hooked ActivityRecord.shouldRelaunchLocked count="
                    + (arHooks == null ? 0 : arHooks.size()));
        } catch (Throwable e) {
            Log.e(TAG, "hook ActivityRecord failed: " + e, e);
        }
    }

    static boolean isOurVirtualDisplay(Object displayContent) {
        if (displayContent == null) return false;
        try {
            Object info = getField(displayContent, "mDisplayInfo");
            if (info == null) return false;
            Object name = getField(info, "name");
            return name instanceof String && ((String) name).startsWith(VD_PREFIX);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static Object getField(Object obj, String name) {
        if (obj == null) return null;
        Class<?> c = obj.getClass();
        while (c != null && c != Object.class) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            } catch (Throwable e) {
                return null;
            }
        }
        return null;
    }

    static Object callNoArg(Object obj, String name) {
        if (obj == null) return null;
        Class<?> c = obj.getClass();
        while (c != null && c != Object.class) {
            try {
                Method m = c.getDeclaredMethod(name);
                m.setAccessible(true);
                return m.invoke(obj);
            } catch (NoSuchMethodException e) {
                c = c.getSuperclass();
            } catch (Throwable e) {
                return null;
            }
        }
        return null;
    }
}
