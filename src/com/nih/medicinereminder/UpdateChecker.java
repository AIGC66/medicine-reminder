package com.nih.medicinereminder;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 应用内更新。更新源：
 * 1. 优先 GitHub Releases 最新版（tag + .apk 附件），按 versionName 比较；
 * 2. 降级仓库根目录 version.json，按 versionCode 比较。
 * 安装走系统安装器（ACTION_VIEW + 自有 ApkProvider 的 content:// URI），不做静默安装。
 */
public class UpdateChecker {
    public static final String OWNER = "AIGC66";
    public static final String REPO = "medicine-reminder";
    public static final String RELEASES_LATEST_URL =
            "https://api.github.com/repos/" + OWNER + "/" + REPO + "/releases/latest";
    public static final String VERSION_JSON_URL =
            "https://raw.githubusercontent.com/" + OWNER + "/" + REPO + "/main/version.json";
    public static final String REPO_URL = "https://github.com/" + OWNER + "/" + REPO;
    public static final long AUTO_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000;

    public static class UpdateInfo {
        public int versionCode = -1;
        public String versionName = "";
        public String apkUrl = "";
        public String changelog = "";
        public boolean available = false;
    }

    public interface CheckCallback {
        void onResult(UpdateInfo info);
        void onError(String message);
    }

    public interface DownloadCallback {
        void onProgress(int percent);
        void onDone(File apkFile);
        void onError(String message);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static int currentVersionCode(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) ctx.getPackageManager()
                        .getPackageInfo(ctx.getPackageName(), 0).getLongVersionCode();
            }
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    public static String currentVersionName(Context ctx) {
        try {
            String v = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
            return v == null ? "" : v;
        } catch (Exception e) {
            return "";
        }
    }

    public static int compareVersionNames(String a, String b) {
        String[] pa = stripV(a).split("\\.");
        String[] pb = stripV(b).split("\\.");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            int va = i < pa.length ? parseIntSafe(pa[i]) : 0;
            int vb = i < pb.length ? parseIntSafe(pb[i]) : 0;
            if (va != vb) return va - vb;
        }
        return 0;
    }

    private static String stripV(String s) {
        if (s == null) return "";
        s = s.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        return s;
    }

    private static int parseIntSafe(String s) {
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') digits.append(c);
            else break;
        }
        try {
            return digits.length() == 0 ? 0 : Integer.parseInt(digits.toString());
        } catch (Exception e) {
            return 0;
        }
    }

    public static void checkForUpdate(final Context ctx, final CheckCallback cb) {
        new Thread(() -> {
            final UpdateInfo info = checkSync(ctx);
            MAIN.post(() -> {
                if (info == null) cb.onError("检查失败，请检查网络后稍后再试（更新源在 GitHub）");
                else cb.onResult(info);
            });
        }).start();
    }

    private static UpdateInfo checkSync(Context ctx) {
        int currentCode = currentVersionCode(ctx);
        String currentName = currentVersionName(ctx);
        // 1) GitHub Releases 最新版
        try {
            String body = httpGet(RELEASES_LATEST_URL);
            if (body != null) {
                JSONObject rel = new JSONObject(body);
                String tag = rel.optString("tag_name", "");
                String apkUrl = "";
                JSONArray assets = rel.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.optJSONObject(i);
                        if (a == null) continue;
                        if (a.optString("name", "").toLowerCase().endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url", "");
                            break;
                        }
                    }
                }
                if (!tag.isEmpty() && !apkUrl.isEmpty()) {
                    UpdateInfo info = new UpdateInfo();
                    info.versionName = stripV(tag);
                    info.apkUrl = apkUrl;
                    info.changelog = rel.optString("body", "");
                    info.available = compareVersionNames(tag, currentName) > 0;
                    return info;
                }
            }
        } catch (Exception ignored) { }
        // 2) 降级：version.json
        try {
            String body = httpGet(VERSION_JSON_URL);
            if (body == null) return null;
            JSONObject v = new JSONObject(body);
            UpdateInfo info = new UpdateInfo();
            info.versionCode = v.optInt("versionCode", -1);
            info.versionName = v.optString("versionName", "");
            info.apkUrl = v.optString("apkUrl", "");
            info.changelog = v.optString("changelog", "");
            if (info.apkUrl.isEmpty() || info.versionName.isEmpty()) return null;
            info.available = info.versionCode > 0
                    ? info.versionCode > currentCode
                    : compareVersionNames(info.versionName, currentName) > 0;
            return info;
        } catch (Exception e) {
            return null;
        }
    }

    private static String httpGet(String urlString) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlString).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "MedicineReminder-Android");
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line).append('\n');
            reader.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static void downloadApk(final Context ctx, final UpdateInfo info,
                                   final DownloadCallback cb) {
        new Thread(() -> {
            File outFile = null;
            try {
                File dir = new File(ctx.getExternalFilesDir(null), "updates");
                if (!dir.exists()) dir.mkdirs();
                outFile = new File(dir, "medicine-reminder-v" + info.versionName + ".apk");
                HttpURLConnection conn = (HttpURLConnection) new URL(info.apkUrl).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(20000);
                conn.setRequestProperty("User-Agent", "MedicineReminder-Android");
                conn.setInstanceFollowRedirects(true);
                if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                    throw new Exception("下载失败（HTTP " + conn.getResponseCode() + "）");
                }
                long total = conn.getContentLengthLong();
                BufferedInputStream input = new BufferedInputStream(conn.getInputStream());
                FileOutputStream out = new FileOutputStream(outFile);
                byte[] buf = new byte[8192];
                long done = 0;
                int read;
                int lastPercent = -1;
                while ((read = input.read(buf)) != -1) {
                    out.write(buf, 0, read);
                    done += read;
                    if (total > 0) {
                        int pct = (int) (done * 100 / total);
                        if (pct != lastPercent) {
                            lastPercent = pct;
                            final int p = pct;
                            MAIN.post(() -> cb.onProgress(p));
                        }
                    }
                }
                out.flush();
                out.close();
                input.close();
                conn.disconnect();
                final File result = outFile;
                MAIN.post(() -> cb.onDone(result));
            } catch (Exception e) {
                if (outFile != null) outFile.delete();
                final String msg = "下载失败：" + e.getMessage();
                MAIN.post(() -> cb.onError(msg));
            }
        }).start();
    }

    /**
     * 静默安装：用 PackageInstaller 会话并声明不需要用户确认。
     * Android 12+ 且本应用是该应用的安装来源时可真正免确认；
     * 否则系统会回调 STATUS_PENDING_USER_ACTION，由 InstallReceiver 弹确认。
     * 会话失败时降级为打开系统安装器。
     */
    public static void installApkSilent(Context ctx, File apkFile) {
        try {
            PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(ctx.getPackageName());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                params.setRequireUserAction(
                        PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            }
            int sessionId = installer.createSession(params);
            PackageInstaller.Session session = installer.openSession(sessionId);
            java.io.OutputStream out = session.openWrite("update.apk", 0, apkFile.length());
            java.io.InputStream in = new java.io.FileInputStream(apkFile);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            session.fsync(out);
            out.close();
            in.close();
            Intent result = new Intent(ctx, InstallReceiver.class);
            result.setAction(InstallReceiver.ACTION);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                flags |= PendingIntent.FLAG_MUTABLE;
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getBroadcast(ctx, sessionId, result, flags);
            session.commit(pi.getIntentSender());
            session.close();
        } catch (Exception e) {
            installApk(ctx, apkFile);
        }
    }

    public static void installApk(Context ctx, File apkFile) {
        Uri uri = Uri.parse("content://com.nih.medicinereminder.fileprovider/" + apkFile.getName());
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ctx.startActivity(intent);
    }
}
