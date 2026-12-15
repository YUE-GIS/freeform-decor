package com.wb.ffdecor;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * Compact, thumb-friendly floating side drawer (Smart Sidebar style) anchored
 * to the same edge as SideTrigger. Supports pinned favorites (long-press) and
 * recent app ordering. Tapping outside dismisses immediately.
 */
public class PickerOverlay extends FrameLayout
        implements AdapterView.OnItemClickListener, AdapterView.OnItemLongClickListener,
        View.OnClickListener {

    private static final String TAG = "FFDECOR";
    private static final int TYPE_PANEL = VdWindowUtil.overlayType();

    private final VdManager mVdMgr;
    private final WindowManager mWm;
    private final LinearLayout mCard;
    private final GridView mGrid;
    private final TextView mPullBtn;
    private final GradientDrawable mPullBtnBg;
    private final TextView mHint;
    private final TextView mShieldBtn;
    private final GradientDrawable mShieldBtnBg;
    private final WindowManager.LayoutParams mLp;
    private final boolean mOnRight;
    private List<AppEntry> mRawItems;
    private boolean mShieldMode;
    private boolean mShown;
    private boolean mHiding;

    public PickerOverlay(Context ctx, VdManager vdMgr, boolean onRight) {
        super(ctx);
        mVdMgr = vdMgr;
        mWm = vdMgr.wm();
        mOnRight = onRight;
        setBackgroundColor(Color.argb(0x44, 0x00, 0x00, 0x00));

        mCard = new LinearLayout(ctx);
        mCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(0xF2, 0x1B, 0x1B, 0x21));
        bg.setCornerRadius(dp(20));
        bg.setStroke(Math.max(1, dp(1)), Color.argb(0x2A, 0xFF, 0xFF, 0xFF));
        mCard.setBackground(bg);
        mCard.setElevation(dp(12));
        mCard.setPadding(dp(10), dp(10), dp(10), dp(8));

        mPullBtnBg = new GradientDrawable();
        mPullBtnBg.setColor(Color.argb(0xFF, 0x33, 0x5C, 0xA8));
        mPullBtnBg.setCornerRadius(dp(12));
        mPullBtn = buildPullButton(ctx, mPullBtnBg);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
        btnLp.bottomMargin = dp(8);
        mCard.addView(mPullBtn, btnLp);

        mGrid = new GridView(ctx);
        mGrid.setNumColumns(3);
        mGrid.setHorizontalSpacing(dp(2));
        mGrid.setVerticalSpacing(dp(4));
        mGrid.setVerticalScrollBarEnabled(false);
        mGrid.setOnItemClickListener(this);
        mGrid.setOnItemLongClickListener(this);
        mCard.addView(mGrid, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout footer = new LinearLayout(ctx);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        footerLp.topMargin = dp(5);

        mHint = new TextView(ctx);
        mHint.setText("\u957f\u6309\u56fe\u6807\u53ef\u7f6e\u9876\u5e38\u7528");
        mHint.setTextColor(Color.argb(0x88, 0xFF, 0xFF, 0xFF));
        mHint.setTextSize(9.5f);
        mHint.setSingleLine(true);
        mHint.setGravity(Build.VERSION.SDK_INT < 31 ? (Gravity.LEFT | Gravity.CENTER_VERTICAL) : Gravity.CENTER);
        footer.addView(mHint, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (Build.VERSION.SDK_INT < 31) {
            mShieldBtnBg = new GradientDrawable();
            mShieldBtnBg.setColor(Color.argb(0x33, 0xFF, 0xFF, 0xFF));
            mShieldBtnBg.setCornerRadius(dp(9));
            mShieldBtn = new TextView(ctx);
            mShieldBtn.setText("\u907f\u8ba9");
            mShieldBtn.setTextColor(Color.argb(0xE0, 0xFF, 0xFF, 0xFF));
            mShieldBtn.setTextSize(10f);
            mShieldBtn.setGravity(Gravity.CENTER);
            mShieldBtn.setPadding(dp(8), dp(2), dp(8), dp(2));
            mShieldBtn.setBackground(mShieldBtnBg);
            mShieldBtn.setClickable(true);
            mShieldBtn.setOnClickListener(this);
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            sLp.leftMargin = dp(6);
            footer.addView(mShieldBtn, sLp);
        } else {
            mShieldBtn = null;
            mShieldBtnBg = null;
        }
        mCard.addView(footer, footerLp);

        Rect maxB = mWm.getMaximumWindowMetrics().getBounds();
        int dw = maxB.width();
        int dh = maxB.height();
        boolean landscape = dw > dh;
        int w = landscape ? Math.min(dp(260), dw - dp(80)) : Math.min(dp(232), dw - dp(48));
        int h = landscape ? Math.min(dp(310), (int) (dh * 0.80f)) : Math.min(dp(380), (int) (dh * 0.46f));

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(w, h);
        cardLp.gravity = Gravity.CENTER_VERTICAL | (onRight ? Gravity.RIGHT : Gravity.LEFT);
        if (onRight) cardLp.rightMargin = dp(10);
        else cardLp.leftMargin = dp(10);
        addView(mCard, cardLp);

        mLp = new WindowManager.LayoutParams();
        mLp.type = TYPE_PANEL;
        mLp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        mLp.gravity = Gravity.TOP | Gravity.LEFT;
        mLp.width = WindowManager.LayoutParams.MATCH_PARENT;
        mLp.height = WindowManager.LayoutParams.MATCH_PARENT;
        mLp.format = PixelFormat.TRANSLUCENT;
        mLp.setTitle("ffdecor-picker");
        VdWindowUtil.setTrustedOverlay(mLp);
    }

    private TextView buildPullButton(Context ctx, GradientDrawable bg) {
        TextView btn = new TextView(ctx);
        btn.setText("\u5f53\u524d\u5e94\u7528\u8f6c\u5c0f\u7a97");
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(13f);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(bg);
        btn.setClickable(true);
        btn.setOnClickListener(this);
        return btn;
    }

    public void setItems(List<AppEntry> items) {
        mRawItems = items;
        mVdMgr.cacheApps(items);
        refreshSortedGrid();
    }

    private void refreshSortedGrid() {
        if (mRawItems == null) return;
        VdPrefs prefs = mVdMgr.prefs();
        List<AppEntry> sorted;
        if (prefs == null) {
            sorted = mRawItems;
        } else if (mShieldMode) {
            sorted = prefs.sortForShieldMode(mRawItems);
        } else {
            sorted = prefs.sortApps(mRawItems);
        }
        mGrid.setAdapter(new AppListAdapter(getContext(), sorted, dp(64), prefs, mShieldMode));
    }

    private void setShieldMode(boolean enabled) {
        mShieldMode = enabled;
        if (mShieldMode) {
            mPullBtn.setText("\u907f\u8ba9\u5f53\u524d\u5e94\u7528");
            mPullBtnBg.setColor(Color.argb(0xFF, 0x2E, 0x7D, 0x5B));
            mHint.setText("\u70b9\u9009\u9700\u81ea\u52a8\u9690\u85cf\u60ac\u6d6e\u7a97\u7684\u5e94\u7528");
            if (mShieldBtn != null) {
                mShieldBtn.setText("\u5b8c\u6210");
                mShieldBtnBg.setColor(Color.argb(0xFF, 0x2E, 0x7D, 0x5B));
            }
        } else {
            mPullBtn.setText("\u5f53\u524d\u5e94\u7528\u8f6c\u5c0f\u7a97");
            mPullBtnBg.setColor(Color.argb(0xFF, 0x33, 0x5C, 0xA8));
            mHint.setText("\u957f\u6309\u56fe\u6807\u53ef\u7f6e\u9876\u5e38\u7528");
            if (mShieldBtn != null) {
                mShieldBtn.setText("\u907f\u8ba9");
                mShieldBtnBg.setColor(Color.argb(0x33, 0xFF, 0xFF, 0xFF));
            }
        }
        refreshSortedGrid();
    }

    public void show() {
        if (mShown) return;
        try {
            mCard.setAlpha(0f);
            mCard.setTranslationX(mOnRight ? dp(28) : -dp(28));
            mWm.addView(this, mLp);
            mShown = true;
            mCard.animate().alpha(1f).translationX(0f).setDuration(150).start();
        } catch (Throwable e) {
            Log.w(TAG, "picker addView failed: " + e);
        }
    }

    public void hide() {
        if (!mShown || mHiding) return;
        mHiding = true;
        mVdMgr.onPickerClosed(this);
        mCard.animate().cancel();
        mCard.animate().alpha(0f)
                .translationX(mOnRight ? dp(24) : -dp(24))
                .setDuration(120)
                .withEndAction(new VdAnimEnd(this, VdAnimEnd.OP_PICKER_DETACH))
                .start();
    }

    void finishHideAfterAnim() {
        mHiding = false;
        if (!mShown) return;
        try {
            mWm.removeViewImmediate(this);
        } catch (Throwable e) {
            Log.w(TAG, "picker removeView failed: " + e);
        }
        mShown = false;
    }

    @Override
    public void onClick(View v) {
        if (v == mShieldBtn) {
            setShieldMode(!mShieldMode);
            return;
        }
        if (v == mPullBtn) {
            if (mShieldMode) {
                String added = mVdMgr.shieldForegroundApp();
                if (added != null) {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    hide();
                } else {
                    mHint.setText("\u5f53\u524d\u5728\u684c\u9762\uff0c\u8bf7\u5148\u6253\u5f00\u76ee\u6807\u5e94\u7528");
                }
            } else {
                hide();
                mVdMgr.pullForegroundApp();
            }
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && !insideCard(e)) {
            hide();
            return true;
        }
        return true;
    }

    private boolean insideCard(MotionEvent e) {
        int[] loc = new int[2];
        mCard.getLocationOnScreen(loc);
        Rect r = new Rect(loc[0], loc[1], loc[0] + mCard.getWidth(), loc[1] + mCard.getHeight());
        return r.contains((int) e.getRawX(), (int) e.getRawY());
    }

    @Override
    public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
        Object o = mGrid.getAdapter().getItem(position);
        if (!(o instanceof AppEntry)) return;
        AppEntry entry = (AppEntry) o;
        if (mShieldMode) {
            VdPrefs prefs = mVdMgr.prefs();
            if (prefs == null) return;
            boolean added = prefs.toggleSensitivePkg(entry.pkg);
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            mHint.setText(added
                    ? ("\u5df2\u52a0\u5165\u907f\u8ba9\uff1a" + entry.label)
                    : ("\u5df2\u79fb\u9664\u907f\u8ba9\uff1a" + entry.label));
            refreshSortedGrid();
            Log.i(TAG, "api30-shield-toggle=" + added + " pkg=" + entry.pkg);
            return;
        }
        hide();
        mVdMgr.openApp(entry.pkg);
    }

    @Override
    public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
        if (mShieldMode) return false;
        Object o = mGrid.getAdapter().getItem(position);
        if (!(o instanceof AppEntry)) return false;
        AppEntry entry = (AppEntry) o;
        VdPrefs prefs = mVdMgr.prefs();
        if (prefs == null) return false;
        boolean pinned = prefs.togglePin(entry.pkg);
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        mHint.setText(pinned
                ? ("\u5df2\u7f6e\u9876\uff1a" + entry.label)
                : ("\u5df2\u53d6\u6d88\u7f6e\u9876\uff1a" + entry.label));
        refreshSortedGrid();
        Log.i(TAG, "picker pin=" + pinned + " pkg=" + entry.pkg);
        return true;
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}
