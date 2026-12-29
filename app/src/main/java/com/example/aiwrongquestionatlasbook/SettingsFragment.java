package com.example.aiwrongquestionatlasbook;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.util.Locale;

/**
 * 设置模块：学习档案、每日目标、学习提醒、通用操作与缓存管理。
 *
 * <p>可编辑的偏好统一写入 {@link AppPreferences}；数据库只负责错题统计。
 * 首页、设置页、录题页在重新可见时读取同一份偏好，因此重启后行为一致。</p>
 */
public class SettingsFragment extends Fragment {

    private AppPreferences preferences;
    private WrongQuestionDatabase database;

    private LinearProgressIndicator progressDaily;
    private TextView tvDailyValue;
    private TextView tvDailyCaption;
    private TextView tvProfileName;
    private TextView tvProfileSubtitle;
    private TextView tvSettingsAvatar;
    private TextView tvReminderInterval;
    private TextView tvCacheValue;
    private MaterialSwitch switchReminder;
    private View rowReminderInterval;
    private MaterialSwitch switchAiUpload;

    /** 刷新开关初始值时避免触发用户操作回调。 */
    private boolean bindingReminder;
    private boolean bindingAiUpload;

    public SettingsFragment() {
        super(R.layout.fragment_settings);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        preferences = new AppPreferences(requireContext());
        database = WrongQuestionDatabase.getInstance(requireContext());

        progressDaily = view.findViewById(R.id.progress_daily);
        tvDailyValue = view.findViewById(R.id.tv_daily_value);
        tvDailyCaption = view.findViewById(R.id.tv_daily_caption);
        tvProfileName = view.findViewById(R.id.tv_profile_name);
        tvProfileSubtitle = view.findViewById(R.id.tv_profile_subtitle);
        tvSettingsAvatar = view.findViewById(R.id.tv_settings_avatar);
        tvReminderInterval = view.findViewById(R.id.tv_reminder_interval);
        tvCacheValue = view.findViewById(R.id.tv_cache_value);
        switchReminder = view.findViewById(R.id.switch_reminder);
        rowReminderInterval = view.findViewById(R.id.row_reminder_interval);
        switchAiUpload = view.findViewById(R.id.switch_ai_upload);

        tvCacheValue.setText(formatSize(cacheSize(requireContext().getCacheDir())));

        // 学习档案：点击资料卡编辑昵称与班级
        view.findViewById(R.id.card_profile)
                .setOnClickListener(v -> showEditProfileDialog());

        // 每日复习目标：点击后选择 4 / 6 / 8 / 10 道
        view.findViewById(R.id.row_daily_target)
                .setOnClickListener(v -> showDailyTargetDialog());

        // 学习提醒：整行点击切换开关，避免小尺寸 Switch 难以点中
        view.findViewById(R.id.row_reminder_switch).setOnClickListener(v ->
                switchReminder.setChecked(!switchReminder.isChecked()));
        switchReminder.setOnCheckedChangeListener(
                (buttonView, isChecked) -> onReminderToggled(isChecked));

        rowReminderInterval.setOnClickListener(v -> showReminderIntervalDialog());

        // AI 识别上传开关：关闭后拍照录题不调用 /transcribe、/classify，只能手动填写
        view.findViewById(R.id.row_ai_upload).setOnClickListener(v ->
                switchAiUpload.setChecked(!switchAiUpload.isChecked()));
        switchAiUpload.setOnCheckedChangeListener(
                (buttonView, isChecked) -> onAiUploadToggled(isChecked));

        // 新手引导：随时可以回看
        view.findViewById(R.id.row_onboarding).setOnClickListener(v ->
                OnboardingDialog.show(requireActivity(), null));

        view.findViewById(R.id.btn_clear_cache).setOnClickListener(v -> {
            clearCache(requireContext().getCacheDir());
            tvCacheValue.setText(formatSize(cacheSize(requireContext().getCacheDir())));
            Toast.makeText(requireContext(), "缓存已清除", Toast.LENGTH_SHORT).show();
        });

        view.findViewById(R.id.btn_check_update).setOnClickListener(v ->
                Toast.makeText(requireContext(), "已是最新版本", Toast.LENGTH_SHORT).show());

        view.findViewById(R.id.btn_about).setOnClickListener(v ->
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.app_name)
                        .setMessage("版本 1.0.0\n让每一道错题都有回响")
                        .setPositiveButton("好", (dialog, which) -> dialog.dismiss())
                        .show());

        refreshPreferences();
        refreshDailyGoal();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (database != null) {
            refreshPreferences();
            refreshDailyGoal();
        }
    }

    /** 刷新昵称、头像、提醒开关等偏好类界面。 */
    private void refreshPreferences() {
        String nickname = preferences.getNickname();
        tvProfileName.setText(nickname);
        tvSettingsAvatar.setText(UiText.avatarLetter(nickname));

        bindingReminder = true;
        switchReminder.setChecked(preferences.isReminderEnabled());
        bindingReminder = false;
        updateReminderUi();

        bindingAiUpload = true;
        switchAiUpload.setChecked(preferences.isAiUploadEnabled());
        bindingAiUpload = false;
    }

    /** 用数据库统计刷新每日目标进度与个人资料里的错题数。 */
    private void refreshDailyGoal() {
        WrongQuestionDatabase.Stats stats = database.getStats();
        int dailyTarget = preferences.getDailyTarget();
        int done = Math.min(stats.assessedToday, dailyTarget);
        int percent = done * 100 / dailyTarget;

        progressDaily.setProgressCompat(percent, true);
        tvDailyValue.setText(done + " / " + dailyTarget);
        tvDailyCaption.setText(done >= dailyTarget
                ? "今日目标已完成，继续保持"
                : "今日还需完成 " + (dailyTarget - done) + " 道 · 点错题箭头标记掌握程度");
        tvProfileSubtitle.setText(preferences.getClassName()
                + " · 已录入 " + stats.total + " 道错题");
    }

    /** 编辑昵称与班级，保存后立刻刷新资料卡；首页返回时也会重新读取。 */
    private void showEditProfileDialog() {
        View content = LayoutInflater.from(requireContext())
                .inflate(R.layout.dialog_edit_profile, null, false);
        EditText etNickname = content.findViewById(R.id.et_nickname);
        EditText etClassName = content.findViewById(R.id.et_class_name);

        etNickname.setText(preferences.getNickname());
        etClassName.setText(preferences.getClassName());
        etNickname.setSelection(etNickname.length());
        etClassName.setSelection(etClassName.length());

        AlertDialog dialog = new MaterialAlertDialogBuilder(requireContext())
                .setTitle("编辑学习档案")
                .setView(content)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", null)
                .create();

        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String nickname = etNickname.getText().toString().trim();
                    String className = etClassName.getText().toString().trim();
                    if (nickname.isEmpty()) {
                        etNickname.setError("请输入昵称");
                        etNickname.requestFocus();
                        return;
                    }
                    if (className.isEmpty()) {
                        etClassName.setError("请输入班级");
                        etClassName.requestFocus();
                        return;
                    }

                    preferences.setNickname(nickname);
                    preferences.setClassName(className);
                    refreshPreferences();
                    refreshDailyGoal();
                    dialog.dismiss();
                    Toast.makeText(requireContext(), "学习档案已保存", Toast.LENGTH_SHORT).show();
                }));

        dialog.show();
    }

    /** 选择每日复习目标；首页与设置页读取同一个 key。 */
    private void showDailyTargetDialog() {
        final int[] targets = {4, 6, 8, 10};
        final String[] labels = {"轻松 · 4 道", "标准 · 6 道", "进阶 · 8 道", "冲刺 · 10 道"};
        int current = preferences.getDailyTarget();
        int checked = 1;
        for (int i = 0; i < targets.length; i++) {
            if (targets[i] == current) {
                checked = i;
            }
        }

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("每日复习目标")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    preferences.setDailyTarget(targets[which]);
                    dialog.dismiss();
                    refreshDailyGoal();
                    Toast.makeText(requireContext(),
                            "每日目标已设为 " + targets[which] + " 道",
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 提醒开关变化：关闭时取消闹钟并清除已有通知。 */
    private void onReminderToggled(boolean enabled) {
        if (bindingReminder) {
            return;
        }

        preferences.setReminderEnabled(enabled);
        updateReminderUi();

        if (enabled) {
            Toast.makeText(requireContext(),
                    "已开启学习提醒，离开 App 后 "
                            + preferences.getReminderIntervalHours() + " 小时提醒",
                    Toast.LENGTH_SHORT).show();
        } else {
            StudyReminderScheduler.cancel(requireContext());
            ReminderReceiver.cancel(requireContext());
            Toast.makeText(requireContext(), "已关闭学习提醒", Toast.LENGTH_SHORT).show();
        }
    }

    /** 只在提醒开启时可选择间隔；下次离开 App 时按新间隔注册闹钟。 */
    private void showReminderIntervalDialog() {
        if (!preferences.isReminderEnabled()) {
            return;
        }

        final int[] hours = {12, 24, 48};
        final String[] labels = {"12 小时", "24 小时", "48 小时"};
        int current = preferences.getReminderIntervalHours();
        int checked = 1;
        for (int i = 0; i < hours.length; i++) {
            if (hours[i] == current) {
                checked = i;
            }
        }

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("提醒间隔")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    preferences.setReminderIntervalHours(hours[which]);
                    dialog.dismiss();
                    updateReminderUi();
                    Toast.makeText(requireContext(),
                            "提醒间隔已设为 " + hours[which] + " 小时，离开 App 后生效",
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 根据开关状态刷新间隔行的可点击状态与文案。 */
    private void updateReminderUi() {
        boolean enabled = preferences.isReminderEnabled();
        tvReminderInterval.setText(preferences.getReminderIntervalHours() + " 小时");
        rowReminderInterval.setEnabled(enabled);
        rowReminderInterval.setAlpha(enabled ? 1f : 0.4f);
    }

    /** AI 上传开关：打开即视为同意上传说明；关闭后确认页不再调用任何 AI 接口。 */
    private void onAiUploadToggled(boolean enabled) {
        if (bindingAiUpload) {
            return;
        }
        if (enabled) {
            preferences.setAiUploadConsent(true);
            preferences.setAiUploadEnabled(true);
            Toast.makeText(requireContext(),
                    "已开启 AI 识别：拍照后会上传图片到云端模型", Toast.LENGTH_SHORT).show();
        } else {
            preferences.setAiUploadEnabled(false);
            Toast.makeText(requireContext(),
                    "已关闭 AI 识别：拍照录题只能手动填写", Toast.LENGTH_SHORT).show();
        }
    }

    /** 递归统计缓存目录大小。 */
    private static long cacheSize(@Nullable File dir) {
        if (dir == null || !dir.exists()) {
            return 0L;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return 0L;
        }
        long total = 0L;
        for (File file : files) {
            total += file.isDirectory() ? cacheSize(file) : file.length();
        }
        return total;
    }

    /** 递归删除缓存目录下的内容。 */
    private static void clearCache(@Nullable File dir) {
        if (dir == null || !dir.exists()) {
            return;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.isDirectory()) {
                clearCache(file);
            }
            file.delete();
        }
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.CHINA, "%.1f KB", bytes / 1024f);
        }
        return String.format(Locale.CHINA, "%.1f MB", bytes / (1024f * 1024f));
    }
}
