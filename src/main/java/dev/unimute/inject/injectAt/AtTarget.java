package dev.unimute.inject.injectAt;

import java.util.Optional;

/**
 * 解析后的 {@code at.target}：宿主调用所属的类、方法名与方法描述符，三段分开存。
 *
 * <p>形如 {@code Lcom/mojang/blaze3d/systems/RenderSystem;isOnRenderThread()Z} 的字面量被拆成
 * {@code owner = com/mojang/blaze3d/systems/RenderSystem}、{@code name = isOnRenderThread}、
 * {@code descriptor = ()Z}。不是 Minecraft 自己包里的类同样成立：目标过滤只看字面量，不按包名放行或拦截。
 *
 * <p>解析不抛异常：不合法的字面量返回空 {@link Optional}，由调用方落成
 * {@link TransformRejectionCode#AT_TARGET_MALFORMED}——这样"写错 target"和"代码抛异常"不会混成一条路径。
 * 描述符校验是手写的逐字符扫描，不借 {@code Type.getMethodType}：后者对畸形输入抛
 * {@link IllegalArgumentException}，在只读判定的位置抛异常会让失败失去拒绝码。
 */
public record AtTarget(String owner, String name, String descriptor) {

    public AtTarget {
        if (!isInternalName(owner)) {
            throw new IllegalArgumentException("atTarget.owner 不是合法的内部类名: " + owner);
        }
        if (!isMemberName(name)) {
            throw new IllegalArgumentException("atTarget.name 不是合法的方法名: " + name);
        }
        if (!isMethodDescriptor(descriptor)) {
            throw new IllegalArgumentException("atTarget.descriptor 不是合法的方法描述符: " + descriptor);
        }
    }

    /**
     * 把 {@code at.target} 字面量解析成三段。
     *
     * @return 空表示字面量不是 {@code L<owner>;<name><methodDescriptor>} 形态
     */
    public static Optional<AtTarget> parse(String literal) {
        String text = literal == null ? "" : literal.trim();
        if (!text.startsWith("L")) {
            return Optional.empty();
        }
        int ownerEnd = text.indexOf(';');
        if (ownerEnd <= 1) {
            return Optional.empty();
        }
        String owner = text.substring(1, ownerEnd);
        String tail = text.substring(ownerEnd + 1);
        int parenthesis = tail.indexOf('(');
        if (parenthesis <= 0) {
            return Optional.empty();
        }
        String name = tail.substring(0, parenthesis);
        String descriptor = tail.substring(parenthesis);
        if (!isInternalName(owner) || !isMemberName(name) || !isMethodDescriptor(descriptor)) {
            return Optional.empty();
        }
        return Optional.of(new AtTarget(owner, name, descriptor));
    }

    /** 还原成 {@code at.target} 原文形态，用于拒绝理由与测试断言。 */
    public String describe() {
        return "L" + owner + ";" + name + descriptor;
    }

    private static boolean isInternalName(String text) {
        return text != null && !text.isEmpty() && internalNameCharacters(text);
    }

    private static boolean internalNameCharacters(String text) {
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (!Character.isJavaIdentifierPart(character) && character != '/') {
                return false;
            }
        }
        return true;
    }

    private static boolean isMemberName(String text) {
        return text != null && !text.isEmpty() && memberNameCharacters(text);
    }

    private static boolean memberNameCharacters(String text) {
        boolean identifier = false;
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (Character.isJavaIdentifierPart(character)) {
                identifier = true;
            } else if (character != '<' && character != '>') {
                return false;
            }
        }
        return identifier;
    }

    private static boolean isMethodDescriptor(String text) {
        boolean opened = text != null && text.startsWith("(");
        int close = opened ? text.indexOf(')') : -1;
        if (!opened || close < 0) {
            return false;
        }
        int cursor = 1;
        while (cursor < close) {
            cursor = endOfType(text, cursor, close, false);
            if (cursor < 0) {
                return false;
            }
        }
        if (cursor != close) {
            return false;
        }
        return endOfType(text, close + 1, text.length(), true) == text.length();
    }

    /** 从 {@code start} 读一个类型描述符，返回它之后的下标；不合法返回 {@code -1}。 */
    private static int endOfType(String text, int start, int limit, boolean allowVoid) {
        if (start >= limit) {
            return -1;
        }
        char kind = text.charAt(start);
        if (kind == 'V') {
            return allowVoid && start + 1 == limit ? start + 1 : -1;
        }
        if (kind == 'Z' || kind == 'B' || kind == 'C' || kind == 'S'
                || kind == 'I' || kind == 'J' || kind == 'F' || kind == 'D') {
            return start + 1;
        }
        if (kind == '[') {
            return endOfType(text, start + 1, limit, false);
        }
        if (kind == 'L') {
            int nameStart = start + 1;
            int end = text.indexOf(';', nameStart);
            if (end < 0 || end >= limit) {
                return -1;
            }
            return isInternalName(text.substring(nameStart, end)) ? end + 1 : -1;
        }
        return -1;
    }
}
