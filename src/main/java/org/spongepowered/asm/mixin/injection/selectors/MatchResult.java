package org.spongepowered.asm.mixin.injection.selectors;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.injection.selectors.MatchResult}：
 * 选择器匹配强度（{@code NONE < WEAK < MATCH < EXACT_MATCH}）。
 *
 * <p>注入器作者用它判「这个选择器到底算不算命中」——{@code isMatch()} 是 {@code MATCH} 及以上。
 * 序与两个判据方法都与上游一致，没有未实现成员。
 */
public enum MatchResult {

    NONE,

    WEAK,

    MATCH,

    EXACT_MATCH;

    /** 上游: 本强度是否不低于 {@code other}。 */
    public boolean isAtLeast(MatchResult other) {
        return other == null || other.ordinal() <= this.ordinal();
    }

    /** 上游: 算不算命中（{@code MATCH} 及以上）。 */
    public boolean isMatch() {
        return this.ordinal() >= MatchResult.MATCH.ordinal();
    }
}
