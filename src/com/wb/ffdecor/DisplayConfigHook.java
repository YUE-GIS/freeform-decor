package com.wb.ffdecor;

import android.content.res.Configuration;

import de.robv.android.xposed.XC_MethodHook;

/**
 * Aligns touchscreen, colorMode, keyboard, navigation, and screenLayout-long on
 * our "ffdecor-vd-*" VirtualDisplays with the default physical display (Display 0).
 */
final class DisplayConfigHook extends XC_MethodHook {

    @Override
    protected void afterHookedMethod(MethodHookParam param) {
        try {
            Object dc = param.thisObject;
            if (!SystemServerHook.isOurVirtualDisplay(dc)) return;

            Configuration outCfg = findConfig(param.args);
            if (outCfg == null) return;

            Object wms = SystemServerHook.getField(dc, "mWmService");
            Object defDc = SystemServerHook.callNoArg(wms, "getDefaultDisplayContentLocked");
            Object defCfgObj = SystemServerHook.callNoArg(defDc, "getConfiguration");
            if (!(defCfgObj instanceof Configuration)) return;
            Configuration defCfg = (Configuration) defCfgObj;

            outCfg.touchscreen = defCfg.touchscreen;
            outCfg.colorMode = defCfg.colorMode;
            outCfg.keyboard = defCfg.keyboard;
            outCfg.navigation = defCfg.navigation;
            outCfg.screenLayout = (outCfg.screenLayout & ~Configuration.SCREENLAYOUT_LONG_MASK)
                    | (defCfg.screenLayout & Configuration.SCREENLAYOUT_LONG_MASK);
        } catch (Throwable ignored) { }
    }

    private static Configuration findConfig(Object[] args) {
        if (args == null) return null;
        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof Configuration) return (Configuration) args[i];
        }
        return null;
    }
}
