package dev.unimute.inject.arg;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Mixin {@code @At.target} 的一种形态：被调用的方法、被读写的字段，或 {@code NEW} 的类型。
 *
 * <p>Mixin 的 target 写法有几种：{@code Lowner/Name;method(Desc)Ret}、{@code owner/Name.method(Desc)Ret}、
 * 省略 owner 的 {@code method(Desc)Ret}；字段写成 {@code Lowner/Name;field:Type}；{@code NEW} 写成
 * {@code Lowner/Name;}。本类型只承载这几种<b>带描述符</b>的写法：
 *
 * <ul>
 *   <li>缺描述符的 {@code method} / {@code field} 一律拒绝——只按名字匹配会把同名的重载挑错；</li>
 *   <li>owner 可以省略（按名字+描述符跨 owner 匹配），省略时 {@link #owner()} 为空。</li>
 * </ul>
 *
 * @param owner      owner 的内部名（{@code foo/Bar}），省略时为空
 * @param name       方法名或字段名；{@code NEW} 目标为空
 * @param descriptor 方法描述符 {@code (I)V}、字段描述符 {@code Lfoo/Bar;}，或 {@code NEW} 的类型描述符
 */
public record MemberRef(Optional<String> owner, Optional<String> name, String descriptor) {

    public MemberRef {
        if (owner.isEmpty() && name.isEmpty()) {
            throw new IllegalArgumentException("memberRef 至少要有 owner 或 name");
        }
        if (owner.isPresent() && owner.get().isBlank()) {
            throw new IllegalArgumentException("memberRef.owner 不能为空白");
        }
        if (descriptor.isBlank()) {
            throw new IllegalArgumentException("memberRef.descriptor 不能为空白");
        }
    }

    /** 方法目标：{@code [owner.]name(Desc)Ret}。语法不合法时返回空。 */
    public static Optional<MemberRef> parseMethod(String text) {
        String trimmed = text.trim();
        int paren = trimmed.indexOf('(');
        if (paren <= 0) {
            return Optional.empty();
        }
        String descriptor = trimmed.substring(paren);
        if (!isMethodDescriptor(descriptor)) {
            return Optional.empty();
        }
        Optional<NameAndOwner> split = splitOwnerAndName(trimmed.substring(0, paren));
        return split.map(parts -> new MemberRef(parts.owner(), Optional.of(parts.name()), descriptor));
    }

    /** 字段目标：{@code [owner.]name:Type}。语法不合法时返回空。 */
    public static Optional<MemberRef> parseField(String text) {
        String trimmed = text.trim();
        int colon = trimmed.lastIndexOf(':');
        if (colon <= 0) {
            return Optional.empty();
        }
        String descriptor = trimmed.substring(colon + 1);
        if (!isFieldDescriptor(descriptor)) {
            return Optional.empty();
        }
        Optional<NameAndOwner> split = splitOwnerAndName(trimmed.substring(0, colon));
        return split.map(parts -> new MemberRef(parts.owner(), Optional.of(parts.name()), descriptor));
    }

    /** {@code NEW} 目标：{@code Lowner/Name;} 或裸内部名。语法不合法时返回空。 */
    public static Optional<MemberRef> parseType(String text) {
        String trimmed = text.trim();
        if (trimmed.startsWith("L") && trimmed.endsWith(";") && trimmed.length() > 2) {
            String internal = trimmed.substring(1, trimmed.length() - 1);
            return Optional.of(new MemberRef(Optional.of(internal), Optional.empty(), trimmed));
        }
        if (!trimmed.isEmpty() && trimmed.indexOf('/') >= 0 && !trimmed.contains(";")) {
            return Optional.of(new MemberRef(Optional.of(trimmed), Optional.empty(), "L" + trimmed + ";"));
        }
        return Optional.empty();
    }

    /** 确定性文本，用于计划描述与测试断言。 */
    public String describe() {
        String ownerText = owner.map(value -> value + ".").orElse("");
        return ownerText + name.map(value -> value).orElse("") + descriptor;
    }

    /**
     * owner 与 name 的分隔只认两种写法：{@code Lowner/Name;name}（分号）与 {@code owner/Name.name}（点）。
     * 裸名字（没有 owner）作为第三种形态，owner 为空。
     */
    private static Optional<NameAndOwner> splitOwnerAndName(String prefix) {
        if (prefix.isBlank()) {
            return Optional.empty();
        }
        int dot = prefix.lastIndexOf('.');
        int semicolon = prefix.lastIndexOf(';');
        int separator = Math.max(dot, semicolon);
        if (separator >= 0) {
            String name = prefix.substring(separator + 1);
            String owner = normalizeOwner(prefix.substring(0, separator + 1));
            if (name.isBlank() || owner.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new NameAndOwner(Optional.of(owner), name));
        }
        return Optional.of(new NameAndOwner(Optional.empty(), prefix.trim()));
    }

    private static String normalizeOwner(String text) {
        String trimmed = text.trim();
        if (trimmed.startsWith("L") && trimmed.endsWith(";") && trimmed.length() > 2) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }

    /**
     * 方法描述符按 JVM 语法逐段核对：{@code (参数...)返回}，参数与返回都只接受基本类型字母、
     * 对象类型 {@code L...;} 与数组前缀。用语法核对而不是 {@code Type.getMethodType} 的异常：
     * 解析失败必须是"不匹配"这种可判定的结果，不能靠 catch 把异常吞成 false（SC002）。
     */
    private static boolean isMethodDescriptor(String text) {
        return METHOD_DESCRIPTOR.matcher(text).matches();
    }

    /** 字段描述符：基本类型/对象类型，可带数组前缀；不接受 {@code V}。 */
    private static boolean isFieldDescriptor(String text) {
        return FIELD_DESCRIPTOR.matcher(text).matches();
    }

    private static final Pattern METHOD_DESCRIPTOR = Pattern.compile(
            "\\((?:\\[*(?:[BCDFIJSZ]|L[^;\\[\\s]+;))*\\)(?:\\[*(?:[BCDFIJSZ]|L[^;\\[\\s]+;)|V)");
    private static final Pattern FIELD_DESCRIPTOR = Pattern.compile(
            "\\[*(?:[BCDFIJSZ]|L[^;\\[\\s]+;)");

    private record NameAndOwner(Optional<String> owner, String name) {}
}
