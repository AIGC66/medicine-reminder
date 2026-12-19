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
            markTaken(context, id, time);
            stopService(context);
            Toast.makeText(context, "好，已记录吃药", Toast.LENGTH_LONG).show();
            return;
        }
        if (ACTION_SNOOZE.equals(action)) {
            Scheduler.cancelMissedChecks(context, id, time);
            Scheduler.snooze(context, id, time, 10);
            stopService(context);
            Toast.makeText(context, "10 分钟后再提醒你吃药", Toast.LENGTH_LONG).show();
            return;
        }

        // 到点触发（round: 0=首次, 1=漏服再提醒, 2=记漏服检查）
        boolean snooze = intent.getBooleanExtra("snooze", false);
        int round = intent.getIntExtra("round", 0);
        Store.Reminder r = Store.find(context, id);
        if (r == null) return;
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
        if (round == 2) {
            if (!Store.hasTakenRecord(context, id, today, time)) {
                Store.Record rec = new Store.Record();
                rec.reminderId = id;
                rec.name = r.name;
                rec.date = today;
                rec.time = time;
                rec.taken = false;
                rec.ts = System.currentTimeMillis();
                Store.addRecord(context, rec);
                notifyMissed(context, r, time);
            }
            return;
        }
        if (round == 1 && Store.hasTakenRecord(context, id, today, time)) return;
        if (!r.enabled && !snooze && round == 0) return;
        if (!snooze && round == 0) {
            long last = Scheduler.lastFired(context, id, time);
            if (System.currentTimeMillis() - last < 10 * 60_000L) {
                // 同一次提醒已响过(补响/重排造成)，不重复响，只把下一次排好
                Scheduler.scheduleAll(context);
                return;
            }
            Scheduler.markFired(context, id, time);
            Scheduler.logTrigger(context, r.name, time);
        }

        // 唤醒锁保住CPU，确保响铃服务和界面能拉起来
        try {
            android.os.PowerManager pm = (android.os.PowerManager)
                    context.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,
                        "medicine:alarm").acquire(90_000L);
            }
        } catch (Exception ignored) {}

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
            act.putExtra("round", round);
            act.putExtra("lateMinutes", lateMinutes(time));
            context.startActivity(act);
        } catch (Exception ignored) {}

        // 漏服链：首次响后10分钟没确认就再响一次，再过15分钟记漏服
        if (round == 0) Scheduler.scheduleMissedCheck(context, id, time, 1, 10);
        else if (round == 1) Scheduler.scheduleMissedCheck(context, id, time, 2, 15);

        // 指定某一天的提醒：最后一个时间点响过之后自动关闭
        if (!r.daily && !snooze && round == 0) {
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

    /** 实际触发比原定时间晚了多少分钟（系统延迟送达时界面会标注）。 */
    private int lateMinutes(String time) {
        try {
            String[] hm = time.split(":");
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.set(java.util.Calendar.HOUR_OF_DAY, Integer.parseInt(hm[0]));
            cal.set(java.util.Calendar.MINUTE, Integer.parseInt(hm[1]));
            cal.set(java.util.Calendar.SECOND, 0);
            long diff = System.currentTimeMillis() - cal.getTimeInMillis();
            return diff > 0 ? (int) (diff / 60_000L) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    static void markTaken(Context context, long id, String time) {
        Store.Reminder r = Store.find(context, id);
        if (r != null) {
            r.lastTaken = new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(new Date());
            Store.upsert(context, r);
            Store.Record rec = new Store.Record();
            rec.reminderId = id;
            rec.name = r.name;
            rec.date = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
            rec.time = time == null ? "" : time;
            rec.taken = true;
            rec.ts = System.currentTimeMillis();
            Store.addRecord(context, rec);
        }
        Scheduler.cancelMissedChecks(context, id, time == null ? "" : time);
    }

    private void notifyMissed(Context context, Store.Reminder r, String time) {
        NotificationManager nm =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            android.app.NotificationChannel ch = new android.app.NotificationChannel(
                    "medicine_missed_channel", "漏服提醒", NotificationManager.IMPORTANCE_HIGH);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(context, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= android.app.PendingIntent.FLAG_IMMUTABLE;
        }
        android.app.PendingIntent pi =
                android.app.PendingIntent.getActivity(context, 7701, open, flags);
        android.app.Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new android.app.Notification.Builder(context, "medicine_missed_channel")
                : new android.app.Notification.Builder(context);
        nm.notify(7701, b.setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("漏服提醒：" + r.displayTitle())
                .setContentText(time + " 的" + r.name + "还没确认吃，已记为漏服")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build());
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
