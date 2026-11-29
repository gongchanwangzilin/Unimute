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
     * @param modId 模组 id（与 {@code fabric.mod.json} / {@code mods.toml} 里那个一致）
     */
    public ModFileInfo getModFileById(String modId) {
        if (modId == null || modId.isBlank()) {
            return null;
        }
        for (String loaded : dev.unimute.host.shims.ForgeModContainers.loadedModIds()) {
            if (loaded.equals(modId)) {
                return new ModFileInfo(List.of(infoOf(loaded)));
            }
        }
        return null;
    }

    /** 本次加载的全部文件信息（顺序按 modId 排序，确定性）。 */
    public List<ModFileInfo> getModFiles() {
        List<ModFileInfo> files = new ArrayList<>();
        for (String loaded : dev.unimute.host.shims.ForgeModContainers.loadedModIds()) {
            files.add(new ModFileInfo(List.of(infoOf(loaded))));
        }
        return List.copyOf(files);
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
