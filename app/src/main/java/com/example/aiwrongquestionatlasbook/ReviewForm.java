package com.example.aiwrongquestionatlasbook;

import java.util.ArrayList;
import java.util.List;

/**
 * 确认页最终提交给数据库的表单。
 *
 * <p>数据库事务会同时写入错题、知识点关联和 AI 元数据，然后删除草稿。</p>
 */
public class ReviewForm {

    public String subject = "";
    public String content = "";
    public String wrongAnswer = "";
    public String correctAnswer = "";
    public String explanation = "";
    public String ocrText = "";
    public int aiStatus = WrongQuestion.AI_NONE;
    public String aiModel = "";
    public float aiConfidence = 0f;
    public List<KnowledgePointLink> knowledgePoints = new ArrayList<>();

    public boolean isValid() {
        return content != null && !content.trim().isEmpty()
                && subject != null && !subject.trim().isEmpty();
    }
}