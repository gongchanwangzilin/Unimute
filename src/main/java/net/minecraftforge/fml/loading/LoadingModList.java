package net.minecraftforge.fml.loading;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.fml.loading.moddiscovery.ModFile;
import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;

/**
 * 「你加载了哪些模组」——由**我们**作答（对标 Forge 1.20.1-47.4.28 的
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
 * <p><b>答案来源是 {@code FabricModIndex}（本次装配写进去的那张模组表）</b>，不是
 * {@code ForgeModContainers} 的容器缓存：后者为「被问到的任何 id」都建一个容器
 * （{@code forMod} 的 {@code computeIfAbsent}），拿它当清单会把查不到的 id 也算成已加载。
 *
 * <p><b>一个制品一个 {@code ModFile}</b>：上游是「文件 → 其中的模组」，所以这里按台账里的制品路径分组
 * （{@code ModContainer#getRootPaths()}），一个文件一个 {@link ModFileInfo}，多 modId 的制品合在一份里
 * ——这正是上游 {@code ModList#getModFiles()} 的形状。按 modId 各建一份会让同一个 jar 出现多次，
 * 而 {@code getAllScanData()} 会因此把同一个文件的类扫两遍。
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
        return fileByModId().get(modId);
    }

    /** 本次加载的全部文件信息（一个制品一份，顺序按制品路径，确定性）。 */
    public List<ModFileInfo> getModFiles() {
        return List.copyOf(files().values());
    }

    /** 本次加载的全部模组元数据（顺序按 modId，确定性）。 */
    public List<IModInfo> getMods() {
        List<IModInfo> mods = new ArrayList<>();
        for (String modId : loadedById().keySet()) {
            mods.add(infoOf(modId));
        }
        return List.copyOf(mods);
    }

    /**
     * 扫描阶段的预装载错误（上游 {@code javap -p -s}: {@code ()Ljava/util/List;}，元素是
     * {@link EarlyLoadingException}）。
     *
     * <p><b>这张表在本宿主上结构性为空</b>，不是「我们没实现」：描述符读不动、元数据缺失、依赖不满足的
     * 制品在进入装载之前就被拒绝（判决 {@code REFUSED} + 拒绝码），不会出现在这次加载里；能走到
     * {@code LoadingModList} 的模组都已经通过检查。所以这里交出空表是**事实**——
     * 「本次没有预装载错误」——而不是把一个未知说成零。
     *
     * <p>它与「能力缺口」是两回事：我们没实现的注解/声明走缺口台账（{@code gaps>0}），不进这张表。
     * 把缺口塞进这里会让模组以为自己的制品坏了。
     */
    public List<EarlyLoadingException> getErrors() {
        return List.of();
    }

    /**
     * 台账快照：本次装载的模组，按 modId 排序（{@link TreeMap}）。
     *
     * <p>每项都从 {@code FabricModIndex} 取（那里才有制品路径），modId 清单取自
     * {@code ForgeModContainers#loadedModIds()}——两者都在 {@code openModLoaders} 那一次装配里写定，
     * 所以「容器缓存里有个 id、台账里却没有」只可能是我们自己的记账出错，抛而不是跳过。
     *
     * <p>每次取用时重算，不缓存：台账是唯一答案来源，缓存一份就会与它漂移。
     */
    private static Map<String, net.fabricmc.loader.api.ModContainer> loadedById() {
        Map<String, net.fabricmc.loader.api.ModContainer> byId = new TreeMap<>();
        for (String modId : dev.unimute.host.shims.ForgeModContainers.loadedModIds()) {
            byId.put(modId, dev.unimute.host.FabricModIndex.container(modId)
                    .orElseThrow(() -> new IllegalStateException("模组 " + modId
                            + " 在容器缓存里有、在装载台账里没有：两份账不一致，不拿其中一份冒充答案")));
        }
        return byId;
    }

    /** 制品路径 → 文件信息（路径序，确定性）。每次取用时重算，理由同上。 */
    private static Map<Path, ModFileInfo> files() {
        Map<Path, List<IModInfo>> modsByFile = new TreeMap<>();
        for (Map.Entry<String, net.fabricmc.loader.api.ModContainer> each : loadedById().entrySet()) {
            modsByFile.computeIfAbsent(rootsOf(each.getKey(), each.getValue()), path -> new ArrayList<>())
                    .add(infoOf(each.getKey()));
        }
        Map<Path, ModFileInfo> byPath = new LinkedHashMap<>();
        for (Map.Entry<Path, List<IModInfo>> each : modsByFile.entrySet()) {
            // 取回的是我们自己的实现（ModFile#getModFileInfo 的公开返回类型必须是上游的 IModFileInfo，
            // 这里按已知实现收窄，不靠改公开类型取巧）。
            byPath.put(each.getKey(), (ModFileInfo) new ModFile(each.getKey(), each.getValue()).getModFileInfo());
        }
        return byPath;
    }

    /** modId → 它所在的那个文件；同一份文件里的多个模组指向同一个 {@code ModFileInfo}。 */
    private static Map<String, ModFileInfo> fileByModId() {
        Map<String, ModFileInfo> byId = new LinkedHashMap<>();
        for (ModFileInfo info : files().values()) {
            for (IModInfo mod : info.getMods()) {
                byId.put(mod.getModId(), info);
            }
        }
        return byId;
    }

    /**
     * 台账里这个模组的制品路径。
     *
     * <p><b>不是恰好一个就抛</b>：制品是从磁盘打开的，路径一定有过，所以「没有路径」是我们自己的记账错误，
     * 不是模组的属性，静默跳过会让 {@code getModFiles()} 少一个文件而没人知道；而一个模组对应多个根路径
     * 在上游「一个文件一份信息」的模型里没有对应物，挑其中一个就是拿一份假文件冒充。
     */
    private static Path rootsOf(String modId, net.fabricmc.loader.api.ModContainer container) {
        List<Path> roots = container.getRootPaths();
        if (roots.size() != 1) {
            throw new IllegalStateException("模组 " + modId + " 的制品根路径不是恰好一个: " + roots
                    + "（一个文件一份 ModFileInfo，多根没有对应物，不挑一个冒充）");
        }
        return roots.get(0);
    }

    /** 台账里那一个模组的元数据视图：与 {@code ModContainer#getModInfo()} 同一个对象。 */
    private static IModInfo infoOf(String modId) {
        return dev.unimute.host.shims.ForgeModContainers.forMod(modId).getModInfo();
    }
}
