package dev.unimute.inject;

import java.util.Optional;

/**
 * 成员选择器文本的拆解：refmap 的键与值是<b>一个整串</b>，而计划里名字与描述符是两个字段。
 *
 * <p>三种写法都要认，因为真实制品的 refmap 三种都在用：
 *
 * <ul>
 *   <li>方法：{@code name(参数)返回}，例如 {@code method_48434(Lnet/minecraft/class_1741;)Lnet/minecraft/class_2960;}</li>
 *   <li>字段带冒号：{@code name:类型}，例如 {@code field_41170:Lnet/minecraft/class_2385;}（refmap 的值）</li>
 *   <li>名字与描述符直接相连：{@code name类型}，例如 {@code leftPosI}（refmap 的成员键经我们拼出后的形态）</li>
 * </ul>
 *
 * <p>拆不出来只可能是我们自己拼错了：调用方拼的是「名字 + 已知描述符」。所以这里返回空而不是猜。
 *
 * @param name       成员名
 * @param descriptor 方法描述符 {@code (...)R} 或字段类型描述符 {@code L...;} / 基本类型字母
 */
record MemberSelectorText(String name, String descriptor) {

    static Optional<MemberSelectorText> parse(String text) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        int paren = text.indexOf('(');
        if (paren > 0) {
            return Optional.of(new MemberSelectorText(text.substring(0, paren), text.substring(paren)));
        }
        int colon = text.indexOf(':');
        if (colon > 0 && colon < text.length() - 1) {
            return Optional.of(new MemberSelectorText(text.substring(0, colon), text.substring(colon + 1)));
        }
        return Optional.empty();
    }

    /**
     * 已知描述符时反解名字：值可能是 {@code 名字+描述符}，也可能带一个冒号（refmap 的字段值就是这么写的）。
     * 描述符对不上返回空——那是「这条映射指向的是另一个成员」，不许拿名字去凑。
     */
    static Optional<String> nameOf(String text, String descriptor) {
        if (text == null || text.isBlank() || descriptor == null || descriptor.isBlank()) {
            return Optional.empty();
        }
        String body = text.endsWith(descriptor) ? text.substring(0, text.length() - descriptor.length()) : null;
        if (body == null) {
            return Optional.empty();
        }
        String name = body.endsWith(":") ? body.substring(0, body.length() - 1) : body;
        return name.isBlank() ? Optional.empty() : Optional.of(name);
    }

    /** 名字与描述符拼回 canonical 写法：方法 {@code name(desc)}，字段 {@code name:desc}。 */
    static String selectorOf(String name, String descriptor) {
        return descriptor.startsWith("(") ? name + descriptor : name + ":" + descriptor;
    }
}
