package com.example.aiwrongquestionatlasbook;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.List;

/**
 * 某个知识点下的错题列表。
 *
 * <p>knowledgeId 为 0 时展示“未归类错题”，用于兜住删除知识点后仍然保留在
 * 错题本中的题目。点击错题进入现有详情页，返回时会重新统计掌握进度。</p>
 */
public class KnowledgeQuestionsActivity extends AppCompatActivity {

    /** 知识点主键；0 表示未归类错题。 */
    public static final String EXTRA_KNOWLEDGE_ID = "extra_knowledge_id";
    /** 知识点名称，用于标题展示。 */
    public static final String EXTRA_TITLE = "extra_knowledge_title";
    /** 所属学科。 */
    public static final String EXTRA_SUBJECT = "extra_knowledge_subject";

    private WrongQuestionDatabase database;
    private long knowledgeId;
    private String title;
    private String subject;

    private TextView tvBadge;
    private TextView tvName;
    private TextView tvSubtitle;
    private TextView tvStatus;
    private TextView tvPercent;
    private TextView tvCaption;
    private LinearProgressIndicator progress;
    private RecyclerView recyclerView;
    private View emptyView;
    private TextView tvEmptyTitle;
    private TextView tvEmptyHint;
    private MaterialButton btnEmptyAction;

    private QuestionAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_knowledge_questions);

        database = WrongQuestionDatabase.getInstance(this);
        knowledgeId = getIntent().getLongExtra(EXTRA_KNOWLEDGE_ID, 0L);
        title = getIntent().getStringExtra(EXTRA_TITLE);
        subject = getIntent().getStringExtra(EXTRA_SUBJECT);
        if (title == null || title.trim().isEmpty()) {
            title = knowledgeId > 0 ? "知识点" : "未归类错题";
        }
        if (subject == null) {
            subject = "";
        }

        tvBadge = findViewById(R.id.tv_kq_badge);
        tvName = findViewById(R.id.tv_kq_name);
        tvSubtitle = findViewById(R.id.tv_kq_subtitle);
        tvStatus = findViewById(R.id.tv_kq_status);
        tvPercent = findViewById(R.id.tv_kq_percent);
        tvCaption = findViewById(R.id.tv_kq_caption);
        progress = findViewById(R.id.progress_kq);
        recyclerView = findViewById(R.id.rv_knowledge_questions);
        emptyView = findViewById(R.id.ll_kq_empty);
        tvEmptyTitle = findViewById(R.id.tv_kq_empty_title);
        tvEmptyHint = findViewById(R.id.tv_kq_empty_hint);
        btnEmptyAction = findViewById(R.id.btn_kq_empty_action);

        findViewById(R.id.btn_back_kq).setOnClickListener(v -> finish());
        btnEmptyAction.setOnClickListener(v -> openAddQuestion());

        tvName.setText(title);
        tvBadge.setText(subject.isEmpty() ? "?" : subject.substring(0, 1));
        tvBadge.setBackgroundResource(subject.isEmpty()
                ? R.drawable.bg_gradient_purple
                : WrongQuestion.subjectGradientRes(subject));

        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setHasFixedSize(true);
        adapter = new QuestionAdapter();
        adapter.setOnItemClickListener(this::openQuestionDetail);
        recyclerView.setAdapter(adapter);

        configureEmptyState();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从详情页标记掌握程度返回后，列表与进度需要重新计算
        loadQuestions();
    }

    private void loadQuestions() {
        List<WrongQuestion> questions =
                database.getQuestionsByKnowledgePoint(knowledgeId);
        adapter.setData(questions);
        updateSummary(questions);
        updateEmptyVisibility(questions);
    }

    /** 根据当前列表重新计算知识点进度，避免依赖可能过期的图谱缓存。 */
    private void updateSummary(List<WrongQuestion> questions) {
        int count = questions.size();
        int mastered = 0;
        int scoreSum = 0;
        for (WrongQuestion question : questions) {
            if (question.isFullyMastered()) {
                mastered++;
            }
            scoreSum += WrongQuestion.masteryScore(question.mastery);
        }
        int percent = count == 0 ? 0 : Math.round(scoreSum / (float) count);

        int statusColor;
        String statusLabel;
        int statusPill;
        if (count == 0) {
            statusColor = ContextCompat.getColor(this, R.color.text_secondary);
            statusLabel = "暂无错题";
            statusPill = R.drawable.bg_pill_gray;
        } else if (percent >= 80) {
            statusColor = ContextCompat.getColor(this, R.color.green);
            statusLabel = "基本掌握";
            statusPill = R.drawable.bg_pill_green;
        } else if (percent >= 40) {
            statusColor = ContextCompat.getColor(this, R.color.orange);
            statusLabel = "继续巩固";
            statusPill = R.drawable.bg_pill_orange;
        } else {
            statusColor = ContextCompat.getColor(this, R.color.red);
            statusLabel = "重点复习";
            statusPill = R.drawable.bg_pill_red;
        }

        progress.setProgressCompat(percent, false);
        progress.setIndicatorColor(statusColor);
        tvPercent.setText(percent + "%");
        tvPercent.setTextColor(statusColor);
        tvStatus.setText(statusLabel);
        tvStatus.setTextColor(statusColor);
        tvStatus.setBackgroundResource(statusPill);

        tvSubtitle.setText((subject.isEmpty() ? "未关联知识点" : subject)
                + " · " + count + " 道错题");
        tvCaption.setText("已掌握 " + mastered + " 道 · 待巩固 "
                + (count - mastered) + " 道");
    }

    private void updateEmptyVisibility(List<WrongQuestion> questions) {
        boolean empty = questions.isEmpty();
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty && knowledgeId <= 0) {
            tvEmptyTitle.setText("没有未归类错题");
            tvEmptyHint.setText("所有错题都已经关联到知识点");
            btnEmptyAction.setVisibility(View.GONE);
        }
    }

    private void configureEmptyState() {
        if (knowledgeId > 0) {
            tvEmptyTitle.setText("该知识点下还没有错题");
            tvEmptyHint.setText("录入错题时填写这个知识点，就会出现在这里");
            btnEmptyAction.setVisibility(View.VISIBLE);
        }
    }

    private void openQuestionDetail(WrongQuestion question) {
        Intent intent = new Intent(this, QuestionDetailActivity.class);
        intent.putExtra(QuestionDetailActivity.EXTRA_QUESTION_ID, question.id);
        startActivity(intent);
    }

    /** 空状态里的“去录入错题”：带上当前学科和知识点，保存时直接归入本节点。 */
    private void openAddQuestion() {
        Intent intent = new Intent(this, AddQuestionActivity.class);
        if (knowledgeId > 0) {
            intent.putExtra(AddQuestionActivity.EXTRA_PREFILL_SUBJECT, subject);
            intent.putExtra(AddQuestionActivity.EXTRA_PREFILL_KNOWLEDGE, title);
        }
        startActivity(intent);
    }

    /** 复用错题本卡片布局的简化适配器。 */
    private static class QuestionAdapter
            extends RecyclerView.Adapter<QuestionAdapter.ViewHolder> {

        interface OnItemClickListener {
            void onItemClick(WrongQuestion question);
        }

        private final List<WrongQuestion> data = new ArrayList<>();
        private OnItemClickListener onItemClickListener;

        void setOnItemClickListener(OnItemClickListener listener) {
            this.onItemClickListener = listener;
        }

        void setData(List<WrongQuestion> questions) {
            data.clear();
            data.addAll(questions);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View itemView = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_wrong_question, parent, false);
            return new ViewHolder(itemView, this);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            WrongQuestion question = data.get(position);

            holder.tvBadge.setText(question.subject.isEmpty()
                    ? "?" : question.subject.substring(0, 1));
            holder.tvBadge.setBackgroundResource(
                    WrongQuestion.subjectGradientRes(question.subject));
            holder.tvSubject.setText(question.subject);
            FormulaText.display(holder.tvContent, question.content);
            // 当前页面已经按知识点聚合，卡片里不再重复显示知识点名称
            holder.tvKnowledge.setVisibility(View.GONE);
            holder.tvMastery.setText(WrongQuestion.masteryLabel(question.mastery));
            holder.tvMastery.setTextColor(ContextCompat.getColor(
                    holder.itemView.getContext(),
                    WrongQuestion.masteryColorRes(question.mastery)));
            holder.tvMastery.setBackgroundResource(
                    WrongQuestion.masteryPillRes(question.mastery));
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            final TextView tvBadge;
            final TextView tvSubject;
            final TextView tvContent;
            final TextView tvKnowledge;
            final TextView tvMastery;
            final ImageButton btnDetail;

            ViewHolder(@NonNull View itemView, @NonNull QuestionAdapter adapter) {
                super(itemView);
                tvBadge = itemView.findViewById(R.id.tv_badge);
                tvSubject = itemView.findViewById(R.id.tv_subject);
                tvContent = itemView.findViewById(R.id.tv_content);
                tvKnowledge = itemView.findViewById(R.id.tv_knowledge);
                tvMastery = itemView.findViewById(R.id.tv_mastery);
                btnDetail = itemView.findViewById(R.id.btn_detail);

                View.OnClickListener open = v -> {
                    int position = getBindingAdapterPosition();
                    if (position != RecyclerView.NO_POSITION
                            && adapter.onItemClickListener != null) {
                        adapter.onItemClickListener.onItemClick(adapter.data.get(position));
                    }
                };
                itemView.setOnClickListener(open);
                btnDetail.setOnClickListener(open);
            }
        }
    }
}