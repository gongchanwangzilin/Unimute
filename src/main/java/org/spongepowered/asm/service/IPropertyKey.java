package org.spongepowered.asm.service;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.service.IPropertyKey}：全局属性的键。
 * 上游就一个 {@code getName()}（语料 25 个制品）；没有未实现成员。
 */
public interface IPropertyKey {

    /** 上游: 键名。 */
    String getName();
}
