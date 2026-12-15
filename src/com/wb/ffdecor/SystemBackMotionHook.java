package com.wb.ffdecor;

import de.robv.android.xposed.XC_MethodHook;

/** Suppresses Display 0 predictive back motion while a floating window owns back focus. */
final class SystemBackMotionHook extends XC_MethodHook {

    @Override
    protected void beforeHookedMethod(MethodHookParam param) {
        try {
            VdManager mgr = VdManager.instance();
            if (mgr != null) {
                mgr.noteEdgeBackMotion();
                if (mgr.shouldInterceptSystemBack()) {
                    param.setResult(null);
                }
            }
        } catch (Throwable ignored) { }
    }
}
