package com.wb.ffdecor;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** Compact 3-column icon + short-label grid adapter with pinned/recent badges. */
public class AppListAdapter extends BaseAdapter {

    private final Context mCtx;
    private final List<AppEntry> mItems;
    private final int mCellHeight;
    private final VdPrefs mPrefs;
    private final boolean mShieldMode;

    public AppListAdapter(Context ctx, List<AppEntry> items, int cellHeight,
                          VdPrefs prefs, boolean shieldMode) {
        mCtx = ctx;
        mItems = items;
        mCellHeight = cellHeight;
        mPrefs = prefs;
        mShieldMode = shieldMode;
    }

    @Override
    public int getCount() {
        return mItems.size();
    }

    @Override
    public Object getItem(int position) {
        return mItems.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        LinearLayout cell;
        if (convertView instanceof LinearLayout) {
            cell = (LinearLayout) convertView;
        } else {
            cell = new LinearLayout(mCtx);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(dp(4), dp(5), dp(4), dp(5));
            cell.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, mCellHeight));

            FrameLayout iconBox = new FrameLayout(mCtx);
            ImageView icon = new ImageView(mCtx);
            icon.setId(1001);
            FrameLayout.LayoutParams iLp = new FrameLayout.LayoutParams(dp(36), dp(36));
            iLp.gravity = Gravity.CENTER;
            iconBox.addView(icon, iLp);

            View badge = new View(mCtx);
            badge.setId(1003);
            FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(dp(7), dp(7));
            bLp.gravity = Gravity.TOP | Gravity.RIGHT;
            bLp.topMargin = dp(1);
            bLp.rightMargin = dp(1);
            iconBox.addView(badge, bLp);

            cell.addView(iconBox, new LinearLayout.LayoutParams(dp(42), dp(38)));

            TextView label = new TextView(mCtx);
            label.setId(1002);
            label.setTextColor(Color.argb(0xE6, 0xFF, 0xFF, 0xFF));
            label.setTextSize(10.5f);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(3);
            cell.addView(label, lp);
        }

        AppEntry e = mItems.get(position);
        ImageView icon = (ImageView) cell.findViewById(1001);
        TextView label = (TextView) cell.findViewById(1002);
        View badge = cell.findViewById(1003);
        icon.setImageDrawable(e.icon);
        label.setText(e.label);

        if (mShieldMode) {
            boolean shielded = mPrefs != null && mPrefs.isSensitivePkg(e.pkg);
            icon.setAlpha(shielded ? 1.0f : 0.58f);
            label.setAlpha(shielded ? 1.0f : 0.68f);
            if (shielded) {
                GradientDrawable dot = new GradientDrawable();
                dot.setShape(GradientDrawable.OVAL);
                dot.setColor(Color.argb(0xFF, 0x4A, 0xDE, 0x80));
                dot.setStroke(Math.max(1, dp(1)), Color.argb(0xCC, 0x18, 0x18, 0x1E));
                badge.setBackground(dot);
                badge.setVisibility(View.VISIBLE);
            } else {
                badge.setVisibility(View.GONE);
            }
        } else {
            icon.setAlpha(1.0f);
            label.setAlpha(1.0f);
            boolean pinned = mPrefs != null && mPrefs.isPinned(e.pkg);
            boolean recent = !pinned && mPrefs != null && mPrefs.isRecent(e.pkg);
            if (pinned || recent) {
                GradientDrawable dot = new GradientDrawable();
                dot.setShape(GradientDrawable.OVAL);
                dot.setColor(pinned
                        ? Color.argb(0xFF, 0xFF, 0xC8, 0x3D)
                        : Color.argb(0xDD, 0x64, 0xB5, 0xF6));
                dot.setStroke(Math.max(1, dp(1)), Color.argb(0xCC, 0x18, 0x18, 0x1E));
                badge.setBackground(dot);
                badge.setVisibility(View.VISIBLE);
            } else {
                badge.setVisibility(View.GONE);
            }
        }
        return cell;
    }

    private int dp(int v) {
        return Math.round(mCtx.getResources().getDisplayMetrics().density * v);
    }
}
