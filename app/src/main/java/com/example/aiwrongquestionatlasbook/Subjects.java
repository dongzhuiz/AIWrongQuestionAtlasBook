package com.example.aiwrongquestionatlasbook;

/**
 * 学科常量表。
 *
 * <p>录题页、首页科目选择弹窗与专注页共用同一份学科列表，
 * 避免首页只有 3 个学科、录题页却有 7 个学科的不一致。</p>
 */
public final class Subjects {

    /** 没有历史选择时使用的默认学科。 */
    public static final String DEFAULT = "数学";

    /** 全部学科，顺序与录题页胶囊保持一致。 */
    public static final String[] ALL = {
            "数学", "物理", "英语", "语文", "化学", "生物", "其他"
    };

    private Subjects() {
        // 工具类不允许实例化
    }

    /** 判断学科是否在列表内；null 视为不合法。 */
    public static boolean contains(String subject) {
        return indexOf(subject) >= 0;
    }

    /** 返回学科下标；不存在时返回 -1。 */
    public static int indexOf(String subject) {
        if (subject == null) {
            return -1;
        }
        for (int i = 0; i < ALL.length; i++) {
            if (ALL[i].equals(subject)) {
                return i;
            }
        }
        return -1;
    }
}
