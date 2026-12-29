package com.example.aiwrongquestionatlasbook;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;

/**
 * 学习提醒广播接收器。
 * 由 {@link StudyReminderScheduler} 定时触发，发送一条学习提醒通知；
 * 提醒间隔与开关来自 SharedPreferences。
 */
public class ReminderReceiver extends BroadcastReceiver {

    /** 通知渠道 ID，需与 MainActivity 中取消通知时保持一致。 */
    public static final String CHANNEL_ID = "study_reminder_channel";
    /** 通知渠道名称（会显示在系统通知设置页面）。 */
    private static final String CHANNEL_NAME = "学习提醒";
    /** 通知 ID。 */
    private static final int NOTIFICATION_ID = 1;
    /** 点击通知时用于打开 MainActivity 的 PendingIntent 请求码。 */
    private static final int CONTENT_INTENT_REQUEST_CODE = 0;

    /** 用户回到 App 后清除已经展示的学习提醒。 */
    public static void cancel(Context context) {
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.cancel(NOTIFICATION_ID);
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }

        AppPreferences preferences = new AppPreferences(context);
        // 用户已经关闭提醒时，忽略可能残留的旧闹钟
        if (!preferences.isReminderEnabled()) {
            return;
        }

        // Android 8.0（API 26）及以上必须先创建通知渠道，重复创建同一 ID 是安全的
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("超过设定时间未打开 App 时提醒复习错题");
            manager.createNotificationChannel(channel);
        }

        // 点击通知后回到首页，并清空原有任务栈
        Intent mainIntent = new Intent(context, MainActivity.class);
        mainIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        PendingIntent contentIntent = PendingIntent.getActivity(
                context,
                CONTENT_INTENT_REQUEST_CODE,
                mainIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        int intervalHours = preferences.getReminderIntervalHours();
        String message = "已经 " + intervalHours
                + " 小时没有复习啦，AI 已为你整理好今日的错题图谱，快来巩固一下吧～";
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("该复习错题啦")
                .setContentText(message)
                // 内容较长，使用 BigTextStyle 保证在通知栏完整展开显示
                .setStyle(new NotificationCompat.BigTextStyle().bigText(message))
                // Android 8.0 以下忽略渠道，靠 priority 提升为横幅通知
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(contentIntent)
                .setAutoCancel(true);

        manager.notify(NOTIFICATION_ID, builder.build());
    }
}
