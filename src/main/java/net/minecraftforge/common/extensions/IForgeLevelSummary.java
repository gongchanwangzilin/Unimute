package net.minecraftforge.common.extensions;

import net.minecraft.class_34;

/**
 * Forge 给 {@code LevelSummary} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeLevelSummary}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_34}（{@code LevelSummary}）与这里对上。
 * 存档选择界面要问「这一局的实验室特性是不是开着的」，Forge 让存档摘要自己回答，而不是让界面去读数据。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；类名/成员名经
 * {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。
 *
 * <p><b>会抛的成员</b>：{@link #isLifecycleExperimental()}，理由见该方法的注释。
 */
public interface IForgeLevelSummary {

    /** 上游 {@code private LevelSummary self()}。 */
    @SuppressWarnings("unchecked")
    private class_34 self() {
        return (class_34) (Object) this;
    }

    /**
     * 这一局的实验室特性是不是开着的（存档选择界面据此显示实验性警告）。
     *
     * <p><b>为什么带码抛而不是返回 {@code false}</b>：上游的实现是
     * {@code self().m_164913_()}（{@code LevelSummary#getSettings()}，返回 {@code LevelSettings}）
     * 再读 {@code settings.getLifecycle()}。而 <b>{@code LevelSettings#getLifecycle()} 是 Forge 打在原版类上的补丁成员</b>：
     * vanilla 的 {@code LevelSettings} 里 {@code lifecycle} 出现 <b>0</b> 次（mojmap jar 实测），Forge 的补丁 jar 里才有
     * （多一个 {@code private final Lifecycle lifecycle} 字段、构造器多一个参数、并加了 {@code withLifecycle}/{@code getLifecycle}）。
     *
     * <p>我们的宿主不改原版字节，所以这一格的数据我们<b>拿不到</b>。返回 {@code false} 等于替玩家回答「不是实验性存档」——
     * 那会让实验性存档在选择界面里少一行警告，而且日志里什么都没有；带码抛至少留下「我们没做到」的一行。
     */
    default boolean isLifecycleExperimental() {
        throw new UnsupportedOperationException(
                "LEVEL_SUMMARY_LIFECYCLE_UNIMPLEMENTED: IForgeLevelSummary#isLifecycleExperimental —— 上游读 "
                        + "LevelSettings#getLifecycle()，该成员是 Forge 对原版 LevelSettings 的补丁新增"
                        + "（vanilla 该类里没有 lifecycle），本宿主不改原版字节，读不到这份数据");
    }
}
