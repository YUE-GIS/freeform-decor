package com.wb.ffdecor;

import android.graphics.drawable.Drawable;

/** One launchable app in the picker list. */
public class AppEntry {

    public final String label;
    public final String pkg;
    public final Drawable icon;

    public AppEntry(String label, String pkg, Drawable icon) {
        this.label = label;
        this.pkg = pkg;
        this.icon = icon;
    }

    @Override
    public String toString() {
        return label;
    }
}
