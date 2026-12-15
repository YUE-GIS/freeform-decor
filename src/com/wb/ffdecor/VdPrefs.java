package com.wb.ffdecor;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Direct-boot safe persistent preferences stored inside SystemUI's device-protected
 * storage so side-trigger placement, preferred window width, pinned favorites, and
 * recent floating apps survive SystemUI restarts and reboots.
 */
public final class VdPrefs {

    private static final String TAG = "FFDECOR";
    private static final String NAME = "ffdecor_prefs";
    private static final String KEY_TRIGGER_RIGHT = "trigger_right";
    private static final String KEY_TRIGGER_Y_RATIO = "trigger_y_ratio";
    private static final String KEY_PORTRAIT_W = "portrait_width_px";
    private static final String KEY_PINNED = "pinned_pkgs";
    private static final String KEY_RECENT = "recent_pkgs";
    private static final String KEY_SENSITIVE = "sensitive_pkgs";
    private static final int MAX_RECENT = 9;

    private final SharedPreferences mSp;
    private List<String> mSensitiveCache;

    public VdPrefs(Context ctx) {
        SharedPreferences sp = null;
        try {
            Context dpCtx = ctx.createDeviceProtectedStorageContext();
            if (dpCtx != null) {
                sp = dpCtx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
            }
        } catch (Throwable e) {
            Log.w(TAG, "VdPrefs device-protected storage fallback: " + e);
        }
        if (sp == null) {
            try {
                sp = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
            } catch (Throwable e) {
                Log.w(TAG, "VdPrefs fallback failed: " + e);
            }
        }
        mSp = sp;
        mSensitiveCache = readList(KEY_SENSITIVE);
    }

    public boolean isTriggerOnRight() {
        return mSp == null || mSp.getBoolean(KEY_TRIGGER_RIGHT, true);
    }

    public float triggerYRatio() {
        if (mSp == null) return 0.36f;
        float r = mSp.getFloat(KEY_TRIGGER_Y_RATIO, 0.36f);
        if (Float.isNaN(r) || r < 0.05f || r > 0.90f) return 0.36f;
        return r;
    }

    public void saveTriggerPos(boolean onRight, float yRatio) {
        if (mSp == null) return;
        float clamped = Math.max(0.05f, Math.min(0.90f, yRatio));
        mSp.edit()
                .putBoolean(KEY_TRIGGER_RIGHT, onRight)
                .putFloat(KEY_TRIGGER_Y_RATIO, clamped)
                .apply();
    }

    public int portraitWidthPx() {
        return mSp == null ? 0 : mSp.getInt(KEY_PORTRAIT_W, 0);
    }

    public void savePortraitWidthPx(int w) {
        if (mSp == null || w <= 0) return;
        mSp.edit().putInt(KEY_PORTRAIT_W, w).apply();
    }

    public List<String> getPinned() {
        return readList(KEY_PINNED);
    }

    public boolean isPinned(String pkg) {
        if (pkg == null) return false;
        return getPinned().contains(pkg);
    }

    /** Toggles favorite pin status for pkg and returns true if now pinned. */
    public boolean togglePin(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        List<String> list = readList(KEY_PINNED);
        boolean nowPinned;
        if (list.contains(pkg)) {
            list.remove(pkg);
            nowPinned = false;
        } else {
            list.add(0, pkg);
            nowPinned = true;
        }
        writeList(KEY_PINNED, list);
        return nowPinned;
    }

    public List<String> getRecent() {
        return readList(KEY_RECENT);
    }

    public boolean isRecent(String pkg) {
        if (pkg == null) return false;
        return getRecent().contains(pkg);
    }

    public void recordRecent(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        List<String> list = readList(KEY_RECENT);
        list.remove(pkg);
        list.add(0, pkg);
        while (list.size() > MAX_RECENT) {
            list.remove(list.size() - 1);
        }
        writeList(KEY_RECENT, list);
    }

    public List<String> getSensitivePkgs() {
        return new ArrayList<String>(mSensitiveCache);
    }

    public boolean isSensitivePkg(String pkg) {
        return pkg != null && mSensitiveCache.contains(pkg);
    }

    /** Adds or removes pkg from the Android 11 tapjacking auto-hide whitelist. */
    public boolean toggleSensitivePkg(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        List<String> list = new ArrayList<String>(mSensitiveCache);
        boolean added;
        if (list.contains(pkg)) {
            list.remove(pkg);
            added = false;
        } else {
            list.add(0, pkg);
            added = true;
        }
        mSensitiveCache = list;
        writeList(KEY_SENSITIVE, list);
        return added;
    }

    /** Ensures pkg is present in the Android 11 auto-hide whitelist. */
    public boolean addSensitivePkg(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (mSensitiveCache.contains(pkg)) return false;
        List<String> list = new ArrayList<String>(mSensitiveCache);
        list.add(0, pkg);
        mSensitiveCache = list;
        writeList(KEY_SENSITIVE, list);
        return true;
    }

    /** Fast zero-allocation check used by VdSensitiveGuard on every poll tick. */
    public boolean matchesSensitive(String descLower) {
        List<String> list = mSensitiveCache;
        if (list == null || list.isEmpty() || descLower == null || descLower.isEmpty()) {
            return false;
        }
        for (int i = 0; i < list.size(); i++) {
            String pkg = list.get(i);
            if (!pkg.isEmpty() && descLower.contains(pkg.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    /** Returns a sorted copy for shield config mode: selected apps first, then rest. */
    public List<AppEntry> sortForShieldMode(List<AppEntry> raw) {
        List<AppEntry> out = new ArrayList<AppEntry>(raw.size());
        List<String> sens = mSensitiveCache;
        for (int i = 0; i < sens.size(); i++) {
            AppEntry e = findByPkg(raw, sens.get(i));
            if (e != null && !out.contains(e)) out.add(e);
        }
        for (int i = 0; i < raw.size(); i++) {
            AppEntry e = raw.get(i);
            if (!out.contains(e)) out.add(e);
        }
        return out;
    }

    /** Returns a sorted copy: Pinned first -> Recent next -> remaining alphabetical items. */
    public List<AppEntry> sortApps(List<AppEntry> raw) {
        List<AppEntry> out = new ArrayList<AppEntry>(raw.size());
        List<String> pinned = getPinned();
        List<String> recent = getRecent();

        for (int i = 0; i < pinned.size(); i++) {
            AppEntry e = findByPkg(raw, pinned.get(i));
            if (e != null && !out.contains(e)) out.add(e);
        }
        for (int i = 0; i < recent.size(); i++) {
            AppEntry e = findByPkg(raw, recent.get(i));
            if (e != null && !out.contains(e)) out.add(e);
        }
        for (int i = 0; i < raw.size(); i++) {
            AppEntry e = raw.get(i);
            if (!out.contains(e)) out.add(e);
        }
        return out;
    }

    private static AppEntry findByPkg(List<AppEntry> list, String pkg) {
        if (pkg == null) return null;
        for (int i = 0; i < list.size(); i++) {
            AppEntry e = list.get(i);
            if (pkg.equals(e.pkg)) return e;
        }
        return null;
    }

    private List<String> readList(String key) {
        List<String> out = new ArrayList<String>();
        if (mSp == null) return out;
        String raw = mSp.getString(key, "");
        if (raw == null || raw.isEmpty()) return out;
        String[] parts = raw.split(",");
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].trim();
            if (!p.isEmpty() && !out.contains(p)) out.add(p);
        }
        return out;
    }

    private void writeList(String key, List<String> list) {
        if (mSp == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(list.get(i));
        }
        mSp.edit().putString(key, sb.toString()).apply();
    }
}
