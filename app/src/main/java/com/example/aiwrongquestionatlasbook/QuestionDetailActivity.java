package com.example.aiwrongquestionatlasbook;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 错题详情页：展示题目完整内容，并允许学生用四档状态标记掌握程度。
 *
 * <p>标记结果会立即写入数据库；返回错题本时，列表与综合巩固进度
 * 会在 {@code WrongBookFragment.onResume()} 中重新计算。</p>
 */
public class QuestionDetailActivity extends AppCompatActivity {

    /** 打开详情页时传入的错题主键。 */
    public static final String EXTRA_QUESTION_ID = "extra_question_id";

    public static final String EXTRA_REVIEW_QUEUE = "review_queue";
    private long[] reviewQueue;
    private int position;
    private boolean revealed;
    private boolean rated;
    private MaterialButton nextButton;

    private WrongQuestionDatabase database;
    private WrongQuestion question;

    private TextView tvMasteryBadge;
    private TextView tvCurrentMastery;
    private ImageView ivPhoto;
    private View tvAnswersSection;
    private View cardAnswers;
    private TextView tvWrong;
    private TextView tvCorrect;
    private TextView tvExplanation;
    private MaterialButton[] statusButtons;
    private int[] statusValues;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_question_detail);

        database = WrongQuestionDatabase.getInstance(this);

        reviewQueue = getIntent().getLongArrayExtra(EXTRA_REVIEW_QUEUE);
        if (savedInstanceState != null) {
            position = savedInstanceState.getInt("position");
            revealed = savedInstanceState.getBoolean("revealed");
            rated = savedInstanceState.getBoolean("rated");
        }
        long questionId = getIntent().getLongExtra(EXTRA_QUESTION_ID, -1L);
        if (reviewQueue != null && position < reviewQueue.length) {
            questionId = reviewQueue[position];
        }
        question = questionId > 0 ? database.getById(questionId) : null;
        if (question == null) {
            Toast.makeText(this, "题目不存在或已被删除", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        tvMasteryBadge = findViewById(R.id.tv_detail_mastery);
        tvCurrentMastery = findViewById(R.id.tv_current_mastery);
        ivPhoto = findViewById(R.id.iv_detail_photo);
        tvAnswersSection = findViewById(R.id.tv_answers_section);
        cardAnswers = findViewById(R.id.card_answers);
        tvWrong = findViewById(R.id.tv_detail_wrong);
        tvCorrect = findViewById(R.id.tv_detail_correct);
        tvExplanation = findViewById(R.id.tv_detail_explanation);

        statusValues = new int[]{
                WrongQuestion.MASTERY_FULL,
                WrongQuestion.MASTERY_PARTIAL,
                WrongQuestion.MASTERY_BASIC,
                WrongQuestion.MASTERY_NONE
        };
        statusButtons = new MaterialButton[]{
                findViewById(R.id.btn_mastery_full),
                findViewById(R.id.btn_mastery_partial),
                findViewById(R.id.btn_mastery_basic),
                findViewById(R.id.btn_mastery_none)
        };
        for (int i = 0; i < statusButtons.length; i++) {
            final int mastery = statusValues[i];
            statusButtons[i].setOnClickListener(v -> applyMastery(mastery));
        }

        findViewById(R.id.btn_back_detail).setOnClickListener(v -> finish());

        nextButton = findViewById(R.id.btn_review_next);
        nextButton.setOnClickListener(v -> nextQuestion());
        findViewById(R.id.btn_reveal_answers).setOnClickListener(v -> {
            revealed = true;
            bindImageAndAnswers();
        });
        showQuestion();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("position", position);
        state.putBoolean("revealed", revealed);
        state.putBoolean("rated", rated);
    }

    private void showQuestion() {
        if (reviewQueue != null) {
            TextView title = findViewById(R.id.tv_detail_title);
            title.setText("逐题复习  " + (position + 1) + " / " + reviewQueue.length);
            nextButton.setVisibility(View.VISIBLE);
            updateNextButton();
        }
        bindQuestion();
        bindImageAndAnswers();
        renderMastery();
    }

    private void updateNextButton() {
        nextButton.setEnabled(rated);
        if (!rated) {
            nextButton.setText("请先标记掌握程度");
            return;
        }
        nextButton.setText(position + 1 == reviewQueue.length ? "完成复习" : "下一题");
    }

    private void nextQuestion() {
        if (!rated) {
            return;
        }
        while (++position < reviewQueue.length) {
            question = database.getById(reviewQueue[position]);
            if (question != null) {
                rated = false;
                revealed = false;
                showQuestion();
                findViewById(R.id.scroll_detail).scrollTo(0, 0);
                return;
            }
        }
        Toast.makeText(this, "本轮复习已完成", Toast.LENGTH_SHORT).show();
        finish();
    }

    /** 填充科目、录入时间、知识点与完整题目内容。 */
    private void bindQuestion() {
        TextView tvBadge = findViewById(R.id.tv_detail_badge);
        TextView tvSubject = findViewById(R.id.tv_detail_subject);
        TextView tvCreated = findViewById(R.id.tv_detail_created);
        TextView tvKnowledge = findViewById(R.id.tv_detail_knowledge);
        TextView tvContent = findViewById(R.id.tv_detail_content);

        tvBadge.setText(question.subject.isEmpty()
                ? "?" : question.subject.substring(0, 1));
        tvBadge.setBackgroundResource(
                WrongQuestion.subjectGradientRes(question.subject));
        tvSubject.setText(question.subject);
        tvCreated.setText("录入于 "
                + new SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)
                .format(new Date(question.createdAt)));

        List<KnowledgePointLink> links =
                database.getKnowledgePointsForQuestion(question.id);
        if (!links.isEmpty()) {
            StringBuilder names = new StringBuilder("知识点：");
            for (int i = 0; i < links.size(); i++) {
                if (i > 0) {
                    names.append("、");
                }
                names.append(links.get(i).name);
            }
            tvKnowledge.setText(names.toString());
            tvKnowledge.setVisibility(TextView.VISIBLE);
        } else if (question.hasKnowledgePoint()) {
            tvKnowledge.setText("知识点：" + question.knowledgePoint);
            tvKnowledge.setVisibility(TextView.VISIBLE);
        } else {
            tvKnowledge.setVisibility(TextView.GONE);
        }

        // 详情页不限制行数，完整展示题目内容
        FormulaText.display(tvContent, question.content);
    }

    /** 原图与答案/解析：只有存在内容时才显示对应区域。 */
    private void bindImageAndAnswers() {
        File image = ImageStore.resolve(this, question.imagePath);
        if (image != null && image.exists()) {
            ivPhoto.setVisibility(View.VISIBLE);
            Glide.with(this).load(image).fitCenter().into(ivPhoto);
            ivPhoto.setOnClickListener(v -> showPhotoPreview(image));
        } else {
            ivPhoto.setVisibility(View.GONE);
        }

        boolean hidden = reviewQueue != null && question.hasAnswers() && !revealed;
        findViewById(R.id.btn_reveal_answers).setVisibility(hidden ? View.VISIBLE : View.GONE);
        boolean hasAnswers = question.hasAnswers() && !hidden;
        tvAnswersSection.setVisibility(hasAnswers ? View.VISIBLE : View.GONE);
        cardAnswers.setVisibility(hasAnswers ? View.VISIBLE : View.GONE);
        if (hasAnswers) {
            FormulaText.display(tvWrong, answerText(question.wrongAnswer));
            FormulaText.display(tvCorrect, answerText(question.correctAnswer));
            FormulaText.display(tvExplanation, answerText(question.explanation));
        }
    }

    private static String answerText(String value) {
        return value == null || value.trim().isEmpty() ? "未填写" : value.trim();
    }

    private void showPhotoPreview(File image) {
        ImageView preview = new ImageView(this);
        preview.setAdjustViewBounds(true);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setMaxHeight(
                (int) (getResources().getDisplayMetrics().heightPixels * 0.7f));
        Glide.with(this).load(image).into(preview);
        new MaterialAlertDialogBuilder(this)
                .setView(preview)
                .setPositiveButton("关闭", null)
                .show();
    }

    /** 写入新的掌握程度，并立即刷新按钮选中态与状态说明。 */
    private void applyMastery(int mastery) {
        if (question.mastery == mastery && (reviewQueue == null || rated)) {
            return;
        }
        if (!database.setMastery(question.id, mastery)) {
            Toast.makeText(this, "保存失败，请重试", Toast.LENGTH_SHORT).show();
            return;
        }

        question.mastery = mastery;
        question.masteryUpdatedAt = System.currentTimeMillis();
        renderMastery();
        if (reviewQueue != null) {
            rated = true;
            updateNextButton();
        }
        Toast.makeText(this,
                "已标记为：" + WrongQuestion.masteryLabel(mastery),
                Toast.LENGTH_SHORT).show();
    }

    /** 根据当前掌握程度刷新顶部徽标、四个按钮与当前状态说明。 */
    private void renderMastery() {
        int unselectedBackground = ContextCompat.getColor(this, R.color.fill);

        for (int i = 0; i < statusButtons.length; i++) {
            int status = statusValues[i];
            boolean selected = question.mastery == status;
            int statusColor = ContextCompat.getColor(this,
                    WrongQuestion.masteryColorRes(status));

            MaterialButton button = statusButtons[i];
            button.setBackgroundTintList(ColorStateList.valueOf(
                    selected ? statusColor : unselectedBackground));
            button.setTextColor(selected ? Color.WHITE : statusColor);
        }

        String label = WrongQuestion.masteryLabel(question.mastery);
        tvMasteryBadge.setText(label);
        tvMasteryBadge.setTextColor(ContextCompat.getColor(this,
                WrongQuestion.masteryColorRes(question.mastery)));
        tvMasteryBadge.setBackgroundResource(
                WrongQuestion.masteryPillRes(question.mastery));

        if (!question.isAssessed()) {
            tvCurrentMastery.setTextColor(
                    ContextCompat.getColor(this, R.color.text_secondary));
            tvCurrentMastery.setText("当前状态：待评估（按 0% 计入总进度）");
        } else {
            tvCurrentMastery.setTextColor(ContextCompat.getColor(this,
                    WrongQuestion.masteryColorRes(question.mastery)));
            tvCurrentMastery.setText("当前状态：" + label
                    + "（按 " + WrongQuestion.masteryScore(question.mastery)
                    + "% 计入总进度）");
        }
    }
}
