package com.wb.ffdecor;

import android.content.Context;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Phase 0 probe, second pass. Answers what the first run left open:
 *
 *   - where task bounds live now (TaskInfo has no `bounds` field)
 *   - what windowingMode each task reports
 *   - which task-mutating methods IActivityTaskManager / IWindowManager expose
 *
 * Trigger a fresh dump without restarting SystemUI:
 *   adb shell am broadcast -a com.wb.ffdecor.DUMP
 */
public class Probe implements IXposedHookLoadPackage, Runnable {

    public static final String TAG = "FFDECOR";
    public static final String ACTION_DUMP = "com.wb.ffdecor.DUMP";

    private Context mContext;
    private VdManager mVdMgr;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if ("android".equals(lp.packageName)) {
            SystemServerHook.install(lp.classLoader);
            return;
        }
        if (!"com.android.systemui".equals(lp.packageName)) return;
        if (lp.processName != null && !"com.android.systemui".equals(lp.processName)) return;
        Log.i(TAG, "hook entered in " + lp.packageName + " proc=" + lp.processName);
        SystemBackHook.install(lp.classLoader);
        Thread t = new Thread(this, "ffdecor-init");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void run() {
        try {
            if (mContext == null) {
                Context c = waitForContext();
                if (c == null) {
                    Log.w(TAG, "no context");
                    return;
                }
                mContext = c;
                mVdMgr = VdManager.start(c);
                listen();
                Log.i(TAG, "ctx=" + c + " listening on " + ACTION_DUMP);
                return;
            }
            dump();
        } catch (Throwable e) {
            Log.e(TAG, "probe failed", e);
        }
    }

    private void listen() {
        try {
            IntentFilter f = new IntentFilter(ACTION_DUMP);
            DumpReceiver r = new DumpReceiver(this, mVdMgr);
            if (Build.VERSION.SDK_INT >= 33) {
                mContext.registerReceiver(r, f, "android.permission.DUMP", null,
                        Context.RECEIVER_EXPORTED);
            } else {
                mContext.registerReceiver(r, f, "android.permission.DUMP", null);
            }
            Log.i(TAG, "receiver registered (DUMP-protected, sdk=" + Build.VERSION.SDK_INT + ")");
        } catch (Throwable e) {
            Log.w(TAG, "registerReceiver failed: " + e);
        }
    }

    private Context waitForContext() {
        for (int i = 0; i < 120; i++) {
            try {
                Class<?> at = Class.forName("android.app.ActivityThread");
                Object app = at.getMethod("currentApplication").invoke(null);
                if (app instanceof Context) return (Context) app;
            } catch (Throwable ignored) { }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                return null;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- dump

    private void dump() throws Exception {
        Object atm = callStatic("android.app.ActivityTaskManager", "getService");
        if (atm == null) {
            Log.w(TAG, "no atm");
            return;
        }
        List<?> tasks = getTasks(atm);
        Log.i(TAG, "tasks=" + (tasks == null ? "null" : String.valueOf(tasks.size())));
        if (tasks != null) {
            for (Object t : tasks) dumpTask(t);
        }
        listMethods(atm.getClass(), "IActivityTaskManager", "Task");
        probeWm();
        if (mContext != null) {
            VdProbe.runAll(mContext);
        }
    }

    private void dumpTask(Object task) {
        try {
            int id = intField(task, "taskId");
            int mode = taskMode(task);
            Rect bounds = taskBounds(task);
            Object top = field(task, "topActivity");
            Object visible = field(task, "isVisible");
            Object focused = field(task, "isFocused");
            Object token = field(task, "token");
            Log.i(TAG, String.format(
                    "TASK id=%d mode=%d bounds=%s top=%s visible=%s focused=%s token=%s",
                    id, mode, bounds, shortName(top), visible, focused, token));
        } catch (Throwable e) {
            Log.w(TAG, "dumpTask failed: " + e);
        }
    }

    private Rect taskBounds(Object task) {
        try {
            Method m = task.getClass().getMethod("getBounds");
            Object r = m.invoke(task);
            if (r instanceof Rect) return (Rect) r;
        } catch (Throwable ignored) { }
        try {
            Object cfg = field(task, "configuration");
            if (cfg != null) {
                Object wc = field(cfg, "windowConfiguration");
                if (wc != null) {
                    try {
                        Object r = wc.getClass().getMethod("getBounds").invoke(wc);
                        if (r instanceof Rect) return (Rect) r;
                    } catch (Throwable ignored) { }
                    Object r = field(wc, "mBounds");
                    if (r instanceof Rect) return (Rect) r;
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private int taskMode(Object task) {
        try {
            Object v = task.getClass().getMethod("getWindowingMode").invoke(task);
            if (v instanceof Integer) return (Integer) v;
        } catch (Throwable ignored) { }
        try {
            return intField(task, "windowingMode");
        } catch (Throwable ignored) { }
        return -1;
    }

    private void probeWm() {
        try {
            Class<?> iwm = Class.forName("android.view.IWindowManager");
            int total = 0;
            StringBuilder moves = new StringBuilder();
            for (Method m : iwm.getMethods()) {
                total++;
                String n = m.getName().toLowerCase();
                if (n.contains("move") || n.contains("position") || n.contains("drag")
                        || n.contains("resize")) {
                    moves.append(m.getName()).append(' ');
                }
            }
            Log.i(TAG, "IWindowManager methods=" + total + " move/resize=["
                    + moves.toString().trim() + "]");
        } catch (Throwable e) {
            Log.w(TAG, "IWindowManager probe failed: " + e);
        }
    }

    private void listMethods(Class<?> c, String label, String filter) {
        String[] want = {"getTasks", "resizeTask", "removeTask", "setTaskWindowingMode",
                "getTaskBounds", "startActivityFromRecents", "setTaskResizeable",
                "moveTaskToRootTask", "registerTaskStackListener", "unregisterTaskStackListener",
                "moveRootTaskToDisplay", "moveStackToDisplay", "setFocusedRootTask",
                "setFocusedStack", "focusTopTask"};
        for (String name : want) {
            for (Method m : c.getMethods()) {
                if (!m.getName().equals(name)) continue;
                StringBuilder sb = new StringBuilder(label).append('.').append(name).append('(');
                Class<?>[] ps = m.getParameterTypes();
                for (int i = 0; i < ps.length; i++) {
                    if (i > 0) sb.append(',');
                    sb.append(shortType(ps[i]));
                }
                sb.append(") -> ").append(shortType(m.getReturnType()));
                Log.i(TAG, "  " + sb);
            }
        }
    }

    // ------------------------------------------------------------- helpers

    private Object callStatic(String cls, String method) {
        try {
            return Class.forName(cls).getMethod(method).invoke(null);
        } catch (Throwable e) {
            Log.w(TAG, cls + "." + method + " failed: " + e);
            return null;
        }
    }

    private List<?> getTasks(Object atm) {
        Class<?>[][] sigs = {
                {int.class, boolean.class, boolean.class, int.class},
                {int.class, boolean.class, boolean.class},
                {int.class, boolean.class},
                {int.class},
        };
        for (Class<?>[] sig : sigs) {
            try {
                Method m = atm.getClass().getMethod("getTasks", sig);
                Object[] args = new Object[sig.length];
                args[0] = Integer.valueOf(50);
                for (int i = 1; i < sig.length; i++) {
                    args[i] = sig[i] == boolean.class ? Boolean.FALSE : Integer.valueOf(0);
                }
                return (List<?>) m.invoke(atm, args);
            } catch (Throwable ignored) { }
        }
        return null;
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

    private int intField(Object o, String name) throws Exception {
        Object v = field(o, name);
        return v instanceof Integer ? (Integer) v : -1;
    }

    private String shortName(Object component) {
        String s = String.valueOf(component);
        int i = s.indexOf('{');
        int j = s.indexOf('/');
        if (i > 0 && j > i) return s.substring(i + 1, j);
        return s;
    }

    private String shortType(Class<?> c) {
        if (c == null) return "?";
        String n = c.getSimpleName();
        return n.isEmpty() ? c.getName() : n;
    }

    /** Binder token of a WindowContainerToken, if one was handed to us. */
    @SuppressWarnings("unused")
    private IBinder asBinder(Object token) {
        try {
            Object b = token.getClass().getMethod("asBinder").invoke(token);
            return b instanceof IBinder ? (IBinder) b : null;
        } catch (Throwable e) {
            return null;
        }
    }
}
