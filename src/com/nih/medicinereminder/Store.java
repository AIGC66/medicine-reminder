package com.nih.medicinereminder;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 一条吃药提醒 + 本地存储（SharedPreferences 里存 JSON 数组）。 */
public final class Store {

    public static final String PREFS = "medicine_reminder";
    private static final String KEY = "reminders_json";
    private static final String KEY_RECORDS = "records_json";

    /** 一条打卡记录：某天某时某药 已吃/漏服。 */
    public static final class Record {
        public long reminderId;
        public String name = "";
        public String date = "";   // yyyy-MM-dd（提醒当天）
        public String time = "";   // HH:mm（提醒时间）
        public boolean taken;      // true=已吃 false=漏服
        public long ts;            // 记录时刻
    }

    public static List<Record> loadRecords(Context ctx) {
        List<Record> list = new ArrayList<>();
        try {
            String str = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_RECORDS, "[]");
            JSONArray arr = new JSONArray(str == null ? "[]" : str);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Record r = new Record();
                r.reminderId = o.optLong("reminderId");
                r.name = o.optString("name", "");
                r.date = o.optString("date", "");
                r.time = o.optString("time", "");
                r.taken = o.optBoolean("taken");
                r.ts = o.optLong("ts");
                list.add(r);
            }
        } catch (Exception ignored) {}
        return list;
    }

    /** 记一条打卡；同一次提醒只保留一条，后记的覆盖先记的（漏服后补吃以已吃为准）。 */
    public static void addRecord(Context ctx, Record rec) {
        List<Record> list = loadRecords(ctx);
        for (int i = list.size() - 1; i >= 0; i--) {
            Record old = list.get(i);
            if (old.reminderId == rec.reminderId
                    && old.date.equals(rec.date) && old.time.equals(rec.time)) {
                list.remove(i);
            }
        }
        list.add(rec);
        while (list.size() > 500) list.remove(0);
        try {
            JSONArray arr = new JSONArray();
            for (Record r : list) {
                JSONObject o = new JSONObject();
                o.put("reminderId", r.reminderId);
                o.put("name", r.name);
                o.put("date", r.date);
                o.put("time", r.time);
                o.put("taken", r.taken);
                o.put("ts", r.ts);
                arr.put(o);
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_RECORDS, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static boolean hasTakenRecord(Context ctx, long reminderId, String date, String time) {
        for (Record r : loadRecords(ctx)) {
            if (r.reminderId == reminderId && r.date.equals(date)
                    && r.time.equals(time) && r.taken) return true;
        }
        return false;
    }

    public static final class Reminder {
        public long id;
        public String name = "";          // 药名
        public String dosage = "";        // 用法用量，如 每次1片 饭后吃
        public List<String> times = new ArrayList<>(); // 多个时间 "08:00"
        public boolean daily = true;      // true=每天 false=指定某一天
        public String date = "";          // 指定日期 yyyy-MM-dd
        public String voiceText = "";     // 自定义语音文字（TTS 朗读）
        public String audioPath = "";     // 自定义录音文件路径（有则优先播放）
        public boolean enabled = true;
        public boolean voiceOn = true;
        public boolean ringOn = true;
        public boolean flashOn = true;
        public boolean vibrateOn = true;
        public String lastTaken = "";     // 上次确认已吃的时间文字

        public String speakText() {
            if (voiceText != null && !voiceText.trim().isEmpty()) return voiceText.trim();
            StringBuilder sb = new StringBuilder("该吃药了");
            if (!name.isEmpty()) sb.append("，请吃").append(name);
            if (!dosage.isEmpty()) sb.append("，").append(dosage);
            return sb.toString();
        }

        /** 提醒时大字显示的文字：跟随自定义语音文字，没自定义就显示「该吃药了」。 */
        public String displayTitle() {
            if (voiceText != null && !voiceText.trim().isEmpty()) return voiceText.trim();
            return "该吃药了";
        }

        public String repeatLabel() {
            return daily ? "每天" : ("只在 " + date);
        }

        public String timesLabel() {
            StringBuilder sb = new StringBuilder();
            List<String> sorted = new ArrayList<>(times);
            Collections.sort(sorted);
            for (int i = 0; i < sorted.size(); i++) {
                if (i > 0) sb.append("   ");
                sb.append(sorted.get(i));
            }
            return sb.toString();
        }

        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("name", name);
            o.put("dosage", dosage);
            JSONArray arr = new JSONArray();
            for (String t : times) arr.put(t);
            o.put("times", arr);
            o.put("daily", daily);
            o.put("date", date);
            o.put("voiceText", voiceText);
            o.put("audioPath", audioPath);
            o.put("enabled", enabled);
            o.put("voiceOn", voiceOn);
            o.put("ringOn", ringOn);
            o.put("flashOn", flashOn);
            o.put("vibrateOn", vibrateOn);
            o.put("lastTaken", lastTaken);
            return o;
        }

        static Reminder fromJson(JSONObject o) {
            Reminder r = new Reminder();
            r.id = o.optLong("id", System.currentTimeMillis());
            r.name = o.optString("name", "");
            r.dosage = o.optString("dosage", "");
            JSONArray arr = o.optJSONArray("times");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) r.times.add(arr.optString(i, "08:00"));
            }
            r.daily = o.optBoolean("daily", true);
            r.date = o.optString("date", "");
            r.voiceText = o.optString("voiceText", "");
            r.audioPath = o.optString("audioPath", "");
            r.enabled = o.optBoolean("enabled", true);
            r.voiceOn = o.optBoolean("voiceOn", true);
            r.ringOn = o.optBoolean("ringOn", true);
            r.flashOn = o.optBoolean("flashOn", true);
            r.vibrateOn = o.optBoolean("vibrateOn", true);
            r.lastTaken = o.optString("lastTaken", "");
            return r;
        }
    }

    private Store() {}

    public static List<Reminder> load(Context ctx) {
        List<Reminder> list = new ArrayList<>();
        try {
            SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String s = p.getString(KEY, "[]");
            JSONArray arr = new JSONArray(s == null ? "[]" : s);
            for (int i = 0; i < arr.length(); i++) list.add(Reminder.fromJson(arr.getJSONObject(i)));
        } catch (Exception ignored) {}
        return list;
    }

    public static void save(Context ctx, List<Reminder> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Reminder r : list) arr.put(r.toJson());
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static Reminder find(Context ctx, long id) {
        for (Reminder r : load(ctx)) if (r.id == id) return r;
        return null;
    }

    /** 更新一条（按 id 替换），找不到就追加。 */
    public static void upsert(Context ctx, Reminder r) {
        List<Reminder> list = load(ctx);
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == r.id) { list.set(i, r); found = true; break; }
        }
        if (!found) list.add(r);
        save(ctx, list);
    }
}
