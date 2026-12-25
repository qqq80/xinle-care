package com.xinle.care;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** 每天检查一次镜像数据，在经期临近时发本地通知。不联网、不上传任何数据。 */
public class RemindReceiver extends BroadcastReceiver {
    private static final String TAG = "XinleCare";
    private static final String CHANNEL = "yueji_remind";
    private static final String PREF = "yueji_remind_pref";
    private static final String PREF_LAST = "last";
    private static final int REQ = 4201;

    static void schedule(Context ctx) {
        try {
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(ctx, RemindReceiver.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getBroadcast(ctx, REQ, i, flags);
            Calendar c = Calendar.getInstance();
            c.set(Calendar.HOUR_OF_DAY, 9);
            c.set(Calendar.MINUTE, 0);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            if (c.getTimeInMillis() <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_YEAR, 1);
            am.cancel(pi);
            am.setInexactRepeating(AlarmManager.RTC_WAKEUP, c.getTimeInMillis(),
                AlarmManager.INTERVAL_DAY, pi);
            createChannel(ctx);
        } catch (Exception e) {
            Log.e(TAG, "schedule failed", e);
        }
    }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        try {
            String json = new MirrorStore(ctx).readValid();
            String msg = computeMessage(json);
            if (msg != null && !notifiedToday(ctx)) {
                notify(ctx, msg);
                markNotifiedToday(ctx);
            }
        } catch (Exception e) {
            Log.e(TAG, "remind failed", e);
        }
    }

    /** 用最近一次经期开始日 + 周期长度推算下一个经期日。 */
    private static String computeMessage(String json) {
        try {
            if (json == null || json.length() < 10) return null;
            JSONObject root = new JSONObject(json);
            JSONArray starts = root.optJSONArray("starts");
            if (starts == null || starts.length() == 0) return null;

            JSONObject profile = root.optJSONObject("profile");
            int cycle = profile == null ? 28 : profile.optInt("cycleLength", 28);
            int remind = profile == null ? 3 : profile.optInt("remindDays", 3);
            if (cycle < 20 || cycle > 45) cycle = 28;
            if (remind < 0 || remind > 10) remind = 3;

            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            fmt.setLenient(false);
            Date newest = null;
            for (int i = 0; i < starts.length(); i++) {
                try {
                    Date d = fmt.parse(starts.optString(i, ""));
                    if (d != null && (newest == null || d.after(newest))) newest = d;
                } catch (Exception ignored) { }
            }
            if (newest == null) return null;

            Calendar today = Calendar.getInstance();
            resetMidnight(today);
            Calendar next = Calendar.getInstance();
            next.setTime(newest);
            resetMidnight(next);
            int guard = 0;
            while (next.before(today) && guard++ < 240) next.add(Calendar.DAY_OF_YEAR, cycle);

            long diff = (next.getTimeInMillis() - today.getTimeInMillis()) / 86400000L;
            if (diff < 0 || diff > remind) return null;
            if (diff == 0) return "预计今天进入经期，记得留意～";
            return "经期预计还有 " + diff + " 天（"
                + (next.get(Calendar.MONTH) + 1) + "月" + next.get(Calendar.DAY_OF_MONTH)
                + "日左右），提前准备一下～";
        } catch (Exception e) {
            return null;
        }
    }

    private static void resetMidnight(Calendar c) {
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
    }

    private static void notify(Context ctx, String msg) {
        NotificationManager nm =
            (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Intent open = new Intent(ctx, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(ctx, REQ + 1, open, flags);

        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
            ? new Notification.Builder(ctx, CHANNEL)
            : new Notification.Builder(ctx);
        b.setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("鑫乐关心")
            .setContentText(msg)
            .setStyle(new Notification.BigTextStyle().bigText(msg))
            .setAutoCancel(true)
            .setContentIntent(pi);
        if (Build.VERSION.SDK_INT >= 21) b.setColor(0xFFEE6D8E);
        nm.notify(1001, b.build());
    }

    static void createChannel(Context ctx) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "经期提醒",
                    NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("根据你记录的数据，在经期临近时提醒");
                ch.enableVibration(true);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private static boolean notifiedToday(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        return p.getString(PREF_LAST, "").equals(dayKey());
    }

    private static void markNotifiedToday(Context ctx) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(PREF_LAST, dayKey()).apply();
    }

    private static String dayKey() {
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
    }
}
