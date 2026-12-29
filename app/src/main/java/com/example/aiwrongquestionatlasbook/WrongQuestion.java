package com.example.aiwrongquestionatlasbook;

/**
 * 一道错题的数据模型，对应数据库表 wrong_questions 的一行。
 *
 * <p>“复习状态”由四档掌握程度表示，并用于计算错题本的综合巩固进度：
 * 完全掌握 100%、略有不懂 70%、基本不懂 30%、完全不懂 0%，
 * 未标记的题目按 0% 计入。</p>
 */
public class WrongQuestion {

    /** 尚未标记掌握程度。 */
    public static final int MASTERY_UNASSESSED = -1;
    /** 完全不懂。 */
    public static final int MASTERY_NONE = 0;
    /** 基本不懂。 */
    public static final int MASTERY_BASIC = 1;
    /** 略有不懂。 */
    public static final int MASTERY_PARTIAL = 2;
    /** 完全掌握。 */
    public static final int MASTERY_FULL = 3;

    /** 未经 AI 处理：旧题或纯手动录入。 */
    public static final int AI_NONE = 0;
    /** AI 结果已由用户确认保存。 */
    public static final int AI_DONE = 1;
    /** AI 失败，用户手动保存。 */
    public static final int AI_FAILED_MANUAL = 2;

    /** 数据库主键，新建时为 0，插入后由数据库赋值。 */
    public long id;
    public final String subject;
    public final String content;
    /** 知识点名称，可为空字符串；由数据库查询时通过 JOIN 得到。 */
    public final String knowledgePoint;
    /** 关联的知识点主键；0 表示未归类。 */
    public long knowledgePointId;
    /** 录入时间（毫秒时间戳）。 */
    public final long createdAt;

    /** 掌握程度，取值为 MASTERY_* 常量。 */
    public int mastery;
    /** 最近一次标记掌握程度的时间；未标记时为 0。 */
    public long masteryUpdatedAt;

    /** 原图相对路径；没有图片时为空字符串。 */
    public String imagePath;
    /** 图片中学生的错误答案。 */
    public String wrongAnswer;
    /** 正确答案。 */
    public String correctAnswer;
    /** 解析。 */
    public String explanation;
    /** AI/OCR 识别出的原始文字，便于重新识别/对照。 */
    public String ocrText;
    /** AI 处理状态，取值为 AI_* 常量。 */
    public int aiStatus;
    /** 使用的模型名称。 */
    public String aiModel;
    /** AI 整体置信度（0~1）。 */
    public float aiConfidence;

    /** 用于新建错题：默认尚未评估，知识点 id 由数据库在保存时解析。 */
    public WrongQuestion(String subject, String content, String knowledgePoint) {
        this(0L, subject, content, 0L, knowledgePoint, System.currentTimeMillis(),
                MASTERY_UNASSESSED, 0L, "", "", "", "", "", AI_NONE, "", 0f);
    }

    /** 兼容旧调用：没有图片和 AI 字段。 */
    public WrongQuestion(long id, String subject, String content, long knowledgePointId,
                         String knowledgePoint, long createdAt, int mastery,
                         long masteryUpdatedAt) {
        this(id, subject, content, knowledgePointId, knowledgePoint, createdAt,
                mastery, masteryUpdatedAt, "", "", "", "", "", AI_NONE, "", 0f);
    }

    /** 用于从数据库还原（知识点名称来自 knowledge_points 的 JOIN）。 */
    public WrongQuestion(long id, String subject, String content, long knowledgePointId,
                         String knowledgePoint, long createdAt, int mastery,
                         long masteryUpdatedAt, String imagePath,
                         String wrongAnswer, String correctAnswer, String explanation,
                         String ocrText, int aiStatus, String aiModel,
                         float aiConfidence) {
        this.id = id;
        this.subject = subject;
        this.content = content;
        this.knowledgePointId = knowledgePointId;
        this.knowledgePoint = knowledgePoint;
        this.createdAt = createdAt;
        this.mastery = mastery;
        this.masteryUpdatedAt = masteryUpdatedAt;
        this.imagePath = imagePath == null ? "" : imagePath;
        this.wrongAnswer = wrongAnswer == null ? "" : wrongAnswer;
        this.correctAnswer = correctAnswer == null ? "" : correctAnswer;
        this.explanation = explanation == null ? "" : explanation;
        this.ocrText = ocrText == null ? "" : ocrText;
        this.aiStatus = aiStatus;
        this.aiModel = aiModel == null ? "" : aiModel;
        this.aiConfidence = aiConfidence;
    }

    public boolean hasImage() {
        return imagePath != null && !imagePath.trim().isEmpty();
    }

    public boolean hasAnswers() {
        return (wrongAnswer != null && !wrongAnswer.trim().isEmpty())
                || (correctAnswer != null && !correctAnswer.trim().isEmpty())
                || (explanation != null && !explanation.trim().isEmpty());
    }

    public boolean hasKnowledgePoint() {
        return knowledgePoint != null && !knowledgePoint.trim().isEmpty();
    }

    /** 是否已经标记过掌握程度。 */
    public boolean isAssessed() {
        return mastery >= MASTERY_NONE;
    }

    /** 是否已经完全掌握。 */
    public boolean isFullyMastered() {
        return mastery == MASTERY_FULL;
    }

    /** 四档状态 / 未评估对应的中文名称。 */
    public static String masteryLabel(int mastery) {
        switch (mastery) {
            case MASTERY_FULL:
                return "完全掌握";
            case MASTERY_PARTIAL:
                return "略有不懂";
            case MASTERY_BASIC:
                return "基本不懂";
            case MASTERY_NONE:
                return "完全不懂";
            case MASTERY_UNASSESSED:
            default:
                return "待评估";
        }
    }

    /** 该状态在综合巩固进度中的权重（0~100）。 */
    public static int masteryScore(int mastery) {
        switch (mastery) {
            case MASTERY_FULL:
                return 100;
            case MASTERY_PARTIAL:
                return 70;
            case MASTERY_BASIC:
                return 30;
            case MASTERY_NONE:
            case MASTERY_UNASSESSED:
            default:
                return 0;
        }
    }

    /** 状态文字颜色。 */
    public static int masteryColorRes(int mastery) {
        switch (mastery) {
            case MASTERY_FULL:
                return R.color.green;
            case MASTERY_PARTIAL:
                return R.color.primary;
            case MASTERY_BASIC:
                return R.color.orange;
            case MASTERY_NONE:
                return R.color.red;
            case MASTERY_UNASSESSED:
            default:
                return R.color.text_secondary;
        }
    }

    /** 状态胶囊背景。 */
    public static int masteryPillRes(int mastery) {
        switch (mastery) {
            case MASTERY_FULL:
                return R.drawable.bg_pill_green;
            case MASTERY_PARTIAL:
                return R.drawable.bg_pill_blue;
            case MASTERY_BASIC:
                return R.drawable.bg_pill_orange;
            case MASTERY_NONE:
                return R.drawable.bg_pill_red;
            case MASTERY_UNASSESSED:
            default:
                return R.drawable.bg_pill_gray;
        }
    }

    /** 不同学科使用不同的圆角渐变图标，保持 iOS 系统色的辨识度。 */
    public static int subjectGradientRes(String subject) {
        switch (subject) {
            case "数学":
                return R.drawable.bg_gradient_orange;
            case "物理":
                return R.drawable.bg_gradient_blue;
            case "英语":
                return R.drawable.bg_gradient_purple;
            case "语文":
                return R.drawable.bg_gradient_pink;
            case "化学":
                return R.drawable.bg_gradient_teal;
            case "生物":
                return R.drawable.bg_gradient_green;
            default:
                return R.drawable.bg_gradient_green;
        }
    }
}
