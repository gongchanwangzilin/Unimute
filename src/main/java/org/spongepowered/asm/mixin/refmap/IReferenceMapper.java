package org.spongepowered.asm.mixin.refmap;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.refmap.IReferenceMapper} 声明面：
 * 「把模组写的引用按 refmap 换到目标命名空间」这件事的抽象。
 *
 * <p><b>已声明</b>：{@code remap}、{@code getContext}、{@code getResourceName}。
 * <b>未声明</b>：{@code remapWithContext}/{@code setContext}/{@code getStatus}——
 * 它们要 refmap 的上下文栈与状态机，属注入层的重映射实现（{@code dev.unimute.inject/**}）。
 */
public interface IReferenceMapper {

    /** 上游: 把一条引用换到目标命名空间。 */
    String remap(String reference);

    /** 上游: 当前上下文（也就是要 remap 的那份配置）。 */
    String getContext();

    /** 上游: 这张 refmap 的资源名。 */
    String getResourceName();
}
