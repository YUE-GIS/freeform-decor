package com.wb.ffdecor;

import android.content.pm.ActivityInfo;
import android.os.SystemClock;
import android.util.Log;

import de.robv.android.xposed.XC_MethodHook;

/**
 * Suppresses Activity destruction/recreation when moving a running task between
 * Display 0 and a "ffdecor-vd-*" VirtualDisplay (e.g., rewarded ads, videos, games).
 */
final class RelaunchGuardHook extends XC_MethodHook {

    private static final long RETURN_WINDOW_MS = 4000L;

    private static final int MASK_SUPPRESS =
            ActivityInfo.CONFIG_TOUCHSCREEN
                    | ActivityInfo.CONFIG_KEYBOARD
                    | ActivityInfo.CONFIG_KEYBOARD_HIDDEN
                    | ActivityInfo.CONFIG_NAVIGATION
                    | ActivityInfo.CONFIG_SCREEN_LAYOUT
                    | ActivityInfo.CONFIG_SCREEN_SIZE
                    | ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE
                    | ActivityInfo.CONFIG_DENSITY
                    | ActivityInfo.CONFIG_COLOR_MODE;

    @Override
    protected void beforeHookedMethod(MethodHookParam param) {
        try {
            if (param.args == null || param.args.length == 0
                    || !(param.args[0] instanceof Integer)) {
                return;
            }
            Object ar = param.thisObject;
            Object dc = SystemServerHook.callNoArg(ar, "getDisplayContent");
            if (dc == null) dc = SystemServerHook.getField(ar, "mDisplayContent");

            int taskId = getTaskId(ar);
            long now = SystemClock.uptimeMillis();
            boolean onOurVd = SystemServerHook.isOurVirtualDisplay(dc);

            if (onOurVd) {
                if (taskId > 0) {
                    if (SystemServerHook.sActiveVdTasks.size() > 64) {
                        SystemServerHook.sActiveVdTasks.clear();
                    }
                    SystemServerHook.sActiveVdTasks.put(taskId, Boolean.TRUE);
                    SystemServerHook.sReturningVdTasks.remove(taskId);
                }
            } else {
                if (taskId <= 0) return;
                if (SystemServerHook.sActiveVdTasks.remove(taskId) != null) {
                    // First config check after returning from VD -> Display 0
                    SystemServerHook.sReturningVdTasks.put(taskId, now);
                } else {
                    Long retAt = SystemServerHook.sReturningVdTasks.get(taskId);
                    if (retAt == null || (now - retAt) > RETURN_WINDOW_MS) {
                        if (retAt != null) SystemServerHook.sReturningVdTasks.remove(taskId);
                        return;
                    }
                }
            }

            int orig = ((Integer) param.args[0]).intValue();
            int filtered = orig & ~MASK_SUPPRESS;
            if (filtered != orig) {
                param.args[0] = Integer.valueOf(filtered);
                if (filtered == 0) {
                    param.setResult(Boolean.FALSE);
                }
                Log.i(SystemServerHook.TAG, "suppress relaunch taskId=" + taskId
                        + " onVd=" + onOurVd
                        + " changes=0x" + Integer.toHexString(orig)
                        + " -> 0x" + Integer.toHexString(filtered));
            }
        } catch (Throwable ignored) { }
    }

    private static int getTaskId(Object ar) {
        Object task = SystemServerHook.callNoArg(ar, "getTask");
        if (task == null) task = SystemServerHook.getField(ar, "task");
        if (task == null) return -1;
        Object id = SystemServerHook.getField(task, "mTaskId");
        return id instanceof Integer ? ((Integer) id).intValue() : -1;
    }
}
