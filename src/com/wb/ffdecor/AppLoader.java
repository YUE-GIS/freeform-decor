package com.wb.ffdecor;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/** Loads the launchable app list off the main thread, then fills the picker. */
public class AppLoader implements Runnable {

    private final Context mCtx;
    private final PickerOverlay mPicker;
    private final Handler mMain;

    public AppLoader(Context ctx, PickerOverlay picker, Handler main) {
        mCtx = ctx;
        mPicker = picker;
        mMain = main;
    }

    @Override
    public void run() {
        try {
            PackageManager pm = mCtx.getPackageManager();
            Intent probe = new Intent(Intent.ACTION_MAIN);
            probe.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> ris = pm.queryIntentActivities(probe, 0);

            List<AppEntry> out = new ArrayList<AppEntry>();
            for (int i = 0; i < ris.size(); i++) {
                ResolveInfo ri = ris.get(i);
                if (ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(mCtx.getPackageName())) continue;
                boolean dup = false;
                for (int j = 0; j < out.size(); j++) {
                    if (out.get(j).pkg.equals(pkg)) {
                        dup = true;
                        break;
                    }
                }
                if (dup) continue;
                String label;
                Drawable icon;
                try {
                    label = String.valueOf(ri.loadLabel(pm));
                    icon = ri.loadIcon(pm);
                } catch (Throwable e) {
                    label = pkg;
                    icon = null;
                }
                out.add(new AppEntry(label, pkg, icon));
            }
            sortByLabel(out);
            Log.i(TAG, "apps=" + out.size());
            mMain.post(new ApplyItems(mPicker, out));
        } catch (Throwable e) {
            Log.w(TAG, "AppLoader failed: " + e);
        }
    }

    private static final String TAG = "FFDECOR";

    /** Insertion sort to avoid shipping a Comparator class. */
    private void sortByLabel(List<AppEntry> list) {
        for (int i = 1; i < list.size(); i++) {
            AppEntry key = list.get(i);
            int j = i - 1;
            while (j >= 0 && list.get(j).label.compareToIgnoreCase(key.label) > 0) {
                list.set(j + 1, list.get(j));
                j--;
            }
            list.set(j + 1, key);
        }
    }
}
