package dev.unimute.inject;

import java.util.Objects;

/**
 * 处理器方法上的 {@code @Group}：一组注入共同承担的计数要求。
 *
 * <p>上游出处（{@code Group.java:56-80}、{@code InjectorGroupInfo.java:118-215}、
 * {@code InjectionInfo.parseRequirements()} 的 {@code this.mixin.getInjectorGroups().parseGroup(...)}、
 * {@code MixinTargetContext.postApply} 的 {@code this.injectorGroups.validateAll()}）：
 *
 * <ul>
 *   <li>注解读自<b>处理器方法</b>，三个元素 {@code name}/{@code min}/{@code max}；{@code name} 为空时用配置的
 *       {@code defaultGroup}（缺省字符串 {@code "default"}）。</li>
 *   <li>组的作用域是<b>一个 Mixin 类应用到一个目标类</b>（{@code InjectorGroupInfo.Map} 由
 *       {@code MixinTargetContext} 持有，{@code postApply} 里校验），所以组不会跨目标类。</li>
 *   <li>组的计数是<b>成员注入实际落到几处之和</b>（{@code getInjectedCallbackCount()}），
 *       {@code min} 取各成员声明值的最大值、{@code max} 取最小值；未声明时
 *       {@code getMinRequired()} = {@code Math.max(minCallbackCount, 1)}——也就是说<b>只要这个组存在，
 *       就至少要落成一处</b>，{@code max} 未声明时是 {@code Integer.MAX_VALUE}。</li>
 *   <li>{@code min}/{@code max} 显式写成 0 或负数时上游在 {@code setMinRequired}/{@code setMaxAllowed}
 *       直接抛 {@code IllegalArgumentException}（{@code "Cannot set zero or negative value"}），
 *       本层按 {@link InjectionRejectionCode#GROUP_CONSTRAINT_INVALID} 在解析期拒绝。</li>
 * </ul>
 *
 * @param name 组名（已按上游把空串折成配置缺省值 {@code "default"}）
 * @param min  {@code @Group.min} 原文；未声明为 {@code -1}
 * @param max  {@code @Group.max} 原文；未声明为 {@code -1}
 */
public record InjectionGroup(String name, int min, int max) {

    public InjectionGroup {
        Objects.requireNonNull(name, "injectionGroup.name");
        if (min != UNSET && min < 1) {
            throw new IllegalArgumentException(
                    "injectionGroup.min 只能是 -1（未声明）或正整数: " + min);
        }
        if (max != UNSET && max < 1) {
            throw new IllegalArgumentException(
                    "injectionGroup.max 只能是 -1（未声明）或正整数: " + max);
        }
    }

    /** {@code @Group} 未声明某个元素时的值。 */
    public static final int UNSET = -1;

    /** 上游 {@code MixinConfig.injectorOptions.defaultGroup} 的缺省字符串。 */
    public static final String DEFAULT_NAME = "default";

    /** 这组成员至少要落成几处：上游 {@code getMinRequired()} 对未声明的 {@code min} 给出 1。 */
    public int requiredMin() {
        return Math.max(min, 1);
    }

    /** 这组成员最多允许落成几处：未声明时无上限。 */
    public int allowedMax() {
        return max == UNSET ? Integer.MAX_VALUE : max;
    }

    /** 确定性文本，用于台账。 */
    public String describe() {
        return "@Group(name=" + name + ", min=" + min + ", max=" + max + ")";
    }
}
