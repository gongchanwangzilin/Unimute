package net.minecraftforge.fml.loading;

import java.util.ArrayList;
import java.util.List;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;

/**
 * 「你加载了哪些模组」——由**我们**作答（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.fml.loading.LoadingModList}）。
 *
 * <p>这条属于唯一主导原则里「加载器身份查询由我们作答」：模组问这个是为了分支
 * （真机：flywheel 的 {@code isModLoaded} 就是 {@code LoadingModList.get().getModFileById(id) != null}），
 * 所以**答案必须来自我们自己的装载台账**，不是空表、不是假值。
 *
 * <p><b>为什么不抛 {@code UnsupportedOperationException}</b>：这一族与「我没实现的成员」是两个方向。
 * 成员没实现可以抛；但「你加载了哪些模组」这个问题我们**必须能答**——它答 null/空表的后果是
 * 模组以为自己没被装上，于是走上一条不存在的兼容分支；抛出去则是模组直接死。两者都是把
 * 「我们没做」变成模组的症状，而真相在这边。
 *
 * <p><b>查不到就答 {@code null}（上游语义）</b>：{@code getModFileById} 在没这个模组时上游返回 null，
 * 模组据此分支。这里照抄，不抛。
 *
 * <p><b>一个制品一个 {@code ModFileInfo}</b>：上游是「文件 → 其中的模组」，我们按容器表里的模组逐个建，
 * 因为我们的台账本来就按制品装载、一个制品可以有多个 modId（复合容器名那条证据）。
 */
public final class LoadingModList {

    private static final LoadingModList INSTANCE = new LoadingModList();

    private LoadingModList() {}

    /** 上游的静态入口：返回本进程这一份视图（答案在每次取用时从台账读，不缓存）。 */
    public static LoadingModList get() {
        return INSTANCE;
    }

    /**
     * 某个模组所在的文件信息；没有这个模组时返回 {@code null}（上游语义，模组正靠它分支）。
     *
     * <p><b>没有 null 守卫是有意的</b>：上游这一句就是一次 {@code HashMap.get(modId)}——传 null 得到 null，
     * 那是「这个模组不存在」这个答案本身，不是需要拦下的异常输入。守卫会让这条答案变成一个「我们拒绝回答」
     * 的分支，而模组读到的两者一模一样；真正的修法是让表**容忍 null 键**（{@link java.util.LinkedHashMap}），
     * 于是「查不到就 null」是结构性的，不靠 if 兜。
     *
     * @param modId 模组 id（与 {@code fabric.mod.json} / {@code mods.toml} 里那个一致）
     */
    public ModFileInfo getModFileById(String modId) {
        return modFilesById().get(modId);
    }

    /** 本次加载的全部文件信息（顺序按 modId 排序，确定性）。 */
    public List<ModFileInfo> getModFiles() {
        return List.copyOf(modFilesById().values());
    }

    /**
     * 台账快照：modId → 文件信息。每次取用时重算，不缓存——台账是唯一答案来源，缓存一份就会与它漂移。
     *
     * <p>用 {@link java.util.LinkedHashMap}（而不是 {@code Map.copyOf}/{@code Map.of}）：后两者拒绝 null 键，
     * 一旦拒绝，{@link #getModFileById(String)} 就得加 null 守卫去替它们擦屁股——那正是被闸门拦下的那种形状。
     */
    private static java.util.Map<String, ModFileInfo> modFilesById() {
        java.util.Map<String, ModFileInfo> byId = new java.util.LinkedHashMap<>();
        for (String loaded : dev.unimute.host.shims.ForgeModContainers.loadedModIds()) {
            byId.put(loaded, new ModFileInfo(List.of(infoOf(loaded))));
        }
        return byId;
    }

    /** 本次加载的全部模组元数据（顺序同上）。 */
    public List<IModInfo> getMods() {
        List<IModInfo> mods = new ArrayList<>();
        for (String loaded : dev.unimute.host.shims.ForgeModContainers.loadedModIds()) {
            mods.add(infoOf(loaded));
        }
        return List.copyOf(mods);
    }

    /** 台账里那一个模组的元数据视图：与 {@code ModContainer#getModInfo()} 同一个对象。 */
    private static IModInfo infoOf(String modId) {
        return dev.unimute.host.shims.ForgeModContainers.forMod(modId).getModInfo();
    }
}
