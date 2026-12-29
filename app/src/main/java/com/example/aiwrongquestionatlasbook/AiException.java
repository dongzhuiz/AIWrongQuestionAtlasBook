package com.example.aiwrongquestionatlasbook;

/** AI 调用的可读错误。 */
public class AiException extends Exception {

    public final String code;
    public final boolean retryable;

    public AiException(String code, String message, boolean retryable) {
        super(message);
        this.code = code;
        this.retryable = retryable;
    }
}