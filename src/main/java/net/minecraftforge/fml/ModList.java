package net.minecraftforge.fml;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 已加载模组的列表（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.fml.ModList}）。
 *
 * <p>模组加载期会拿它做「依赖在不在」的判断：{@code ModList.get().isLoaded("othermod")}。
 * 这个回答必须来自**本次加载真实的模组表**，不能是常量或空表——答错了会让模组走错分支，
 * 而错分支的表现通常是「功能莫名其妙少了」，日志里什么都没有。
 *
 * <p><b>唯一数据源</b>：{@code dev.unimute.host.FabricModIndex}（本次装配写进去的那张模组表）。
 * 我们不为 Forge 侧再数一遍：两份判据必然会在某一次装配改动后分叉。
 *
 * <p><b>实现范围与边界</b>：{@link #get()}、{@link #isLoaded(String)}、
 * {@link #getModContainerById(String)}、{@link #getMods()} 已实现；
 * 上游还有 {@code getModFileById}、{@code getScanData}、{@code getModLoadingWarnings} 一类成员，
 * 它们读的是 FML 的扫描数据——我们那份数据不存在，所以这些成员**不在本类里声明**：
 * 调用会在链接期得到 {@code NoSuchMethodError}（明确），而不是拿到一个假值（隐蔽）。
 */
public final class ModList {

    private static final ModList INSTANCE = new ModList();

    private ModList() {}

    /** 全局唯一实例（上游同样是单例）。 */
    public static ModList get() {
        return INSTANCE;
    }

    /** 这个 modId 本次是否被加载。回答来自本次装配的模组表。 */
    public boolean isLoaded(String modId) {
        return !dev.unimute.host.FabricModIndex.container(modId).isEmpty();
    }

    /** 按 modId 取容器；不在本次加载里就返回空（上游同样返回 {@code Optional}，不是 null）。 */
    public Optional<ModContainer> getModContainerById(String modId) {
        return dev.unimute.host.FabricModIndex.container(modId).map(ForgeContainers::wrap);
    }

    /**
     * 按 modId 取它所在的模组文件（上游描述符 {@code (Ljava/lang/String;)Lnet/minecraftforge/forgespi/language/IModFileInfo;}）。
     *
     * <p>答案来自与 {@link #isLoaded(String)} 同一张表（{@code LoadingModList}），不另建一份：
     * 一个 modId 对应一个 {@code ModFileInfo}，两者分家只会在某次装配改动后给出互相矛盾的答案。
     *
     * <p>找不到时返回 {@code null}——上游就是 {@code null}（不是 {@code Optional}），
     * 模组代码里大量写 {@code if (ModList.get().getModFileById("x") != null)}。
     */
    public net.minecraftforge.forgespi.language.IModFileInfo getModFileById(String modId) {
        return net.minecraftforge.fml.loading.LoadingModList.get().getModFileById(modId);
    }

    /** 本次加载的全部容器，顺序即装配顺序。 */
    public List<ModContainer> getMods() {
        List<ModContainer> containers = new ArrayList<>();
        dev.unimute.host.FabricModIndex.containers()
                .ifPresent(all -> all.forEach(each -> containers.add(ForgeContainers.wrap(each))));
        return List.copyOf(containers);
    }

    /** 容器视图：把 Fabric 侧的容器（同一份数据）投影成 Forge 侧的形状，不复制出一份新表。 */
    private static final class ForgeContainers {

        private ForgeContainers() {}

        /**
         * 投影成 Forge 侧的容器。
         *
         * <p>取 {@code ForgeModContainers.forMod(...)} 而不是在这里匿名实现一个 {@link ModContainer}：
         * 容器句柄必须<b>一个模组一个实例</b>，模组之间比较容器身份（{@code ==} 或 {@code equals}）时
         * 必须拿到同一个对象；两处各造一个，比较结果就取决于谁先调用。同理也解释了为什么这里不再写
         * {@code new ModContainer() { ... }}：抽象类一旦有状态与抽象方法，匿名子类就会长出第二份实现。
         */
        static ModContainer wrap(net.fabricmc.loader.api.ModContainer container) {
            return dev.unimute.host.shims.ForgeModContainers.forMod(container.getMetadata().getId());
        }
    }
}
