package dev.unimute.inject.injectAt;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionKind;
import java.util.Objects;
import java.util.Optional;

/**
 * 一处真实的写入点：变换把哪个处理器写进了哪个方法的哪个位置。
 *
 * <p>这份记录是"变换发生了什么"的唯一凭据：测试拿它和重新读回的字节码逐项对照，调用方拿它写进
 * 交付记录。字段都是计划侧的原值，不含指令下标或字节偏移——那些一改字节码就失效，无法作为断言基准。
 *
 * @param kind       计划种类（{@code INJECT} / {@code REDIRECT}）
 * @param atKind     注入点种类
 * @param targetClass 宿主类（点分二进制名）
 * @param member     宿主成员 {@code name+descriptor}
 * @param atTarget   {@code at.target} 原文；{@code HEAD}/{@code RETURN} 为空
 * @param matchIndex 同种命中里的第几个（0 基），与 {@code ordinal} 口径一致
 */
public record TransformSite(
        InjectionKind kind,
        AtKind atKind,
        String targetClass,
        String member,
        Optional<String> atTarget,
        int matchIndex,
        String selection) {

    public TransformSite {
        Objects.requireNonNull(kind, "transformSite.kind");
        Objects.requireNonNull(atKind, "transformSite.atKind");
        Objects.requireNonNull(targetClass, "transformSite.targetClass");
        Objects.requireNonNull(member, "transformSite.member");
        Objects.requireNonNull(atTarget, "transformSite.atTarget");
        if (matchIndex < 0) {
            throw new IllegalArgumentException("matchIndex 不得为负: " + matchIndex);
        }
        selection = selection == null ? "" : selection;
    }

    public TransformSite(
            InjectionKind kind,
            AtKind atKind,
            String targetClass,
            String member,
            Optional<String> atTarget,
            int matchIndex) {
        this(kind, atKind, targetClass, member, atTarget, matchIndex, "");
    }

    /** 确定性文本，用于排序键与测试断言。 */
    public String describe() {
        StringBuilder text = new StringBuilder(kind.name())
                .append(' ')
                .append(atKind.name())
                .append(' ')
                .append(targetClass)
                .append('#')
                .append(member);
        atTarget.ifPresent(value -> text.append(" @").append(value));
        text.append(" #").append(matchIndex);
        if (!selection.isEmpty()) {
            text.append(" slice=").append(selection);
        }
        return text.toString();
    }
}
