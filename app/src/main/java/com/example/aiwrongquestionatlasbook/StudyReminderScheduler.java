package com.example.aiwrongquestionatlasbook;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/**
 * 学习提醒闹钟的统一注册 / 取消入口。
 *
 * <p>原来 MainActivity 里直接写死 24 小时，并把 PendingIntent 的构造
 * 复制了两份。抽到这里之后，MainActivity 与设置页共用同一个请求码、
 * 同一个 Intent，间隔和开关都从 {@link AppPreferences} 读取。</p>
 */
public final class StudyReminderScheduler {

    /** set / cancel 必须使用同一个请求码，才能命中同一个 PendingIntent。 */
    private static final int REMINDER_REQUEST_CODE = 100;

    private StudyReminderScheduler() {
    }

    /** 按用户设置的间隔注册下一次提醒；提醒关闭时确保旧闹钟被取消。 */
    public static void schedule(Context context) {
        Context appContext = context.getApplicationContext();
        AppPreferences preferences = new AppPreferences(appContext);
        if (!preferences.isReminderEnabled()) {
            cancel(appContext);
            return;
        }

        AlarmManager alarmManager =
                (AlarmManager) appContext.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) {
            return;
        }

        long intervalMs = preferences.getReminderIntervalHours() * 60L * 60L * 1000L;
        long triggerAt = System.currentTimeMillis() + intervalMs;
        alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, triggerAt, buildPendingIntent(appContext));
    }

    /** 取消尚未触发的提醒。 */
    public static void cancel(Context context) {
        Context appContext = context.getApplicationContext();
        AlarmManager alarmManager =
                (AlarmManager) appContext.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager != null) {
            alarmManager.cancel(buildPendingIntent(appContext));
        }
    }

    private static PendingIntent buildPendingIntent(Context context) {
        Intent intent = new Intent(context, ReminderReceiver.class);
        return PendingIntent.getBroadcast(
                context,
                REMINDER_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
