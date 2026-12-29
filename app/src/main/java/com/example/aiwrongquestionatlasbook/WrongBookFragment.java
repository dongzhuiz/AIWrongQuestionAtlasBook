package com.example.aiwrongquestionatlasbook;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.List;

/**
 * 错题本模块：数据全部来自本地 SQLite 数据库。
 * 点击卡片或右侧箭头进入详情页，查看完整题目并标记四档掌握程度；
 * 长按删除。总巩固进度由每道题的掌握程度加权计算。
 */
public class WrongBookFragment extends Fragment {

    private WrongQuestionAdapter adapter;
    private TextView tvSubtitle;
    private LinearProgressIndicator progressWeek;
    private TextView tvWeekPercent;
    private TextView tvWeekCaption;
    private RecyclerView recyclerView;
    private View emptyView;
    private WrongQuestionDatabase database;

    public WrongBookFragment() {
        super(R.layout.fragment_wrong_book);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        database = WrongQuestionDatabase.getInstance(requireContext());

        tvSubtitle = view.findViewById(R.id.tv_subtitle);
        progressWeek = view.findViewById(R.id.progress_week);
        tvWeekPercent = view.findViewById(R.id.tv_week_percent);
        tvWeekCaption = view.findViewById(R.id.tv_week_caption);
        recyclerView = view.findViewById(R.id.rv_wrong_book);
        emptyView = view.findViewById(R.id.ll_empty);

        recyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        recyclerView.setHasFixedSize(true);

        adapter = new WrongQuestionAdapter(new ArrayList<>());
        adapter.setOnItemClickListener(this::openQuestionDetail);
        adapter.setOnItemLongClickListener(this::showDeleteConfirmDialog);
        adapter.setOnDetailClickListener(this::openQuestionDetail);
        recyclerView.setAdapter(adapter);

        // 空状态里的录入入口
        view.findViewById(R.id.btn_add_first).setOnClickListener(v ->
                startActivity(new Intent(requireActivity(), AddQuestionActivity.class)));
    }

    @Override
    public void onResume() {
        super.onResume();
        // 从录入页返回、或切换回本页时重新查询，保证展示的是数据库里的最新数据
        if (adapter != null) {
            loadQuestions();
        }
    }

    /** 从数据库读取全部错题并刷新列表与统计。 */
    private void loadQuestions() {
        List<WrongQuestion> questions = database.getAll();
        adapter.setData(questions);
        updateEmptyState();
        updateStats();
    }

    private void updateEmptyState() {
        boolean empty = adapter.getItemCount() == 0;
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    /** 根据每道题的掌握程度计算并刷新综合巩固进度。 */
    private void updateStats() {
        WrongQuestionDatabase.Stats stats = database.getStats();
        int percent = stats.progressPercent();

        progressWeek.setProgressCompat(percent, true);
        tvWeekPercent.setText(percent + "%");
        if (stats.total == 0) {
            tvWeekCaption.setText("还没有错题，录入后开始统计");
        } else {
            String breakdown = "完全掌握 " + stats.mastered
                    + " · 略有不懂 " + stats.partial
                    + " · 基本不懂 " + stats.basic
                    + " · 完全不懂 " + stats.none;
            if (stats.unassessed() > 0) {
                breakdown += " · 待评估 " + stats.unassessed();
            }
            tvWeekCaption.setText(breakdown + "\n按每题掌握程度加权计算");
        }

        tvSubtitle.setText(getString(R.string.wrong_book_subtitle, stats.total));
    }

    /** 打开错题详情页：完整展示题目，并允许标记四档掌握程度。 */
    private void openQuestionDetail(int position) {
        WrongQuestion question = adapter.getItem(position);
        if (question == null) {
            return;
        }

        Intent intent = new Intent(requireActivity(), QuestionDetailActivity.class);
        intent.putExtra(QuestionDetailActivity.EXTRA_QUESTION_ID, question.id);
        startActivity(intent);
    }

    /**
     * 弹出删除确认对话框：确认后从数据库删除该行，再移除列表项。
     */
    private void showDeleteConfirmDialog(int position) {
        if (!isAdded() || getContext() == null || isRemoving() || adapter == null) {
            return;
        }

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.dialog_delete_title)
                .setMessage(R.string.dialog_delete_message)
                .setNegativeButton(R.string.dialog_cancel, (dialog, which) -> dialog.dismiss())
                .setPositiveButton(R.string.dialog_confirm_delete, (dialog, which) -> {
                    WrongQuestion question = adapter.getItem(position);
                    if (question == null) {
                        return;
                    }
                    if (database.delete(question.id)) {
                        // 题目删除后同步删除原图，避免留下孤儿文件
                        ImageStore.delete(requireContext(), question.imagePath);
                        adapter.removeItem(position);
                        updateEmptyState();
                        updateStats();
                        Toast.makeText(requireContext(), "已删除", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    /** RecyclerView 适配器：数据源为数据库查询结果。 */
    private static class WrongQuestionAdapter
            extends RecyclerView.Adapter<WrongQuestionAdapter.ViewHolder> {

        interface OnItemClickListener {
            void onItemClick(int position);
        }

        interface OnItemLongClickListener {
            void onItemLongClick(int position);
        }

        interface OnDetailClickListener {
            void onDetailClick(int position);
        }

        private final List<WrongQuestion> data;
        private OnItemClickListener onItemClickListener;
        private OnItemLongClickListener onItemLongClickListener;
        private OnDetailClickListener onDetailClickListener;

        WrongQuestionAdapter(List<WrongQuestion> data) {
            this.data = data;
        }

        void setOnItemClickListener(OnItemClickListener listener) {
            this.onItemClickListener = listener;
        }

        void setOnItemLongClickListener(OnItemLongClickListener listener) {
            this.onItemLongClickListener = listener;
        }

        void setOnDetailClickListener(OnDetailClickListener listener) {
            this.onDetailClickListener = listener;
        }

        void setData(List<WrongQuestion> questions) {
            data.clear();
            data.addAll(questions);
            notifyDataSetChanged();
        }

        @Nullable
        WrongQuestion getItem(int position) {
            if (position < 0 || position >= data.size()) {
                return null;
            }
            return data.get(position);
        }

        void removeItem(int position) {
            if (position < 0 || position >= data.size()) {
                return;
            }
            data.remove(position);
            notifyItemRemoved(position);
            notifyItemRangeChanged(position, data.size() - position);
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

            holder.tvSubject.setText(question.subject);
            FormulaText.display(holder.tvContent, question.content);
            holder.tvBadge.setText(question.subject.isEmpty()
                    ? "?" : question.subject.substring(0, 1));
            holder.tvBadge.setBackgroundResource(
                    WrongQuestion.subjectGradientRes(question.subject));

            holder.tvKnowledge.setVisibility(question.hasKnowledgePoint()
                    ? View.VISIBLE : View.GONE);
            holder.tvKnowledge.setText(question.hasKnowledgePoint()
                    ? "· " + question.knowledgePoint : "");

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

            ViewHolder(@NonNull View itemView, @NonNull WrongQuestionAdapter adapter) {
                super(itemView);
                tvBadge = itemView.findViewById(R.id.tv_badge);
                tvSubject = itemView.findViewById(R.id.tv_subject);
                tvContent = itemView.findViewById(R.id.tv_content);
                tvKnowledge = itemView.findViewById(R.id.tv_knowledge);
                tvMastery = itemView.findViewById(R.id.tv_mastery);
                btnDetail = itemView.findViewById(R.id.btn_detail);

                itemView.setOnClickListener(v -> {
                    int position = getBindingAdapterPosition();
                    if (position != RecyclerView.NO_POSITION
                            && adapter.onItemClickListener != null) {
                        adapter.onItemClickListener.onItemClick(position);
                    }
                });

                itemView.setOnLongClickListener(v -> {
                    int position = getBindingAdapterPosition();
                    if (position != RecyclerView.NO_POSITION
                            && adapter.onItemLongClickListener != null) {
                        adapter.onItemLongClickListener.onItemLongClick(position);
                    }
                    return true;
                });

                // 箭头是独立的详情按钮，与点击卡片主体效果一致
                btnDetail.setOnClickListener(v -> {
                    int position = getBindingAdapterPosition();
                    if (position != RecyclerView.NO_POSITION
                            && adapter.onDetailClickListener != null) {
                        adapter.onDetailClickListener.onDetailClick(position);
                    }
                });
            }
        }
    }
}
