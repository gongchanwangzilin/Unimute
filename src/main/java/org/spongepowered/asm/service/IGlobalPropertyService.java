package org.spongepowered.asm.service;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.service.IGlobalPropertyService}
 * 声明面：跨阶段的全局属性袋（语料 25 个制品，模组用它在自己两个阶段之间传状态）。
 *
 * <p>四个成员按上游声明。**没有实现类**（同 {@code IMixinService}）：拿到它的入口
 * {@code MixinService#getGlobalPropertyService()} 抛，见那里。
 */
public interface IGlobalPropertyService {

    /** 上游: 取一个属性。 */
    Object getProperty(String key);

    /** 上游: 取一个属性，缺席给默认值。 */
    Object getProperty(String key, Object defaultValue);

    /** 上游: 取一个强类型属性。 */
    <T> T getProperty(String key, Class<T> type);

    /** 上游: 写一个属性。 */
    void setProperty(String key, Object value);

    /** 上游: 取属性键对象。 */
    IPropertyKey getPropertyKey(String name);
}
