package net.minecraftforge.fml;

/**
 * 加载阶段（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.fml.ModLoadingStage}）。
 *
 * <p>上游是一个九常量的枚举，常量集合与顺序照 {@code fmlcore-1.20.1-47.4.28.jar} 的 {@code javap} 原文。
 * 模组对它的引用只有两处形态：{@code FMLxxxSetupEvent} 构造器参数里的描述符，以及极少数直接写
 * {@code ModLoadingStage.COMMON_SETUP} 这类常量的地方——两者都只看常量存在，不看别的。
 *
 * <p><b>未实现的成员不在此声明</b>：上游的 {@code nextState(Throwable)}、{@code currentState(Throwable)}、
 * {@code getDeferredWorkQueue()} 依赖我们把阶段机与延迟工作队列接进启动路径；现在没有，
 * 调它们会得到 {@code NoSuchMethodError}（明确），而不是一个编造的阶段。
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
