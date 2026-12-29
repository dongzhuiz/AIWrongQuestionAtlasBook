package com.example.aiwrongquestionatlasbook;

import android.app.Activity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * 首次启动引导弹窗。
 *
 * <p>只在第一次启动时出现；用户点“开始使用”后写入
 * {@code has_seen_guide = true}，之后不再打扰。设置页也可以主动再次打开，
 * 方便用户回看，也方便上机演示。</p>
 */
public final class OnboardingDialog {

    private OnboardingDialog() {
    }

    /**
     * @param activity  宿主 Activity
     * @param onDismiss 用户点击“开始使用”后的回调，可为 null
     */
    public static void show(Activity activity, Runnable onDismiss) {
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.onboarding_title)
                .setMessage(R.string.onboarding_message)
                .setCancelable(false)
                .setPositiveButton(R.string.onboarding_start, (dialog, which) -> {
                    new AppPreferences(activity).setHasSeenGuide(true);
                    if (onDismiss != null) {
                        onDismiss.run();
                    }
                })
                .show();
    }
}
