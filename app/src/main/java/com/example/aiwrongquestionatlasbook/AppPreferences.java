package com.example.aiwrongquestionatlasbook;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 应用内所有 SharedPreferences 读写入口。
 *
 * <p>把 key、默认值与类型转换集中在一个类里，业务代码只调用有语义的
 * getter / setter，避免字符串 key 散落在各个页面。这里保存的都是
 * 小规模、键值型、需要跨进程保留的偏好与状态：每日目标、上次学科、
 * 提醒设置、学习档案、录题草稿和首次引导标记。</p>
 */
public final class AppPreferences {

    private static final String FILE_NAME = "app_settings";

    private static final String KEY_DAILY_TARGET = "daily_target";
    private static final String KEY_LAST_SUBJECT = "last_subject";
    private static final String KEY_REMINDER_ENABLED = "reminder_enabled";
    private static final String KEY_REMINDER_INTERVAL_HOURS = "reminder_interval_hours";
    private static final String KEY_NICKNAME = "nickname";
    private static final String KEY_CLASS_NAME = "class_name";
    private static final String KEY_HAS_SEEN_GUIDE = "has_seen_guide";
    private static final String KEY_DRAFT_CONTENT = "draft_content";
    private static final String KEY_DRAFT_KNOWLEDGE = "draft_knowledge";
    private static final String KEY_DRAFT_SUBJECT = "draft_subject";
    private static final String KEY_AI_UPLOAD_CONSENT = "ai_upload_consent";
    private static final String KEY_AI_UPLOAD_ENABLED = "ai_upload_enabled";

    /** 每日复习目标默认 6 道，保持与旧版本一致。 */
    public static final int DEFAULT_DAILY_TARGET = 6;
    /** 学习提醒默认 24 小时。 */
    public static final int DEFAULT_REMINDER_INTERVAL_HOURS = 24;
    /** 学习档案默认昵称，保持原有界面观感；用户可在设置页修改。 */
    public static final String DEFAULT_NICKNAME = "潘同学";
    /** 学习档案默认班级。 */
    public static final String DEFAULT_CLASS_NAME = "教技 2401";

    private final SharedPreferences preferences;

    public AppPreferences(Context context) {
        preferences = context.getApplicationContext()
                .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE);
    }

    // ---------------- 每日复习目标 ----------------

    public int getDailyTarget() {
        // 防止历史脏数据或误写导致除零 / 进度条异常
        return Math.max(1, preferences.getInt(KEY_DAILY_TARGET, DEFAULT_DAILY_TARGET));
    }

    public void setDailyTarget(int target) {
        preferences.edit().putInt(KEY_DAILY_TARGET, Math.max(1, target)).apply();
    }

    // ---------------- 上次选择的学科 ----------------

    public String getLastSubject() {
        String subject = preferences.getString(KEY_LAST_SUBJECT, Subjects.DEFAULT);
        return Subjects.contains(subject) ? subject : Subjects.DEFAULT;
    }

    public void setLastSubject(String subject) {
        preferences.edit()
                .putString(KEY_LAST_SUBJECT,
                        Subjects.contains(subject) ? subject : Subjects.DEFAULT)
                .apply();
    }

    // ---------------- 学习提醒 ----------------

    public boolean isReminderEnabled() {
        return preferences.getBoolean(KEY_REMINDER_ENABLED, true);
    }

    public void setReminderEnabled(boolean enabled) {
        preferences.edit().putBoolean(KEY_REMINDER_ENABLED, enabled).apply();
    }

    public int getReminderIntervalHours() {
        int hours = preferences.getInt(KEY_REMINDER_INTERVAL_HOURS,
                DEFAULT_REMINDER_INTERVAL_HOURS);
        return (hours == 12 || hours == 24 || hours == 48)
                ? hours : DEFAULT_REMINDER_INTERVAL_HOURS;
    }

    public void setReminderIntervalHours(int hours) {
        if (hours == 12 || hours == 24 || hours == 48) {
            preferences.edit().putInt(KEY_REMINDER_INTERVAL_HOURS, hours).apply();
        }
    }

    // ---------------- 学习档案 ----------------

    public String getNickname() {
        String nickname = preferences.getString(KEY_NICKNAME, DEFAULT_NICKNAME);
        return nickname == null || nickname.trim().isEmpty()
                ? DEFAULT_NICKNAME : nickname.trim();
    }

    public void setNickname(String nickname) {
        preferences.edit()
                .putString(KEY_NICKNAME, nickname == null ? "" : nickname.trim())
                .apply();
    }

    public String getClassName() {
        String className = preferences.getString(KEY_CLASS_NAME, DEFAULT_CLASS_NAME);
        return className == null || className.trim().isEmpty()
                ? DEFAULT_CLASS_NAME : className.trim();
    }

    public void setClassName(String className) {
        preferences.edit()
                .putString(KEY_CLASS_NAME, className == null ? "" : className.trim())
                .apply();
    }

    // ---------------- 首次引导 ----------------

    public boolean hasSeenGuide() {
        return preferences.getBoolean(KEY_HAS_SEEN_GUIDE, false);
    }

    public void setHasSeenGuide(boolean seen) {
        preferences.edit().putBoolean(KEY_HAS_SEEN_GUIDE, seen).apply();
    }

    // ---------------- 录题草稿 ----------------

    public boolean hasDraft() {
        return !getDraftContent().trim().isEmpty()
                || !getDraftKnowledge().trim().isEmpty();
    }

    public String getDraftContent() {
        String content = preferences.getString(KEY_DRAFT_CONTENT, "");
        return content == null ? "" : content;
    }

    public String getDraftKnowledge() {
        String knowledge = preferences.getString(KEY_DRAFT_KNOWLEDGE, "");
        return knowledge == null ? "" : knowledge;
    }

    public String getDraftSubject() {
        String subject = preferences.getString(KEY_DRAFT_SUBJECT, getLastSubject());
        return Subjects.contains(subject) ? subject : getLastSubject();
    }

    /** 一次写入三个草稿字段，避免三次落盘。 */
    public void saveDraft(String content, String knowledge, String subject) {
        preferences.edit()
                .putString(KEY_DRAFT_CONTENT, content == null ? "" : content)
                .putString(KEY_DRAFT_KNOWLEDGE, knowledge == null ? "" : knowledge)
                .putString(KEY_DRAFT_SUBJECT,
                        Subjects.contains(subject) ? subject : getLastSubject())
                .apply();
    }

    /** 保存成功、用户主动清空或丢弃草稿时调用。 */
    public void clearDraft() {
        preferences.edit()
                .remove(KEY_DRAFT_CONTENT)
                .remove(KEY_DRAFT_KNOWLEDGE)
                .remove(KEY_DRAFT_SUBJECT)
                .apply();
    }

    // ---------------- AI 上传（首次同意 + 设置页开关） ----------------

    /** 是否已经看过并同意首次上传说明。 */
    public boolean hasAiUploadConsent() {
        return preferences.getBoolean(KEY_AI_UPLOAD_CONSENT, false);
    }

    public void setAiUploadConsent(boolean consent) {
        preferences.edit().putBoolean(KEY_AI_UPLOAD_CONSENT, consent).apply();
    }

    /** 当前是否允许把题目图片/文字发送给云端模型；没同意过说明时一律为 false。 */
    public boolean isAiUploadEnabled() {
        return hasAiUploadConsent()
                && preferences.getBoolean(KEY_AI_UPLOAD_ENABLED, true);
    }

    public void setAiUploadEnabled(boolean enabled) {
        preferences.edit().putBoolean(KEY_AI_UPLOAD_ENABLED, enabled).apply();
    }
}
