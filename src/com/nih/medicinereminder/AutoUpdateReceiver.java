package com.nih.medicinereminder;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.io.File;

/**
 * 自动静默更新：每 6 小时在后台检查一次 GitHub 新版，
 * 有新版就自动下载并免确认安装（系统不允许免确认时会弹通知点一下）。
 * 打开应用时也会检查（见 MainActivity）。
 */
public class AutoUpdateReceiver extends BroadcastReceiver {

    private static final long INTERVAL_MS = 6L * 60 * 60 * 1000;
    private static final int REQUEST_CODE = 9901;

    public static void scheduleNext(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent intent = new Intent(ctx, AutoUpdateReceiver.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getBroadcast(ctx, REQUEST_CODE, intent, flags);
        long when = System.currentTimeMillis() + INTERVAL_MS;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, when, pi);
            }
        } catch (Exception ignored) {}
    }

    /** 立刻检查一次，有新版自动下载并静默安装。 */
    public static void checkAndAutoUpdate(final Context ctx) {
        UpdateChecker.checkForUpdate(ctx, new UpdateChecker.CheckCallback() {
            @Override public void onResult(UpdateChecker.UpdateInfo info) {
                if (!info.available) return;
                UpdateChecker.downloadApk(ctx, info, new UpdateChecker.DownloadCallback() {
                    @Override public void onProgress(int percent) { }
                    @Override public void onDone(File apkFile) {
                        UpdateChecker.installApkSilent(ctx, apkFile);
                    }
                    @Override public void onError(String message) { }
                });
            }
            @Override public void onError(String message) { }
        });
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        scheduleNext(context);
        checkAndAutoUpdate(context.getApplicationContext());
    }
}
