package dev.unimute.host.shims;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraftforge.fml.ModContainer;

/**
 * Forge 容器句柄的来源：{@code ModLoadingContext.get().getActiveContainer()} 答的就是这里的实例。
 *
 * <p><b>为什么不写死一个 id</b>：容器答的是「此刻正在初始化的那个模组」。真实用法是模组在自己的
 * {@code @Mod} 构造器里问 {@code getModId()}/{@code getActiveNamespace()}，答案写死成 {@code unimute}
 * 会让每个模组都读到同一个 id（配置文件名、资源命名空间全撞在一起）。
 * 当前模组来自 {@code HostBridge.currentMod()}：入口点调用前后成对 {@code enter/leave}。
 *
 * <p><b>无归属时</b>（原版自己、或入口点之外的调用）答 {@code minecraft}：那是这具进程里真正在跑的东西的名字，
 * 不是「猜一个模组」。这个值可以被说出理由（{@code HostBridge.currentMod() == null} ⇒ 当前没有模组在初始化）。
 */
public final class ForgeModContainers {

    /** 没有模组上下文时容器答的 id：进程里真正在跑的那个东西。 */
    static final String UNOWNED = "minecraft";

    /** 容器表：**按一次装载**，不是按进程——见 {@link #reset()}。 */
    private static final Map<String, ModContainer> BY_MOD_ID = new ConcurrentHashMap<>();

    private ForgeModContainers() {}

    /**
     * 一次装载开始：丢掉上一次的容器身份。
     *
     * <p>为什么必须清：{@code ModContainer#declareMetadata} 第二次调用直接抛「元数据已经声明过了」，所以表若是
     * 进程级的，同一个 modId 在同一个 JVM 里装载两次就炸——测试里是同一个 id 跨用例复用（一次参数化 23 条全红），
     * 产品里是整局的第二次装载（切回标题、重开存档、Mods 屏重读都可能撞上）。
     *
     * <p>为什么在 {@code openModLoaders} 里调：容器是那里建的（{@link #forMod} 与
     * {@code declareMetadata} 都在那段里），「装载开始」这件事只有那一个入口，产物与测试走的是同一条。
     * 不改成「第二次声明静默忽略」——那是先到者胜：两个同 id 制品会有一个读到另一个的身份而没人知道。
     */
    public static void reset() {
        BY_MOD_ID.clear();
    }

    /** 当前活动容器：模组上下文有就用它，没有就答 {@link #UNOWNED}。 */
    public static ModContainer current() {
        String modId = dev.unimute.host.HostBridge.currentMod();
        return forMod(modId == null ? UNOWNED : modId);
    }

    /**
     * 某个模组的容器（同一个 id 只有一个实例：模组之间比较容器身份时必须是同一个对象）。
     *
     * @throws IllegalArgumentException id 为空
     */
    public static ModContainer forMod(String modId) {
        if (modId == null || modId.isBlank()) {
            throw new IllegalArgumentException("模组 id 为空：容器身份不允许无名，无名容器会让两个模组读到同一个句柄");
        }
        return BY_MOD_ID.computeIfAbsent(modId, id -> declared(new Container(id, namespaceOf(id))));
    }

    /**
     * 合成容器的元数据：{@code minecraft} 是进程里真正被加载的那个东西，它的名字与版本我们有真值
     * （版本取自版本声明表 {@link LoaderIdentity#minecraft()}，那张表是唯一的版本来源）。
     *
     * <p>为什么必须在建容器时就声明：模组（真机是 flywheel）会问 {@code getActiveContainer().getModInfo()}，
     * 而容器在入口点执行之前就可能被问到；等到有人问才声明，就会撞上「元数据还没有声明」那一道门。
     * 模组容器的元数据仍由打开加载器时按 UMIR 声明——两条路都只声明一次。
     */
    private static ModContainer declared(ModContainer container) {
        if (UNOWNED.equals(container.getModId())) {
            container.declareMetadata("Minecraft", dev.unimute.host.shims.LoaderIdentity.minecraft(),
                    java.util.List.of());
        }
        return container;
    }

    /** 上游的命名空间是模组 id 的规范化形态（Forge 用下划线）；这里只做这一条确定性替换。 */
    private static String namespaceOf(String modId) {
        return modId.replace('-', '_');
    }

    /**
     * 某个容器的 {@code IModInfo} 视图：只答 id、显示名、命名空间、版本四项真数据，其余成员逐条抛。
     *
     * <p>放在这里而不是让 {@code ModContainer} 直接 new：{@code IModInfo} 的实现细节属于垫片那一侧，
     * 容器只回答「我的元数据是什么」。版本串在这里折成 {@code ArtifactVersion}（maven 语义），
     * 与模组拿它做比较时的期望一致。
     */
    public static net.minecraftforge.forgespi.language.IModInfo info(
            String modId, String displayName, String namespace, String version,
            java.util.List<net.minecraftforge.forgespi.language.IModInfo.ModVersion> dependencies) {
        return new ModInfoView(modId, displayName, namespace,
                new org.apache.maven.artifact.versioning.DefaultArtifactVersion(version), dependencies);
    }

    /**
     * 本次装载里真实存在的模组 id（排序后；不含「进程自己」那个 {@link #UNOWNED} 伪容器）。
     *
     * <p>这是 {@code LoadingModList} 唯一的答案来源：它回答的是「你加载了哪些模组」，
     * 而这张表就是我们的装载台账——从报表另建一份清单，两边迟早会不一致。
     */
    public static java.util.List<String> loadedModIds() {
        java.util.TreeSet<String> ids = new java.util.TreeSet<>(BY_MOD_ID.keySet());
        ids.remove(UNOWNED);
        return java.util.List.copyOf(ids);
    }

    /** 本次加载的容器数（启动台账用）。 */
    public static int size() {
        return BY_MOD_ID.size();
    }

    /** 具体容器：上游这一族由 FML 的容器实现；我们只填它答得出的两问，答不出的抛。 */
    private static final class Container extends ModContainer {

        private Container(String modId, String namespace) {
            super(Objects.requireNonNull(modId, "modId"), Objects.requireNonNull(namespace, "namespace"));
        }

        /**
         * 上游用它判断「这个容器是否持有某个模组实例」。我们还没有持有模组实例的容器，
         * 因此抛而不是返回 {@code false}——{@code false} 会被读成「查过了，不是它」。
         */
        @Override
        public boolean matches(Object mod) {
            throw new UnsupportedOperationException(
                    "本加载器还没有持有模组实例的容器（matches），不接受该调用: " + getModId());
        }

        /** 同上：没有实例可给，抛而不是返回 {@code null}（{@code null} 会被读成「这个模组没有实例」）。 */
        @Override
        public Object getMod() {
            throw new UnsupportedOperationException(
                    "本加载器还没有持有模组实例的容器（getMod），不接受该调用: " + getModId());
        }
    }
}
