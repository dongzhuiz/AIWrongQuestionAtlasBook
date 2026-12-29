package com.example.aiwrongquestionatlasbook;

import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 拍照录入确认页。
 *
 * <p>两步：先确认文字，再确认知识点。AI 只做建议，用户点“保存”后才写库。
 * AI 通过 {@link AnalyzerFactory} 创建的 {@link HttpQuestionAnalyzer} 调用本地代理；
 * 代理不可用时可以重试或转为手动填写。</p>
 */
public class ReviewQuestionActivity extends AppCompatActivity {

    public static final String EXTRA_DRAFT_ID = "extra_review_draft_id";

    /** Android 16（API 36）起访问 10.0.2.2 等本地网络地址需要的运行时权限。 */
    private static final String PERMISSION_LOCAL_NETWORK =
            "android.permission.ACCESS_LOCAL_NETWORK";
    private static final int ANDROID_16_API = 36;

    private WrongQuestionDatabase database;
    private AppPreferences prefs;
    private QuestionAnalyzer analyzer;
    private ExecutorService executor;
    private QuestionDraft draft;
    private long draftId;

    private String selectedSubject;
    private boolean userChangedSubject;
    private boolean usedAi;
    private boolean aiFailed;
    private boolean saved;
    private boolean stepTwo;
    private boolean busy;
    private String rawOcrText = "";
    private float lastConfidence;
    private String lastModel = "";

    private final List<KnowledgePointLink> selectedLinks = new ArrayList<>();
    private final List<AiModels.KpSuggestion> suggestions = new ArrayList<>();

    private ActivityResultLauncher<String> localNetworkLauncher;
    /** 权限回调后是继续归类（true）还是重新识别（false）。 */
    private boolean pendingClassifyAfterPermission;

    private ImageView ivPhoto;
    private TextView tvStatus;
    private TextView tvProgressText;
    private TextView tvSuggestionHint;
    private View llProgress;
    private LinearLayout llStepClassify;
    private LinearLayout llSubjects;
    private LinearLayout llSuggestionChips;
    private LinearLayout llSelectedChips;
    private EditText etQuestion;
    private EditText etWrong;
    private EditText etCorrect;
    private EditText etExplanation;
    private ScrollView scrollReview;
    private MaterialButton btnRetry;
    private MaterialButton btnManual;
    private MaterialButton btnNext;
    private MaterialButton btnAddKnowledge;
    private MaterialButton btnReclassify;
    private MaterialButton btnSave;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_review_question);

        database = WrongQuestionDatabase.getInstance(this);
        prefs = new AppPreferences(this);
        analyzer = AnalyzerFactory.create(this);
        executor = Executors.newSingleThreadExecutor();
        localNetworkLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    if (granted) {
                        if (pendingClassifyAfterPermission) {
                            pendingClassifyAfterPermission = false;
                            startClassify();
                        } else {
                            startTranscribe();
                        }
                    } else {
                        tvStatus.setText("未允许访问本地网络，AI 不可用；"
                                + "可在系统设置中允许后重试，或手动填写");
                    }
                });

        draftId = getIntent().getLongExtra(EXTRA_DRAFT_ID, -1L);
        draft = draftId > 0 ? database.getDraft(draftId) : null;
        if (draft == null) {
            Toast.makeText(this, "草稿不存在，请重新拍照", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        bindViews();
        selectedSubject = Subjects.contains(draft.subject)
                ? draft.subject : new AppPreferences(this).getLastSubject();

        setupSubjectChips();
        populateFromDraft();
        FormulaText.editable(etQuestion);
        FormulaText.editable(etWrong);
        FormulaText.editable(etCorrect);
        FormulaText.editable(etExplanation);
        bindImage();
        bindListeners();

        restoreReviewState();
        if (draft.review.stepTwo) {
            tvStatus.setText("已恢复草稿，请确认知识点");
            enterStepTwo();
        } else if (analyzer == null) {
            tvStatus.setText("AI 识别未配置，请手动填写");
            btnRetry.setEnabled(false);
        } else if (TextUtils.isEmpty(etQuestion.getText())) {
            if (!prefs.hasAiUploadConsent()) {
                showConsentDialog();
            } else if (prefs.isAiUploadEnabled()) {
                startTranscribe();
            } else {
                tvStatus.setText("AI 上传已关闭（可在“设置 → AI 识别”中开启），请手动填写");
            }
        } else {
            tvStatus.setText("已恢复草稿，请核对文字");
        }
    }

    private void bindViews() {
        ivPhoto = findViewById(R.id.iv_review_photo);
        tvStatus = findViewById(R.id.tv_review_status);
        tvProgressText = findViewById(R.id.tv_progress_text);
        tvSuggestionHint = findViewById(R.id.tv_suggestion_hint);
        llProgress = findViewById(R.id.ll_review_progress);
        llStepClassify = findViewById(R.id.ll_step_classify);
        llSubjects = findViewById(R.id.ll_review_subjects);
        llSuggestionChips = findViewById(R.id.ll_suggestion_chips);
        llSelectedChips = findViewById(R.id.ll_selected_chips);
        etQuestion = findViewById(R.id.et_review_question);
        etWrong = findViewById(R.id.et_review_wrong);
        etCorrect = findViewById(R.id.et_review_correct);
        etExplanation = findViewById(R.id.et_review_explanation);
        scrollReview = findViewById(R.id.scroll_review);
        btnRetry = findViewById(R.id.btn_retry_transcribe);
        btnManual = findViewById(R.id.btn_manual);
        btnNext = findViewById(R.id.btn_next_classify);
        btnAddKnowledge = findViewById(R.id.btn_add_knowledge);
        btnReclassify = findViewById(R.id.btn_reclassify);
        btnSave = findViewById(R.id.btn_save_question);
    }

    private void bindImage() {
        File image = ImageStore.resolve(this, draft.imagePath);
        if (image != null && image.exists()) {
            Glide.with(this).load(image).centerCrop().into(ivPhoto);
            ivPhoto.setOnClickListener(v -> showPhotoPreview(image));
        } else {
            ivPhoto.setVisibility(View.GONE);
        }
    }

    private void bindListeners() {
        findViewById(R.id.btn_back_review).setOnClickListener(v -> finish());
        btnRetry.setOnClickListener(v -> startTranscribe());
        btnManual.setOnClickListener(v -> manualMode());
        btnNext.setOnClickListener(v -> startClassify());
        btnAddKnowledge.setOnClickListener(v -> showAddKnowledgeDialog());
        btnReclassify.setOnClickListener(v -> startClassify());
        btnSave.setOnClickListener(v -> saveQuestion());
    }

    private void restoreReviewState() {
        QuestionDraft.ReviewState state = draft.review;
        userChangedSubject = state.userChangedSubject;
        usedAi = state.usedAi;
        aiFailed = state.aiFailed;
        rawOcrText = state.rawOcrText;
        lastModel = state.lastModel;
        lastConfidence = state.lastConfidence;
        suggestions.addAll(state.suggestions);
        for (KnowledgePointLink link : state.selected) {
            if (link.knowledgePointId == 0) {
                selectedLinks.add(link);
                continue;
            }
            KnowledgePointLink current = database.getKnowledgePointLink(link.knowledgePointId);
            if (current != null && selectedSubject.equals(current.subject)) {
                selectedLinks.add(new KnowledgePointLink(current.knowledgePointId, current.name,
                        current.subject, link.primary, link.source, link.confidence,
                        current.parentId > 0 ? current.parentId : link.parentId,
                        current.parentId > 0 ? current.parentName : link.parentName));
            } else {
                Toast.makeText(this, "部分知识点已删除，请重新选择", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void populateFromDraft() {
        etQuestion.setText(draft.questionText);
        etWrong.setText(draft.wrongAnswer);
        etCorrect.setText(draft.correctAnswer);
        etExplanation.setText(draft.explanation);
        etQuestion.setSelection(etQuestion.length());
    }

    private void setupSubjectChips() {
        llSubjects.removeAllViews();
        for (String subject : Subjects.ALL) {
            TextView chip = (TextView) getLayoutInflater()
                    .inflate(R.layout.item_filter_chip, llSubjects, false);
            chip.setText(subject);
            chip.setTag(subject);
            chip.setSelected(subject.equals(selectedSubject));
            chip.setOnClickListener(v -> onSubjectSelected(subject));
            llSubjects.addView(chip);
        }
    }

    private void onSubjectSelected(String subject) {
        if (subject.equals(selectedSubject)) {
            return;
        }
        selectedSubject = subject;
        userChangedSubject = true;
        for (int i = 0; i < llSubjects.getChildCount(); i++) {
            View child = llSubjects.getChildAt(i);
            child.setSelected(subject.equals(child.getTag()));
        }
        if (stepTwo) {
            selectedLinks.clear();
            suggestions.clear();
            renderSuggestions();
            renderSelected();
            Toast.makeText(this, "学科已切换，请重新选择知识点", Toast.LENGTH_SHORT).show();
        }
        persistDraft(currentStatus());
    }

    // ---------------- 第一步：文字识别 ----------------

    private void startTranscribe() {
        if (analyzer == null) {
            Toast.makeText(this, "AI 识别未配置，请手动填写", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!prefs.hasAiUploadConsent()) {
            showConsentDialog();
            return;
        }
        if (!prefs.isAiUploadEnabled()) {
            Toast.makeText(this, "AI 上传已关闭，可在“设置 → AI 识别”中开启",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (needsLocalNetworkPermission()) {
            pendingClassifyAfterPermission = false;
            tvStatus.setText("需要允许访问本地网络，才能连接电脑上的 AI 代理");
            localNetworkLauncher.launch(PERMISSION_LOCAL_NETWORK);
            return;
        }
        File image = ImageStore.resolve(this, draft.imagePath);
        if (image == null || !image.exists()) {
            Toast.makeText(this, "原图不存在，请重新拍照", Toast.LENGTH_SHORT).show();
            return;
        }

        usedAi = true;
        aiFailed = false;
        setBusy(true);
        tvStatus.setText("正在识别文字…");
        tvProgressText.setText("正在识别文字…");

        final String hint = selectedSubject;
        executor.execute(() -> {
            try {
                AiModels.TranscribeResult result = analyzer.transcribe(image, hint);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        applyTranscribe(result);
                    }
                });
            } catch (AiException e) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        onTranscribeFailed(e);
                    }
                });
            }
        });
    }

    private void applyTranscribe(AiModels.TranscribeResult result) {
        setBusy(false);
        usedAi = true;
        aiFailed = false;
        rawOcrText = result.questionText;
        lastConfidence = result.confidence;
        lastModel = result.model;

        if (!userChangedSubject && Subjects.contains(result.subject)) {
            if (!result.subject.equals(selectedSubject)) {
                selectedLinks.clear();
                suggestions.clear();
                renderSelected();
                renderSuggestions();
            }
            selectedSubject = result.subject;
            for (int i = 0; i < llSubjects.getChildCount(); i++) {
                View child = llSubjects.getChildAt(i);
                child.setSelected(result.subject.equals(child.getTag()));
            }
        } else if (userChangedSubject && Subjects.contains(result.subject)
                && !result.subject.equals(selectedSubject)) {
            Toast.makeText(this,
                    "AI 判断为" + result.subject + "，当前保留你选择的" + selectedSubject,
                    Toast.LENGTH_LONG).show();
        }

        fillIfEmpty(etQuestion, result.questionText);
        fillIfEmpty(etWrong, result.wrongAnswer);
        fillIfEmpty(etCorrect, result.correctAnswer);
        fillIfEmpty(etExplanation, result.explanation);

        tvStatus.setText(result.needsRetake
                ? "图片可能不清晰，建议重拍；也可以手动修改文字"
                : "识别完成，请核对文字");
        if (!TextUtils.isEmpty(result.notes)) {
            tvStatus.append(" · " + result.notes);
        }
        draft.aiError = "";
        persistDraft(QuestionDraft.STATUS_TRANSCRIBED);
    }

    private void fillIfEmpty(EditText editText, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        if (editText.getText().toString().trim().isEmpty()) {
            editText.setText(value);
            FormulaText.preview(editText);
            editText.setSelection(editText.length());
        }
    }

    private void onTranscribeFailed(AiException e) {
        setBusy(false);
        aiFailed = true;
        tvStatus.setText("识别失败：" + e.getMessage() + "，可重试或手动填写");
        Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
        draft.aiError = e.getMessage() == null ? "" : e.getMessage();
        persistDraft(QuestionDraft.STATUS_FAILED);
    }

    private void manualMode() {
        usedAi = false;
        aiFailed = false;
        tvStatus.setText("手动填写模式");
        enterStepTwo();
    }

    /** 首次使用 AI 识别前的一次性上传说明；同意后才会上传图片和文字。 */
    private void showConsentDialog() {
        tvStatus.setText("使用 AI 识别前，请先阅读上传说明");
        new MaterialAlertDialogBuilder(this)
                .setTitle("AI 识别说明")
                .setMessage("拍照识别会把裁剪后的题目图片发送到电脑上的本地代理，"
                        + "再由代理转交通义千问模型识别文字并归类知识点。\n\n"
                        + "· 代理不保存图片，也不记录题目内容\n"
                        + "· AI 只给出建议，必须由你确认后才会保存\n"
                        + "· 可以随时在“设置 → AI 识别”中关闭")
                .setCancelable(false)
                .setPositiveButton("同意并识别", (dialog, which) -> {
                    prefs.setAiUploadConsent(true);
                    prefs.setAiUploadEnabled(true);
                    startTranscribe();
                })
                .setNegativeButton("暂不上传，手动填写", (dialog, which) -> manualMode())
                .show();
    }

    // ---------------- 第二步：知识点归类 ----------------

    private void startClassify() {
        String question = etQuestion.getText().toString().trim();
        if (question.isEmpty()) {
            Toast.makeText(this, "请先填写题目内容", Toast.LENGTH_SHORT).show();
            etQuestion.requestFocus();
            return;
        }
        if (analyzer == null) {
            enterStepTwo();
            Toast.makeText(this, "AI 未配置，请手动添加知识点", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!prefs.isAiUploadEnabled()) {
            enterStepTwo();
            Toast.makeText(this, "AI 上传已关闭，请手动添加知识点", Toast.LENGTH_SHORT).show();
            return;
        }
        if (needsLocalNetworkPermission()) {
            pendingClassifyAfterPermission = true;
            tvStatus.setText("需要允许访问本地网络，才能连接电脑上的 AI 代理");
            localNetworkLauncher.launch(PERMISSION_LOCAL_NETWORK);
            return;
        }

        setBusy(true);
        tvStatus.setText("正在归类知识点…");
        tvProgressText.setText("正在归类知识点…");
        persistDraft(QuestionDraft.STATUS_CLASSIFYING);

        final String subject = selectedSubject;
        final String wrong = etWrong.getText().toString().trim();
        final String correct = etCorrect.getText().toString().trim();
        final String explanation = etExplanation.getText().toString().trim();

        executor.execute(() -> {
            try {
                AiModels.ClassifyResult result = analyzer.classify(
                        subject, question, wrong, correct, explanation,
                        database.getKnowledgePointNames(subject),
                        database.getKnowledgePointParents(subject));
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        applyClassify(result);
                    }
                });
            } catch (AiException e) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        setBusy(false);
                        tvStatus.setText("归类失败：" + e.getMessage() + "，可手动添加知识点");
                        draft.aiError = e.getMessage() == null ? "" : e.getMessage();
                        enterStepTwo();
                        persistDraft(QuestionDraft.STATUS_FAILED);
                    }
                });
            }
        });
    }

    private void applyClassify(AiModels.ClassifyResult result) {
        setBusy(false);
        usedAi = true;
        aiFailed = false;
        if (result.model != null && !result.model.isEmpty()) {
            lastModel = result.model;
        }
        suggestions.clear();
        suggestions.addAll(result.knowledgePoints);
        tvStatus.setText("归类完成，请确认知识点");
        draft.aiError = "";
        enterStepTwo();
    }

    private void enterStepTwo() {
        stepTwo = true;
        llStepClassify.setVisibility(View.VISIBLE);
        btnSave.setVisibility(View.VISIBLE);
        btnNext.setVisibility(View.GONE);
        renderSuggestions();
        renderSelected();
        persistDraft(QuestionDraft.STATUS_SUGGESTED);
        scrollReview.post(() ->
                scrollReview.smoothScrollTo(0, Math.max(0, llStepClassify.getTop())));
    }

    private void renderSuggestions() {
        llSuggestionChips.removeAllViews();
        if (suggestions.isEmpty()) {
            tvSuggestionHint.setText("暂无 AI 建议，请手动添加知识点");
            return;
        }
        tvSuggestionHint.setText("点击建议加入；括号内是建议的父知识点，加入后可在图谱中调整");
        for (AiModels.KpSuggestion suggestion : suggestions) {
            if (TextUtils.isEmpty(suggestion.name) || isSelectedName(suggestion.name)) {
                continue;
            }
            int percent = Math.round(suggestion.confidence * 100);
            String parentHint = TextUtils.isEmpty(suggestion.parent)
                    ? "" : "（父：" + suggestion.parent + "）";
            String label = (suggestion.isNew ? "新建 · " : "AI · ")
                    + suggestion.name + parentHint + " " + percent + "%";
            TextView chip = createChip(label,
                    suggestion.isNew ? R.drawable.bg_pill_orange : R.drawable.bg_pill_green,
                    suggestion.isNew ? R.color.orange : R.color.green);
            chip.setOnClickListener(v -> acceptSuggestion(suggestion));
            llSuggestionChips.addView(chip);
        }
    }

    private void renderSelected() {
        llSelectedChips.removeAllViews();
        if (selectedLinks.isEmpty()) {
            TextView empty = createChip("未选择", R.drawable.bg_pill_gray,
                    R.color.text_secondary);
            empty.setClickable(false);
            llSelectedChips.addView(empty);
            return;
        }
        for (KnowledgePointLink link : selectedLinks) {
            String label = !link.parentName.isEmpty()
                    ? link.parentName + " › " + link.name + "  ×" : link.name + "  ×";
            TextView chip = createChip(label, R.drawable.bg_pill_blue,
                    R.color.primary);
            chip.setOnClickListener(v -> {
                selectedLinks.remove(link);
                renderSelected();
                renderSuggestions();
                persistDraft(QuestionDraft.STATUS_SUGGESTED);
            });
            llSelectedChips.addView(chip);
        }
    }

    private TextView createChip(String text, int backgroundRes, int colorRes) {
        TextView chip = new TextView(this);
        chip.setText(text);
        chip.setTextSize(13);
        chip.setGravity(Gravity.CENTER);
        chip.setBackgroundResource(backgroundRes);
        chip.setTextColor(ContextCompat.getColor(this, colorRes));
        int paddingH = dp(10);
        int paddingV = dp(6);
        chip.setPadding(paddingH, paddingV, paddingH, paddingV);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMarginEnd(dp(8));
        chip.setLayoutParams(params);
        chip.setClickable(true);
        chip.setFocusable(true);
        return chip;
    }

    /** 只暂存选择。主键为 0 表示尚未创建，直到保存时才写入图谱。 */
    private void acceptSuggestion(AiModels.KpSuggestion suggestion) {
        String name = suggestion.name.trim();
        long id = database.findKnowledgePointId(selectedSubject, name);
        KnowledgePointLink current = database.getKnowledgePointLink(id);
        String parent = suggestion.parent.trim();
        if (current != null && (current.parentId > 0 || database.countChildren(id) > 0)) {
            parent = current.parentName;
        }
        long parentId = parent.isEmpty() ? 0 : database.findKnowledgePointId(selectedSubject, parent);
        addSelectedLink(new KnowledgePointLink(Math.max(id, 0), name, selectedSubject,
                false, KnowledgePointLink.SOURCE_AI, suggestion.confidence,
                Math.max(parentId, 0), parent));
    }

    private void addSelectedLink(KnowledgePointLink link) {
        if (isSelectedName(link.name) || isSelectedId(link.knowledgePointId)) {
            return;
        }
        selectedLinks.add(link);
        renderSelected();
        renderSuggestions();
        persistDraft(QuestionDraft.STATUS_SUGGESTED);
    }

    private boolean isSelectedId(long id) {
        for (KnowledgePointLink link : selectedLinks) {
            if (id > 0 && link.knowledgePointId == id) {
                return true;
            }
        }
        return false;
    }

    private boolean isSelectedName(String name) {
        for (KnowledgePointLink link : selectedLinks) {
            if (link.name.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private void showAddKnowledgeDialog() {
        List<KnowledgePointLink> available = new ArrayList<>();
        for (KnowledgePointLink link : database.getKnowledgePointLinks(selectedSubject)) {
            if (!isSelectedId(link.knowledgePointId) && !isSelectedName(link.name)) {
                available.add(link);
            }
        }
        String[] labels = new String[available.size() + 1];
        for (int i = 0; i < available.size(); i++) {
            KnowledgePointLink link = available.get(i);
            labels[i] = !link.parentName.isEmpty()
                    ? link.name + "（" + link.parentName + "）" : link.name;
        }
        labels[available.size()] = "＋ 新建知识点";

        new MaterialAlertDialogBuilder(this)
                .setTitle("添加知识点 · " + selectedSubject)
                .setItems(labels, (dialog, which) -> {
                    if (which == available.size()) {
                        showCreateKnowledgeDialog();
                    } else {
                        KnowledgePointLink link = available.get(which);
                        addSelectedLink(new KnowledgePointLink(
                                link.knowledgePointId, link.name, link.subject,
                                false, KnowledgePointLink.SOURCE_USER, 1.0f,
                                link.parentId, link.parentName));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showCreateKnowledgeDialog() {
        View content = getLayoutInflater()
                .inflate(R.layout.dialog_knowledge_edit, null, false);
        EditText etName = content.findViewById(R.id.et_kp_name);
        content.findViewById(R.id.ll_kp_subject_section).setVisibility(View.GONE);
        View parentSection = content.findViewById(R.id.ll_kp_parent_section);
        TextView tvParent = content.findViewById(R.id.tv_kp_parent);
        parentSection.setVisibility(View.VISIBLE);
        final long[] chosenParentId = {0L};
        final String[] chosenParentName = {""};
        tvParent.setOnClickListener(v -> chooseParentForCreate(tvParent, chosenParentId,
                chosenParentName));
        TextView hint = content.findViewById(R.id.tv_kp_dialog_hint);
        hint.setText("保存错题时一并加入图谱。");

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("新建知识点")
                .setView(content)
                .setNegativeButton("取消", null)
                .setPositiveButton("创建", null)
                .create();

        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String name = etName.getText().toString().trim();
                    if (name.isEmpty()) {
                        etName.setError("请输入知识点名称");
                        etName.requestFocus();
                        return;
                    }
                    long id = database.findKnowledgePointId(selectedSubject, name);
                    if (isSelectedName(name)) {
                        etName.setError("已选择这个知识点");
                        return;
                    }
                    KnowledgePointLink current = database.getKnowledgePointLink(id);
                    if (current != null) {
                        addSelectedLink(current);
                    } else {
                        addSelectedLink(new KnowledgePointLink(0, name, selectedSubject, false,
                                KnowledgePointLink.SOURCE_USER, 1.0f,
                                chosenParentId[0], chosenParentName[0]));
                    }
                    dialog.dismiss();
                }));
        dialog.show();
    }

    /** 在“新建知识点”弹窗里选择父节点：该学科下的顶级知识点，或保持不分组。 */
    private void chooseParentForCreate(TextView tvParent, long[] chosenParentId,
                                       String[] chosenParentName) {
        List<KnowledgePointLink> options = new ArrayList<>(
                database.getTopLevelKnowledgePointLinks(selectedSubject));
        for (KnowledgePointLink pending : selectedLinks) {
            if (pending.knowledgePointId == 0 && pending.parentName.isEmpty()) {
                options.add(pending);
            }
        }
        List<String> labels = new ArrayList<>();
        labels.add("不分组（顶级知识点）");
        int checked = 0;
        for (int i = 0; i < options.size(); i++) {
            labels.add(options.get(i).name);
            if (options.get(i).name.equals(chosenParentName[0])) {
                checked = i + 1;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("选择父知识点")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked,
                        (dialog, which) -> {
                            if (which == 0) {
                                chosenParentId[0] = 0L;
                                chosenParentName[0] = "";
                                tvParent.setText("不分组（顶级知识点）");
                            } else {
                                KnowledgePointLink option = options.get(which - 1);
                                chosenParentId[0] = option.knowledgePointId;
                                chosenParentName[0] = option.name;
                                tvParent.setText(option.name);
                            }
                            dialog.dismiss();
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 保存 ----------------

    private void saveQuestion() {
        if (saved) {
            return;
        }
        String question = etQuestion.getText().toString().trim();
        if (question.isEmpty()) {
            Toast.makeText(this, "请填写题目内容", Toast.LENGTH_SHORT).show();
            etQuestion.requestFocus();
            return;
        }

        ReviewForm form = new ReviewForm();
        form.subject = selectedSubject;
        form.content = question;
        form.wrongAnswer = etWrong.getText().toString().trim();
        form.correctAnswer = etCorrect.getText().toString().trim();
        form.explanation = etExplanation.getText().toString().trim();
        form.ocrText = rawOcrText;
        form.aiStatus = usedAi && !aiFailed
                ? WrongQuestion.AI_DONE : WrongQuestion.AI_NONE;
        form.aiModel = lastModel;
        form.aiConfidence = lastConfidence;
        form.knowledgePoints = new ArrayList<>(selectedLinks);
        persistDraft(currentStatus());

        long id = database.saveQuestionFromDraft(draftId, form);
        if (id > 0) {
            saved = true;
            Toast.makeText(this, "已保存到错题本", Toast.LENGTH_SHORT).show();
            setResult(RESULT_OK);
            finish();
        } else {
            Toast.makeText(this, "保存失败，请检查所选知识点和父节点后重试", Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------- 状态与草稿 ----------------

    private int currentStatus() {
        if (stepTwo) {
            return QuestionDraft.STATUS_SUGGESTED;
        }
        if (usedAi) {
            return QuestionDraft.STATUS_TRANSCRIBED;
        }
        return QuestionDraft.STATUS_CAPTURED;
    }

    private void persistDraft(int status) {
        if (saved || draft == null) {
            return;
        }
        draft.subject = selectedSubject;
        draft.questionText = etQuestion.getText().toString();
        draft.wrongAnswer = etWrong.getText().toString();
        draft.correctAnswer = etCorrect.getText().toString();
        draft.explanation = etExplanation.getText().toString();
        draft.status = status;
        QuestionDraft.ReviewState state = draft.review;
        state.stepTwo = stepTwo;
        state.userChangedSubject = userChangedSubject;
        state.usedAi = usedAi;
        state.aiFailed = aiFailed;
        state.rawOcrText = rawOcrText;
        state.lastModel = lastModel;
        state.lastConfidence = lastConfidence;
        state.selected = new ArrayList<>(selectedLinks);
        state.suggestions = new ArrayList<>(suggestions);
        database.updateDraft(draft);
    }

    private void setBusy(boolean value) {
        busy = value;
        llProgress.setVisibility(value ? View.VISIBLE : View.GONE);
        btnRetry.setEnabled(!value);
        btnManual.setEnabled(!value);
        btnNext.setEnabled(!value);
        btnSave.setEnabled(!value);
        btnAddKnowledge.setEnabled(!value);
        btnReclassify.setEnabled(!value);
        for (int i = 0; i < llSubjects.getChildCount(); i++) {
            llSubjects.getChildAt(i).setEnabled(!value);
        }
    }

    private void showPhotoPreview(File image) {
        ImageView preview = new ImageView(this);
        preview.setAdjustViewBounds(true);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int maxHeight = (int) (getResources().getDisplayMetrics().heightPixels * 0.7f);
        preview.setMaxHeight(maxHeight);
        Glide.with(this).load(image).into(preview);
        new MaterialAlertDialogBuilder(this)
                .setView(preview)
                .setPositiveButton("关闭", null)
                .show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /**
     * Android 16+ 的本地网络保护：访问 10.0.2.2 / 局域网这类私有地址前，
     * 需要用户授予 ACCESS_LOCAL_NETWORK；公网 HTTPS 地址（release）不需要。
     */
    private boolean needsLocalNetworkPermission() {
        if (Build.VERSION.SDK_INT < ANDROID_16_API) {
            return false;
        }
        String host = Uri.parse(BuildConfig.AI_BASE_URL).getHost();
        if (!isLocalHost(host)) {
            return false;
        }
        return ContextCompat.checkSelfPermission(this, PERMISSION_LOCAL_NETWORK)
                != PackageManager.PERMISSION_GRANTED;
    }

    static boolean isLocalHost(String host) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        if ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host)) {
            return true;
        }
        if (host.startsWith("10.") || host.startsWith("192.168.")
                || host.startsWith("169.254.")) {
            return true;
        }
        if (host.startsWith("172.")) {
            String[] parts = host.split("\\.");
            if (parts.length >= 2) {
                try {
                    int second = Integer.parseInt(parts[1]);
                    return second >= 16 && second <= 31;
                } catch (NumberFormatException ignored) {
                    return false;
                }
            }
        }
        return false;
    }

    @Override
    protected void onPause() {
        super.onPause();
        persistDraft(busy ? draft.status : currentStatus());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (executor != null) {
            executor.shutdownNow();
        }
    }
}