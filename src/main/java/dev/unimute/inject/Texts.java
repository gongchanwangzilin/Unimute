package dev.unimute.inject;

/**
 * 文本字段的非空校验。空字符串与 null 一律当作缺失：注解里没有这个元素，与元素写成空串，在
 * "能不能据此定位注入点" 这件事上等价，不允许一个空串冒充已声明。
 */
final class Texts {

    private Texts() {}

    static String require(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("字段不得为空: " + field);
        }
        return value;
    }
}
