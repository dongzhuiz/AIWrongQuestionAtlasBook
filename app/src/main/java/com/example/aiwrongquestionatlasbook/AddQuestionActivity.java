package com.example.aiwrongquestionatlasbook;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 文字录入错题页。
 *
 * <p>当前不调用 AI 或相机，用户手动选择学科、输入题目与可选知识点，
 * 点击保存后写入本地 SQLite 数据库，并回显真实的录入结果。</p>
 */
public class AddQuestionActivity extends AppCompatActivity {

    /** 从知识点错题页进入时预选的学科。 */
    public static final String EXTRA_PREFILL_SUBJECT = "extra_prefill_subject";
    /** 从知识点错题页进入时预填的知识点。 */
    public static final String EXTRA_PREFILL_KNOWLEDGE = "extra_prefill_knowledge";

    private static final String STATE_SELECTED_SUBJECT = "state_selected_subject";

    private AppPreferences preferences;

    private EditText etContent;
    private EditText etKnowledge;
    private View cardInput;
    private View resultCard;
    private ScrollView scrollContent;
    private MaterialButton btnSubmit;
    private MaterialButton btnReset;

    private TextView tvResultSubject;
    private TextView tvResultKnowledge;
    private TextView tvResultTime;

    /** 学科胶囊，点击时通过 selected 状态切换蓝底白字 / 灰底黑字。 */
    private final List<TextView> subjectChips = new ArrayList<>();
    private String selectedSubject = Subjects.DEFAULT;

    /** 草稿恢复弹窗尚未处理时，退出页面不能把旧草稿误清空。 */
    private boolean draftPromptPending;

    /** 是否由知识点错题页带着预填内容进入。 */
    private boolean hasPrefill;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_add_question);

        preferences = new AppPreferences(this);

        etContent = findViewById(R.id.et_question_content);
        etKnowledge = findViewById(R.id.et_knowledge_point);
        cardInput = findViewById(R.id.card_input);
        resultCard = findViewById(R.id.tv_success_result);
        scrollContent = findViewById(R.id.scroll_content);
        btnSubmit = findViewById(R.id.btn_submit);
        btnReset = findViewById(R.id.btn_reset);
        tvResultSubject = findViewById(R.id.tv_result_subject);
        tvResultKnowledge = findViewById(R.id.tv_result_knowledge);
        tvResultTime = findViewById(R.id.tv_result_time);

        setupSubjectChips();
        if (savedInstanceState != null) {
            // 旋转屏幕后恢复用户当前选中的学科，而不是回退到“上次学科”
            selectSubject(savedInstanceState.getString(
                    STATE_SELECTED_SUBJECT, selectedSubject));
        } else {
            applyPrefill();
        }

        FormulaText.editable(etContent);
        btnSubmit.setOnClickListener(v -> saveQuestion());
        btnReset.setOnClickListener(v -> resetForm());
        findViewById(R.id.btn_back_home).setOnClickListener(v -> finish());

        // 旋转屏幕时系统会自动恢复 EditText 内容，不重复弹草稿框；
        // 从知识点页带着预填内容进入时也不再弹草稿
        if (savedInstanceState == null && !hasPrefill) {
            maybeRestoreDraft();
        }
    }

    /** 从知识点错题页进入时，预选学科并把知识点填进输入框。 */
    private void applyPrefill() {
        String prefillSubject = getIntent().getStringExtra(EXTRA_PREFILL_SUBJECT);
        String prefillKnowledge = getIntent().getStringExtra(EXTRA_PREFILL_KNOWLEDGE);

        hasPrefill = (prefillSubject != null && !prefillSubject.trim().isEmpty())
                || (prefillKnowledge != null && !prefillKnowledge.trim().isEmpty());
        if (!hasPrefill) {
            return;
        }

        if (prefillSubject != null && Subjects.contains(prefillSubject)) {
            selectSubject(prefillSubject);
        }
        if (prefillKnowledge != null && !prefillKnowledge.trim().isEmpty()) {
            etKnowledge.setText(prefillKnowledge.trim());
            etKnowledge.setSelection(etKnowledge.length());
        }
    }

    private void setupSubjectChips() {
        ViewGroup group = findViewById(R.id.subject_group);
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof TextView) {
                TextView chip = (TextView) child;
                subjectChips.add(chip);
                chip.setOnClickListener(v -> selectSubject(chip.getText().toString()));
            }
        }
        selectSubject(preferences.getLastSubject());
    }

    private void selectSubject(String subject) {
        // 兼容历史脏数据：不在学科表内时回退到默认学科
        if (!Subjects.contains(subject)) {
            subject = Subjects.DEFAULT;
        }
        selectedSubject = subject;
        for (TextView chip : subjectChips) {
            chip.setSelected(subject.contentEquals(chip.getText()));
        }
    }

    /** 校验输入 → 写入数据库 → 展示真实保存结果。 */
    private void saveQuestion() {
        String content = etContent.getText().toString().trim();
        if (content.isEmpty()) {
            Toast.makeText(this, "请先输入题目内容", Toast.LENGTH_SHORT).show();
            etContent.requestFocus();
            return;
        }

        String knowledgePoint = etKnowledge.getText().toString().trim();
        WrongQuestion question = new WrongQuestion(selectedSubject, content, knowledgePoint);
        long id = WrongQuestionDatabase.getInstance(this).insert(question);
        if (id <= 0) {
            Toast.makeText(this, "保存失败，请重试", Toast.LENGTH_SHORT).show();
            return;
        }
        question.id = id;

        // 记住本次学科，清空草稿；下次打开录题页自动预选
        preferences.setLastSubject(selectedSubject);
        preferences.clearDraft();

        hideKeyboard();
        showSavedResult(question);
    }

    private void showSavedResult(WrongQuestion question) {
        cardInput.setVisibility(View.GONE);
        resultCard.setVisibility(View.VISIBLE);

        tvResultSubject.setText(question.subject);
        tvResultKnowledge.setText(question.hasKnowledgePoint()
                ? question.knowledgePoint : "未填写");
        tvResultTime.setText(new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)
                .format(new Date(question.createdAt)));

        btnSubmit.setEnabled(false);
        btnSubmit.setText("已保存");
        btnReset.setText("继续录入");

        scrollContent.scrollTo(0, 0);
        Toast.makeText(this, "已保存到错题本", Toast.LENGTH_SHORT).show();
    }

    private void resetForm() {
        preferences.clearDraft();

        etContent.setText("");
        etKnowledge.setText("");
        etContent.clearFocus();
        etKnowledge.clearFocus();

        resultCard.setVisibility(View.GONE);
        cardInput.setVisibility(View.VISIBLE);

        btnSubmit.setEnabled(true);
        btnSubmit.setText("保存错题");
        btnReset.setText("清空");

        scrollContent.scrollTo(0, 0);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_SELECTED_SUBJECT, selectedSubject);
    }

    /** 退出页面时保存草稿；已保存成功的结果页不再重复生成草稿。 */
    @Override
    protected void onPause() {
        super.onPause();
        if (resultCard == null || resultCard.getVisibility() == View.VISIBLE) {
            return;
        }

        String content = etContent.getText().toString();
        String knowledge = etKnowledge.getText().toString();
        if (content.trim().isEmpty() && knowledge.trim().isEmpty()) {
            // 用户看过草稿弹窗但直接退出时，保留旧草稿
            if (!draftPromptPending) {
                preferences.clearDraft();
            }
        } else {
            preferences.saveDraft(content, knowledge, selectedSubject);
        }
    }

    /** 重开录题页时询问是否恢复上次未完成的草稿。 */
    private void maybeRestoreDraft() {
        if (!preferences.hasDraft()) {
            return;
        }

        draftPromptPending = true;
        final String content = preferences.getDraftContent();
        final String knowledge = preferences.getDraftKnowledge();
        final String subject = preferences.getDraftSubject();

        new MaterialAlertDialogBuilder(this)
                .setTitle("发现上次未完成的草稿")
                .setMessage("是否继续编辑上次输入的题目内容？")
                .setPositiveButton("继续编辑", (dialog, which) -> {
                    draftPromptPending = false;
                    etContent.setText(content);
                    FormulaText.preview(etContent);
                    etKnowledge.setText(knowledge);
                    selectSubject(subject);
                    etContent.setSelection(etContent.length());
                    etKnowledge.setSelection(etKnowledge.length());
                    scrollContent.scrollTo(0, 0);
                })
                .setNegativeButton("丢弃", (dialog, which) -> {
                    draftPromptPending = false;
                    preferences.clearDraft();
                })
                // 按返回键关闭弹窗时保留草稿，下次打开还能继续询问
                .setOnCancelListener(dialog -> draftPromptPending = true)
                .show();
    }

    private void hideKeyboard() {
        InputMethodManager imm =
                (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        View focus = getCurrentFocus();
        if (imm == null || focus == null) {
            return;
        }
        imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        focus.clearFocus();
    }
}
