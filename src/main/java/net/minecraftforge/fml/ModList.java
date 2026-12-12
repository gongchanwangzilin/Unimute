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
 * {@link #getModContainerById(String)}、{@link #getMods()}、{@link #getModFileById(String)}、
 * {@link #getModFiles()}、{@link #getAllScanData()}、{@link #size()}、
 * {@link #forEachModContainer(java.util.function.BiConsumer)}、
 * {@link #forEachModInOrder(java.util.function.Consumer)} 已实现，答案都来自本次装载台账（与
 * {@code LoadingModList} 同一张表）。
 *
 * <p>上游还有 {@code getModObjectById}/{@code getModContainerByObject}/{@code applyForEachModFile}
 * 一类成员：它们要「模组实例」或 FML 的容器分组，我们手里没有对应实体，所以**不在本类里声明**——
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

    /**
     * 本次加载的模组数（上游 {@code javap -p -c} 原文：{@code mods.size()}，与 {@link #getMods()} 同一张表）。
     *
     * <p>上游那张表里还有一个 {@code minecraft} 伪容器；我们答的是「本次装载台账里有几个模组」，
     * 与 {@link #getMods()} 一一对应——两个成员对不上比多一个或少一个更坏。
     */
    public int size() {
        return getMods().size();
    }

    /**
     * 逐个把「modId → 容器」交给调用方（上游 {@code javap -p -c} 原文：{@code indexedMods.forEach(action)}）。
     *
     * <p>键是 modId（不是显示名），值是责任链上那个唯一容器实例（{@code ForgeModContainers.forMod}），
     * 所以模组比较容器身份时拿到的还是同一个对象。
     */
    public void forEachModContainer(java.util.function.BiConsumer<String, ModContainer> action) {
        java.util.Objects.requireNonNull(action, "action");
        for (net.minecraftforge.forgespi.language.IModInfo mod
                : net.minecraftforge.fml.loading.LoadingModList.get().getMods()) {
            action.accept(mod.getModId(), dev.unimute.host.shims.ForgeModContainers.forMod(mod.getModId()));
        }
    }

    /**
     * 按 modId 顺序逐个交出容器（上游 {@code javap -p -c} 原文：{@code sortedContainers.forEach(action)}）。
     *
     * <p>顺序是确定的（{@code TreeSet} 序，与 {@code getMods()} 的台账同源），因为模组会用它做
     * 「谁先被初始化」的排序假设。
     */
    public void forEachModInOrder(java.util.function.Consumer<ModContainer> action) {
        java.util.Objects.requireNonNull(action, "action");
        for (net.minecraftforge.forgespi.language.IModInfo mod
                : net.minecraftforge.fml.loading.LoadingModList.get().getMods()) {
            action.accept(dev.unimute.host.shims.ForgeModContainers.forMod(mod.getModId()));
        }
    }

    /**
     * 本次加载的每个模组文件（上游 {@code javap -p -c} 原文：{@code return modFiles;}）。
     *
     * <p>一个制品一份，多 modId 的制品合成一份——与上游「文件 → 其中的模组」同形。
     */
    public List<net.minecraftforge.forgespi.language.IModFileInfo> getModFiles() {
        return List.copyOf(net.minecraftforge.fml.loading.LoadingModList.get().getModFiles());
    }

    /**
     * 每个模组文件的扫描结果（上游 {@code javap -p -c}：把 {@code sortedList} 的文件的
     * {@code getScanResult()} 去重后收集）。
     *
     * <p>交出去的是**真扫过的那份数据**（类表 + 类/字段/方法注解，见 {@code ModClassScanner}）：
     * Jade、journeymap、touhoulittlemaid 用它找注解（Jade 靠它发现 {@code @JadePlugin}），
     * 交空表等于把它们的插件发现静默清零。
     *
     * <p>代价是第一次调用会把本次加载的每个 jar 读一遍；上游同样在扫描阶段做这件事，只做一次，
     * 之后各文件缓存各自的结果。
     */
    public List<net.minecraftforge.forgespi.language.ModFileScanData> getAllScanData() {
        List<net.minecraftforge.forgespi.language.ModFileScanData> data = new ArrayList<>();
        for (net.minecraftforge.fml.loading.moddiscovery.ModFileInfo info
                : net.minecraftforge.fml.loading.LoadingModList.get().getModFiles()) {
            data.add(info.getFile().getScanResult());
        }
        return List.copyOf(data);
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
