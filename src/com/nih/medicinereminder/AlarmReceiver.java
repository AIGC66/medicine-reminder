package com.nih.medicinereminder;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 闹钟到点 / 通知按钮（已吃、稍后）的统一入口。 */
public class AlarmReceiver extends BroadcastReceiver {

    public static final String ACTION_TAKEN = "com.nih.medicinereminder.TAKEN";
    public static final String ACTION_SNOOZE = "com.nih.medicinereminder.SNOOZE";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        long id = intent.getLongExtra("id", -1);
        String time = intent.getStringExtra("time");
        if (time == null) time = "";

        if (ACTION_TAKEN.equals(action)) {
            markTaken(context, id);
            stopService(context);
            Toast.makeText(context, "好，已记录吃药", Toast.LENGTH_LONG).show();
            return;
        }
        if (ACTION_SNOOZE.equals(action)) {
            Scheduler.snooze(context, id, time, 10);
            stopService(context);
            Toast.makeText(context, "10 分钟后再提醒你吃药", Toast.LENGTH_LONG).show();
            return;
        }

        // 到点触发
        boolean snooze = intent.getBooleanExtra("snooze", false);
        Store.Reminder r = Store.find(context, id);
        if (r == null) return;
        if (!r.enabled && !snooze) return;
        if (!snooze) {
            long last = Scheduler.lastFired(context, id, time);
            if (System.currentTimeMillis() - last < 120_000L) {
                // 同一次提醒已响过(补响/重排造成)，不重复响，只把下一次排好
                Scheduler.scheduleAll(context);
                return;
            }
            Scheduler.markFired(context, id, time);
        }

        // 先发全屏通知（锁屏弹大字界面），再启动响铃服务
        NotificationManager nm =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try { nm.notify(AlarmService.NOTIFICATION_ID,
                    AlarmService.buildNotification(context, r, time)); }
            catch (Exception ignored) {}
        }
        Intent svc = new Intent(context, AlarmService.class);
        svc.setAction(AlarmService.ACTION_START);
        svc.putExtra("id", id);
        svc.putExtra("time", time);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(svc);
            } else {
                context.startService(svc);
            }
        } catch (Exception ignored) {
            // 后台启动服务被系统拦时，全屏通知点开后 AlarmActivity 会再启动服务
        }
        // 再直接尝试拉起全屏界面(闹钟触发时系统通常放行)，失败就靠全屏通知
        try {
            Intent act = new Intent(context, AlarmActivity.class);
            act.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            act.putExtra("id", id);
            act.putExtra("time", time);
            context.startActivity(act);
        } catch (Exception ignored) {}

        // 指定某一天的提醒：最后一个时间点响过之后自动关闭
        if (!r.daily && !snooze) {
            boolean hasLater = false;
            for (String t : r.times) {
                if (Scheduler.nextTrigger(context, r, t) > 0) { hasLater = true; break; }
            }
            if (!hasLater) {
                r.enabled = false;
                Store.upsert(context, r);
            }
        }
        // 每天的提醒：把明天的排上（scheduleAll 会重排全部）
        Scheduler.scheduleAll(context);
    }

    static void markTaken(Context context, long id) {
        Store.Reminder r = Store.find(context, id);
        if (r != null) {
            r.lastTaken = new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(new Date());
            Store.upsert(context, r);
        }
    }

    static void stopService(Context context) {
        Intent svc = new Intent(context, AlarmService.class);
        svc.setAction(AlarmService.ACTION_STOP);
        try { context.startService(svc); } catch (Exception ignored) {}
        NotificationManager nm =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(AlarmService.NOTIFICATION_ID);
    }
}
