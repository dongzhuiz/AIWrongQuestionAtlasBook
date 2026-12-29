package com.example.aiwrongquestionatlasbook;

/**
 * 知识图谱中的一个知识点节点。
 *
 * <p>字段对应 knowledge_points 表的一行；{@code questionCount}、
 * {@code masteredCount} 和 {@code scoreSum} 是对关联错题做 JOIN + GROUP BY
 * 聚合后得到的结果，不单独存表，避免统计值与错题数据不一致。</p>
 */
public class KnowledgePoint {

    /** 数据库主键。 */
    public final long id;
    /** 知识点名称。 */
    public final String name;
    /** 所属学科。 */
    public final String subject;
    /** 创建时间（毫秒时间戳）。 */
    public final long createdAt;
    /** 最近一次录题或标记掌握程度的时间。 */
    public final long updatedAt;
    /** 父知识点主键；0 表示顶级节点。 */
    public final long parentId;
    /** 知识点说明，可为空。 */
    public final String description;

    /** 关联错题数量。 */
    public final int questionCount;
    /** 已完全掌握的错题数量。 */
    public final int masteredCount;
    /** 掌握程度加权总分，用于计算进度；权重与 WrongQuestion.masteryScore 一致。 */
    private final int scoreSum;

    /** 兼容旧调用：没有层级和说明。 */
    public KnowledgePoint(long id, String name, String subject,
                          long createdAt, long updatedAt,
                          int questionCount, int masteredCount, int scoreSum) {
        this(id, name, subject, 0L, "", createdAt, updatedAt,
                questionCount, masteredCount, scoreSum);
    }

    public KnowledgePoint(long id, String name, String subject,
                          long parentId, String description,
                          long createdAt, long updatedAt,
                          int questionCount, int masteredCount, int scoreSum) {
        this.id = id;
        this.name = name;
        this.subject = subject;
        this.parentId = parentId;
        this.description = description == null ? "" : description;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.questionCount = questionCount;
        this.masteredCount = masteredCount;
        this.scoreSum = scoreSum;
    }

    public boolean hasParent() {
        return parentId > 0;
    }

    /** 掌握程度加权总分（聚合子知识点时使用）。 */
    public int scoreSum() {
        return scoreSum;
    }

    public boolean isEmpty() {
        return questionCount == 0;
    }

    /** 该知识点下错题的综合掌握进度（0~100）。 */
    public int progressPercent() {
        return questionCount == 0 ? 0 : Math.round(scoreSum / (float) questionCount);
    }

    /** 图谱卡片上的状态文案。 */
    public String statusLabel() {
        if (questionCount == 0) {
            return "暂无错题";
        }
        int progress = progressPercent();
        if (progress >= 80) {
            return "基本掌握";
        }
        if (progress >= 40) {
            return "继续巩固";
        }
        return "重点复习";
    }

    public int statusColorRes() {
        if (questionCount == 0) {
            return R.color.text_secondary;
        }
        int progress = progressPercent();
        if (progress >= 80) {
            return R.color.green;
        }
        if (progress >= 40) {
            return R.color.orange;
        }
        return R.color.red;
    }

    public int statusPillRes() {
        if (questionCount == 0) {
            return R.drawable.bg_pill_gray;
        }
        int progress = progressPercent();
        if (progress >= 80) {
            return R.drawable.bg_pill_green;
        }
        if (progress >= 40) {
            return R.drawable.bg_pill_orange;
        }
        return R.drawable.bg_pill_red;
    }

    /** 学科徽标的渐变背景。 */
    public int gradientRes() {
        return WrongQuestion.subjectGradientRes(subject);
    }

    /** 学科首字，作为徽标文字。 */
    public String badgeLetter() {
        return subject == null || subject.isEmpty() ? "?" : subject.substring(0, 1);
    }
}