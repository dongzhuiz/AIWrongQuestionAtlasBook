package com.example.aiwrongquestionatlasbook;

import java.util.ArrayList;
import java.util.List;

/** AI 两步接口的返回模型。 */
public final class AiModels {

    private AiModels() {
    }

    /** 第一步：图片 → 可编辑的文字。 */
    public static class TranscribeResult {
        public String subject = "";
        public String questionText = "";
        public String wrongAnswer = "";
        public String correctAnswer = "";
        public String explanation = "";
        public boolean needsRetake;
        public float confidence;
        public String notes = "";
        public String model = "";
    }

    /** 单个知识点建议。 */
    public static class KpSuggestion {
        public String name = "";
        public String parent = "";
        public boolean isNew;
        public float confidence;
        public String reason = "";
    }

    /** 第二步：文字 + 已有知识点 → 1~3 个建议。 */
    public static class ClassifyResult {
        public final List<KpSuggestion> knowledgePoints = new ArrayList<>();
        public String difficulty = "";
        public String model = "";
    }
}