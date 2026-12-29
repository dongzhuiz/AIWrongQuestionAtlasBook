package com.example.aiwrongquestionatlasbook;

/** 与界面展示有关的小型文本工具。 */
public final class UiText {

    private UiText() {
    }

    /**
     * 取昵称的第一个字符作为头像文字。
     * 使用 codePoint 而不是 substring(0, 1)，避免把 emoji 等代理对截断。
     */
    public static String avatarLetter(String nickname) {
        if (nickname == null) {
            return "同";
        }
        String trimmed = nickname.trim();
        if (trimmed.isEmpty()) {
            return "同";
        }
        int codePoint = trimmed.codePointAt(0);
        return new String(Character.toChars(codePoint));
    }
}
