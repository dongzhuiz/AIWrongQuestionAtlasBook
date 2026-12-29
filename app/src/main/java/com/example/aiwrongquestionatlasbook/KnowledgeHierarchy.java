package com.example.aiwrongquestionatlasbook;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 把扁平的知识点列表整理成“学科 → 父知识点 → 子知识点”两层分组。
 *
 * <p>纯 Java，不依赖 Android 与数据库，便于单元测试。规则：</p>
 * <ul>
 *   <li>{@code parent_id} 指向同一次查询结果中存在的节点时，该节点作为父节点，其余为子节点；</li>
 *   <li>没有父节点的顶级知识点归入“未分组”；</li>
 *   <li>某学科只有未分组节点时不显示“未分组”标题，直接平铺卡片；</li>
 *   <li>搜索词命中父节点时展示其全部子节点，命中子节点时只展示命中的子节点；</li>
 *   <li>分组统计按去重后的错题聚合（同一道题同时挂父、子只算一次）。</li>
 * </ul>
 */
public final class KnowledgeHierarchy {

    /** 学科标题行（“全部”视图下多个学科时出现）。 */
    public static final int TYPE_SUBJECT_HEADER = 0;
    /** 分组标题行：父知识点，或“未分组”（parent == null）。 */
    public static final int TYPE_GROUP_HEADER = 1;
    /** 知识点卡片行。 */
    public static final int TYPE_ITEM = 2;

    /** 由调用方提供一组知识点的去重错题统计（生产环境走数据库聚合）。 */
    public interface StatsProvider {
        @NonNull
        KpStats stats(@NonNull List<Long> ids);
    }

    /** 分组级统计快照。 */
    public static final class KpStats {
        public final int questionCount;
        public final int masteredCount;
        public final int progressPercent;

        public KpStats(int questionCount, int masteredCount, int progressPercent) {
            this.questionCount = questionCount;
            this.masteredCount = masteredCount;
            this.progressPercent = progressPercent;
        }

        /** 从原始聚合值（数量、已掌握数、加权总分）构造。 */
        public static KpStats fromAggregate(int questionCount, int masteredCount, int scoreSum) {
            int percent = questionCount == 0
                    ? 0 : Math.round(scoreSum / (float) questionCount);
            return new KpStats(questionCount, masteredCount, percent);
        }

        /** 直接把一个知识点节点的统计转成 KpStats。 */
        public static KpStats of(KnowledgePoint point) {
            return new KpStats(point.questionCount, point.masteredCount,
                    point.progressPercent());
        }

        public boolean isEmpty() {
            return questionCount == 0;
        }

        /** 与 {@link KnowledgePoint#statusLabel()} 保持一致的分档。 */
        public String statusLabel() {
            if (questionCount == 0) {
                return "暂无错题";
            }
            if (progressPercent >= 80) {
                return "基本掌握";
            }
            if (progressPercent >= 40) {
                return "继续巩固";
            }
            return "重点复习";
        }

        public int statusColorRes() {
            if (questionCount == 0) {
                return R.color.text_secondary;
            }
            if (progressPercent >= 80) {
                return R.color.green;
            }
            if (progressPercent >= 40) {
                return R.color.orange;
            }
            return R.color.red;
        }

        public int statusPillRes() {
            if (questionCount == 0) {
                return R.drawable.bg_pill_gray;
            }
            if (progressPercent >= 80) {
                return R.drawable.bg_pill_green;
            }
            if (progressPercent >= 40) {
                return R.drawable.bg_pill_orange;
            }
            return R.drawable.bg_pill_red;
        }
    }

    /** 列表中的一行。 */
    public static final class Row {
        public final int type;
        public final String subject;
        /** TYPE_GROUP_HEADER：父知识点；null 表示“未分组”。其他类型为 null。 */
        public final KnowledgePoint parent;
        /** TYPE_ITEM：当前知识点。其他类型为 null。 */
        public final KnowledgePoint point;
        /** TYPE_GROUP_HEADER：该分组下展示的子节点；其他类型为空列表。 */
        public final List<KnowledgePoint> children;
        /** 标题行的统计；ITEM 行为 null。 */
        public final KpStats stats;
        /** TYPE_SUBJECT_HEADER：该学科知识点数量。 */
        public final int subjectPointCount;

        private Row(int type, String subject, KnowledgePoint parent,
                    KnowledgePoint point, List<KnowledgePoint> children,
                    KpStats stats, int subjectPointCount) {
            this.type = type;
            this.subject = subject;
            this.parent = parent;
            this.point = point;
            this.children = children;
            this.stats = stats;
            this.subjectPointCount = subjectPointCount;
        }

        public boolean isUngroupedHeader() {
            return type == TYPE_GROUP_HEADER && parent == null;
        }
    }

    private static final class Group {
        final KnowledgePoint parent;
        final List<KnowledgePoint> children;
        final KpStats stats;
        final long recentAt;

        Group(KnowledgePoint parent, List<KnowledgePoint> children, KpStats stats) {
            this.parent = parent;
            this.children = children;
            this.stats = stats;
            long recent = parent.updatedAt;
            for (KnowledgePoint child : children) {
                recent = Math.max(recent, child.updatedAt);
            }
            this.recentAt = recent;
        }
    }

    private KnowledgeHierarchy() {
    }

    /**
     * @param all            指定学科（或全部学科）、按 sortMode 排好序的全部知识点
     * @param keyword        搜索词，空字符串表示不过滤
     * @param sortMode       {@link WrongQuestionDatabase} 的 SORT_* 常量
     * @param groupBySubject 是否输出学科标题行（“全部”且涉及多个学科时为 true）
     * @param provider       分组统计
     */
    @NonNull
    public static List<Row> build(@NonNull List<KnowledgePoint> all,
                                  @NonNull String keyword,
                                  int sortMode,
                                  boolean groupBySubject,
                                  @NonNull StatsProvider provider) {
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        Map<Long, KnowledgePoint> byId = new LinkedHashMap<>();
        for (KnowledgePoint p : all) {
            byId.put(p.id, p);
        }

        Map<Long, List<KnowledgePoint>> childrenOf = new LinkedHashMap<>();
        for (KnowledgePoint p : all) {
            if (p.parentId > 0 && byId.containsKey(p.parentId) && p.parentId != p.id) {
                List<KnowledgePoint> list = childrenOf.get(p.parentId);
                if (list == null) {
                    list = new ArrayList<>();
                    childrenOf.put(p.parentId, list);
                }
                list.add(p);
            }
        }

        Map<String, List<Group>> groupsBySubject = new LinkedHashMap<>();
        Map<String, List<KnowledgePoint>> ungroupedBySubject = new LinkedHashMap<>();

        for (KnowledgePoint p : all) {
            if (childrenOf.containsKey(p.id)) {
                continue; // 有子节点的节点只作为分组标题出现
            }
            boolean isChild = p.parentId > 0 && byId.containsKey(p.parentId) && p.parentId != p.id;
            if (isChild) {
                continue; // 子节点跟随父分组处理
            }
            if (kw.isEmpty() || matches(p.name, kw)) {
                List<KnowledgePoint> list = ungroupedBySubject.get(p.subject);
                if (list == null) {
                    list = new ArrayList<>();
                    ungroupedBySubject.put(p.subject, list);
                }
                list.add(p);
            }
        }

        for (KnowledgePoint parent : all) {
            List<KnowledgePoint> kids = childrenOf.get(parent.id);
            if (kids == null || kids.isEmpty()) {
                continue;
            }
            // 防御脏数据：父节点自己还挂在别的节点下时不作为分组标题，避免出现三层
            if (parent.parentId > 0 && byId.containsKey(parent.parentId)
                    && parent.parentId != parent.id) {
                continue;
            }
            boolean parentMatches = kw.isEmpty() || matches(parent.name, kw);
            List<KnowledgePoint> shown = new ArrayList<>();
            for (KnowledgePoint kid : kids) {
                if (parentMatches || matches(kid.name, kw)) {
                    shown.add(kid);
                }
            }
            if (!parentMatches && shown.isEmpty()) {
                continue;
            }
            List<Long> ids = new ArrayList<>();
            ids.add(parent.id);
            for (KnowledgePoint kid : kids) {
                ids.add(kid.id);
            }
            Group group = new Group(parent, shown, provider.stats(ids));
            List<Group> groups = groupsBySubject.get(parent.subject);
            if (groups == null) {
                groups = new ArrayList<>();
                groupsBySubject.put(parent.subject, groups);
            }
            groups.add(group);
        }

        Set<String> subjects = new LinkedHashSet<>();
        for (String subject : Subjects.ALL) {
            if (groupsBySubject.containsKey(subject) || ungroupedBySubject.containsKey(subject)) {
                subjects.add(subject);
            }
        }
        for (String subject : groupsBySubject.keySet()) {
            subjects.add(subject);
        }
        for (String subject : ungroupedBySubject.keySet()) {
            subjects.add(subject);
        }

        List<Row> rows = new ArrayList<>();
        for (String subject : subjects) {
            List<Group> groups = groupsBySubject.get(subject);
            if (groups == null) {
                groups = new ArrayList<>();
            }
            List<KnowledgePoint> ungrouped = ungroupedBySubject.get(subject);
            if (ungrouped == null) {
                ungrouped = new ArrayList<>();
            }
            if (groups.isEmpty() && ungrouped.isEmpty()) {
                continue;
            }
            int pointCount = ungrouped.size();
            for (Group group : groups) {
                pointCount += 1 + group.children.size();
            }

            if (groupBySubject) {
                rows.add(new Row(TYPE_SUBJECT_HEADER, subject, null, null,
                        Collections.<KnowledgePoint>emptyList(), null, pointCount));
            }

            Collections.sort(groups, groupComparator(sortMode));
            for (Group group : groups) {
                rows.add(new Row(TYPE_GROUP_HEADER, subject, group.parent, null,
                        group.children, group.stats, 0));
                for (KnowledgePoint kid : group.children) {
                    rows.add(new Row(TYPE_ITEM, subject, null, kid,
                            Collections.<KnowledgePoint>emptyList(), null, 0));
                }
            }

            if (!ungrouped.isEmpty()) {
                if (!groups.isEmpty()) {
                    List<Long> ids = new ArrayList<>();
                    for (KnowledgePoint p : ungrouped) {
                        ids.add(p.id);
                    }
                    rows.add(new Row(TYPE_GROUP_HEADER, subject, null, null,
                            Collections.<KnowledgePoint>emptyList(),
                            provider.stats(ids), 0));
                }
                for (KnowledgePoint p : ungrouped) {
                    rows.add(new Row(TYPE_ITEM, subject, null, p,
                            Collections.<KnowledgePoint>emptyList(), null, 0));
                }
            }
        }
        return rows;
    }

    private static boolean matches(String name, String lowerKeyword) {
        return name != null && name.toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }

    private static Comparator<Group> groupComparator(final int sortMode) {
        return new Comparator<Group>() {
            @Override
            public int compare(Group a, Group b) {
                int result;
                switch (sortMode) {
                    case WrongQuestionDatabase.SORT_MOST_QUESTIONS:
                        result = Integer.compare(b.stats.questionCount, a.stats.questionCount);
                        if (result != 0) {
                            return result;
                        }
                        result = Integer.compare(a.stats.progressPercent, b.stats.progressPercent);
                        return result != 0 ? result : a.parent.name.compareTo(b.parent.name);
                    case WrongQuestionDatabase.SORT_RECENT:
                        result = Long.compare(b.recentAt, a.recentAt);
                        return result != 0 ? result : a.parent.name.compareTo(b.parent.name);
                    case WrongQuestionDatabase.SORT_NAME:
                        return a.parent.name.compareTo(b.parent.name);
                    case WrongQuestionDatabase.SORT_WEAKEST:
                    default:
                        if (a.stats.isEmpty() && !b.stats.isEmpty()) {
                            return 1;
                        }
                        if (b.stats.isEmpty() && !a.stats.isEmpty()) {
                            return -1;
                        }
                        result = Integer.compare(a.stats.progressPercent, b.stats.progressPercent);
                        if (result != 0) {
                            return result;
                        }
                        result = Integer.compare(b.stats.questionCount, a.stats.questionCount);
                        return result != 0 ? result : a.parent.name.compareTo(b.parent.name);
                }
            }
        };
    }
}
