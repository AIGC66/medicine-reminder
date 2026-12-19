package com.nih.medicinereminder;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** 到点全屏大字界面：锁屏也能亮屏显示，老人一眼看清，两个大按钮。 */
public class AlarmActivity extends Activity {

    private long reminderId = -1;
    private String time = "";
    private int round = 0;
    private boolean testMode = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        handleIntent(getIntent());
        buildUi();
        ensureService();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
        buildUi();
        ensureService();
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        reminderId = intent.getLongExtra("id", -1);
        time = intent.getStringExtra("time");
        if (time == null) time = "";
        round = intent.getIntExtra("round", 0);
        testMode = intent.getBooleanExtra("test", false);
    }

    private void ensureService() {
        // 通知点开进来时服务可能还没跑，这里补启动（已在跑会重启播放，不叠加）
        Intent svc = new Intent(this, AlarmService.class);
        svc.setAction(AlarmService.ACTION_START);
        svc.putExtra("id", reminderId);
        svc.putExtra("time", time);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
            else startService(svc);
        } catch (Exception ignored) {}
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private void buildUi() {
        Store.Reminder r = Store.find(this, reminderId);
        String name = r == null ? "药" : r.name;
        String dosage = r == null ? "" : r.dosage;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(28), dp(48), dp(28), dp(36));
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#FFF3E0"), Color.parseColor("#FFE0B2")});
        root.setBackground(bg);

        TextView clock = new TextView(this);
        int late = getIntent().getIntExtra("lateMinutes", 0);
        clock.setText((time.isEmpty() ? "" : time) + (round == 1 ? " · 第2次提醒" : "")
                + (late >= 5 ? "\n原定" + time + "，系统延迟了" + late + "分钟才送达" : ""));
        clock.setTextSize(30);
        clock.setTextColor(Color.parseColor("#8D5A00"));
        clock.setGravity(Gravity.CENTER);
        root.addView(clock);

        TextView title = new TextView(this);
        String display = r == null ? "该吃药了" : r.displayTitle();
        title.setText(display);
        title.setTextSize(display.length() <= 6 ? 52 : (display.length() <= 12 ? 40 : 30));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.parseColor("#B3261E"));
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = dp(8);
        root.addView(title, tp);

        TextView med = new TextView(this);
        med.setText(name);
        med.setTextSize(40);
        med.setTypeface(Typeface.DEFAULT_BOLD);
        med.setTextColor(Color.parseColor("#263238"));
        med.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
        mp.topMargin = dp(20);
        root.addView(med, mp);

        if (!dosage.isEmpty()) {
            TextView dose = new TextView(this);
            dose.setText(dosage);
            dose.setTextSize(26);
            dose.setTextColor(Color.parseColor("#455A64"));
            dose.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(-1, -2);
            dp2.topMargin = dp(10);
            root.addView(dose, dp2);
        }

        View spacer = new View(this);
        root.addView(spacer, new LinearLayout.LayoutParams(-1, 0, 1f));

        Button taken = new Button(this);
        taken.setText("✓  我已吃药");
        taken.setTextSize(30);
        taken.setTypeface(Typeface.DEFAULT_BOLD);
        taken.setTextColor(Color.WHITE);
        taken.setBackground(rounded(Color.parseColor("#1E9E5A"), 20));
        taken.setMinHeight(dp(92));
        taken.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!testMode) AlarmReceiver.markTaken(AlarmActivity.this, reminderId, time);
                AlarmReceiver.stopService(AlarmActivity.this);
                Toast.makeText(AlarmActivity.this, "好，已记录吃药", Toast.LENGTH_LONG).show();
                finish();
            }
        });
        root.addView(taken, new LinearLayout.LayoutParams(-1, dp(92)));

        Button snooze = new Button(this);
        snooze.setText("10 分钟后再提醒");
        snooze.setTextSize(24);
        snooze.setTextColor(Color.parseColor("#6D4C00"));
        GradientDrawable sg = rounded(Color.WHITE, 20);
        sg.setStroke(dp(2), Color.parseColor("#FFB74D"));
        snooze.setBackground(sg);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(76));
        sp.topMargin = dp(18);
        snooze.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Scheduler.cancelMissedChecks(AlarmActivity.this, reminderId, time);
                Scheduler.snooze(AlarmActivity.this, reminderId, time, 10);
                AlarmReceiver.stopService(AlarmActivity.this);
                Toast.makeText(AlarmActivity.this, "10 分钟后再提醒你吃药", Toast.LENGTH_LONG).show();
                finish();
            }
        });
        root.addView(snooze, sp);

        setContentView(root);
    }

    @Override
    public void onBackPressed() {
        // 防误触：返回键不关提醒，请点上面的大按钮
        Toast.makeText(this, "请点「我已吃药」或「10分钟后再提醒」", Toast.LENGTH_SHORT).show();
    }
}
