package com.example.aiwrongquestionatlasbook;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import java.util.Locale;

/**
 * 专注计时服务。
 *
 * <p>以前台服务的形式运行：进入前台后每秒刷新一次通知栏文案，
 * 同时向 {@link FocusActivity} 发送本地广播，让页面上的大号计时器同步刷新。
 * 计时值由 {@link SystemClock#elapsedRealtime()} 差值计算，即使 Handler
 * 的某次回调因系统休眠被延后，恢复后显示的时间依然是准确的。</p>
 */
public class StudyTimerService extends Service {

    /** 每秒 tick 广播：Service → FocusActivity。 */
    public static final String ACTION_TICK =
            "com.example.aiwrongquestionatlasbook.action.STUDY_TICK";
    /** 计时结束广播：主动停止或通知栏“结束专注”都会发出。 */
    public static final String ACTION_SESSION_STOPPED =
            "com.example.aiwrongquestionatlasbook.action.STUDY_SESSION_STOPPED";
    /** 通知栏“结束专注”按钮使用的动作。 */
    public static final String ACTION_STOP =
            "com.example.aiwrongquestionatlasbook.action.STOP_STUDY_TIMER";

    /** 广播中携带的已坚持秒数。 */
    public static final String EXTRA_ELAPSED_SECONDS = "extra_elapsed_seconds";
    /** 启动服务时传入的复习科目，用于通知栏文案。 */
    public static final String EXTRA_SUBJECT = "extra_study_subject";

    /** 专注计时通知渠道。 */
    public static final String CHANNEL_ID = "focus_timer_channel";
    private static final String CHANNEL_NAME = "专注计时";
    /** 前台通知 ID，与后续 notify 更新使用同一个 ID。 */
    private static final int NOTIFICATION_ID = 2;
    private static final long TICK_INTERVAL_MS = 1000L;

    // ---- 进程内的轻量状态，供 FocusActivity 重建 / 从后台回来时立即读取 ----
    private static volatile boolean running = false;
    private static volatile int elapsedSeconds = 0;
    /** 最近一次已结束会话的时长，页面据此决定是否展示“分享学习成果”按钮。 */
    private static volatile int lastSessionSeconds = 0;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private NotificationManager notificationManager;

    /** 本次会话开始的 elapsedRealtime，用时间差避免逐秒累加产生漂移。 */
    private long sessionStartElapsedRealtime;
    private String subject = Subjects.DEFAULT;

    /** 每秒执行一次：计算真实时长 → 更新通知 → 广播给页面。 */
    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running) {
                return;
            }
            int seconds = (int) ((SystemClock.elapsedRealtime()
                    - sessionStartElapsedRealtime) / 1000L);
            elapsedSeconds = seconds;
            updateNotification(seconds);
            broadcastSeconds(ACTION_TICK, seconds);
            handler.postDelayed(this, TICK_INTERVAL_MS);
        }
    };

    /** 服务是否正在计时（Activity 重建时用来恢复按钮状态）。 */
    public static boolean isRunning() {
        return running;
    }

    /** 当前会话已坚持的秒数；未运行时返回 0。 */
    public static int getElapsedSeconds() {
        return running ? elapsedSeconds : 0;
    }

    /** 最近一次已结束会话的秒数；从未结束过会话时返回 0。 */
    public static int getLastSessionSeconds() {
        return lastSessionSeconds;
    }

    /** 将秒数格式化为 mm:ss，供页面与通知栏共用。 */
    public static String formatDuration(int totalSeconds) {
        int safeSeconds = Math.max(0, totalSeconds);
        return String.format(Locale.US, "%02d:%02d",
                safeSeconds / 60, safeSeconds % 60);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        notificationManager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // 通知栏“结束专注”按钮：停止服务，onDestroy 中会清理计时并通知页面
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }

        if (!running) {
            if (intent != null && intent.getStringExtra(EXTRA_SUBJECT) != null) {
                subject = intent.getStringExtra(EXTRA_SUBJECT);
            } else {
                subject = new AppPreferences(this).getLastSubject();
            }

            running = true;
            elapsedSeconds = 0;
            lastSessionSeconds = 0;
            sessionStartElapsedRealtime = SystemClock.elapsedRealtime();

            // 必须在启动后 5 秒内进入前台，否则 Android 8.0+ 会抛异常
            startForeground(NOTIFICATION_ID, buildNotification(0));
            broadcastSeconds(ACTION_TICK, 0);
            handler.postDelayed(tickRunnable, TICK_INTERVAL_MS);
        }
        return START_NOT_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        // 本服务只以 startService / startForegroundService 方式使用
        return null;
    }

    @Override
    public void onDestroy() {
        boolean wasRunning = running;
        int finalSeconds = elapsedSeconds;

        // 先停掉 Handler，再清空静态状态，避免 Activity 销毁后仍有消息引用导致泄漏
        running = false;
        handler.removeCallbacksAndMessages(null);
        elapsedSeconds = 0;

        if (wasRunning) {
            lastSessionSeconds = finalSeconds;
            broadcastSeconds(ACTION_SESSION_STOPPED, finalSeconds);
        }
        // 移除前台通知；STOP_FOREGROUND_REMOVE 在 API 24+ 可用（minSdk 28）
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    private void createNotificationChannel() {
        if (notificationManager == null) {
            return;
        }
        // minSdk 28 > API 26，可以直接使用 NotificationChannel
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("专注计时期间在通知栏实时显示已坚持时间");
        channel.setShowBadge(false);
        notificationManager.createNotificationChannel(channel);
    }

    /** 构造前台通知：标题按作业要求显示“专注中 - 已坚持 00:15”。 */
    private Notification buildNotification(int seconds) {
        Intent contentIntent = new Intent(this, FocusActivity.class);
        contentIntent.putExtra(FocusActivity.EXTRA_SUBJECT, subject);
        contentIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent piContent = PendingIntent.getActivity(
                this, 0, contentIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, StudyTimerService.class)
                .setAction(ACTION_STOP);
        PendingIntent piStop = PendingIntent.getService(
                this, 1, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("专注中 - 已坚持 " + formatDuration(seconds))
                .setContentText("正在复习" + subject + "，点击返回专注页面")
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setContentIntent(piContent)
                .addAction(R.drawable.ic_notification, "结束专注", piStop)
                .build();
    }

    /** 每秒刷新通知内容（复用前台通知 ID，不会额外产生通知）。 */
    private void updateNotification(int seconds) {
        if (notificationManager == null || !hasNotificationPermission()) {
            return;
        }
        notificationManager.notify(NOTIFICATION_ID, buildNotification(seconds));
    }

    /** Android 13+ 未授予通知权限时只跳过刷新，计时本身不受影响。 */
    private boolean hasNotificationPermission() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || ContextCompat.checkSelfPermission(this,
                        Manifest.permission.POST_NOTIFICATIONS)
                        == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * 发送仅限本应用接收的广播。
     * 显式 setPackage 后，即使接收方注册为 RECEIVER_NOT_EXPORTED 也能收到。
     */
    private void broadcastSeconds(String action, int seconds) {
        Intent intent = new Intent(action);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_ELAPSED_SECONDS, seconds);
        sendBroadcast(intent);
    }
}
