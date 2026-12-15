package de.robv.android.xposed;

import java.lang.reflect.Member;

/**
 * Compile-time stub matching upstream Xposed API (LSPosed provides the real
 * implementation at runtime). Never packaged into classes.dex.
 */
public class XC_MethodHook {

    protected void beforeHookedMethod(MethodHookParam param) throws Throwable { }

    protected void afterHookedMethod(MethodHookParam param) throws Throwable { }

    public static final class MethodHookParam {
        public Member method;
        public Object thisObject;
        public Object[] args;

        public Object getResult() { return null; }
        public void setResult(Object result) { }
        public Throwable getThrowable() { return null; }
        public boolean hasThrowable() { return false; }
        public void setThrowable(Throwable throwable) { }
    }

    public class Unhook {
        public void unhook() { }
    }
}
