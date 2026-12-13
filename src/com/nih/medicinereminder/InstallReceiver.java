package com.nih.medicinereminder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.widget.Toast;

/** 静默更新的安装结果回调。系统要求确认时，弹通知让用户点一下。 */
public class InstallReceiver extends BroadcastReceiver {

    public static final String ACTION = "com.nih.medicinereminder.INSTALL_RESULT";

    @Override
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                // 先发通知（后台拉不起界面时的兜底），再尝试直接拉起确认页
                notifyConfirm(context, confirm);
                try { context.startActivity(confirm); } catch (Exception ignored) {}
            }
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            Toast.makeText(context, "吃药提醒已自动更新到最新版", Toast.LENGTH_LONG).show();
            Scheduler.scheduleAll(context);
            AutoUpdateReceiver.scheduleNext(context);
        } else if (status != -999) {
            String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            notifyText(context, "自动更新没成功",
                    "请打开吃药提醒，点首页底部「检查更新」手动更新"
                            + (msg == null ? "" : "（" + msg + "）"));
        }
    }

    private void ensureChannel(Context ctx, NotificationManager nm) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    "medicine_update_channel", "软件更新", NotificationManager.IMPORTANCE_HIGH);
            nm.createNotificationChannel(ch);
        }
    }

    private void notifyConfirm(Context ctx, Intent confirm) {
        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        ensureChannel(ctx, nm);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(ctx, 8801, confirm, flags);
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(ctx, "medicine_update_channel")
                : new Notification.Builder(ctx);
        nm.notify(8801, b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("吃药提醒有新版，点这里完成更新")
                .setContentText("点一下确认安装，之后就能自动静默更新了")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build());
    }

    private void notifyText(Context ctx, String title, String text) {
        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        ensureChannel(ctx, nm);
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(ctx, 8802, open, flags);
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(ctx, "medicine_update_channel")
                : new Notification.Builder(ctx);
        nm.notify(8802, b.setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build());
    }
}
