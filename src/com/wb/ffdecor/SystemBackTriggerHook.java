package com.wb.ffdecor;

import de.robv.android.xposed.XC_MethodHook;

/** Intercepts EdgeBackGestureHandler BackCallback.triggerBack() when a floating window owns back focus. */
final class SystemBackTriggerHook extends XC_MethodHook {

    @Override
    protected void beforeHookedMethod(MethodHookParam param) {
        try {
            VdManager mgr = VdManager.instance();
            if (mgr != null && mgr.interceptSystemBack()) {
                param.setResult(null);
            }
        } catch (Throwable ignored) { }
    }
}
