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
        String selection,
        int insnIndex) {

    /**
     * 「第几个匹配」与「方法里第几条指令」是两个量，不许共用一个字段。
     *
     * <p>台账要的是前者（上游 {@code @At(ordinal=N)} 就是这个度量），写入器要的是后者（它按遍历到的
     * 绝对指令序号回查落点）。一度只有 {@code matchIndex}，写入器按绝对序号查一张按匹配序号建的表，
     * 于是只有落在第 0 条指令上的重定向才会命中——其余原样透传、**字节码里什么都没写，台账却记
     * {@code APPLIED}**。那是「做了、账上说做了、字节码里没有」，比能力缺口难查得多。
     */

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

    /** 两者相同时的写法（不承载「匹配序号 ≠ 指令序号」的变换器用它）。 */
    public TransformSite(
            InjectionKind kind,
            AtKind atKind,
            String targetClass,
            String member,
            Optional<String> atTarget,
            int matchIndex,
            String selection) {
        this(kind, atKind, targetClass, member, atTarget, matchIndex, selection, matchIndex);
    }

    public TransformSite(
            InjectionKind kind,
            AtKind atKind,
            String targetClass,
            String member,
            Optional<String> atTarget,
            int matchIndex) {
        this(kind, atKind, targetClass, member, atTarget, matchIndex, "", matchIndex);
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
