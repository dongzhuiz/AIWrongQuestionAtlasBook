package com.example.aiwrongquestionatlasbook;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 知识图谱页：把错题按知识点聚合展示。
 *
 * <p>数据来自 SQLite 的 knowledge_points 与 wrong_questions 两张表，
 * 通过 LEFT JOIN + GROUP BY 计算每个知识点下的错题数和掌握进度。
 * 页面支持按学科筛选、按名称搜索、四种排序，以及知识点的新建、重命名、
 * 合并和删除。</p>
 */
public class KnowledgeGraphActivity extends AppCompatActivity {

    private static final String STATE_SUBJECT = "state_graph_subject";
    private static final String STATE_KEYWORD = "state_graph_keyword";
    private static final String STATE_SORT = "state_graph_sort";
    private static final String STATE_COLLAPSED = "state_graph_collapsed";

    private static final String[] SORT_LABELS = {
            "薄弱优先", "错题最多", "最近更新", "名称排序"
    };

    private WrongQuestionDatabase database;
    private KnowledgePointAdapter adapter;

    /** 收起的父知识点主键集合（默认全部展开）。 */
    private final Set<Long> collapsedGroups = new HashSet<>();

    private TextView tvSubtitle;
    private TextView tvSort;
    private TextView tvUnclassifiedCount;
    private EditText etSearch;
    private LinearLayout llSubjects;
    private LinearLayout llUnclassified;
    private RecyclerView recyclerView;
    private View emptyView;
    private TextView tvEmptyTitle;
    private TextView tvEmptyHint;
    private MaterialButton btnEmptyAction;

    /** 空字符串表示“全部学科”。 */
    private String selectedSubject = "";
    private String keyword = "";
    private int sortMode = WrongQuestionDatabase.SORT_WEAKEST;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_knowledge_graph);

        database = WrongQuestionDatabase.getInstance(this);

        tvSubtitle = findViewById(R.id.tv_graph_subtitle);
        tvSort = findViewById(R.id.tv_graph_sort);
        tvUnclassifiedCount = findViewById(R.id.tv_unclassified_count);
        etSearch = findViewById(R.id.et_graph_search);
        llSubjects = findViewById(R.id.ll_graph_subjects);
        llUnclassified = findViewById(R.id.ll_unclassified);
        recyclerView = findViewById(R.id.rv_knowledge_points);
        emptyView = findViewById(R.id.ll_graph_empty);
        tvEmptyTitle = findViewById(R.id.tv_graph_empty_title);
        tvEmptyHint = findViewById(R.id.tv_graph_empty_hint);
        btnEmptyAction = findViewById(R.id.btn_graph_empty_action);

        if (savedInstanceState != null) {
            selectedSubject = savedInstanceState.getString(STATE_SUBJECT, "");
            keyword = savedInstanceState.getString(STATE_KEYWORD, "");
            sortMode = savedInstanceState.getInt(STATE_SORT, WrongQuestionDatabase.SORT_WEAKEST);
            if (sortMode < 0 || sortMode >= SORT_LABELS.length) {
                sortMode = WrongQuestionDatabase.SORT_WEAKEST;
            }
            long[] collapsed = savedInstanceState.getLongArray(STATE_COLLAPSED);
            if (collapsed != null) {
                for (long id : collapsed) {
                    if (id > 0) {
                        collapsedGroups.add(id);
                    }
                }
            }
        }

        findViewById(R.id.btn_back_graph).setOnClickListener(v -> finish());
        findViewById(R.id.btn_add_knowledge)
                .setOnClickListener(v -> showAddKnowledgePointDialog());
        tvSort.setOnClickListener(v -> showSortDialog());
        btnEmptyAction.setOnClickListener(v ->
                startActivity(new Intent(this, AddQuestionActivity.class)));
        llUnclassified.setOnClickListener(v -> openUnclassifiedQuestions());

        setupSubjectChips();

        // 先恢复搜索词再注册监听，避免恢复时触发一次多余查询
        etSearch.setText(keyword);
        etSearch.setSelection(etSearch.length());
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                keyword = s == null ? "" : s.toString().trim();
                loadData();
            }
        });

        tvSort.setText(SORT_LABELS[sortMode]);
        setupRecyclerView();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从录题页 / 错题详情返回后，知识点数量和掌握进度可能已变化
        loadData();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_SUBJECT, selectedSubject);
        outState.putString(STATE_KEYWORD, keyword);
        outState.putInt(STATE_SORT, sortMode);
        long[] collapsed = new long[collapsedGroups.size()];
        int index = 0;
        for (long id : collapsedGroups) {
            collapsed[index++] = id;
        }
        outState.putLongArray(STATE_COLLAPSED, collapsed);
    }

    private void setupRecyclerView() {
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setHasFixedSize(true);

        adapter = new KnowledgePointAdapter();
        adapter.setOnItemClickListener(this::openKnowledgeQuestions);
        adapter.setOnMenuClickListener(this::showKnowledgePointMenu);
        adapter.setOnGroupToggleListener(this::toggleGroup);
        adapter.setOnGroupMenuClickListener(this::showGroupMenu);
        recyclerView.setAdapter(adapter);
    }

    /** 点击父知识点标题行：展开/收起其子节点。 */
    private void toggleGroup(KnowledgePoint parent) {
        if (parent == null) {
            return;
        }
        if (!collapsedGroups.remove(parent.id)) {
            collapsedGroups.add(parent.id);
        }
        loadData();
    }

    private void setupSubjectChips() {
        llSubjects.removeAllViews();
        addSubjectChip("全部", "");
        for (String subject : Subjects.ALL) {
            addSubjectChip(subject, subject);
        }
    }

    private void addSubjectChip(String label, String value) {
        TextView chip = (TextView) getLayoutInflater()
                .inflate(R.layout.item_filter_chip, llSubjects, false);
        chip.setText(label);
        chip.setTag(value);
        chip.setSelected(value.equals(selectedSubject));
        chip.setOnClickListener(v -> {
            selectedSubject = value;
            updateSubjectChipSelection();
            loadData();
        });
        llSubjects.addView(chip);
    }

    private void updateSubjectChipSelection() {
        for (int i = 0; i < llSubjects.getChildCount(); i++) {
            View child = llSubjects.getChildAt(i);
            child.setSelected(selectedSubject.equals(child.getTag()));
        }
    }

    /** 从数据库读取知识点统计并刷新列表、未归类卡片和空状态。 */
    private void loadData() {
        List<KnowledgePoint> points = database.getKnowledgePoints(
                selectedSubject, "", sortMode);
        boolean groupBySubject = selectedSubject.isEmpty()
                && countDistinctSubjects(points) > 1;
        List<KnowledgeHierarchy.Row> rows = buildRows(points, groupBySubject);
        adapter.setRows(rows);

        int totalPoints = database.countKnowledgePoints();
        int unclassified = database.countUnclassifiedQuestions();
        WrongQuestionDatabase.Stats stats = database.getStats();
        tvSubtitle.setText(totalPoints + " 个知识点 · " + stats.total + " 道错题");

        llUnclassified.setVisibility(unclassified > 0 ? View.VISIBLE : View.GONE);
        tvUnclassifiedCount.setText(unclassified + " 道 · 点击查看");

        boolean empty = rows.isEmpty();
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (!empty) {
            return;
        }

        boolean noDataAtAll = totalPoints == 0
                && selectedSubject.isEmpty()
                && keyword.isEmpty();
        if (noDataAtAll) {
            tvEmptyTitle.setText("还没有知识点");
            tvEmptyHint.setText("录入错题时填写知识点，会自动生成图谱节点");
            btnEmptyAction.setVisibility(View.VISIBLE);
        } else {
            tvEmptyTitle.setText("没有找到匹配的知识点");
            tvEmptyHint.setText("试试更换学科或关键词");
            btnEmptyAction.setVisibility(View.GONE);
        }
    }

    private static int countDistinctSubjects(List<KnowledgePoint> points) {
        Set<String> subjects = new HashSet<>();
        for (KnowledgePoint point : points) {
            subjects.add(point.subject);
        }
        return subjects.size();
    }

    /** 用层级构建器把扁平知识点整理成 学科 → 父 → 子 的行列表。 */
    private List<KnowledgeHierarchy.Row> buildRows(List<KnowledgePoint> points,
                                                   boolean groupBySubject) {
        List<KnowledgeHierarchy.Row> rows = KnowledgeHierarchy.build(
                points, keyword, sortMode, groupBySubject,
                ids -> {
                    WrongQuestionDatabase.Aggregate aggregate =
                            database.getAggregateStats(ids);
                    return KnowledgeHierarchy.KpStats.fromAggregate(
                            aggregate.questionCount, aggregate.masteredCount,
                            aggregate.scoreSum());
                });
        if (collapsedGroups.isEmpty()) {
            return rows;
        }
        List<KnowledgeHierarchy.Row> visible = new ArrayList<>();
        long collapsedParent = -1L;
        for (KnowledgeHierarchy.Row row : rows) {
            if (row.type == KnowledgeHierarchy.TYPE_GROUP_HEADER) {
                collapsedParent = row.parent != null && collapsedGroups.contains(row.parent.id)
                        ? row.parent.id : -1L;
                visible.add(row);
            } else if (row.type == KnowledgeHierarchy.TYPE_ITEM) {
                if (collapsedParent > 0 && row.point != null
                        && row.point.parentId == collapsedParent) {
                    continue;
                }
                collapsedParent = -1L;
                visible.add(row);
            } else {
                collapsedParent = -1L;
                visible.add(row);
            }
        }
        return visible;
    }

    private void openKnowledgeQuestions(KnowledgePoint point) {
        Intent intent = new Intent(this, KnowledgeQuestionsActivity.class);
        intent.putExtra(KnowledgeQuestionsActivity.EXTRA_KNOWLEDGE_ID, point.id);
        intent.putExtra(KnowledgeQuestionsActivity.EXTRA_TITLE, point.name);
        intent.putExtra(KnowledgeQuestionsActivity.EXTRA_SUBJECT, point.subject);
        startActivity(intent);
    }

    private void openUnclassifiedQuestions() {
        Intent intent = new Intent(this, KnowledgeQuestionsActivity.class);
        intent.putExtra(KnowledgeQuestionsActivity.EXTRA_KNOWLEDGE_ID, 0L);
        intent.putExtra(KnowledgeQuestionsActivity.EXTRA_TITLE, "未归类错题");
        intent.putExtra(KnowledgeQuestionsActivity.EXTRA_SUBJECT, "");
        startActivity(intent);
    }

    private void showKnowledgePointMenu(View anchor, KnowledgePoint point) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, 1, 0, "重命名");
        popup.getMenu().add(0, 2, 1, "设置父知识点");
        popup.getMenu().add(0, 3, 2, "删除");
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                showRenameDialog(point);
                return true;
            }
            if (item.getItemId() == 2) {
                showSetParentDialog(point);
                return true;
            }
            if (item.getItemId() == 3) {
                showDeleteDialog(point, false);
                return true;
            }
            return false;
        });
        popup.show();
    }

    /** 父知识点标题行的菜单：重命名、删除（子节点会回到未分组）。 */
    private void showGroupMenu(View anchor, KnowledgePoint parent) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, 1, 0, "重命名");
        popup.getMenu().add(0, 2, 1, "删除");
        popup.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                showRenameDialog(parent);
                return true;
            }
            if (item.getItemId() == 2) {
                showDeleteDialog(parent, true);
                return true;
            }
            return false;
        });
        popup.show();
    }

    /** 为知识点选择父节点（同组同学科、本身没有父节点的知识点），或移回未分组。 */
    private void showSetParentDialog(KnowledgePoint point) {
        if (database.countChildren(point.id) > 0) {
            Toast.makeText(this, "该知识点下已有子知识点，最多两层，不能再设置父知识点",
                    Toast.LENGTH_LONG).show();
            return;
        }
        List<KnowledgePoint> candidates = database.getKnowledgePoints(
                point.subject, "", WrongQuestionDatabase.SORT_NAME);
        List<KnowledgePoint> options = new ArrayList<>();
        for (KnowledgePoint candidate : candidates) {
            if (candidate.id != point.id && !candidate.hasParent()) {
                options.add(candidate);
            }
        }
        List<String> labels = new ArrayList<>();
        labels.add("不分组（顶级知识点）");
        for (KnowledgePoint option : options) {
            labels.add(option.name);
        }
        int checked = 0;
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).id == point.parentId) {
                checked = i + 1;
                break;
            }
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("设置「" + point.name + "」的父知识点")
                .setSingleChoiceItems(labels.toArray(new String[0]), checked,
                        (dialog, which) -> {
                            long parentId = which == 0 ? 0L : options.get(which - 1).id;
                            int result = database.setKnowledgePointParent(point.id, parentId);
                            dialog.dismiss();
                            if (result == WrongQuestionDatabase.PARENT_OK) {
                                loadData();
                                Toast.makeText(this, which == 0
                                        ? "已移到未分组" : "已归入「" + options.get(which - 1).name + "」",
                                        Toast.LENGTH_SHORT).show();
                            } else {
                                Toast.makeText(this, "设置失败，请重试", Toast.LENGTH_SHORT).show();
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showSortDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("排序方式")
                .setSingleChoiceItems(SORT_LABELS, sortMode, (dialog, which) -> {
                    sortMode = which;
                    tvSort.setText(SORT_LABELS[which]);
                    dialog.dismiss();
                    loadData();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 新建知识点：名称 + 学科 + 可选父节点，名称在同一学科内必须唯一。 */
    private void showAddKnowledgePointDialog() {
        View content = LayoutInflater.from(this)
                .inflate(R.layout.dialog_knowledge_edit, null, false);
        EditText etName = content.findViewById(R.id.et_kp_name);
        LinearLayout llDialogSubjects = content.findViewById(R.id.ll_kp_subjects);
        View parentSection = content.findViewById(R.id.ll_kp_parent_section);
        TextView tvParent = content.findViewById(R.id.tv_kp_parent);
        parentSection.setVisibility(View.VISIBLE);

        String defaultSubject = selectedSubject.isEmpty()
                ? new AppPreferences(this).getLastSubject()
                : selectedSubject;
        final String[] chosenSubject = {defaultSubject};
        final long[] chosenParentId = {0L};
        final String[] chosenParentName = {""};
        buildDialogSubjectChips(llDialogSubjects, chosenSubject,
                () -> resetDialogParent(tvParent, chosenParentId, chosenParentName));
        resetDialogParent(tvParent, chosenParentId, chosenParentName);
        tvParent.setOnClickListener(v -> chooseDialogParent(tvParent, chosenSubject[0],
                chosenParentId, chosenParentName));

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("新建知识点")
                .setView(content)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", null)
                .create();

        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String name = etName.getText().toString().trim();
                    if (name.isEmpty()) {
                        etName.setError("请输入知识点名称");
                        etName.requestFocus();
                        return;
                    }
                    if (database.findKnowledgePointId(chosenSubject[0], name) > 0) {
                        etName.setError("该学科下已有同名知识点");
                        etName.requestFocus();
                        return;
                    }

                    long id = database.addKnowledgePoint(name, chosenSubject[0],
                            chosenParentId[0]);
                    if (id <= 0) {
                        Toast.makeText(this, "保存失败，请重试", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    dialog.dismiss();
                    loadData();
                    Toast.makeText(this, chosenParentId[0] > 0
                            ? "已新建知识点，归入「" + chosenParentName[0] + "」"
                            : "已新建知识点", Toast.LENGTH_SHORT).show();
                }));

        dialog.show();
    }

    private void resetDialogParent(TextView tvParent, long[] chosenParentId,
                                   String[] chosenParentName) {
        chosenParentId[0] = 0L;
        chosenParentName[0] = "";
        tvParent.setText("不分组（顶级知识点）");
    }

    /** 弹出该学科下可选的父节点（只有顶级知识点能当父节点）。 */
    private void chooseDialogParent(TextView tvParent, String subject,
                                    long[] chosenParentId, String[] chosenParentName) {
        List<KnowledgePoint> candidates = database.getKnowledgePoints(
                subject, "", WrongQuestionDatabase.SORT_NAME);
        List<KnowledgePoint> options = new ArrayList<>();
        for (KnowledgePoint candidate : candidates) {
            if (!candidate.hasParent()) {
                options.add(candidate);
            }
        }
        List<String> labels = new ArrayList<>();
        labels.add("不分组（顶级知识点）");
        int checked = 0;
        for (int i = 0; i < options.size(); i++) {
            labels.add(options.get(i).name);
            if (options.get(i).id == chosenParentId[0]) {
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
                                KnowledgePoint option = options.get(which - 1);
                                chosenParentId[0] = option.id;
                                chosenParentName[0] = option.name;
                                tvParent.setText(option.name);
                            }
                            dialog.dismiss();
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    private void buildDialogSubjectChips(LinearLayout container, String[] chosenSubject) {
        buildDialogSubjectChips(container, chosenSubject, null);
    }

    private void buildDialogSubjectChips(LinearLayout container, String[] chosenSubject,
                                         Runnable onSubjectChanged) {
        container.removeAllViews();
        for (String subject : Subjects.ALL) {
            TextView chip = (TextView) getLayoutInflater()
                    .inflate(R.layout.item_filter_chip, container, false);
            chip.setText(subject);
            chip.setSelected(subject.equals(chosenSubject[0]));
            chip.setOnClickListener(v -> {
                chosenSubject[0] = subject;
                for (int i = 0; i < container.getChildCount(); i++) {
                    View child = container.getChildAt(i);
                    child.setSelected(subject.contentEquals(((TextView) child).getText()));
                }
                if (onSubjectChanged != null) {
                    onSubjectChanged.run();
                }
            });
            container.addView(chip);
        }
    }

    /** 重命名；如果同一学科下已有同名知识点，则询问是否合并。 */
    private void showRenameDialog(KnowledgePoint point) {
        View content = LayoutInflater.from(this)
                .inflate(R.layout.dialog_knowledge_edit, null, false);
        EditText etName = content.findViewById(R.id.et_kp_name);
        View subjectSection = content.findViewById(R.id.ll_kp_subject_section);
        TextView tvHint = content.findViewById(R.id.tv_kp_dialog_hint);

        subjectSection.setVisibility(View.GONE);
        tvHint.setText("重命名后，所有关联错题会同步显示新名称。");
        etName.setText(point.name);
        etName.setSelection(etName.length());

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("重命名知识点")
                .setView(content)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", null)
                .create();

        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String newName = etName.getText().toString().trim();
                    if (newName.isEmpty()) {
                        etName.setError("请输入知识点名称");
                        etName.requestFocus();
                        return;
                    }
                    if (newName.equals(point.name)) {
                        dialog.dismiss();
                        return;
                    }

                    long duplicate = database.findKnowledgePointId(point.subject, newName);
                    if (duplicate > 0 && duplicate != point.id) {
                        dialog.dismiss();
                        showMergeDialog(point, newName, duplicate);
                        return;
                    }

                    int result = database.renameKnowledgePoint(point.id, newName);
                    if (result == WrongQuestionDatabase.RENAME_OK) {
                        dialog.dismiss();
                        loadData();
                        Toast.makeText(this, "已重命名", Toast.LENGTH_SHORT).show();
                    } else {
                        etName.setError("保存失败，请重试");
                        etName.requestFocus();
                    }
                }));

        dialog.show();
    }

    private void showMergeDialog(KnowledgePoint point, String newName, long targetId) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("已存在同名知识点")
                .setMessage("「" + point.subject + "」下已经有「" + newName
                        + "」。是否把「" + point.name + "」的 "
                        + point.questionCount + " 道错题合并过去？")
                .setNegativeButton("取消", null)
                .setPositiveButton("合并", (dialog, which) -> {
                    if (database.mergeKnowledgePoints(point.id, targetId)) {
                        loadData();
                        Toast.makeText(this, "知识点已合并", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "合并失败，请重试", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void showDeleteDialog(KnowledgePoint point, boolean hasChildren) {
        String message = "将从图谱中删除「" + point.name + "」。";
        if (hasChildren) {
            message += "子知识点将移回未分组。";
        }
        if (point.questionCount > 0) {
            message += "关联的 " + point.questionCount
                    + " 道错题会保留，只有失去全部知识点的错题才会转为未归类。";
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("删除知识点？")
                .setMessage(message)
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    if (database.deleteKnowledgePoint(point.id)) {
                        loadData();
                        Toast.makeText(this,
                                "已删除「" + point.name + "」",
                                Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "删除失败，请重试", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    /** 知识点卡片列表：支持学科标题、父知识点分组标题、子知识点缩进卡片。 */
    private static class KnowledgePointAdapter
            extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        interface OnItemClickListener {
            void onItemClick(KnowledgePoint point);
        }

        interface OnMenuClickListener {
            void onMenuClick(View anchor, KnowledgePoint point);
        }

        interface OnGroupToggleListener {
            void onGroupToggle(KnowledgePoint parent);
        }

        interface OnGroupMenuClickListener {
            void onGroupMenuClick(View anchor, KnowledgePoint parent);
        }

        private final List<KnowledgeHierarchy.Row> rows = new ArrayList<>();
        private OnItemClickListener onItemClickListener;
        private OnMenuClickListener onMenuClickListener;
        private OnGroupToggleListener onGroupToggleListener;
        private OnGroupMenuClickListener onGroupMenuClickListener;

        void setOnItemClickListener(OnItemClickListener listener) {
            this.onItemClickListener = listener;
        }

        void setOnMenuClickListener(OnMenuClickListener listener) {
            this.onMenuClickListener = listener;
        }

        void setOnGroupToggleListener(OnGroupToggleListener listener) {
            this.onGroupToggleListener = listener;
        }

        void setOnGroupMenuClickListener(OnGroupMenuClickListener listener) {
            this.onGroupMenuClickListener = listener;
        }

        void setRows(List<KnowledgeHierarchy.Row> newRows) {
            rows.clear();
            rows.addAll(newRows);
            notifyDataSetChanged();
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).type;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == KnowledgeHierarchy.TYPE_SUBJECT_HEADER) {
                return new SubjectHeaderHolder(inflater.inflate(
                        R.layout.item_knowledge_subject_header, parent, false));
            }
            if (viewType == KnowledgeHierarchy.TYPE_GROUP_HEADER) {
                return new GroupHeaderHolder(inflater.inflate(
                        R.layout.item_knowledge_group_header, parent, false), this);
            }
            return new ViewHolder(inflater.inflate(
                    R.layout.item_knowledge_point, parent, false), this);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            KnowledgeHierarchy.Row row = rows.get(position);
            if (holder instanceof SubjectHeaderHolder) {
                ((SubjectHeaderHolder) holder).tvSubject.setText(row.subject);
            } else if (holder instanceof GroupHeaderHolder) {
                bindGroup((GroupHeaderHolder) holder, row);
            } else {
                bindPoint((ViewHolder) holder, row);
            }
        }

        private static void bindGroup(GroupHeaderHolder holder, KnowledgeHierarchy.Row row) {
            boolean ungrouped = row.isUngroupedHeader();
            holder.tvName.setText(ungrouped ? "未分组 · " + row.subject : row.parent.name);
            KnowledgeHierarchy.KpStats stats = row.stats;
            String statsText;
            if (ungrouped) {
                statsText = stats.questionCount + " 道错题 · 已掌握 "
                        + stats.masteredCount + " 道 · " + stats.progressPercent + "%";
            } else {
                statsText = row.children.size() + " 个子知识点 · " + stats.questionCount
                        + " 道错题 · 已掌握 " + stats.masteredCount + " 道 · "
                        + stats.progressPercent + "%";
            }
            holder.tvStats.setText(statsText);
            int color = ContextCompat.getColor(holder.itemView.getContext(),
                    stats.statusColorRes());
            holder.tvStatus.setText(stats.statusLabel());
            holder.tvStatus.setTextColor(color);
            holder.tvStatus.setBackgroundResource(stats.statusPillRes());
            holder.btnMore.setVisibility(ungrouped ? View.GONE : View.VISIBLE);
        }

        private static void bindPoint(ViewHolder holder, KnowledgeHierarchy.Row row) {
            KnowledgePoint point = row.point;
            int percent = point.progressPercent();
            int statusColor = ContextCompat.getColor(
                    holder.itemView.getContext(), point.statusColorRes());

            holder.tvBadge.setText(point.badgeLetter());
            holder.tvBadge.setBackgroundResource(point.gradientRes());
            holder.tvName.setText(point.name);
            holder.tvSubject.setText(point.subject);
            holder.tvCount.setText(point.questionCount == 0
                    ? "还没有关联错题"
                    : point.questionCount + " 道错题 · 已掌握 "
                    + point.masteredCount + " 道");
            holder.progress.setProgressCompat(percent, false);
            holder.progress.setIndicatorColor(statusColor);
            holder.tvPercent.setText(percent + "%");
            holder.tvPercent.setTextColor(statusColor);
            holder.tvStatus.setText(point.statusLabel());
            holder.tvStatus.setTextColor(statusColor);
            holder.tvStatus.setBackgroundResource(point.statusPillRes());

            // 有父节点的卡片缩进一级，和分组标题形成层级
            ViewGroup.MarginLayoutParams params =
                    (ViewGroup.MarginLayoutParams) holder.itemView.getLayoutParams();
            int indent = point.hasParent() ? dp(holder.itemView, 16) : 0;
            if (params.getMarginStart() != indent) {
                params.setMarginStart(indent);
                holder.itemView.setLayoutParams(params);
            }
        }

        private static int dp(View view, int value) {
            return Math.round(value * view.getResources().getDisplayMetrics().density);
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        static class SubjectHeaderHolder extends RecyclerView.ViewHolder {
            final TextView tvSubject;

            SubjectHeaderHolder(@NonNull View itemView) {
                super(itemView);
                tvSubject = itemView.findViewById(R.id.tv_graph_subject_header);
            }
        }

        static class GroupHeaderHolder extends RecyclerView.ViewHolder {
            final TextView tvName;
            final TextView tvStats;
            final TextView tvStatus;
            final ImageButton btnMore;

            GroupHeaderHolder(@NonNull View itemView, @NonNull KnowledgePointAdapter adapter) {
                super(itemView);
                tvName = itemView.findViewById(R.id.tv_group_name);
                tvStats = itemView.findViewById(R.id.tv_group_stats);
                tvStatus = itemView.findViewById(R.id.tv_group_status);
                btnMore = itemView.findViewById(R.id.btn_group_more);

                itemView.setOnClickListener(v -> {
                    int position = getBindingAdapterPosition();
                    if (position != RecyclerView.NO_POSITION
                            && adapter.onGroupToggleListener != null) {
                        KnowledgeHierarchy.Row row = adapter.rows.get(position);
                        if (row.parent != null) {
                            adapter.onGroupToggleListener.onGroupToggle(row.parent);
                        }
                    }
                });
                btnMore.setOnClickListener(v -> {
                    int position = getBindingAdapterPosition();
                    if (position != RecyclerView.NO_POSITION
                            && adapter.onGroupMenuClickListener != null) {
                        KnowledgeHierarchy.Row row = adapter.rows.get(position);
                        if (row.parent != null) {
                            adapter.onGroupMenuClickListener.onGroupMenuClick(v, row.parent);
                        }
                    }
                });
            }
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            final TextView tvBadge;
            final TextView tvName;
            final TextView tvSubject;
            final TextView tvCount;
            final TextView tvPercent;
            final TextView tvStatus;
            final LinearProgressIndicator progress;
            final ImageButton btnMore;

            ViewHolder(@NonNull View itemView, @NonNull KnowledgePointAdapter adapter) {
                super(itemView);
                tvBadge = itemView.findViewById(R.id.tv_kp_badge);
                tvName = itemView.findViewById(R.id.tv_kp_name);
                tvSubject = itemView.findViewById(R.id.tv_kp_subject);
                tvCount = itemView.findViewById(R.id.tv_kp_count);
                tvPercent = itemView.findViewById(R.id.tv_kp_percent);
                tvStatus = itemView.findViewById(R.id.tv_kp_status);
                progress = itemView.findViewById(R.id.progress_kp);
                btnMore = itemView.findViewById(R.id.btn_kp_more);

                itemView.setOnClickListener(v -> {
                    int position = getBindingAdapterPosition();
                    if (position != RecyclerView.NO_POSITION
                            && adapter.onItemClickListener != null) {
                        adapter.onItemClickListener.onItemClick(
                                adapter.rows.get(position).point);
                    }
                });

                btnMore.setOnClickListener(v -> {
                    int position = getBindingAdapterPosition();
                    if (position != RecyclerView.NO_POSITION
                            && adapter.onMenuClickListener != null) {
                        adapter.onMenuClickListener.onMenuClick(v,
                                adapter.rows.get(position).point);
                    }
                });
            }
        }
    }
}
