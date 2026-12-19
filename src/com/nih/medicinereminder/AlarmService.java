package com.nih.medicinereminder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;

import java.io.File;
import java.util.Locale;

/**
 * 到点强提醒：铃声 + 语音（自定义录音优先，否则 TTS 朗读自定义文字）
 * + 闪光灯闪烁 + 震动，循环播放直到点「我已吃药」/「稍后提醒」，
 * 最长 5 分钟自动停（防没人在旁边时一直响耗电）。
 */
public class AlarmService extends Service {

    public static final String ACTION_START = "com.nih.medicinereminder.START_ALARM";
    public static final String ACTION_STOP = "com.nih.medicinereminder.STOP_ALARM";
    static final String CHANNEL_ID = "medicine_alarm_channel";
    static final int NOTIFICATION_ID = 2001;

    private MediaPlayer ringPlayer;
    private MediaPlayer voicePlayer;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private Vibrator vibrator;
    private Thread torchThread;
    private volatile boolean torchRunning = false;
    private String torchCameraId;
    private PowerManager.WakeLock wakeLock;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable speakLoop;
    private Runnable autoStop;
    private Store.Reminder current;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopEverything();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        long id = intent == null ? -1 : intent.getLongExtra("id", -1);
        String time = intent == null ? "" : intent.getStringExtra("time");
        Store.Reminder r = Store.find(this, id);
        if (r == null) { stopSelf(); return START_NOT_STICKY; }
        current = r;

        android.app.Notification notif = buildNotification(this, r, time == null ? "" : time);
        if (Build.VERSION.SDK_INT >= 29) {
            // mediaPlayback 类型与清单声明一致，Android 14 不带类型会直接崩
            startForeground(NOTIFICATION_ID, notif,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notif);
        }
        stopPlayers(); // 先停旧的，避免叠加
        acquireWakeLock();
        if (r.ringOn) startRing(r.voiceOn);
        if (r.voiceOn) startVoice(r);
        if (r.flashOn) startTorch();
        if (r.vibrateOn) startVibration();

        if (autoStop != null) handler.removeCallbacks(autoStop);
        autoStop = new Runnable() {
            @Override public void run() {
                stopEverything();
                stopForeground(true);
                stopSelf();
            }
        };
        handler.postDelayed(autoStop, 5 * 60 * 1000L);
        return START_STICKY;
    }

    static Notification buildNotification(Context ctx, Store.Reminder r, String time) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "吃药提醒", NotificationManager.IMPORTANCE_HIGH);
                ch.setLockscreenVisibility(android.app.Notification.VISIBILITY_PUBLIC);
                try { ch.setBypassDnd(true); } catch (Exception ignored) {}
            ch.setDescription("到时间吃药时响铃提醒");
            ch.setSound(null, null); // 声音由 AlarmService 播，避免双重响
            ch.enableVibration(false);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(ctx, AlarmActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        open.putExtra("id", r.id);
        open.putExtra("time", time);
        int pf = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) pf |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent fullPi = PendingIntent.getActivity(ctx, (int) (r.id % 100000), open, pf);

        Intent takenIntent = new Intent(ctx, AlarmReceiver.class);
        takenIntent.setAction(AlarmReceiver.ACTION_TAKEN);
        takenIntent.putExtra("id", r.id);
        takenIntent.putExtra("time", time);
        PendingIntent takenPi = PendingIntent.getBroadcast(ctx, (int) (r.id % 100000) + 500000, takenIntent, pf);

        Intent snoozeIntent = new Intent(ctx, AlarmReceiver.class);
        snoozeIntent.setAction(AlarmReceiver.ACTION_SNOOZE);
        snoozeIntent.putExtra("id", r.id);
        snoozeIntent.putExtra("time", time);
        PendingIntent snoozePi = PendingIntent.getBroadcast(ctx, (int) (r.id % 100000) + 600000, snoozeIntent, pf);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) b = new Notification.Builder(ctx, CHANNEL_ID);
        else b = new Notification.Builder(ctx);
        String text = r.name + (r.dosage.isEmpty() ? "" : " · " + r.dosage);
        return b.setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(r.displayTitle() + (time.isEmpty() ? "" : " " + time))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text + "\n" + r.speakText()))
                .setCategory(Notification.CATEGORY_ALARM)
                .setPriority(Notification.PRIORITY_MAX)
                .setOngoing(true)
                .setContentIntent(fullPi)
                .setFullScreenIntent(fullPi, true)
                .addAction(android.R.drawable.ic_menu_send, "我已吃药", takenPi)
                .addAction(android.R.drawable.ic_menu_recent_history, "10分钟后再提醒", snoozePi)
                .build();
    }

    private void acquireWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null) return;
            if (wakeLock != null && wakeLock.isHeld()) return;
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MedicineReminder:alarm");
            wakeLock.acquire(5 * 60 * 1000L);
        } catch (Exception ignored) {}
    }

    private MediaPlayer newAlarmPlayer() {
        MediaPlayer mp = new MediaPlayer();
        mp.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build());
        return mp;
    }

    private void startRing(boolean voiceAlsoOn) {
        try {
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            if (uri == null) return;
            ringPlayer = newAlarmPlayer();
            ringPlayer.setDataSource(this, uri);
            ringPlayer.setLooping(true);
            float vol = voiceAlsoOn ? 0.30f : 1.0f; // 有语音时铃声放轻，听清语音
            ringPlayer.setVolume(vol, vol);
            ringPlayer.prepare();
            ringPlayer.start();
        } catch (Exception e) {
            releasePlayer(ringPlayer); ringPlayer = null;
        }
    }

    private void startVoice(final Store.Reminder r) {
        // 1) 自定义录音：循环播放家人录的声音
        if (r.audioPath != null && !r.audioPath.isEmpty()) {
            File f = new File(r.audioPath);
            if (f.exists() && f.length() > 0) {
                try {
                    voicePlayer = newAlarmPlayer();
                    voicePlayer.setDataSource(r.audioPath);
                    voicePlayer.setLooping(true);
                    voicePlayer.setVolume(1f, 1f);
                    voicePlayer.prepare();
                    voicePlayer.start();
                    return;
                } catch (Exception e) {
                    releasePlayer(voicePlayer); voicePlayer = null;
                    // 录音坏了就落到 TTS，不哑火
                }
            }
        }
        // 2) 在线合成语音（保存时已缓存，到点离线播；没缓存播内置兜底句），失败再降级系统 TTS
        final String text = r.speakText();
        final Store.Reminder fr = r;
        OnlineVoice.speakLoop(this, text, new OnlineVoice.FailCallback() {
            @Override public void onFail() {
                handler.post(new Runnable() {
                    @Override public void run() { startSystemTts(fr); }
                });
            }
        });
    }

    /** 降级：系统 TTS 朗读自定义文字，重复播报。 */
    private void startSystemTts(Store.Reminder r) {
        final String text = r.speakText();
        ttsReady = false;
        try {
            if (tts != null) { tts.stop(); tts.shutdown(); }
        } catch (Exception ignored) {}
        tts = new TextToSpeech(getApplicationContext(), new TextToSpeech.OnInitListener() {
            @Override public void onInit(int status) {
                if (status == TextToSpeech.SUCCESS && tts != null) {
                    int res = tts.setLanguage(Locale.CHINA);
                    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts.setLanguage(Locale.getDefault());
                    }
                    tts.setSpeechRate(0.85f); // 慢一点，老人听得清
                    ttsReady = true;
                    speakNow(text);
                }
            }
        });
        if (speakLoop != null) handler.removeCallbacks(speakLoop);
        speakLoop = new Runnable() {
            @Override public void run() {
                if (ttsReady && tts != null && !tts.isSpeaking()) speakNow(text);
                handler.postDelayed(this, 9000L);
            }
        };
        handler.postDelayed(speakLoop, 9000L);
    }

    private void speakNow(String text) {
        try {
            android.os.Bundle params = new android.os.Bundle();
            params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM,
                    android.media.AudioManager.STREAM_ALARM);
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "medicine");
        } catch (Exception ignored) {}
    }

    private void startVibration() {
        try {
            vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (vibrator == null || !vibrator.hasVibrator()) return;
            long[] pattern = {0, 600, 400, 600, 1200};
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0));
            } else {
                vibrator.vibrate(pattern, 0);
            }
        } catch (Exception ignored) {}
    }

    /** 闪光灯亮灭闪烁，直到停止。无闪光灯就跳过，不崩。 */
    private void startTorch() {
        try {
            CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
            if (cm == null) return;
            String id = null;
            for (String cid : cm.getCameraIdList()) {
                CameraCharacteristics c = cm.getCameraCharacteristics(cid);
                Boolean flash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if (flash != null && flash) {
                    id = cid;
                    if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) break;
                }
            }
            if (id == null) return;
            torchCameraId = id;
            final CameraManager fcm = cm;
            final String fid = id;
            torchRunning = true;
            torchThread = new Thread(new Runnable() {
                @Override public void run() {
                    boolean on = false;
                    while (torchRunning) {
                        try {
                            on = !on;
                            fcm.setTorchMode(fid, on);
                            Thread.sleep(on ? 450 : 350);
                        } catch (InterruptedException e) {
                            break;
                        } catch (Exception e) {
                            break;
                        }
                    }
                    try { fcm.setTorchMode(fid, false); } catch (Exception ignored) {}
                }
            });
            torchThread.start();
        } catch (Exception ignored) {}
    }

    private void releasePlayer(MediaPlayer mp) {
        try {
            if (mp != null) {
                if (mp.isPlaying()) mp.stop();
                mp.release();
            }
        } catch (Exception ignored) {}
    }

    private void stopPlayers() {
        OnlineVoice.stop();
        releasePlayer(ringPlayer); ringPlayer = null;
        releasePlayer(voicePlayer); voicePlayer = null;
        if (speakLoop != null) handler.removeCallbacks(speakLoop);
        try { if (tts != null) tts.stop(); } catch (Exception ignored) {}
        torchRunning = false;
        if (torchThread != null) { torchThread.interrupt(); torchThread = null; }
        try {
            if (torchCameraId != null) {
                CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
                if (cm != null) cm.setTorchMode(torchCameraId, false);
            }
        } catch (Exception ignored) {}
        try { if (vibrator != null) vibrator.cancel(); } catch (Exception ignored) {}
    }

    private void stopEverything() {
        stopPlayers();
        if (autoStop != null) handler.removeCallbacks(autoStop);
        try { if (tts != null) { tts.shutdown(); tts = null; } } catch (Exception ignored) {}
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {}
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(NOTIFICATION_ID);
    }

    @Override
    public void onDestroy() {
        stopEverything();
        super.onDestroy();
    }
}
