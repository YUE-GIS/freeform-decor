package com.wb.ffdecor;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/**
 * Debug & automation broadcast receiver:
 *
 *   adb shell am broadcast -a com.wb.ffdecor.DUMP
 *   adb shell am broadcast -a com.wb.ffdecor.DUMP --es vd_open com.android.settings
 *   adb shell am broadcast -a com.wb.ffdecor.DUMP --ez vd_pull_top true
 *   adb shell am broadcast -a com.wb.ffdecor.DUMP --ez vd_picker true
 *   adb shell am broadcast -a com.wb.ffdecor.DUMP --ez vd_close_all true
 *   adb shell am broadcast -a com.wb.ffdecor.DUMP --es vd_test com.android.settings
 */
public class DumpReceiver extends BroadcastReceiver {

    private final Runnable mTask;
    private final VdManager mVdMgr;
    private final Handler mMain = new Handler(Looper.getMainLooper());

    public DumpReceiver(Runnable task, VdManager vdMgr) {
        mTask = task;
        mVdMgr = vdMgr;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null) {
            String vdOpen = intent.getStringExtra("vd_open");
            if (vdOpen != null && !vdOpen.isEmpty() && mVdMgr != null) {
                mMain.post(new VdBroadcastAction(mVdMgr, VdBroadcastAction.OP_OPEN, vdOpen));
                return;
            }
            if (intent.getBooleanExtra("vd_pull_top", false) && mVdMgr != null) {
                mMain.post(new VdBroadcastAction(mVdMgr, VdBroadcastAction.OP_PULL_TOP, null));
                return;
            }
            if (intent.getBooleanExtra("vd_picker", false) && mVdMgr != null) {
                mMain.post(new VdBroadcastAction(mVdMgr, VdBroadcastAction.OP_PICKER, null));
                return;
            }
            if (intent.getBooleanExtra("vd_close_all", false) && mVdMgr != null) {
                mMain.post(new VdBroadcastAction(mVdMgr, VdBroadcastAction.OP_CLOSE_ALL, null));
                return;
            }
            if (intent.getBooleanExtra("vd_expand", false) && mVdMgr != null) {
                mMain.post(new VdBroadcastAction(mVdMgr, VdBroadcastAction.OP_EXPAND, null));
                return;
            }
            String vdTest = intent.getStringExtra("vd_test");
            if (vdTest != null && !vdTest.isEmpty()) {
                Thread t = new Thread(new VdLaunchTask(context, vdTest), "ffdecor-vdtest");
                t.setDaemon(true);
                t.start();
                return;
            }
        }
        Thread t = new Thread(mTask, "ffdecor-dump");
        t.setDaemon(true);
        t.start();
    }
}
