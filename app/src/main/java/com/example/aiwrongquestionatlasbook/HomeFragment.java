package com.example.aiwrongquestionatlasbook;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 首页模块：问候语、今日复习进度、错题/图谱统计与快捷操作。
 * 错题统计来自本地 SQLite；每日目标、昵称、上次学科来自 SharedPreferences。
 */
public class HomeFragment extends Fragment {

    private AppPreferences preferences;
    private WrongQuestionDatabase database;

    private TextView tvGreeting;
    private TextView tvDate;
    private TextView tvHomeAvatar;
    private TextView tvTodaySubtitle;
    private TextView tvTodayPercent;
    private TextView tvTodayDone;
    private TextView tvTodayRemaining;
    private TextView tvWrongCount;
    private TextView tvGraphCount;
    private LinearProgressIndicator progressToday;
    private View llResumeDraft;
    private TextView tvResumeDraftSubtitle;

    private ActivityResultLauncher<Intent> cameraLauncher;
    private ActivityResultLauncher<PickVisualMediaRequest> galleryLauncher;
    private ActivityResultLauncher<Intent> cropLauncher;
    private File pendingTempFile;
    private ExecutorService imageExecutor;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public HomeFragment() {
        super(R.layout.fragment_home);
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        imageExecutor = Executors.newSingleThreadExecutor();

        cameraLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> {
                    if (result.getResultCode() == Activity.RESULT_OK
                            && pendingTempFile != null
                            && pendingTempFile.length() > 0) {
                        launchCrop(pendingTempFile);
                    } else {
                        cleanupPendingTemp();
                    }
                });

        galleryLauncher = registerForActivityResult(
                new ActivityResultContracts.PickVisualMedia(), uri -> {
                    if (uri == null) {
                        return;
                    }
                    final android.content.Context appContext =
                            requireContext().getApplicationContext();
                    imageExecutor.execute(() -> {
                        try {
                            File temp = ImageStore.copyUriToTemp(appContext, uri);
                            mainHandler.post(() -> {
                                if (!isAdded()) {
                                    temp.delete();
                                    return;
                                }
                                pendingTempFile = temp;
                                launchCrop(temp);
                            });
                        } catch (IOException e) {
                            mainHandler.post(() -> {
                                if (isAdded()) {
                                    Toast.makeText(requireContext(),
                                            "读取相册图片失败：" + e.getMessage(),
                                            Toast.LENGTH_SHORT).show();
                                }
                            });
                        }
                    });
                });

        cropLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> {
                    if (result.getResultCode() == Activity.RESULT_OK
                            && result.getData() != null) {
                        String path = result.getData().getStringExtra(
                                CropPhotoActivity.EXTRA_RESULT_PATH);
                        pendingTempFile = null; // 裁剪页已删除临时文件
                        if (path != null && database != null) {
                            createDraftAndOpenReview(path);
                        }
                    } else {
                        cleanupPendingTemp();
                    }
                });
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        preferences = new AppPreferences(requireContext());
        database = WrongQuestionDatabase.getInstance(requireContext());

        tvGreeting = view.findViewById(R.id.tv_greeting);
        tvDate = view.findViewById(R.id.tv_date);
        tvHomeAvatar = view.findViewById(R.id.tv_home_avatar);
        tvTodaySubtitle = view.findViewById(R.id.tv_today_subtitle);
        tvTodayPercent = view.findViewById(R.id.tv_today_percent);
        tvTodayDone = view.findViewById(R.id.tv_today_done);
        tvTodayRemaining = view.findViewById(R.id.tv_today_remaining);
        tvWrongCount = view.findViewById(R.id.tv_wrong_count);
        tvGraphCount = view.findViewById(R.id.tv_graph_count);
        progressToday = view.findViewById(R.id.progress_today);
        llResumeDraft = view.findViewById(R.id.ll_resume_draft);
        tvResumeDraftSubtitle = view.findViewById(R.id.tv_resume_draft_subtitle);

        refreshHeader();

        // 拍照录题：系统相机 / 相册 → 裁剪 → 草稿 → 确认页
        view.findViewById(R.id.row_photo_question)
                .setOnClickListener(v -> showPhotoSourceDialog());
        view.findViewById(R.id.row_resume_draft)
                .setOnClickListener(v -> openLatestDraft());

        // 文字录入：Fragment 中跳转 Activity 需要使用 requireActivity()
        view.findViewById(R.id.btn_add_question).setOnClickListener(v -> {
            Intent intent = new Intent(requireActivity(), AddQuestionActivity.class);
            startActivity(intent);
        });

        // 错题本数据卡片：先做放大淡出动画，再以缩放转场打开错题本页
        view.findViewById(R.id.card_wrong_book)
                .setOnClickListener(this::openWrongBookWithZoom);

        // 快捷操作里的错题本入口
        view.findViewById(R.id.row_wrong_book).setOnClickListener(v -> openWrongBook());

        // 今日复习可按学科逐题练习或打开专注计时。
        view.findViewById(R.id.card_check_in)
                .setOnClickListener(v -> showSubjectPicker());

        // 知识图谱：数据卡片与快捷入口都进入图谱页
        View.OnClickListener openGraph = v ->
                startActivity(new Intent(requireActivity(), KnowledgeGraphActivity.class));
        view.findViewById(R.id.card_graph).setOnClickListener(openGraph);
        view.findViewById(R.id.row_graph).setOnClickListener(openGraph);
    }

    @Override
    public void onResume() {
        super.onResume();
        // 从录入页 / 设置页返回时，用最新偏好与数据库数据刷新
        if (database != null) {
            refreshHeader();
            refreshStats();
            refreshDraftBanner();
        }
    }

    /** 将今日进度、错题总数、知识点数量替换为真实统计。 */
    private void refreshStats() {
        WrongQuestionDatabase.Stats stats = database.getStats();
        int dailyTarget = preferences.getDailyTarget();

        int done = Math.min(stats.assessedToday, dailyTarget);
        int percent = done * 100 / dailyTarget;

        progressToday.setProgressCompat(percent, true);
        tvTodayPercent.setText(percent + "%");
        tvTodayDone.setText("已完成 " + done + " / " + dailyTarget + " 道");
        tvTodayRemaining.setText(done >= dailyTarget
                ? "今日目标已完成，继续保持"
                : "再完成 " + (dailyTarget - done) + " 道即可达成今日目标");

        if (stats.total == 0) {
            tvTodaySubtitle.setText("还没有错题，先录入一道吧");
        } else if (stats.notMastered() == 0) {
            tvTodaySubtitle.setText("所有错题都已完全掌握");
        } else {
            tvTodaySubtitle.setText(stats.notMastered() + " 道错题待巩固");
        }

        tvWrongCount.setText(String.valueOf(stats.total));
        tvGraphCount.setText(String.valueOf(stats.knowledgePoints));
    }

    /** 根据当前时间和用户昵称刷新问候语、日期与头像文字。 */
    private void refreshHeader() {
        if (preferences == null || tvGreeting == null) {
            return;
        }

        Calendar now = Calendar.getInstance();
        int hour = now.get(Calendar.HOUR_OF_DAY);
        String greeting;
        if (hour < 5) {
            greeting = "夜深了";
        } else if (hour < 12) {
            greeting = "上午好";
        } else if (hour < 18) {
            greeting = "下午好";
        } else {
            greeting = "晚上好";
        }

        String nickname = preferences.getNickname();
        tvGreeting.setText(greeting + "，" + nickname);
        tvDate.setText(new SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(new Date()));
        tvHomeAvatar.setText(UiText.avatarLetter(nickname));
    }

    // ---------------- 拍照录题 ----------------

    private void showPhotoSourceDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("拍照录题")
                .setItems(new String[]{"拍照", "从相册选择"}, (dialog, which) -> {
                    if (which == 0) {
                        launchCamera();
                    } else {
                        launchGallery();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void launchCamera() {
        try {
            File temp = ImageStore.createCameraTempFile(requireContext());
            Uri uri = ImageStore.uriFor(requireContext(), temp);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, uri);
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            // Android 11+ 的包可见性可能让 resolveActivity 返回 null，但
            // startActivity 仍能拉起系统相机；这里直接用异常兜底。
            pendingTempFile = temp;
            cameraLauncher.launch(intent);
        } catch (IOException e) {
            Toast.makeText(requireContext(), "创建拍照文件失败：" + e.getMessage(),
                    Toast.LENGTH_SHORT).show();
        } catch (ActivityNotFoundException e) {
            Toast.makeText(requireContext(), "没有可用的相机应用",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void launchGallery() {
        galleryLauncher.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                .build());
    }

    private void launchCrop(File source) {
        if (!isAdded()) {
            source.delete();
            return;
        }
        Intent intent = new Intent(requireActivity(), CropPhotoActivity.class);
        intent.putExtra(CropPhotoActivity.EXTRA_IMAGE_PATH, source.getAbsolutePath());
        cropLauncher.launch(intent);
    }

    private void cleanupPendingTemp() {
        if (pendingTempFile != null) {
            pendingTempFile.delete();
            pendingTempFile = null;
        }
    }

    private void createDraftAndOpenReview(String imagePath) {
        QuestionDraft draft = new QuestionDraft(
                imagePath, preferences.getLastSubject());
        long id = database.saveDraft(draft);
        if (id <= 0) {
            ImageStore.delete(requireContext(), imagePath);
            Toast.makeText(requireContext(), "创建草稿失败，请重试",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(requireActivity(), ReviewQuestionActivity.class);
        intent.putExtra(ReviewQuestionActivity.EXTRA_DRAFT_ID, id);
        startActivity(intent);
    }

    /** 首页显示“继续上次拍照录入”，避免退出确认页后草稿找不到。 */
    private void refreshDraftBanner() {
        if (llResumeDraft == null || database == null) {
            return;
        }
        int count = database.countDrafts();
        if (count <= 0) {
            llResumeDraft.setVisibility(View.GONE);
            return;
        }
        llResumeDraft.setVisibility(View.VISIBLE);
        tvResumeDraftSubtitle.setText(count == 1
                ? "有 1 个未完成的草稿，点击继续"
                : "有 " + count + " 个未完成的草稿，点击继续");
    }

    private void openLatestDraft() {
        QuestionDraft latest = database.getLatestDraft();
        if (latest == null) {
            refreshDraftBanner();
            return;
        }
        Intent intent = new Intent(requireActivity(), ReviewQuestionActivity.class);
        intent.putExtra(ReviewQuestionActivity.EXTRA_DRAFT_ID, latest.id);
        startActivity(intent);
    }

    private void showSubjectPicker() {
        String[] options = new String[Subjects.ALL.length + 1];
        options[0] = "全部学科";
        System.arraycopy(Subjects.ALL, 0, options, 1, Subjects.ALL.length);
        int[] selected = {Subjects.indexOf(preferences.getLastSubject()) + 1};
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("选择复习科目")
                .setSingleChoiceItems(options, selected[0], (dialog, which) -> selected[0] = which)
                .setNeutralButton("专注计时", (dialog, which) -> {
                    Intent intent = new Intent(requireActivity(), FocusActivity.class);
                    intent.putExtra(FocusActivity.EXTRA_SUBJECT, options[selected[0]]);
                    startActivity(intent);
                })
                .setNegativeButton("取消", null)
                .setPositiveButton("逐题复习", (dialog, which) -> {
                    startReview(selected[0] == 0 ? "" : options[selected[0]]);
                })
                .show();
    }

    private void startReview(String subject) {
        int target = preferences.getDailyTarget();
        int remaining = target - database.getStats().assessedToday;
        long[] ids = database.reviewQueue(subject, remaining > 0 ? remaining : target);
        if (ids.length == 0) {
            String label = subject.isEmpty() ? "当前" : subject;
            Toast.makeText(requireContext(), label + "没有待巩固的错题", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(requireActivity(), QuestionDetailActivity.class);
        intent.putExtra(QuestionDetailActivity.EXTRA_REVIEW_QUEUE, ids);
        startActivity(intent);
    }

    private void openWrongBook() {
        if (requireActivity() instanceof MainActivity) {
            ((MainActivity) requireActivity()).openWrongBookFromHome();
        }
    }

    /** 错题本卡片的“放大打开”动画：卡片放大淡出，目标页缩放进入。 */
    private void openWrongBookWithZoom(@NonNull View card) {
        card.animate()
                .scaleX(1.10f)
                .scaleY(1.10f)
                .alpha(0.2f)
                .setDuration(170)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    if (!isAdded()) {
                        return;
                    }
                    openWrongBook();
                })
                .start();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (imageExecutor != null) {
            imageExecutor.shutdownNow();
        }
    }
}
