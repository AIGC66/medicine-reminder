package com.nih.medicinereminder;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;

/**
 * 小体积语音方案（APK 控制在 1M 以内）：
 * 保存/试听时联网把播报文字合成语音并缓存到手机里，
 * 到点直接播缓存，没网也能响；万一没缓存又没网，
 * 播内置兜底语音「该吃药了，请按时吃药」，绝不哑火。
 */
public final class OnlineVoice {

    public interface FailCallback { void onFail(); }

    private static MediaPlayer player;
    private static Thread playThread;
    private static volatile boolean playing = false;

    private OnlineVoice() {}

    private static File cacheFile(Context ctx, String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(text.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            File dir = new File(ctx.getFilesDir(), "voice_cache");
            if (!dir.exists()) dir.mkdirs();
            return new File(dir, sb.toString() + ".mp3");
        } catch (Exception e) {
            return new File(ctx.getFilesDir(), "voice_cache.mp3");
        }
    }

    /** 有缓存直接返回；没有就联网下载（百度语音，失败换谷歌），成功返回文件。 */
    private static File ensureCached(Context ctx, String text) {
        File f = cacheFile(ctx, text);
        if (f.exists() && f.length() > 1024) return f;
        String encoded;
        try { encoded = URLEncoder.encode(text, "UTF-8"); }
        catch (Exception e) { return null; }
        String[] urls = {
                "https://fanyi.baidu.com/gettts?lan=zh&text=" + encoded + "&spd=4&source=web",
                "https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=zh-CN&q=" + encoded
        };
        for (String u : urls) {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(u).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(15000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                if (conn.getResponseCode() != 200) continue;
                InputStream in = conn.getInputStream();
                File tmp = new File(f.getAbsolutePath() + ".tmp");
                FileOutputStream out = new FileOutputStream(tmp);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.close();
                in.close();
                conn.disconnect();
                if (tmp.length() > 1024 && isMp3(tmp)) {
                    if (f.exists()) f.delete();
                    tmp.renameTo(f);
                    return f;
                }
                tmp.delete();
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static boolean isMp3(File f) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] head = new byte[3];
            int n = in.read(head);
            in.close();
            if (n < 3) return false;
            // ID3 标签或 MPEG 帧同步头
            return (head[0] == 'I' && head[1] == 'D' && head[2] == '3')
                    || ((head[0] & 0xFF) == 0xFF && (head[1] & 0xE0) == 0xE0);
        } catch (Exception e) {
            return false;
        }
    }

    /** 提前缓存所有开启提醒的语音（保存后/打开应用时调用，后台跑）。 */
    public static void prefetchAll(final Context ctx) {
        new Thread(new Runnable() {
            @Override public void run() {
                for (Store.Reminder r : Store.load(ctx)) {
                    if (r.enabled && r.voiceOn && r.audioPath.isEmpty()) {
                        ensureCached(ctx, r.speakText());
                    }
                }
            }
        }).start();
    }

    public static void speakLoop(final Context ctx, final String text, final FailCallback fail) {
        speakInternal(ctx, text, true, fail);
    }

    public static void speakOnce(final Context ctx, final String text, final FailCallback fail) {
        speakInternal(ctx, text, false, fail);
    }

    private static void speakInternal(final Context ctx, final String text,
                                      final boolean loop, final FailCallback fail) {
        stop();
        playing = true;
        playThread = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    File f = ensureCached(ctx, text);
                    while (playing) {
                        if (f != null) playFile(f);
                        else playBuiltin(ctx);
                        if (!loop) break;
                        long end = System.currentTimeMillis() + 1500;
                        while (playing && System.currentTimeMillis() < end) Thread.sleep(100);
                    }
                } catch (Throwable e) {
                    if (playing && fail != null) fail.onFail();
                } finally {
                    playing = false;
                }
            }
        });
        playThread.start();
    }

    private static MediaPlayer newPlayer() {
        MediaPlayer mp = new MediaPlayer();
        mp.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());
        return mp;
    }

    private static void playAndWait(MediaPlayer mp) throws Exception {
        synchronized (OnlineVoice.class) { player = mp; }
        mp.prepare();
        mp.start();
        int duration = mp.getDuration();
        long end = System.currentTimeMillis() + (duration > 0 ? duration : 4000) + 200;
        while (playing && System.currentTimeMillis() < end) Thread.sleep(100);
        try { mp.stop(); } catch (Exception ignored) {}
        mp.release();
        synchronized (OnlineVoice.class) { if (player == mp) player = null; }
    }

    private static void playFile(File f) throws Exception {
        MediaPlayer mp = newPlayer();
        mp.setDataSource(f.getAbsolutePath());
        playAndWait(mp);
    }

    /** 内置兜底语音片段（res/raw/voice_default.mp3）。 */
    private static void playBuiltin(Context ctx) throws Exception {
        MediaPlayer mp = newPlayer();
        AssetFileDescriptor afd = ctx.getResources().openRawResourceFd(R.raw.voice_default);
        mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
        afd.close();
        playAndWait(mp);
    }

    public static synchronized void stop() {
        playing = false;
        if (player != null) {
            try { player.pause(); } catch (Exception ignored) {}
        }
        if (playThread != null) {
            playThread.interrupt();
            playThread = null;
        }
    }
}
