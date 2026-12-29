package com.example.aiwrongquestionatlasbook;

import java.util.ArrayList;
import java.util.List;

/**
 * 拍照录入过程中的草稿，对应 {@code question_drafts} 表。
 *
 * <p>拍照后立即保存一条草稿，后续的识别文字、归类、用户修改都写回草稿；
 * 用户点“保存”时才把草稿转成正式的 {@link WrongQuestion}。</p>
 */
public class QuestionDraft {

    /** 已拍照，等待识别。 */
    public static final int STATUS_CAPTURED = 0;
    /** 正在识别文字。 */
    public static final int STATUS_TRANSCRIBING = 1;
    /** 文字已识别，等待用户确认。 */
    public static final int STATUS_TRANSCRIBED = 2;
    /** 正在归类。 */
    public static final int STATUS_CLASSIFYING = 3;
    /** 已给出知识点建议，等待用户确认。 */
    public static final int STATUS_SUGGESTED = 4;
    /** 识别/归类失败，可重试。 */
    public static final int STATUS_FAILED = 5;

    /** 与草稿同一行保存，旧版草稿默认从文字确认开始。 */
    public static class ReviewState {
        public boolean stepTwo;
        public boolean userChangedSubject;
        public boolean usedAi;
        public boolean aiFailed;
        public String rawOcrText = "";
        public String lastModel = "";
        public float lastConfidence;
        public List<KnowledgePointLink> selected = new ArrayList<>();
        public List<AiModels.KpSuggestion> suggestions = new ArrayList<>();
    }

    public ReviewState review = new ReviewState();
    public long id;
    /** 相对路径，如 question_images/q_1730000000000.jpg。 */
    public String imagePath;
    public String subject;
    public String questionText;
    public String wrongAnswer;
    public String correctAnswer;
    public String explanation;
    public int status;
    /** 最近一次失败的错误信息；成功时为空。 */
    public String aiError;
    public long createdAt;
    public long updatedAt;

    /** 新建草稿：拍照/选图后立即创建。 */
    public QuestionDraft(String imagePath, String subject) {
        this(0L, imagePath, subject, "", "", "", "",
                STATUS_CAPTURED, "", System.currentTimeMillis(),
                System.currentTimeMillis());
    }

    /** 从数据库还原。 */
    public QuestionDraft(long id, String imagePath, String subject,
                         String questionText, String wrongAnswer,
                         String correctAnswer, String explanation,
                         int status, String aiError,
                         long createdAt, long updatedAt) {
        this.id = id;
        this.imagePath = imagePath;
        this.subject = subject;
        this.questionText = questionText;
        this.wrongAnswer = wrongAnswer;
        this.correctAnswer = correctAnswer;
        this.explanation = explanation;
        this.status = status;
        this.aiError = aiError;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public boolean hasImage() {
        return imagePath != null && !imagePath.trim().isEmpty();
    }

    public boolean isFailed() {
        return status == STATUS_FAILED;
    }
}