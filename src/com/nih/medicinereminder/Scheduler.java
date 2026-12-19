package com.nih.medicinereminder;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 把所有开启的提醒排进 AlarmManager；每次增删改/开机/触发后重新排一遍。 */
public final class Scheduler {

    private Scheduler() {}

    private static int requestCode(long id, int index) {
        return (int) ((id % 100000L) * 40L + index + 1);
    }

    private static PendingIntent pending(Context ctx, long id, int index, String time, boolean snooze) {
        Intent intent = new Intent(ctx, AlarmReceiver.class);
        intent.setAction("com.nih.medicinereminder.FIRE_" + id + "_" + index + (snooze ? "_snooze" : ""));
        intent.putExtra("id", id);
        intent.putExtra("time", time);
        intent.putExtra("snooze", snooze);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, requestCode(id, index), intent, flags);
    }

    private static String firedKey(long id, String time) {
        return "fired_" + id + "_" + time;
    }

    /** 记录某次提醒已触发（防重复响、防重排推到明天）。 */
    public static void markFired(Context ctx, long id, String time) {
        ctx.getSharedPreferences(Store.PREFS, Context.MODE_PRIVATE)
                .edit().putLong(firedKey(id, time), System.currentTimeMillis()).apply();
    }

    /** 记录一次实际触发（计划时间 vs 实际时刻），首页诊断卡展示，延迟一眼可见。 */
    public static void logTrigger(Context ctx, String name, String plannedTime) {
        try {
            android.content.SharedPreferences prefs =
                    ctx.getSharedPreferences(Store.PREFS, Context.MODE_PRIVATE);
            String old = prefs.getString("trigger_log", "");
            String now = new SimpleDateFormat("M月d日 HH:mm:ss", Locale.CHINA).format(new Date());
            String line = now + " 触发「" + name + "」(原定 " + plannedTime + ")";
            String merged = old == null || old.isEmpty() ? line : line + "\n" + old;
            String[] lines = merged.split("\n");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(lines.length, 5); i++) {
                if (i > 0) sb.append("\n");
                sb.append(lines[i]);
            }
            prefs.edit().putString("trigger_log", sb.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static String triggerLog(Context ctx) {
        String s = ctx.getSharedPreferences(Store.PREFS, Context.MODE_PRIVATE)
                .getString("trigger_log", "");
        return s == null ? "" : s;
    }

    public static long lastFired(Context ctx, long id, String time) {
        return ctx.getSharedPreferences(Store.PREFS, Context.MODE_PRIVATE)
                .getLong(firedKey(id, time), 0);
    }

    /** 计算某个时间点下一次触发的毫秒数；已过期返回 -1。 */
    public static long nextTrigger(Context ctx, Store.Reminder r, String time) {
        try {
            String[] hm = time.split(":");
            int h = Integer.parseInt(hm[0]), m = Integer.parseInt(hm[1]);
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            cal.set(Calendar.HOUR_OF_DAY, h);
            cal.set(Calendar.MINUTE, m);
            if (r.daily) {
                long now = System.currentTimeMillis();
                long target = cal.getTimeInMillis();
                if (target <= now) {
                    // 刚到整点(90秒内)且这次还没响过：立刻触发，别因为重排推到明天，
                    // 这是「设6点、6点01才响/干脆不响」的一个来源。
                    if (ctx != null && now - target < 90_000L
                            && lastFired(ctx, r.id, time) < target) {
                        return now + 500L;
                    }
                    cal.add(Calendar.DAY_OF_YEAR, 1);
                }
                return cal.getTimeInMillis();
            } else {
                String[] ymd = r.date.split("-");
                cal.set(Calendar.YEAR, Integer.parseInt(ymd[0]));
                cal.set(Calendar.MONTH, Integer.parseInt(ymd[1]) - 1);
                cal.set(Calendar.DAY_OF_MONTH, Integer.parseInt(ymd[2]));
                long t = cal.getTimeInMillis();
                return t > System.currentTimeMillis() ? t : -1;
            }
        } catch (Exception e) {
            return -1;
        }
    }

    /** 最近一次提醒（用于首页显示），没有返回 null。 */
    public static String nextLabel(Context ctx) {
        long best = Long.MAX_VALUE;
        Store.Reminder bestR = null;
        for (Store.Reminder r : Store.load(ctx)) {
            if (!r.enabled) continue;
            for (String t : r.times) {
                long when = nextTrigger(ctx, r, t);
                if (when > 0 && when < best) { best = when; bestR = r; }
            }
        }
        if (bestR == null) return null;
        Calendar now = Calendar.getInstance();
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(best);
        String day;
        if (cal.get(Calendar.YEAR) == now.get(Calendar.YEAR)
                && cal.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)) {
            day = "今天";
        } else {
            Calendar tomorrow = Calendar.getInstance();
            tomorrow.add(Calendar.DAY_OF_YEAR, 1);
            if (cal.get(Calendar.YEAR) == tomorrow.get(Calendar.YEAR)
                    && cal.get(Calendar.DAY_OF_YEAR) == tomorrow.get(Calendar.DAY_OF_YEAR)) {
                day = "明天";
            } else {
                day = new SimpleDateFormat("M月d日", Locale.CHINA).format(new Date(best));
            }
        }
        String hm = new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(best));
        return "下一次：" + day + " " + hm + " 吃" + bestR.name;
    }

    public static boolean canExact(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        return am != null && am.canScheduleExactAlarms();
    }

    private static void setAlarm(Context ctx, AlarmManager am, long when, PendingIntent pi) {
        // 用系统闹钟级触发(setAlarmClock)：不需要「精确闹钟」权限、不被省电模式推迟，
        // 这是修「到点没提醒」的关键。状态栏会显示闹钟图标，属正常现象。
        try {
            Intent show = new Intent(ctx, MainActivity.class);
            show.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent showPi = PendingIntent.getActivity(ctx, 777001, show, flags);
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(when, showPi), pi);
            return;
        } catch (Exception ignored) {}
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, when, pi);
            }
        } catch (Exception ignored) {}
    }

    /** 取消某条提醒的全部闹钟（19 个时间点 + 19 个备用 + 稍后槽位）。 */
    public static void cancelReminder(Context ctx, long id) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        for (int i = 0; i < 39; i++) {
            PendingIntent pi = pending(ctx, id, i, "", false);
            am.cancel(pi);
        }
    }

    /** 重新排全部提醒。 */
    public static void scheduleAll(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        List<Store.Reminder> list = Store.load(ctx);
        for (Store.Reminder r : list) {
            cancelReminder(ctx, r.id);
            if (!r.enabled) continue;
            for (int i = 0; i < r.times.size() && i < 19; i++) {
                long when = nextTrigger(ctx, r, r.times.get(i));
                if (when > 0) {
                    setAlarm(ctx, am, when, pending(ctx, r.id, i, r.times.get(i), false));
                    // 双保险：3分钟后还有一个备用闹钟，主闹钟被系统吞掉时备用补响；
                    // 主闹钟正常响过，备用会被去重挡下，不会重复响。
                    setAlarm(ctx, am, when + 3 * 60_000L,
                            pending(ctx, r.id, i + 20, r.times.get(i), false));
                }
            }
        }
    }

    private static PendingIntent missedPending(Context ctx, long id, String time, int round) {
        Intent intent = new Intent(ctx, AlarmReceiver.class);
        intent.setAction("com.nih.medicinereminder.MISSED_" + id + "_" + time + "_" + round);
        intent.putExtra("id", id);
        intent.putExtra("time", time);
        intent.putExtra("round", round);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        int code = 2000000 + (int) (id % 100000L) * 4 + round;
        return PendingIntent.getBroadcast(ctx, code, intent, flags);
    }

    /** 漏服链：round=1 为10分钟后再响一次，round=2 为再过15分钟记漏服。 */
    public static void scheduleMissedCheck(Context ctx, long id, String time, int round, int delayMinutes) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        long when = System.currentTimeMillis() + delayMinutes * 60_000L;
        setAlarm(ctx, am, when, missedPending(ctx, id, time, round));
    }

    public static void cancelMissedChecks(Context ctx, long id, String time) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        for (int round = 1; round <= 2; round++) {
            am.cancel(missedPending(ctx, id, time, round));
        }
        // 顺带取消待响的稍后提醒
        am.cancel(pending(ctx, id, 19, time, true));
    }

    /** 10 分钟后再提醒一次（用独立槽位 19，不影响正常排期）。 */
    public static void snooze(Context ctx, long id, String time, int minutes) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        long when = System.currentTimeMillis() + minutes * 60_000L;
        setAlarm(ctx, am, when, pending(ctx, id, 19, time, true));
    }
}
