package com.example.aiwrongquestionatlasbook;

import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;

/**
 * 专注复习页。
 *
 * <p>由首页“今日复习”卡片通过显式 Intent 打开，接收科目名称并显示；
 * 计时交给 {@link StudyTimerService} 前台服务执行，页面通过动态注册的
 * BroadcastReceiver 接收每秒 tick（最简单、且 Service 与 Activity 生命周期解耦）。</p>
 */
public class FocusActivity extends AppCompatActivity {

    /** 显式 Intent 传递科目名称的 key。 */
    public static final String EXTRA_SUBJECT = "extra_focus_subject";

    private String subject;

    private TextView tvTimer;
    private TextView tvStatus;
    private MaterialButton btnStartFocus;
    private MaterialButton btnEndFocus;
    private MaterialButton btnShareResult;

    /** 最近一次已结束会话的秒数，用于结束后可选分享。 */
    private int lastSessionSeconds = 0;

    /** 是否已注册广播接收器，保证 onStart/onStop 成对注销，避免泄漏。 */
    private boolean receiverRegistered = false;

    /** 接收 Service 每秒发送的计时广播。 */
    private final BroadcastReceiver timerReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }
            int seconds = intent.getIntExtra(
                    StudyTimerService.EXTRA_ELAPSED_SECONDS, 0);

            if (StudyTimerService.ACTION_TICK.equals(intent.getAction())) {
                renderTimer(seconds, true);
                setRunningUi(true);
            } else if (StudyTimerService.ACTION_SESSION_STOPPED.equals(intent.getAction())) {
                lastSessionSeconds = seconds;
                renderTimer(seconds, false);
                tvStatus.setText(seconds > 0
                        ? "本次专注已结束，可选择分享学习成果"
                        : "计时已停止");
                setRunningUi(false);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_focus);

        // 1. 显式 Intent 传参：取出 HomeFragment 传来的科目；
        //    没有传参时回退到上次保存错题时选择的学科
        subject = getIntent().getStringExtra(EXTRA_SUBJECT);
        if (subject == null || subject.trim().isEmpty()) {
            subject = new AppPreferences(this).getLastSubject();
        }

        tvTimer = findViewById(R.id.tv_focus_timer);
        tvStatus = findViewById(R.id.tv_focus_status);
        btnStartFocus = findViewById(R.id.btn_start_focus);
        btnEndFocus = findViewById(R.id.btn_end_focus);
        btnShareResult = findViewById(R.id.btn_share_result);
        TextView tvSubject = findViewById(R.id.tv_focus_subject);
        tvSubject.setText("当前复习：" + subject);

        btnStartFocus.setOnClickListener(v -> startFocusSession());
        btnEndFocus.setOnClickListener(v -> endFocusSession());
        // 只有存在已结束的会话时该按钮才可见，是否分享由用户决定
        btnShareResult.setOnClickListener(v -> shareSession(lastSessionSeconds));
        findViewById(R.id.btn_back_focus).setOnClickListener(v -> finish());

        setRunningUi(false);
    }

    @Override
    protected void onStart() {
        super.onStart();

        IntentFilter filter = new IntentFilter();
        filter.addAction(StudyTimerService.ACTION_TICK);
        filter.addAction(StudyTimerService.ACTION_SESSION_STOPPED);
        // targetSdk 34+ 动态注册必须显式声明导出状态；本广播只在自己的进程内使用
        ContextCompat.registerReceiver(this, timerReceiver, filter,
                ContextCompat.RECEIVER_NOT_EXPORTED);
        receiverRegistered = true;

        syncWithService();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (receiverRegistered) {
            unregisterReceiver(timerReceiver);
            receiverRegistered = false;
        }
    }

    /** Activity 重建或从后台返回时，立即恢复“计时中 / 已结束”的界面状态。 */
    private void syncWithService() {
        boolean running = StudyTimerService.isRunning();
        // 计时中显示实时秒数；已停止时回显上一次会话，供用户决定是否分享
        int seconds = running
                ? StudyTimerService.getElapsedSeconds()
                : StudyTimerService.getLastSessionSeconds();
        lastSessionSeconds = running ? 0 : seconds;

        renderTimer(seconds, running);
        setRunningUi(running);
        if (running) {
            tvStatus.setText("专注中，可以锁屏或切到后台，计时不会中断");
        } else if (seconds > 0) {
            tvStatus.setText("本次专注已结束，可选择分享学习成果");
        } else {
            tvStatus.setText("点击“开始专注”，进入专注状态");
        }
    }

    /** 点击“开始专注”：启动前台 Service，之后由广播驱动界面每秒刷新。 */
    private void startFocusSession() {
        if (StudyTimerService.isRunning()) {
            return;
        }

        Intent serviceIntent = new Intent(this, StudyTimerService.class);
        serviceIntent.putExtra(StudyTimerService.EXTRA_SUBJECT, subject);
        try {
            ContextCompat.startForegroundService(this, serviceIntent);
        } catch (IllegalStateException e) {
            // Android 12+ 在后台不允许启动前台服务；本场景从可见页面进入，理论上不会触发
            Toast.makeText(this, "启动计时失败，请回到前台重试", Toast.LENGTH_SHORT).show();
            return;
        }

        lastSessionSeconds = 0;
        renderTimer(0, true);
        setRunningUi(true);
        tvStatus.setText("专注中，可以锁屏或切到后台，计时不会中断");
    }

    /**
     * 点击“结束专注”：只停止 Service，不自动分享。
     * 结束后界面会出现“分享学习成果”按钮，由用户自行决定是否分享。
     */
    private void endFocusSession() {
        if (!StudyTimerService.isRunning()) {
            return;
        }

        int seconds = StudyTimerService.getElapsedSeconds();
        stopService(new Intent(this, StudyTimerService.class));

        lastSessionSeconds = seconds;
        renderTimer(seconds, false);
        setRunningUi(false);
        tvStatus.setText("本次专注已结束，可选择分享学习成果");
    }

    /** 使用 ACTION_SEND + createChooser 调起系统分享面板。 */
    private void shareSession(int seconds) {
        if (seconds <= 0) {
            return;
        }
        // 不足 1 分钟按 1 分钟计，避免分享文案出现“0 分钟”
        int minutes = Math.max(1, (seconds + 59) / 60);
        String shareText = "我在“不做错题”专注复习了" + subject + " " + minutes
                + " 分钟，快来一起攻克错题吧！";

        Intent sendIntent = new Intent(Intent.ACTION_SEND);
        sendIntent.setType("text/plain");
        sendIntent.putExtra(Intent.EXTRA_SUBJECT, "我的专注学习成果");
        sendIntent.putExtra(Intent.EXTRA_TEXT, shareText);

        try {
            startActivity(Intent.createChooser(sendIntent, "分享学习成果"));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "没有找到可用的分享应用", Toast.LENGTH_SHORT).show();
        }
    }

    /** 刷新大号计时器；计时中显示主题蓝，停止后恢复正文黑。 */
    private void renderTimer(int seconds, boolean running) {
        tvTimer.setText(StudyTimerService.formatDuration(seconds));
        tvTimer.setTextColor(ContextCompat.getColor(this,
                running ? R.color.primary : R.color.text_primary));
    }

    /** 计时中启用“结束专注”；结束后才显示可选的“分享学习成果”。 */
    private void setRunningUi(boolean running) {
        btnStartFocus.setEnabled(!running);
        btnEndFocus.setEnabled(running);
        btnStartFocus.setAlpha(running ? 0.5f : 1f);
        btnEndFocus.setAlpha(running ? 1f : 0.5f);

        boolean canShare = !running && lastSessionSeconds > 0;
        btnShareResult.setVisibility(canShare ? View.VISIBLE : View.GONE);
    }
}
