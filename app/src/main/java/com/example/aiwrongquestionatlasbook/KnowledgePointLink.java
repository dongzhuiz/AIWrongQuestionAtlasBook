package com.example.aiwrongquestionatlasbook;

/**
 * 错题与知识点之间的一条关联，对应 {@code question_knowledge} 表的一行。
 *
 * <p>保存时主要使用 {@code knowledgePointId}；展示时带上名称和学科，
 * 避免再次查询知识点表。</p>
 */
public class KnowledgePointLink {

    /** 用户手动选择/确认。 */
    public static final int SOURCE_USER = 0;
    /** AI 建议后由用户确认。 */
    public static final int SOURCE_AI = 1;

    public final long knowledgePointId;
    public final String name;
    public final String subject;
    public final boolean primary;
    public final int source;
    public final float confidence;
    /** 父知识点主键；0 表示顶级节点。 */
    public final long parentId;
    /** 父知识点名称，仅用于界面展示；没有父节点时为空字符串。 */
    public final String parentName;

    /** 保存时使用：只需要知识点主键。 */
    public KnowledgePointLink(long knowledgePointId, boolean primary,
                              int source, float confidence) {
        this(knowledgePointId, "", "", primary, source, confidence, 0L, "");
    }

    /** 展示/选择时使用：带上名称和学科。 */
    public KnowledgePointLink(long knowledgePointId, String name, String subject,
                              boolean primary, int source, float confidence) {
        this(knowledgePointId, name, subject, primary, source, confidence, 0L, "");
    }

    /** 完整构造：额外带上父知识点信息。 */
    public KnowledgePointLink(long knowledgePointId, String name, String subject,
                              boolean primary, int source, float confidence,
                              long parentId, String parentName) {
        this.knowledgePointId = knowledgePointId;
        this.name = name == null ? "" : name;
        this.subject = subject == null ? "" : subject;
        this.primary = primary;
        this.source = source;
        this.confidence = confidence;
        this.parentId = parentId;
        this.parentName = parentName == null ? "" : parentName;
    }

    /** 带父节点信息的新链接（沿用当前链接的主键、名称、来源与置信度）。 */
    public KnowledgePointLink withParent(long newParentId, String newParentName) {
        return new KnowledgePointLink(knowledgePointId, name, subject, primary,
                source, confidence, newParentId, newParentName);
    }
}