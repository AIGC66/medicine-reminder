package com.nih.medicinereminder;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.NotificationManager;
import android.app.ProgressDialog;
import android.app.TimePickerDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** 首页清单 + 添加/编辑提醒（大字、大按钮，给老人用）。 */
public class MainActivity extends Activity {

    private static final int REQ_PERMS = 1;
    private static final int REQ_PICK_AUDIO = 2;
    private static final int REQ_RECORD_PERM = 3;

    private static final int GREEN = Color.parseColor("#1E9E5A");
    private static final int GREEN_DARK = Color.parseColor("#14663B");
    private static final int INK = Color.parseColor("#263238");
    private static final int MUTED = Color.parseColor("#607D8B");
    private static final int ORANGE = Color.parseColor("#E65100");

    // 编辑页状态
    private Store.Reminder editing;
    private EditText nameInput, dosageInput, voiceInput;
    private Switch voiceSwitch, ringSwitch, flashSwitch, vibrateSwitch;
    private TextView audioStatus;
    private Button recordBtn;
    private MediaRecorder recorder;
    private File recordFile;
    private boolean recording = false;
    private MediaPlayer previewPlayer;
    private TextToSpeech previewTts;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestBasicPermissions();
        OnlineVoice.prefetchAll(this); // 后台预缓存各提醒的语音
        Scheduler.scheduleAll(this);
        maybeAutoCheckUpdate();
        showList();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (editing == null) showList();
    }

    @Override
    protected void onDestroy() {
        stopRecordingQuietly();
        if (previewPlayer != null) { try { previewPlayer.release(); } catch (Exception ignored) {} }
        if (previewTts != null) { try { previewTts.shutdown(); } catch (Exception ignored) {} }
        super.onDestroy();
    }

    // ---------- 通用小工具 ----------
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private Button bigButton(String s, int bg, int fg, int sp) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(sp);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(fg);
        b.setBackground(rounded(bg, 16));
        b.setAllCaps(false);
        return b;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(Color.WHITE, 18));
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        c.setElevation(dp(2));
        return c;
    }

    private LinearLayout.LayoutParams matchWrap(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(topDp);
        return p;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ---------- 权限 ----------
    private void requestBasicPermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_PERMS);
    }

    private boolean batteryUnrestricted() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private boolean fullScreenAllowed() {
        if (Build.VERSION.SDK_INT < 34) return true;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        return nm != null && nm.canUseFullScreenIntent();
    }

    // ---------- 首页 ----------
    private void showList() {
        editing = null;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F4F8F5"));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(20), dp(26), dp(20), dp(20));
        GradientDrawable hg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.parseColor("#14663B"), GREEN});
        header.setBackground(hg);
        header.addView(text("吃药提醒", 32, Color.WHITE, true));
        String next = Scheduler.nextLabel(this);
        TextView sub = text(next == null ? "还没有开启的提醒，点下面添加" : next, 18,
                Color.parseColor("#D9F2E3"), false);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(6);
        header.addView(sub, sp);
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(14), dp(16), dp(16));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // 权限提醒卡（全屏弹窗 / 电池优化没放行时才显示，到点没提醒多半是这两项）
        if (!fullScreenAllowed() || !batteryUnrestricted()) {
            LinearLayout warn = card();
            warn.setBackground(rounded(Color.parseColor("#FFF3E0"), 18));
            warn.addView(text("⚠ 有个开关没打开，到点可能不提醒", 19, ORANGE, true));
            warn.addView(text("请点下面按钮，依次允许「全屏通知」和「电池无限制」。小米手机还要在应用设置里打开「自启动」和「后台弹出界面」，省电策略设为「无限制」。",
                    16, INK, false), matchWrap(6));
            Button go = bigButton("去打开开关", ORANGE, Color.WHITE, 19);
            go.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openPermissionSettings(); }
            });
            body.addView(warn);
            body.addView(go, matchWrap(10));
        }

        List<Store.Reminder> list = Store.load(this);
        if (list.isEmpty()) {
            LinearLayout empty = card();
            empty.addView(text("还没有吃药提醒", 22, INK, true));
            empty.addView(text("点下面绿色按钮添加：填药名，选每天或某一天，再加几个吃药时间（比如早上8点、晚上8点）。到点会响铃、语音播报、闪光灯闪烁。",
                    17, MUTED, false), matchWrap(8));
            Button sample = bigButton("一键添加示例：降压药 早8点 晚8点", Color.WHITE, GREEN_DARK, 17);
            GradientDrawable sg = rounded(Color.WHITE, 16);
            sg.setStroke(dp(2), GREEN);
            sample.setBackground(sg);
            sample.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Store.Reminder r = new Store.Reminder();
                    r.id = System.currentTimeMillis();
                    r.name = "降压药";
                    r.dosage = "每次1片";
                    r.times.add("08:00");
                    r.times.add("20:00");
                    r.daily = true;
                    Store.upsert(MainActivity.this, r);
                    Scheduler.scheduleAll(MainActivity.this);
                    toast("示例已添加，点它可以改成自己的药");
                    showList();
                }
            });
            empty.addView(sample, matchWrap(14));
            body.addView(empty, matchWrap(4));
        }

        for (final Store.Reminder r : list) {
            LinearLayout c = card();
            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = text(r.name, 26, r.enabled ? INK : MUTED, true);
            top.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            Switch sw = new Switch(this);
            sw.setChecked(r.enabled);
            sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                    r.enabled = on;
                    Store.upsert(MainActivity.this, r);
                    Scheduler.scheduleAll(MainActivity.this);
                    toast(on ? "已开启：" + r.name : "已关闭：" + r.name);
                    showList();
                }
            });
            top.addView(sw);
            c.addView(top);

            StringBuilder info = new StringBuilder();
            info.append(r.repeatLabel()).append("  ").append(r.timesLabel());
            if (!r.dosage.isEmpty()) info.append("\n").append(r.dosage);
            StringBuilder tags = new StringBuilder();
            if (r.voiceOn) tags.append(r.audioPath.isEmpty() ? "语音播报 " : "家人录音 ");
            if (r.ringOn) tags.append("铃声 ");
            if (r.flashOn) tags.append("闪光灯 ");
            if (r.vibrateOn) tags.append("震动");
            if (tags.length() > 0) info.append("\n").append(tags.toString().trim());
            if (!r.voiceText.trim().isEmpty()) info.append("\n提醒显示/播报：").append(r.voiceText.trim());
            if (!r.lastTaken.isEmpty()) info.append("\n上次已吃：").append(r.lastTaken);
            c.addView(text(info.toString(), 18, MUTED, false), matchWrap(6));

            TextView editHint = text("点这里修改 ›", 16, GREEN_DARK, true);
            c.addView(editHint, matchWrap(10));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showEdit(copyOf(r)); }
            });
            body.addView(c, matchWrap(12));
        }

        // 打卡记录卡
        {
            java.util.List<Store.Record> records = Store.loadRecords(this);
            LinearLayout rc = card();
            rc.addView(text("打卡记录", 22, INK, true));
            String today = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
                    .format(new java.util.Date());
            Calendar weekAgo = Calendar.getInstance();
            weekAgo.add(Calendar.DAY_OF_YEAR, -6);
            String weekStart = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
                    .format(weekAgo.getTime());
            int todayTaken = 0, todayMissed = 0, weekTaken = 0, weekMissed = 0;
            for (Store.Record rec : records) {
                if (rec.date.equals(today)) {
                    if (rec.taken) todayTaken++; else todayMissed++;
                }
                if (rec.date.compareTo(weekStart) >= 0) {
                    if (rec.taken) weekTaken++; else weekMissed++;
                }
            }
            rc.addView(text("今天：已吃 " + todayTaken + " 次"
                    + (todayMissed > 0 ? "，漏服 " + todayMissed + " 次" : "")
                    + "\n最近7天：已吃 " + weekTaken + " 次"
                    + (weekMissed > 0 ? "，漏服 " + weekMissed + " 次" : ""),
                    18, MUTED, false), matchWrap(6));
            if (records.isEmpty()) {
                rc.addView(text("到点点「我已吃药」就会记在这里；10分钟没确认会再提醒一次，25分钟还没确认记为漏服。",
                        16, MUTED, false), matchWrap(8));
            } else {
                int shown = 0;
                for (int i = records.size() - 1; i >= 0 && shown < 14; i--, shown++) {
                    Store.Record rec = records.get(i);
                    String dayLabel = rec.date.equals(today) ? "今天"
                            : rec.date.substring(5).replace("-", "月") + "日";
                    TextView line = text((rec.taken ? "✓ " : "✗ ")
                                    + dayLabel + " " + rec.time + " " + rec.name
                                    + (rec.taken ? " 已吃" : " 漏服"),
                            18, rec.taken ? GREEN_DARK : Color.parseColor("#B3261E"), false);
                    rc.addView(line, matchWrap(6));
                }
            }
            body.addView(rc, matchWrap(14));
        }

        // 准时诊断卡：开关状态 + 最近实际触发记录，延迟/没响一眼定位
        {
            LinearLayout dc = card();
            dc.addView(text("准时诊断", 22, INK, true));
            boolean notifOk = Build.VERSION.SDK_INT < 33
                    || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
            StringBuilder st = new StringBuilder();
            st.append(batteryUnrestricted() ? "✓ 电池无限制\n" : "✗ 电池无限制没开（最容易导致延迟几小时）\n");
            st.append(fullScreenAllowed() ? "✓ 全屏通知\n" : "✗ 全屏通知没开\n");
            st.append(notifOk ? "✓ 通知权限\n" : "✗ 通知权限没开\n");
            st.append(Scheduler.canExact(this) ? "✓ 精确闹钟" : "✗ 精确闹钟没开");
            st.append("\n本机品牌：").append(brandName()).append("。").append(brandGuide());
            dc.addView(text(st.toString(), 17, INK, false), matchWrap(8));
            String log = Scheduler.triggerLog(this);
            dc.addView(text(log.isEmpty() ? "最近触发：还没有记录"
                    : "最近触发：\n" + log, 16, MUTED, false), matchWrap(8));
            Button fix = bigButton("一键修复开关", ORANGE, Color.WHITE, 18);
            fix.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openPermissionSettings(); }
            });
            dc.addView(fix, matchWrap(12));
            Button miui = bigButton("打开" + brandName() + "后台设置", Color.WHITE, GREEN_DARK, 18);
            GradientDrawable mg = rounded(Color.WHITE, 16);
            mg.setStroke(dp(2), GREEN);
            miui.setBackground(mg);
            miui.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openBrandAutostart(); }
            });
            dc.addView(miui, matchWrap(10));
            body.addView(dc, matchWrap(14));
        }

        Button add = bigButton("＋ 添加吃药提醒", GREEN, Color.WHITE, 24);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-1, dp(72));
        ap.setMargins(dp(16), dp(8), dp(16), dp(18));
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.Reminder r = new Store.Reminder();
                r.id = System.currentTimeMillis();
                r.times.add("08:00");
                Calendar cal = Calendar.getInstance();
                r.date = String.format(Locale.CHINA, "%04d-%02d-%02d",
                        cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
                showEdit(r);
            }
        });
        root.addView(add, ap);
        Button upd = bigButton("检查更新（当前 v" + UpdateChecker.currentVersionName(this) + "）",
                Color.TRANSPARENT, MUTED, 16);
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(-1, dp(48));
        up.setMargins(dp(16), 0, dp(16), dp(12));
        upd.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { checkUpdateManual(); }
        });
        root.addView(upd, up);
        setContentView(root);
    }

    /** 识别手机品牌，各品牌后台限制的开关位置不一样，分别给指引和直达入口。 */
    private String brandKey() {
        String m = (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(Locale.ROOT);
        if (m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")) return "xiaomi";
        if (m.contains("huawei")) return "huawei";
        if (m.contains("honor")) return "honor";
        if (m.contains("oppo") || m.contains("realme")) return "oppo";
        if (m.contains("oneplus")) return "oneplus";
        if (m.contains("vivo") || m.contains("iqoo")) return "vivo";
        if (m.contains("samsung")) return "samsung";
        if (m.contains("meizu")) return "meizu";
        return "other";
    }

    private String brandName() {
        switch (brandKey()) {
            case "xiaomi": return "小米/红米";
            case "huawei": return "华为";
            case "honor": return "荣耀";
            case "oppo": return "OPPO/realme";
            case "oneplus": return "一加";
            case "vivo": return "vivo/iQOO";
            case "samsung": return "三星";
            case "meizu": return "魅族";
            default: return "本机";
        }
    }

    private String brandGuide() {
        switch (brandKey()) {
            case "xiaomi":
                return "还要手动开：自启动、后台弹出界面，省电策略选「无限制」，并在最近任务里把本应用锁定。";
            case "huawei": case "honor":
                return "还要手动开：应用启动管理里把本应用改成「手动管理」，自启动、关联启动、后台活动全打开；电池里关掉智能省电对本应用的限制。";
            case "oppo": case "oneplus":
                return "还要手动开：自启动管理里允许本应用，电池里把本应用设为「允许后台活动/不优化」，并在最近任务里锁定。";
            case "vivo":
                return "还要手动开：后台高耗电里允许本应用，自启动管理里允许，电池里设为不限制后台。";
            case "samsung":
                return "还要手动开：电池→后台使用限制里确认本应用不在「休眠/深度休眠」名单，应用电池设为「不受限制」。";
            case "meizu":
                return "还要手动开：自启动管理允许本应用，后台管理设为允许后台运行。";
            default:
                return "还要在系统设置里允许本应用自启动和后台运行，电池优化设为不限制。";
        }
    }

    /** 直达各品牌自启动/后台管理页；打不开就去应用设置页。 */
    private void openBrandAutostart() {
        String[][] targets;
        switch (brandKey()) {
            case "xiaomi":
                targets = new String[][]{
                        {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"}};
                break;
            case "huawei":
                targets = new String[][]{
                        {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                        {"com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"}};
                break;
            case "honor":
                targets = new String[][]{
                        {"com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                        {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"}};
                break;
            case "oppo": case "oneplus":
                targets = new String[][]{
                        {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                        {"com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"},
                        {"com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"}};
                break;
            case "vivo":
                targets = new String[][]{
                        {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
                        {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"}};
                break;
            case "meizu":
                targets = new String[][]{
                        {"com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity"}};
                break;
            default:
                targets = new String[0][];
        }
        for (String[] t : targets) {
            try {
                Intent i = new Intent();
                i.setComponent(new android.content.ComponentName(t[0], t[1]));
                startActivity(i);
                return;
            } catch (Exception ignored) {}
        }
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
            toast("在应用设置里打开自启动和后台运行，电池设为无限制");
        } catch (Exception ignored) {
            toast("请到手机设置→应用管理→吃药提醒里打开自启动和后台运行");
        }
    }

    private void openPermissionSettings() {
        try {
            if (!Scheduler.canExact(this) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            }
        } catch (Exception ignored) {}
        try {
            if (!fullScreenAllowed() && Build.VERSION.SDK_INT >= 34) {
                Intent i = new Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT",
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            }
        } catch (Exception ignored) {}
        try {
            if (!batteryUnrestricted() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            }
        } catch (Exception ignored) {}
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception ignored) {}
    }

    private Store.Reminder copyOf(Store.Reminder r) {
        Store.Reminder c = new Store.Reminder();
        c.id = r.id; c.name = r.name; c.dosage = r.dosage;
        c.times = new ArrayList<>(r.times);
        c.daily = r.daily; c.date = r.date;
        c.voiceText = r.voiceText; c.audioPath = r.audioPath;
        c.enabled = r.enabled; c.voiceOn = r.voiceOn; c.ringOn = r.ringOn;
        c.flashOn = r.flashOn; c.vibrateOn = r.vibrateOn; c.lastTaken = r.lastTaken;
        return c;
    }

    // ---------- 编辑页 ----------
    private EditText input(String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setTextSize(21);
        e.setTextColor(INK);
        e.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable g = rounded(Color.parseColor("#F1F6F2"), 14);
        g.setStroke(dp(1), Color.parseColor("#C8D8CC"));
        e.setBackground(g);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        return e;
    }

    private void captureInputs() {
        if (editing == null) return;
        if (nameInput != null) editing.name = nameInput.getText().toString().trim();
        if (dosageInput != null) editing.dosage = dosageInput.getText().toString().trim();
        if (voiceInput != null) editing.voiceText = voiceInput.getText().toString().trim();
        if (voiceSwitch != null) editing.voiceOn = voiceSwitch.isChecked();
        if (ringSwitch != null) editing.ringOn = ringSwitch.isChecked();
        if (flashSwitch != null) editing.flashOn = flashSwitch.isChecked();
        if (vibrateSwitch != null) editing.vibrateOn = vibrateSwitch.isChecked();
    }

    private void showEdit(Store.Reminder r) {
        editing = r;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F4F8F5"));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(18), dp(16), dp(18));
        header.setBackgroundColor(GREEN_DARK);
        Button back = bigButton("‹ 返回", GREEN_DARK, Color.WHITE, 20);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { stopRecordingQuietly(); showList(); }
        });
        header.addView(back);
        TextView title = text(Store.find(this, r.id) == null ? "添加吃药提醒" : "修改吃药提醒",
                24, Color.WHITE, true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(14), dp(16), dp(20));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // 药名 / 用量
        LinearLayout c1 = card();
        c1.addView(text("药名", 20, INK, true));
        nameInput = input("例如：降压药", r.name);
        c1.addView(nameInput, matchWrap(8));
        c1.addView(text("用法用量（可不填）", 20, INK, true), matchWrap(16));
        dosageInput = input("例如：每次1片，饭后吃", r.dosage);
        c1.addView(dosageInput, matchWrap(8));
        body.addView(c1);

        // 每天 / 指定日期
        LinearLayout c2 = card();
        c2.addView(text("什么时候吃", 20, INK, true));
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        Button dailyBtn = bigButton("每天", r.daily ? GREEN : Color.parseColor("#E3EDE5"),
                r.daily ? Color.WHITE : INK, 21);
        Button onceBtn = bigButton("指定某一天", !r.daily ? GREEN : Color.parseColor("#E3EDE5"),
                !r.daily ? Color.WHITE : INK, 21);
        LinearLayout.LayoutParams segP = new LinearLayout.LayoutParams(0, dp(58), 1f);
        seg.addView(dailyBtn, segP);
        LinearLayout.LayoutParams segP2 = new LinearLayout.LayoutParams(0, dp(58), 1f);
        segP2.leftMargin = dp(10);
        seg.addView(onceBtn, segP2);
        dailyBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { captureInputs(); editing.daily = true; showEdit(editing); }
        });
        onceBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { captureInputs(); editing.daily = false; showEdit(editing); }
        });
        c2.addView(seg, matchWrap(10));
        if (!r.daily) {
            Button dateBtn = bigButton("日期：" + r.date + "（点这里改）",
                    Color.parseColor("#FFF3E0"), ORANGE, 20);
            dateBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { pickDate(); }
            });
            c2.addView(dateBtn, matchWrap(10));
        }

        c2.addView(text("吃药时间（可以加多个，点时间可修改）", 20, INK, true), matchWrap(18));
        Collections.sort(r.times);
        for (final String t : new ArrayList<>(r.times)) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(rounded(Color.parseColor("#E8F5EC"), 14));
            row.setPadding(dp(16), dp(8), dp(8), dp(8));
            TextView tv = text(t + "  ›", 30, GREEN_DARK, true);
            row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showTimePicker(t); }
            });
            Button del = bigButton("删除", Color.TRANSPARENT, Color.parseColor("#B3261E"), 18);
            del.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    captureInputs();
                    editing.times.remove(t);
                    showEdit(editing);
                }
            });
            row.addView(del);
            c2.addView(row, matchWrap(8));
        }
        Button addTime = bigButton("＋ 添加一个时间（几点几分）", Color.WHITE, GREEN_DARK, 20);
        GradientDrawable atg = rounded(Color.WHITE, 14);
        atg.setStroke(dp(2), GREEN);
        addTime.setBackground(atg);
        addTime.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickTime(); }
        });
        LinearLayout.LayoutParams atp = matchWrap(12);
        atp.height = dp(60);
        c2.addView(addTime, atp);

        // 常用时间快捷
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[] quick = {"07:00", "08:00", "12:00", "18:00", "20:00", "21:00"};
        for (final String q : quick) {
            Button chip = bigButton(q, Color.parseColor("#E3EDE5"), INK, 15);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(44), 1f);
            cp.leftMargin = dp(4); cp.rightMargin = dp(4);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    captureInputs();
                    if (!editing.times.contains(q)) editing.times.add(q);
                    showEdit(editing);
                }
            });
            chips.addView(chip, cp);
        }
        c2.addView(chips, matchWrap(10));
        body.addView(c2, matchWrap(14));

        // 提醒方式
        LinearLayout c3 = card();
        c3.addView(text("到点怎么提醒", 20, INK, true));
        voiceSwitch = switchRow(c3, "语音提醒（播报下面这句话）", r.voiceOn);
        ringSwitch = switchRow(c3, "铃声通知", r.ringOn);
        flashSwitch = switchRow(c3, "闪光灯闪烁", r.flashOn);
        vibrateSwitch = switchRow(c3, "震动", r.vibrateOn);
        body.addView(c3, matchWrap(14));

        // 自定义语音
        LinearLayout c4 = card();
        c4.addView(text("自定义语音和显示文字", 20, INK, true));
        c4.addView(text("方法一：写什么，提醒时就大字显示什么、语音读什么。保存时自动下载语音存到手机里，之后没网也能播", 16, MUTED, false), matchWrap(6));
        String defaultVoice = r.voiceText.isEmpty()
                ? "该吃药了" + (r.name.isEmpty() ? "" : "，请吃" + r.name)
                        + (r.dosage.isEmpty() ? "" : "，" + r.dosage)
                : r.voiceText;
        voiceInput = input("例如：妈妈，该吃降压药了，记得喝水", defaultVoice);
        c4.addView(voiceInput, matchWrap(8));

        c4.addView(text("方法二：录家人自己的声音（录了就优先播录音）", 16, MUTED, false), matchWrap(16));
        audioStatus = text(r.audioPath.isEmpty() ? "还没录音" : "已有自定义录音 ✓",
                17, r.audioPath.isEmpty() ? MUTED : GREEN_DARK, true);
        c4.addView(audioStatus, matchWrap(6));

        LinearLayout recRow = new LinearLayout(this);
        recRow.setOrientation(LinearLayout.HORIZONTAL);
        recordBtn = bigButton("● 开始录音", Color.parseColor("#B3261E"), Color.WHITE, 19);
        recordBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleRecord(); }
        });
        recRow.addView(recordBtn, new LinearLayout.LayoutParams(0, dp(58), 1f));
        Button pickBtn = bigButton("选录音文件", Color.parseColor("#E3EDE5"), INK, 19);
        pickBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickAudioFile(); }
        });
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(0, dp(58), 1f);
        pp.leftMargin = dp(10);
        recRow.addView(pickBtn, pp);
        c4.addView(recRow, matchWrap(10));

        LinearLayout prevRow = new LinearLayout(this);
        prevRow.setOrientation(LinearLayout.HORIZONTAL);
        Button preview = bigButton("▶ 试听语音", Color.parseColor("#E3EDE5"), INK, 19);
        preview.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { previewVoice(); }
        });
        prevRow.addView(preview, new LinearLayout.LayoutParams(0, dp(58), 1f));
        if (!r.audioPath.isEmpty()) {
            Button delAudio = bigButton("删除录音", Color.WHITE, Color.parseColor("#B3261E"), 19);
            delAudio.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    captureInputs();
                    try { new File(editing.audioPath).delete(); } catch (Exception ignored) {}
                    editing.audioPath = "";
                    showEdit(editing);
                }
            });
            LinearLayout.LayoutParams dp3 = new LinearLayout.LayoutParams(0, dp(58), 1f);
            dp3.leftMargin = dp(10);
            prevRow.addView(delAudio, dp3);
        }
        c4.addView(prevRow, matchWrap(10));
        body.addView(c4, matchWrap(14));

        // 保存 / 试一次 / 删除
        Button save = bigButton("保存提醒", GREEN, Color.WHITE, 24);
        LinearLayout.LayoutParams svp = matchWrap(18);
        svp.height = dp(72);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (saveEditing()) {
                    String nextLabel = Scheduler.nextLabel(MainActivity.this);
                    toast("已保存。" + (nextLabel == null ? "到点会提醒" : nextLabel));
                    showList();
                }
            }
        });
        body.addView(save, svp);

        Button test = bigButton("立即试一次提醒效果（响铃+语音+闪光）",
                Color.parseColor("#FFF3E0"), ORANGE, 19);
        LinearLayout.LayoutParams tep = matchWrap(12);
        tep.height = dp(62);
        test.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!saveEditing()) return;
                Intent i = new Intent(MainActivity.this, AlarmActivity.class);
                i.putExtra("id", editing.id);
                i.putExtra("time", editing.times.isEmpty() ? "" : editing.times.get(0));
                i.putExtra("test", true);
                startActivity(i);
            }
        });
        body.addView(test, tep);

        if (Store.find(this, r.id) != null) {
            Button del = bigButton("删除这个提醒", Color.TRANSPARENT,
                    Color.parseColor("#B3261E"), 19);
            del.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { confirmDelete(); }
            });
            LinearLayout.LayoutParams dlp = matchWrap(10);
            dlp.height = dp(56);
            body.addView(del, dlp);
        }

        setContentView(root);
    }

    private Switch switchRow(LinearLayout parent, String label, boolean checked) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        row.addView(text(label, 19, INK, false), new LinearLayout.LayoutParams(0, -2, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(checked);
        row.addView(sw);
        parent.addView(row);
        return sw;
    }

    private boolean saveEditing() {
        captureInputs();
        if (editing.name.isEmpty()) { toast("请先填药名"); return false; }
        if (editing.times.isEmpty()) { toast("请至少添加一个吃药时间"); return false; }
        if (!editing.daily) {
            boolean anyFuture = false;
            for (String t : editing.times) {
                if (Scheduler.nextTrigger(this, editing, t) > 0) { anyFuture = true; break; }
            }
            if (!anyFuture) { toast("这个日期的时间已经过了，请选未来的日期时间"); return false; }
        }
        editing.enabled = true;
        Store.upsert(this, editing);
        Scheduler.scheduleAll(this);
        OnlineVoice.prefetchAll(this); // 趁现在有网，把语音缓存好
        return true;
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setTitle("删除提醒")
                .setMessage("确定删除「" + editing.name + "」的吃药提醒吗？")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        List<Store.Reminder> list = Store.load(MainActivity.this);
                        for (int i = list.size() - 1; i >= 0; i--) {
                            if (list.get(i).id == editing.id) list.remove(i);
                        }
                        Store.save(MainActivity.this, list);
                        Scheduler.cancelReminder(MainActivity.this, editing.id);
                        Scheduler.scheduleAll(MainActivity.this);
                        toast("已删除");
                        showList();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickDate() {
        captureInputs();
        int y, m, d;
        try {
            String[] p = editing.date.split("-");
            y = Integer.parseInt(p[0]); m = Integer.parseInt(p[1]) - 1; d = Integer.parseInt(p[2]);
        } catch (Exception e) {
            Calendar cal = Calendar.getInstance();
            y = cal.get(Calendar.YEAR); m = cal.get(Calendar.MONTH); d = cal.get(Calendar.DAY_OF_MONTH);
        }
        new DatePickerDialog(this, new DatePickerDialog.OnDateSetListener() {
            @Override public void onDateSet(DatePicker view, int year, int month, int day) {
                editing.date = String.format(Locale.CHINA, "%04d-%02d-%02d", year, month + 1, day);
                showEdit(editing);
            }
        }, y, m, d).show();
    }

    private void pickTime() {
        showTimePicker(null);
    }

    /**
     * 时/分分别用大按钮调节的选择器。
     * initial 为空时默认跟随设备当前时间；不为空时修改那个已有时间。
     */
    private void showTimePicker(final String initial) {
        captureInputs();
        Calendar now = Calendar.getInstance();
        final int[] hm = new int[2];
        if (initial != null) {
            try {
                String[] parts = initial.split(":");
                hm[0] = Integer.parseInt(parts[0]);
                hm[1] = Integer.parseInt(parts[1]);
            } catch (Exception e) {
                hm[0] = now.get(Calendar.HOUR_OF_DAY);
                hm[1] = now.get(Calendar.MINUTE);
            }
        } else {
            hm[0] = now.get(Calendar.HOUR_OF_DAY);
            hm[1] = now.get(Calendar.MINUTE);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(16), dp(20), dp(8));

        final TextView deviceTime = text("", 17, MUTED, false);
        deviceTime.setGravity(Gravity.CENTER);
        root.addView(deviceTime);
        final android.os.Handler ticker = new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable tick = new Runnable() {
            @Override public void run() {
                Calendar c = Calendar.getInstance();
                deviceTime.setText(String.format(Locale.CHINA,
                        "设备当前时间 %02d:%02d:%02d",
                        c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND)));
                ticker.postDelayed(this, 1000);
            }
        };
        ticker.post(tick);

        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(LinearLayout.HORIZONTAL);
        cols.setGravity(Gravity.CENTER);

        final TextView hourVal = text("", 56, GREEN_DARK, true);
        final TextView minVal = text("", 56, GREEN_DARK, true);
        hourVal.setGravity(Gravity.CENTER);
        minVal.setGravity(Gravity.CENTER);
        final Runnable refresh = new Runnable() {
            @Override public void run() {
                hourVal.setText(String.format(Locale.CHINA, "%02d", hm[0]));
                minVal.setText(String.format(Locale.CHINA, "%02d", hm[1]));
            }
        };

        cols.addView(timeColumn("时", hourVal, new View.OnClickListener() {
            @Override public void onClick(View v) { hm[0] = (hm[0] + 1) % 24; refresh.run(); }
        }, new View.OnClickListener() {
            @Override public void onClick(View v) { hm[0] = (hm[0] + 23) % 24; refresh.run(); }
        }), new LinearLayout.LayoutParams(0, -2, 1f));
        TextView colon = text(":", 48, INK, true);
        cols.addView(colon);
        cols.addView(timeColumn("分", minVal, new View.OnClickListener() {
            @Override public void onClick(View v) { hm[1] = (hm[1] + 1) % 60; refresh.run(); }
        }, new View.OnClickListener() {
            @Override public void onClick(View v) { hm[1] = (hm[1] + 59) % 60; refresh.run(); }
        }), new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(cols, matchWrap(10));
        refresh.run();

        // 分钟快捷: 整点/一刻/半点/三刻
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        final int[] quickMin = {0, 15, 30, 45};
        for (final int qm : quickMin) {
            Button chip = bigButton(String.format(Locale.CHINA, ":%02d", qm),
                    Color.parseColor("#E3EDE5"), INK, 18);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(48), 1f);
            cp.leftMargin = dp(4); cp.rightMargin = dp(4);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { hm[1] = qm; refresh.run(); }
            });
            chips.addView(chip, cp);
        }
        root.addView(chips, matchWrap(12));

        Button nowBtn = bigButton("设为设备当前时间", Color.WHITE, GREEN_DARK, 18);
        GradientDrawable ng = rounded(Color.WHITE, 14);
        ng.setStroke(dp(2), GREEN);
        nowBtn.setBackground(ng);
        nowBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Calendar c = Calendar.getInstance();
                hm[0] = c.get(Calendar.HOUR_OF_DAY);
                hm[1] = c.get(Calendar.MINUTE);
                refresh.run();
            }
        });
        LinearLayout.LayoutParams np = matchWrap(12);
        np.height = dp(54);
        root.addView(nowBtn, np);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(initial == null ? "添加吃药时间" : "修改吃药时间")
                .setView(root)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        ticker.removeCallbacks(tick);
                        String t = String.format(Locale.CHINA, "%02d:%02d", hm[0], hm[1]);
                        if (initial != null) editing.times.remove(initial);
                        if (!editing.times.contains(t)) editing.times.add(t);
                        else toast("这个时间已经有了");
                        showEdit(editing);
                    }
                })
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        ticker.removeCallbacks(tick);
                    }
                })
                .create();
        dialog.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override public void onCancel(DialogInterface d) { ticker.removeCallbacks(tick); }
        });
        dialog.show();
    }

    private LinearLayout timeColumn(String label, TextView value,
                                    View.OnClickListener plus, View.OnClickListener minus) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView lab = text(label, 18, MUTED, true);
        lab.setGravity(Gravity.CENTER);
        col.addView(lab);
        Button up = bigButton("＋", GREEN, Color.WHITE, 30);
        up.setOnClickListener(plus);
        col.addView(up, new LinearLayout.LayoutParams(dp(96), dp(64)));
        col.addView(value, new LinearLayout.LayoutParams(dp(110), -2));
        Button down = bigButton("－", Color.parseColor("#E3EDE5"), INK, 30);
        down.setOnClickListener(minus);
        col.addView(down, new LinearLayout.LayoutParams(dp(96), dp(64)));
        return col;
    }

    // ---------- 自定义录音 ----------
    private void toggleRecord() {
        if (recording) {
            stopRecordingQuietly();
            captureInputs();
            if (recordFile != null && recordFile.exists() && recordFile.length() > 0) {
                editing.audioPath = recordFile.getAbsolutePath();
                toast("录音已保存，试听一下吧");
            } else {
                toast("录音太短，没保存");
            }
            showEdit(editing);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_PERM);
            toast("请先允许使用麦克风，然后再点录音");
            return;
        }
        try {
            captureInputs();
            recordFile = new File(getFilesDir(), "voice_" + editing.id + ".m4a");
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioEncodingBitRate(96000);
            recorder.setAudioSamplingRate(44100);
            recorder.setOutputFile(recordFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            recording = true;
            recordBtn.setText("■ 停止录音");
            if (audioStatus != null) audioStatus.setText("正在录音…说完点「停止录音」");
        } catch (Exception e) {
            recording = false;
            toast("录音启动失败，请检查麦克风权限");
        }
    }

    private void stopRecordingQuietly() {
        if (recorder != null) {
            try { if (recording) recorder.stop(); } catch (Exception ignored) {}
            try { recorder.release(); } catch (Exception ignored) {}
            recorder = null;
        }
        recording = false;
    }

    private void pickAudioFile() {
        captureInputs();
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("audio/*");
            startActivityForResult(i, REQ_PICK_AUDIO);
        } catch (Exception e) {
            toast("打不开文件选择");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_AUDIO || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null || editing == null) return;
        try {
            File dest = new File(getFilesDir(), "voice_" + editing.id + ".audio");
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) { toast("读不到这个文件"); return; }
            FileOutputStream out = new FileOutputStream(dest);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
            in.close();
            editing.audioPath = dest.getAbsolutePath();
            toast("已选好录音文件，试听一下吧");
            showEdit(editing);
        } catch (Exception e) {
            toast("复制录音文件失败");
        }
    }

    private void previewVoice() {
        captureInputs();
        if (!editing.audioPath.isEmpty() && new File(editing.audioPath).exists()) {
            try {
                if (previewPlayer != null) { previewPlayer.release(); }
                previewPlayer = new MediaPlayer();
                previewPlayer.setDataSource(editing.audioPath);
                previewPlayer.prepare();
                previewPlayer.start();
                return;
            } catch (Exception e) {
                toast("录音播放失败，改读文字");
            }
        }
        final String textToSpeak = editing.speakText();
        toast("正在朗读，第一次需要联网下载语音…");
        OnlineVoice.speakOnce(this, textToSpeak, new OnlineVoice.FailCallback() {
            @Override public void onFail() {
                runOnUiThread(new Runnable() {
                    @Override public void run() { previewSystemTts(textToSpeak); }
                });
            }
        });
    }

    private void previewSystemTts(final String textToSpeak) {
        if (previewTts == null) {
            previewTts = new TextToSpeech(getApplicationContext(),
                    new TextToSpeech.OnInitListener() {
                        @Override public void onInit(int status) {
                            if (status == TextToSpeech.SUCCESS && previewTts != null) {
                                previewTts.setLanguage(Locale.CHINA);
                                previewTts.setSpeechRate(0.85f);
                                previewTts.speak(textToSpeak, TextToSpeech.QUEUE_FLUSH, null, "preview");
                            } else {
                                toast("手机没有语音朗读引擎，可以录自己的声音");
                            }
                        }
                    });
        } else {
            previewTts.speak(textToSpeak, TextToSpeech.QUEUE_FLUSH, null, "preview");
        }
    }

    // ---------- 软件内更新 ----------
    private void maybeAutoCheckUpdate() {
        AutoUpdateReceiver.scheduleNext(this); // 后台每6小时自动查一次
        android.content.SharedPreferences prefs =
                getSharedPreferences(Store.PREFS, MODE_PRIVATE);
        long last = prefs.getLong("lastUpdateCheck", 0);
        long now = System.currentTimeMillis();
        if (now - last < 30L * 60 * 1000) return;
        prefs.edit().putLong("lastUpdateCheck", now).apply();
        AutoUpdateReceiver.checkAndAutoUpdate(this);
    }

    private void checkUpdateManual() {
        final ProgressDialog pd = ProgressDialog.show(this, null, "正在检查更新…", true, false);
        UpdateChecker.checkForUpdate(this, new UpdateChecker.CheckCallback() {
            @Override public void onResult(UpdateChecker.UpdateInfo info) {
                pd.dismiss();
                if (info.available) showUpdateDialog(info);
                else toast("已是最新版 v" + UpdateChecker.currentVersionName(MainActivity.this));
            }
            @Override public void onError(String message) {
                pd.dismiss();
                toast(message);
            }
        });
    }

    private void showUpdateDialog(final UpdateChecker.UpdateInfo info) {
        String msg = "当前 v" + UpdateChecker.currentVersionName(this)
                + "，新版 v" + info.versionName + "。";
        if (info.changelog != null && !info.changelog.trim().isEmpty()) {
            String log = info.changelog.trim();
            if (log.length() > 600) log = log.substring(0, 600);
            msg += "\n\n" + log;
        }
        new AlertDialog.Builder(this)
                .setTitle("发现新版")
                .setMessage(msg)
                .setPositiveButton("立即更新", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { startUpdate(info); }
                })
                .setNegativeButton("稍后", null)
                .show();
    }

    private void startUpdate(final UpdateChecker.UpdateInfo info) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(this)
                    .setTitle("需要允许安装")
                    .setMessage("第一次在软件里更新，需要允许「吃药提醒」安装应用。点「去允许」，打开开关后回来再点检查更新。")
                    .setPositiveButton("去允许", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            try {
                                Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:" + getPackageName()));
                                startActivity(intent);
                            } catch (Exception e) {
                                toast("打不开设置页，请在系统设置里手动允许");
                            }
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setTitle("下载新版 v" + info.versionName);
        pd.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(false);
        pd.show();
        UpdateChecker.downloadApk(this, info, new UpdateChecker.DownloadCallback() {
            @Override public void onProgress(int percent) { pd.setProgress(percent); }
            @Override public void onDone(File apkFile) {
                pd.dismiss();
                toast("下载完成，正在自动安装");
                UpdateChecker.installApkSilent(MainActivity.this, apkFile);
            }
            @Override public void onError(String message) {
                pd.dismiss();
                toast(message);
            }
        });
    }
}
