package org.spongepowered.asm.mixin.extensibility;

import java.util.List;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.extensibility.IMixinInfo} 声明面。
 *
 * <p>模组在 mixin 插件（{@code IMixinConfigPlugin}）里拿到这个类型：为 {@code @Pseudo}、{@code required}
 * 这类判断翻 {@code getTargetClasses()}，为日志翻 {@code getClassName()} / {@code getClassRef()}。
 *
 * <p><b>已声明</b>：{@code getClassName}、{@code getClassRef}、{@code getConfig}、{@code getTargetClasses}
 * ——引用面里出现过的四个成员（语料 464 次）。<b>未声明</b>：{@code getClassNode}、{@code getMethods}、
 * {@code getState}、{@code addInitialiser}、{@code preApply}、{@code postApply} 等——它们要的类型
 * （{@code ClassNode}、{@code IAnnotationHandle}、{@code MixinEnvironment}）我们还没作答，
 * 声明了也只能抛。接口成员没法抛，所以宁可不声明：模组在**链接期**拿到 {@code NoSuchMethodError}。
 */
public interface IMixinInfo {

    /** 上游: {@code getClassName()} —— mixin 类的二进制名（点分）。 */
    String getClassName();

    /** 上游: {@code getClassRef()} —— mixin 类的内部名（斜杠）。 */
    String getClassRef();

    /** 上游: {@code getConfig()} —— 它所属的 mixin 配置。 */
    IMixinConfig getConfig();

    /** 上游: {@code getTargetClasses()} —— 这个 mixin 声明的目标类（内部名列表）。 */
    List<String> getTargetClasses();
}
