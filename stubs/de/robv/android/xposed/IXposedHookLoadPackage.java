package de.robv.android.xposed;

import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Compile-time stub. The real implementation is provided by LSPosed at runtime.
 * Keep the fully-qualified name and the method signature identical to the
 * upstream Xposed API, otherwise the bridge will not call us.
 */
public interface IXposedHookLoadPackage {
    void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable;
}
