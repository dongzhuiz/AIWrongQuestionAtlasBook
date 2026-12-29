package com.example.aiwrongquestionatlasbook;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * 拍照错题的两步 AI 接口。
 *
 * <p>当前实现为 {@link HttpQuestionAnalyzer}（本地代理 + 通义千问）。
 * UI 只依赖这个接口，方便替换模型。</p>
 */
public interface QuestionAnalyzer {

    /** 第一步：识别图片中的题目、答案、解析。 */
    AiModels.TranscribeResult transcribe(File image, String subjectHint) throws AiException;

    /** 第二步：根据确认后的文字和该学科已有知识点做归类（不带已有层级）。 */
    default AiModels.ClassifyResult classify(String subject,
                                             String questionText,
                                             String wrongAnswer,
                                             String correctAnswer,
                                             String explanation,
                                             List<String> existingKnowledgePoints) throws AiException {
        return classify(subject, questionText, wrongAnswer, correctAnswer, explanation,
                existingKnowledgePoints, null);
    }

    /**
     * 第二步：带已有知识点层级（名称 → 父节点名称，顶级节点为空字符串或不在表中）。
     * AI 返回的 parent 只是建议，需要用户在确认页确认后才会写入 parent_id。
     */
    AiModels.ClassifyResult classify(String subject,
                                     String questionText,
                                     String wrongAnswer,
                                     String correctAnswer,
                                     String explanation,
                                     List<String> existingKnowledgePoints,
                                     Map<String, String> existingParents) throws AiException;
}
