package com.example.aiwrongquestionatlasbook;

import android.content.Context;

/**
 * 选择当前使用的识别器。
 *
 * <p>配置了 AI 代理地址（debug 读取 local.properties 的 AI_BASE_URL，默认指向模拟器
 * 宿主的 10.0.2.2:8000；release 读取 AI_RELEASE_BASE_URL，默认空）时使用
 * {@link HttpQuestionAnalyzer}；未配置时返回 null，确认页直接走手动填写。
 * 不再提供任何内置假数据。</p>
 */
public final class AnalyzerFactory {

    private AnalyzerFactory() {
    }

    public static QuestionAnalyzer create(Context context) {
        String baseUrl = BuildConfig.AI_BASE_URL == null ? "" : BuildConfig.AI_BASE_URL.trim();
        if (!baseUrl.isEmpty()) {
            return new HttpQuestionAnalyzer(baseUrl, BuildConfig.AI_APP_TOKEN);
        }
        return null;
    }
}
