package com.example.aiwrongquestionatlasbook;

import android.util.Log;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 通过本地代理（server/）调用通义千问的 {@link QuestionAnalyzer} 实现。
 *
 * <p>App 里不保存任何模型 API Key，只持有与代理约定的 X-App-Token。
 * 代理返回统一响应包 {@code {ok, data, error, request_id}}，这里把它翻译成
 * {@link AiModels} 或 {@link AiException}；UI 根据 {@code retryable} 决定是否显示重试。</p>
 */
public class HttpQuestionAnalyzer implements QuestionAnalyzer {

    private static final String TAG = "HttpQuestionAnalyzer";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final MediaType JPEG = MediaType.get("image/jpeg");
    private static final MediaType PNG = MediaType.get("image/png");

    private static final long CONNECT_TIMEOUT_SECONDS = 10;
    private static final long WRITE_TIMEOUT_SECONDS = 30;
    /** 代理端 /transcribe 单次模型调用最多 60 秒，JSON 不合法时会重试一次，客户端多等一会儿。 */
    private static final long TRANSCRIBE_READ_TIMEOUT_SECONDS = 130;
    /** 代理端 /classify 单次 30 秒，最坏情况重试一次。 */
    private static final long CLASSIFY_READ_TIMEOUT_SECONDS = 70;

    private final OkHttpClient client;
    private final String baseUrl;
    private final String appToken;

    public HttpQuestionAnalyzer(String baseUrl, String appToken) {
        this.baseUrl = stripTrailingSlash(baseUrl);
        this.appToken = appToken == null ? "" : appToken.trim();
        this.client = new OkHttpClient.Builder()
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build();
    }

    @Override
    public AiModels.TranscribeResult transcribe(File image, String subjectHint)
            throws AiException {
        MediaType mediaType = image.getName().toLowerCase().endsWith(".png") ? PNG : JPEG;
        RequestBody body = new MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("subject_hint", subjectHint == null ? "" : subjectHint)
                .addFormDataPart("image", image.getName(),
                        RequestBody.create(image, mediaType))
                .build();
        JsonObject data = execute("/transcribe", body, TRANSCRIBE_READ_TIMEOUT_SECONDS);

        AiModels.TranscribeResult result = new AiModels.TranscribeResult();
        result.subject = optString(data, "subject");
        result.questionText = optString(data, "question_text");
        result.wrongAnswer = optString(data, "wrong_answer");
        result.correctAnswer = optString(data, "correct_answer");
        result.explanation = optString(data, "explanation");
        result.needsRetake = optBoolean(data, "needs_retake");
        result.confidence = optFloat(data, "confidence");
        result.notes = optString(data, "notes");
        result.model = optString(data, "model");
        return result;
    }

    @Override
    public AiModels.ClassifyResult classify(String subject,
                                            String questionText,
                                            String wrongAnswer,
                                            String correctAnswer,
                                            String explanation,
                                            List<String> existingKnowledgePoints,
                                            Map<String, String> existingParents)
            throws AiException {
        JsonObject payload = new JsonObject();
        payload.addProperty("subject", subject == null ? "" : subject);
        payload.addProperty("question_text", questionText == null ? "" : questionText);
        payload.addProperty("wrong_answer", wrongAnswer == null ? "" : wrongAnswer);
        payload.addProperty("correct_answer", correctAnswer == null ? "" : correctAnswer);
        payload.addProperty("explanation", explanation == null ? "" : explanation);
        JsonArray existing = new JsonArray();
        if (existingKnowledgePoints != null) {
            for (String name : existingKnowledgePoints) {
                if (name != null && !name.trim().isEmpty()) {
                    existing.add(name);
                }
            }
        }
        payload.add("existing_knowledge_points", existing);
        JsonObject parents = new JsonObject();
        if (existingParents != null) {
            for (Map.Entry<String, String> entry : existingParents.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null
                        || entry.getKey().trim().isEmpty() || entry.getValue().trim().isEmpty()) {
                    continue;
                }
                parents.addProperty(entry.getKey(), entry.getValue());
            }
        }
        payload.add("existing_parents", parents);

        RequestBody body = RequestBody.create(payload.toString(), JSON);
        JsonObject data = execute("/classify", body, CLASSIFY_READ_TIMEOUT_SECONDS);

        AiModels.ClassifyResult result = new AiModels.ClassifyResult();
        result.difficulty = optString(data, "difficulty");
        result.model = optString(data, "model");
        JsonElement kpElement = data.get("knowledge_points");
        if (kpElement != null && kpElement.isJsonArray()) {
            for (JsonElement item : kpElement.getAsJsonArray()) {
                if (!item.isJsonObject()) {
                    continue;
                }
                JsonObject obj = item.getAsJsonObject();
                AiModels.KpSuggestion suggestion = new AiModels.KpSuggestion();
                suggestion.name = optString(obj, "name");
                suggestion.parent = optString(obj, "parent");
                suggestion.isNew = optBoolean(obj, "is_new");
                suggestion.confidence = optFloat(obj, "confidence");
                suggestion.reason = optString(obj, "reason");
                if (!suggestion.name.isEmpty()) {
                    result.knowledgePoints.add(suggestion);
                }
            }
        }
        return result;
    }

    /** 发请求并拆开统一响应包；任何失败都翻译成带可读文案的 {@link AiException}。 */
    private JsonObject execute(String path, RequestBody body, long readTimeoutSeconds)
            throws AiException {
        Request request = new Request.Builder()
                .url(baseUrl + path)
                .header("X-App-Token", appToken)
                .post(body)
                .build();
        Call call = client.newBuilder()
                .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
                .build()
                .newCall(request);
        try (Response response = call.execute()) {
            ResponseBody responseBody = response.body();
            String text = responseBody == null ? "" : responseBody.string();
            if (text.trim().isEmpty()) {
                throw new AiException("EMPTY_RESPONSE", "AI 代理返回为空，请重试",
                        response.code() >= 500);
            }
            JsonObject root;
            try {
                root = JsonParser.parseString(text).getAsJsonObject();
            } catch (JsonParseException | IllegalStateException e) {
                throw new AiException("BAD_RESPONSE", "AI 代理返回格式异常，请重试", true);
            }
            JsonElement okElement = root.get("ok");
            if (okElement == null || !okElement.isJsonPrimitive()
                    || !okElement.getAsBoolean()) {
                throw toAiException(root, response.code());
            }
            JsonElement data = root.get("data");
            return data != null && data.isJsonObject()
                    ? data.getAsJsonObject() : new JsonObject();
        } catch (InterruptedIOException e) {
            // OkHttp 的读超时 / 调用超时都会抛 InterruptedIOException 的子类
            Log.w(TAG, "request timed out: " + baseUrl + path, e);
            throw new AiException("TIMEOUT", "AI 服务响应超时，请重试", true);
        } catch (IOException e) {
            Log.w(TAG, "request failed: " + baseUrl + path, e);
            throw new AiException("NETWORK_ERROR", "无法连接 AI 代理，请确认代理已启动", true);
        }
    }

    private static AiException toAiException(JsonObject root, int httpCode) {
        String code = "UNKNOWN_ERROR";
        String message = "AI 服务出错，请重试";
        JsonElement error = root.get("error");
        if (error != null && error.isJsonObject()) {
            JsonObject obj = error.getAsJsonObject();
            code = optString(obj, "code", code);
            message = optString(obj, "message", message);
        }
        return new AiException(code, message, isRetryable(code, httpCode));
    }

    static boolean isRetryable(String code, int httpCode) {
        switch (code) {
            case "UPSTREAM_TIMEOUT":
            case "UPSTREAM_ERROR":
            case "UPSTREAM_UNAVAILABLE":
            case "UPSTREAM_RATE_LIMITED":
            case "RATE_LIMITED":
            case "INVALID_MODEL_JSON":
            case "INTERNAL_ERROR":
                return true;
            case "UNAUTHORIZED":
            case "INVALID_REQUEST":
            case "IMAGE_TOO_LARGE":
            case "UNSUPPORTED_MEDIA_TYPE":
            case "UPSTREAM_AUTH":
            case "UPSTREAM_BAD_REQUEST":
            case "AI_NOT_CONFIGURED":
            case "SERVER_MISCONFIGURED":
            case "NOT_FOUND":
                return false;
            default:
                return httpCode >= 500;
        }
    }

    private static String optString(JsonObject obj, String key) {
        return optString(obj, key, "");
    }

    private static String optString(JsonObject obj, String key, String fallback) {
        JsonElement element = obj.get(key);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) {
            return fallback;
        }
        try {
            return element.getAsString();
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static boolean optBoolean(JsonObject obj, String key) {
        JsonElement element = obj.get(key);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) {
            return false;
        }
        try {
            return element.getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static float optFloat(JsonObject obj, String key) {
        JsonElement element = obj.get(key);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()) {
            return 0f;
        }
        try {
            return element.getAsFloat();
        } catch (RuntimeException e) {
            return 0f;
        }
    }

    private static String stripTrailingSlash(String url) {
        String value = url == null ? "" : url.trim();
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }
}
