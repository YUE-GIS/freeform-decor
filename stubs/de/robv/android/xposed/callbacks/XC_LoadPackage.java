package de.robv.android.xposed.callbacks;

/** Compile-time stub; the bridge supplies the real instance. */
public class XC_LoadPackage {

    public static class LoadPackageParam {
        public String packageName;
        public String processName;
        public ClassLoader classLoader;
        public Object appInfo;
        public boolean isFirstApplication;
    }
}
