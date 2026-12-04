package net.minecraftforge.fml;

/**
 * 模组加载阶段（对标 Forge 47.4.28 {@code net.minecraftforge.fml.ModLoadingStage}）。
 *
 * <p>上游 javap 原文是 {@code public final class ModLoadingStage extends java.lang.Enum}，九个常量顺序为
 * {@code ERROR, VALIDATE, CONSTRUCT, COMMON_SETUP, SIDED_SETUP, ENQUEUE_IMC, PROCESS_IMC, COMPLETE, DONE}。
 * 常量顺序在这里照抄：上游用它排阶段先后（{@code compareTo}），顺序错了会让「已经过到哪一阶段」判错。
 *
 * <p><b>已实现</b>：九个常量本身。上游还带 {@code DeferredWorkQueue} 字段与
 * {@code currentState(Throwable)}/{@code getDeferredWorkQueue()}，那些要有真实阶段驱动才有意义，
 * 我们的阶段机还没接，所以不声明（声明了只能返回假对象）。
 */
public enum ModLoadingStage {
    ERROR,
    VALIDATE,
    CONSTRUCT,
    COMMON_SETUP,
    SIDED_SETUP,
    ENQUEUE_IMC,
    PROCESS_IMC,
    COMPLETE,
    DONE
}
