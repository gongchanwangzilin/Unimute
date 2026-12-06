package dev.unimute.host;

import dev.unimute.failure.CapabilityGap;
import dev.unimute.failure.CapabilityGapCodes;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * 注册桥：把模组经 Forge 垫片登记的延迟项转进原版注册表，并把「真的进去了几条」记成台账。
 *
 * <p>为什么必须有这一层：Forge 模组登记的是 {@code DeferredRegister} 的延迟项，落地时刻由事件总线派发
 * {@code RegisterEvent} 决定。我们的事件总线还没接进启动路径，所以落地不能靠上游，只能由我们自己做——
 * 而且必须做得**可查**：每条落地留一行台账，落地失败带码记缺口，不许 catch 之后接着往下跑。
 *
 * <p>反射边界：本类属于应用加载器一侧，<b>不 import 任何垫片类型</b>（{@code net.minecraftforge.**}），
 * 也不 import 原版类型。原版入口一律用 {@code Class.forName(..., false, loader)} 在宿主加载器里按固定名字解析：
 * {@code net.minecraft.class_2378}（Registry）的 {@code method_10230(Registry, Identifier, Object)}、
 * {@code net.minecraft.class_7923}（BuiltInRegistries）里的注册表实例、{@code net.minecraft.class_2960}
 * （ResourceLocation）的 {@code (namespace, path)} 构造器。这样应用加载器侧的类加载器永远不需要看见游戏类型。
 *
 * <p>为什么注册表实例是「按自身的键」找的，不是按字段名找：原版字段名在 intermediary 里同样是混淆的
 * （{@code field_41177} 之类），拿字段名当判据等于把判据绑死在一张表上。这里遍历 {@code class_7923} 的静态字段，
 * 取每个值是 {@code class_2378} 的字段，读它自身的 {@code method_30517()}（ResourceKey）→
 * {@code method_29177()}（标识符），用标识符匹配「{@code minecraft:item}」这样的键。
 *
 * <p>三条不变式：
 * <ol>
 *   <li><b>只有真的调用成功才记台账</b>：{@link Landed} 的产生点在 {@code method_10230} 返回之后。</li>
 *   <li><b>每个延迟项要么落地要么有缺口</b>：两条路的记录都带码（{@link CapabilityGapCodes}），不新增码。</li>
 *   <li><b>输出顺序与遍历顺序无关</b>：台账按 (标识符, 注册表键) 排序，摘要行的 ids 取排序后的前三个。</li>
 * </ol>
 *
 * <p><b>证据口径</b>：单元夹具能证明的是「桥被调用」（账里有一条延迟项、缺口带码），不能证明「进了原版注册表」——
 * 后者要原版 {@code Bootstrap.bootStrap()} 跑过、注册表里有内容才谈得上，只能由真实启动给出。
 */
public final class RegistryBridge {

    /** 原版注册表接口（mojmap {@code net.minecraft.core.Registry}）。 */
    static final String VANILLA_REGISTRY = "net.minecraft.class_2378";

    /** 原版内建注册表集合（mojmap {@code net.minecraft.core.registries.BuiltInRegistries}）。 */
    static final String VANILLA_REGISTRIES = "net.minecraft.class_7923";

    /** 原版资源标识符（mojmap {@code net.minecraft.resources.ResourceLocation}）。 */
    static final String VANILLA_IDENTIFIER = "net.minecraft.class_2960";

    /** 原版注册表键（mojmap {@code net.minecraft.resources.ResourceKey}）。 */
    static final String VANILLA_RESOURCE_KEY = "net.minecraft.class_5321";

    /** {@code Registry.register(Registry, ResourceLocation, T)} 的 intermediary 名。 */
    static final String REGISTER_METHOD = "method_10230";

    /** {@code Registry#getKey()} 的 intermediary 名：返回这张表自己的 ResourceKey。 */
    static final String REGISTRY_KEY_METHOD = "method_30517";

    /**
     * {@code Registry#get(ResourceLocation)} 的 intermediary 名（取自索引 jar 的 {@code javap -p} 原样：
     * {@code public abstract java.lang.Object method_10223(net.minecraft.class_2960)}）。
     * 模组侧对应 {@code ForgeRegistries.X.getValue(id)}。
     */
    static final String REGISTRY_GET_METHOD = "method_10223";

    /**
     * {@code Registry#getKey(Object)} 的 intermediary 名（同上原样：
     * {@code public abstract net.minecraft.class_2960 method_10221(java.lang.Object)}）。
     * 模组侧对应 {@code ForgeRegistries.X.getKey(value)}。
     */
    static final String REGISTRY_GET_KEY_METHOD = "method_10221";

    /**
     * {@code Registry#entrySet()} 的 intermediary 名：{@code public abstract java.util.Set method_29722()}
     * （派生表 {@code mojmap-intermediary} 的 {@code net/minecraft/core/Registry} 行：
     * {@code entrySet} → {@code method_29722}，描述符 {@code ()Ljava/util/Set;}）。
     */
    static final String REGISTRY_ENTRIES_METHOD = "method_29722";

    /**
     * {@code ResourceKey.create(ResourceKey, ResourceLocation)} 的 intermediary 名：派生表里
     * {@code ResourceKey} 的 {@code create} 有两行，这一行描述符是
     * {@code (Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/resources/ResourceLocation;)Lnet/minecraft/resources/ResourceKey;}
     * → {@code method_29179}；另一行（两个 {@code ResourceLocation}）是 {@code method_29181}，按形参类型区分。
     */
    static final String RESOURCE_KEY_CREATE_METHOD = "method_29179";

    /** {@code ResourceKey#location()} 的 intermediary 名。 */
    static final String KEY_LOCATION_METHOD = "method_29177";

    /**
     * 注册表实例自报注册名的成员名：Forge 侧 {@code IForgeRegistry} 曾经有这个方法。
     *
     * <p>为什么要有这条退路：我们还没有 {@code ForgeRegistries}，夹具与将来的实现类用它把一个实例
     * 与自己那张表对上；只有它读不出、原版键也读不出时，才按能力缺口拒绝这一条（不猜表）。
     */
    static final String REGISTRY_NAME_METHOD = "registryKeyName";

    /** 落地失败（原版入口找不到 / 调用抛）的缺口码：属于「这个注册插槽我们还没接上」。 */
    static final String LANDING_GAP_CODE = CapabilityGapCodes.Code.REGISTRY_SLOT_UNSUPPORTED.code();

    /** 识不出目标注册表、或规则本身落地不了的缺口码：属于「调用可识别，但我们没有执行路径」。 */
    static final String UNMAPPED_GAP_CODE = CapabilityGapCodes.Code.REGISTRY_UNMAPPED.code();

    /** 原版标签键（mojmap {@code net.minecraft.tags.TagKey}）。 */
    static final String VANILLA_TAG_KEY = "net.minecraft.class_6862";

    /** 原版持有者集合（mojmap {@code net.minecraft.core.HolderSet}）。 */
    static final String VANILLA_HOLDER_SET = "net.minecraft.class_6885";

    /** 原版持有者（mojmap {@code net.minecraft.core.Holder}）。 */
    static final String VANILLA_HOLDER = "net.minecraft.class_6880";

    /**
     * {@code Registry#getTagNames()} 的 intermediary 名：{@code public abstract java.util.stream.Stream method_40273()}。
     *
     * <p>三处 Stream 零形参成员 {@code holders}/{@code getTags}/{@code getTagNames} 描述符完全相同，
     * 只能按「成员表里的位次」区分（同一份 jar 重映射，位次不变）：mojmap 第 39/40 行分别是
     * {@code getTags}/{@code getTagNames}，对应 intermediary 的 {@code method_40272}/{@code method_40273}。
     */
    static final String TAG_NAMES_METHOD = "method_40273";

    /**
     * {@code Registry#getTag(TagKey)} 的 intermediary 名：
     * {@code method_40266(net.minecraft.class_6862)Ljava/util/Optional;}——有这条标签就给 {@code HolderSet.Named}。
     */
    static final String TAG_METHOD = "method_40266";

    /**
     * {@code HolderSet#getRandomElement(RandomSource)} 的 intermediary 名：
     * {@code method_40243(net.minecraft.class_5819)Ljava/util/Optional;}。
     */
    static final String HOLDER_SET_RANDOM_METHOD = "method_40243";

    /** {@code HolderSet#stream()} 的 intermediary 名：{@code method_40239()Ljava/util/stream/Stream;}。 */
    static final String HOLDER_SET_STREAM_METHOD = "method_40239";

    /**
     * {@code Holder#value()} 的 intermediary 名：record 访问器 {@code comp_349()}。
     *
     * <p>为什么不按名字找：{@code class_6880} 里没有 {@code value} 这个名字，只有 {@code comp_349}——
     * 照 mojmap 名去反射会永远找不到，而那种「永远找不到」的判据会被当成「值不存在」。
     */
    static final String HOLDER_VALUE_METHOD = "comp_349";

    /** {@code TagKey.create(ResourceKey, ResourceLocation)} 的 intermediary 名：{@code method_40092}。 */
    static final String TAG_KEY_CREATE_METHOD = "method_40092";

    /** {@code TagKey#location()} 的 intermediary 名：record 访问器 {@code comp_327()}。 */
    static final String TAG_KEY_LOCATION_METHOD = "comp_327";

    /** 缺口台账里「我方」的归属名：查询失败是我们自己的视野缺口，不许写成任何一个模组的 id。 */
    static final String HOST_SELF = "unimute";

    /** 声明分量没接线时 {@code registered=} 的取值：这是「没量过」，不是数字 0。 */
    static final String UNKNOWN = "UNKNOWN";

    private static final Object LOCK = new Object();

    private static boolean installed;
    private static List<Pending> pendings = new ArrayList<>();
    private static List<HostRunner.Gap> recordedGaps = new ArrayList<>();
    /** 已记过的查询失败（表|查什么|原因）：查询可能每帧发生，缺口台账不许跟着涨。 */
    private static Set<String> recordedQueryGaps = new java.util.TreeSet<>();
    /** 最近一次算出的摘要行：崩溃页与界面读它，不另算。 */
    private static Summary lastSummary;
    private static Map<Long, Object> landedValues = new HashMap<>();

    /**
     * 本次运行的缺口首因账：同一条首因只展开一次（{@code #N} / {@code （同 #N）}），并在汇总里按首因分组计数。
     * 与 {@code pendings} 同寿命——一次运行一份，{@link #install()} 与 {@link #reset()} 都清空。
     */
    private static RootCauses rootCauses = new RootCauses();

    /** 「键 → 注册表实例」索引与产出它的加载器：同一个判断只算一次，换加载器才重算。 */
    private static volatile Map<String, Object> vanillaIndex;

    private static volatile ClassLoader vanillaIndexLoader;
    private static long nextHandle = 1L;

    private RegistryBridge() {}

    /**
     * 一条等待落地的延迟项。
     *
     * @param handle    句柄：{@code RegistryObject} 靠它来问「我落地了吗」
     * @param modId     归属模组（调用线程上的模组上下文，取不到时退回命名空间）
     * @param registryId 目标注册表的键（{@code minecraft:item} 这类），落地时才解析
     * @param factory   造注册值的工厂：落地那一刻才调用，与上游 {@code DeferredRegister} 一致
     */
    record Pending(
            long handle,
            String modId,
            String namespace,
            String path,
            Object registry,
            Supplier<?> factory,
            String declaration) {

        Pending {
            Objects.requireNonNull(modId, "pending.modId");
            Objects.requireNonNull(namespace, "pending.namespace");
            Objects.requireNonNull(path, "pending.path");
            Objects.requireNonNull(factory, "pending.factory");
            Objects.requireNonNull(declaration, "pending.declaration");
        }
    }

    /** 一条真的落进原版注册表的注册：三个字段用来回答「哪个项、进哪张表、谁注册的」。 */
    public record Landed(String registryId, String identifier, String modId) {

        public Landed {
            Objects.requireNonNull(registryId, "landed.registryId");
            Objects.requireNonNull(identifier, "landed.identifier");
            Objects.requireNonNull(modId, "landed.modId");
        }

        /** 台账行：{@code registry registered <id> kind=<注册表键> mod=<模组>}。 */
        public String line() {
            return "registry registered " + identifier + " kind=" + registryId + " mod=" + modId;
        }
    }

    /** 一次落地的结论：真的进去的条目 + 全部带码的缺口。 */
    public record Result(List<Landed> landed, List<HostRunner.Gap> gaps) {

        public Result {
            landed = List.copyOf(landed);
            gaps = List.copyOf(gaps);
        }
    }

    /**
     * 启动摘要的七项行 + 台账。
     *
     * <p>七项必须同一次取出、一行打印：分开取会印出自相矛盾的行（一条写着 matched=3、另一条写着 0 条注册）。
     *
     * <p><b>两条轴，不许折成一个数。</b>{@code scanned}/{@code matched}/{@code blocked}/
     * {@code executable}/{@code unmatched} 描述的是**我们看见了什么**（静态站点）；
     * {@code registered}/台账描述的是**运行期真的调用成功了几条**（延迟项由模组字节码在运行期登记，
     * 一条站点可能对应多个落地项，也可能一个都不落地）。把两条轴相加，就等于把「我们看见了声明」
     * 算成「模组的东西进了注册表」。
     *
     * <p>静态轴内部有一条算得平的等式：{@code matched == executable + blocked}——
     * 每个命中的站点要么我们今天有执行路径（{@code executable}），要么在缺口里有一条点名它（{@code blocked}）。
     * 两栏由两处代码各自算出（{@code executable} 读种类判据，{@code blocked} 数真正产出的缺口），
     * 所以这条等式有内容：某个种类被判成没执行路径却不产缺口（藏账），或者产了缺口其实是可执行的种类，
     * 都会在这里当场抛。
     *
     * @param scanned    扫过的类数
     * @param matched    命中规则表的注册站点数
     * @param executable 其中我们今天有执行路径的站点数
     * @param blocked    其中进了缺口台账、逐条点名的站点数
     * @param unmatched  看起来像注册、但规则表没覆盖的调用数
     * @param landed     真的进了原版注册表的条目（{@code registered} 就是它的大小，不是扫描数）
     */
    /** 这一行是谁算的。两栏都要印：只印 {@code path} 仍可能把 {@code registered=0} 读成「扫描到 0 个」。 */
    public enum Route {
        /** 命令行路径：{@code HostRunner.execute} 跑过一次完整的绑定与落地。 */
        CLI("cli"),
        /** 游戏内路径：加载期只做扫描，落地要等引导跑过、延迟项在入口点里登记之后。 */
        GAME("game");

        private final String text;

        Route(String text) {
            this.text = text;
        }

        public String text() {
            return text;
        }
    }

    /** 落地这件事到底做没做：{@code pending} 是自证的话，读的人不必从 0 里猜。 */
    public enum Landing {
        DONE("done"),
        PENDING("pending");

        private final String text;

        Landing(String text) {
            this.text = text;
        }

        public String text() {
            return text;
        }
    }

    public record Summary(
            int scanned,
            int matched,
            int executable,
            int blocked,
            int unmatched,
            List<Landed> landed,
            Route route,
            Landing landing,
            boolean declarationsWired) {

        /** 老调用点（只有计数与落地条目）：按命令行路径、落地已完成，与这条接口出现时唯一的形态一致。 */
        public Summary(int scanned, int matched, int executable, int blocked, int unmatched, List<Landed> landed) {
            this(scanned, matched, executable, blocked, unmatched, landed, Route.CLI, Landing.DONE);
        }

        /** 已知从未接线之外的一切调用点：声明分量来自真实扫描/读回。 */
        public Summary(
                int scanned,
                int matched,
                int executable,
                int blocked,
                int unmatched,
                List<Landed> landed,
                Route route,
                Landing landing) {
            this(scanned, matched, executable, blocked, unmatched, landed, route, landing, true);
        }

        /**
         * 同一批计数，但三个声明分量是占位的（装配点还没接线）。
         *
         * <p>为什么不直接印 {@code registered=0}：那个 0 的来源是「我们没把声明给进来」，不是「没有注册项落地」。
         * 两者在没有声明输入时长得一模一样，而空输入永远给出一个合法的结论——这正是要消掉的假零。
         */
        public Summary withDeclarationsUnwired() {
            return new Summary(
                    scanned, matched, executable, blocked, unmatched, landed, route, landing, false);
        }

        /** 三个声明分量是不是真的量过；未接线时 {@code registered} 是「没量」而不是「是 0」。 */
        public boolean declarationsWired() {
            return declarationsWired;
        }

        public Summary {
            if (scanned < 0 || matched < 0 || unmatched < 0 || executable < 0 || blocked < 0) {
                throw new IllegalArgumentException("注册摘要的计数不得为负: scanned=" + scanned
                        + " matched=" + matched + " executable=" + executable + " blocked=" + blocked
                        + " unmatched=" + unmatched);
            }
            Objects.requireNonNull(route, "summary.route");
            Objects.requireNonNull(landing, "summary.landing");
            if (matched != executable + blocked) {
                throw new IllegalArgumentException("命中的注册站点必须要么可执行、要么在缺口里被点名: matched="
                        + matched + " executable=" + executable + " blocked=" + blocked);
            }
            landed = List.copyOf(landed);
        }

        /**
         * 摘要行：{@code registry scanned=… matched=… blocked=… executable=… unmatched=… registered=… ids=<前三个>}。
         *
         * <p>{@code blocked=}/{@code executable=} 紧跟 {@code matched=}，是为了让
         * {@code matched == blocked + executable} 在一行里就能验，不用去翻缺口清单。
         */
        public String line() {
            return "registry scanned=" + scanned + " matched=" + matched + " blocked=" + blocked
                    + " executable=" + executable + " unmatched=" + unmatched
                    + " registered=" + (declarationsWired ? Integer.toString(landed.size()) : UNKNOWN)
                    + " ids=" + ids()
                    + " path=" + route.text() + " landing=" + landing.text();
        }

        /** 台账（逐条落地行），顺序与 {@link #landed()} 一致。 */
        public List<String> ledger() {
            List<String> lines = new ArrayList<>();
            for (Landed entry : landed) {
                lines.add(entry.line());
            }
            return List.copyOf(lines);
        }

        /** 前三个标识符，逗号分隔；一条都没落地时是空串而不是省略整行——空着不打才是藏账。 */
        private String ids() {
            StringBuilder joined = new StringBuilder();
            for (Landed entry : landed.subList(0, Math.min(3, landed.size()))) {
                if (!joined.isEmpty()) {
                    joined.append(',');
                }
                joined.append(entry.identifier());
            }
            return joined.toString();
        }
    }

    /**
     * 把若干次类文件扫描折成一份摘要——**唯一一份折算式**，两条路径（游戏内加载 / 命令行加载）都走它。
     *
     * <p>两处各写一遍计数，就会出现「一条路径说 matched=3、另一条说 2」而谁都没错的情形；
     * 这类数字是对外的证据，不许有两个算法。
     *
     * @param scans  逐个制品的扫描结果（顺序无关：全部是求和与计数）
     * @param landed 此刻真的落进原版注册表的条目；还没落地就是空表，{@code registered=0} 是实情
     */
    static Summary survey(
            List<RegistrySiteScanner.Scan> scans, List<Landed> landed, Route route, Landing landing) {
        int scanned = 0;
        int matched = 0;
        int executable = 0;
        int blocked = 0;
        int unmatched = 0;
        for (RegistrySiteScanner.Scan sites : scans) {
            // 没扫过的那一份不计入任何一个计数：它的 0 不是结论，而它缺席这件事已经按模组落了
            // NESTED_JAR_UNSUPPORTED 缺口（一条制品的视野限制一条记录，不在这里再编一个 0）。
            if (!sites.scannedSites()) {
                continue;
            }
            scanned += sites.scannedClasses();
            matched += sites.matched().size();
            unmatched += sites.unmatched().size();
            for (RegistrySiteScanner.Site site : sites.matched()) {
                if (site.kind().executable()) {
                    executable++;
                } else {
                    blocked++;
                }
            }
        }
        return new Summary(scanned, matched, executable, blocked, unmatched, landed, route, landing);
    }

    /** 本次加载产出的摘要行，供崩溃页与界面复用；还没算过时为空。 */
    static Optional<String> summaryLine() {
        synchronized (LOCK) {
            return Optional.ofNullable(lastSummary == null ? null : lastSummary.line());
        }
    }

    /** 记下本次摘要：崩溃页正文要原样印这一行，不许在那里另算一个数字。 */
    static void remember(Summary summary) {
        synchronized (LOCK) {
            lastSummary = summary;
        }
    }

    /**
     * 入口点跑完之后的那一步（游戏内路径把「落地」挂在这里）。
     *
     * <p>为什么是这个位置：延迟项的登记发生在入口点里，而落进原版注册表要求引导已经跑过——
     * 两个条件都成立的那一刻，只有入口点刚跑完这一格。挂早了注册表还没装填完，挂晚（Main 之后）玩家已经在用了。
     */
    private static Runnable afterEntrypoints;

    /** 登记这一次「入口点之后」的动作；上一次没跑的登记在这里被替换，不累积。 */
    static void armAfterEntrypoints(Runnable step) {
        synchronized (LOCK) {
            afterEntrypoints = step;
        }
    }

    /**
     * 由入口点触发器在跑完之后叫一次。
     *
     * <p>先取走再执行：落地本身可能抛（那是我们的缺陷），抛了也不许留着一份登记等下一次误跑。
     */
    static void runAfterEntrypoints() {
        Runnable step;
        synchronized (LOCK) {
            step = afterEntrypoints;
            afterEntrypoints = null;
        }
        if (step != null) {
            step.run();
        }
    }

    /** 本次运行换上全新的一套账（上一次的延迟项与缺口不带过来）。 */
    static void install() {
        synchronized (LOCK) {
            installed = true;
            pendings = new ArrayList<>();
            recordedGaps = new ArrayList<>();
            recordedQueryGaps = new java.util.TreeSet<>();
            landedValues = new HashMap<>();
            lastSummary = null;
            afterEntrypoints = null;
            nextHandle = 1L;
            rootCauses = new RootCauses();
        }
    }

    /** 本次运行结束：清掉静态面，避免下一次运行读到上一次的账。 */
    static void reset() {
        synchronized (LOCK) {
            installed = false;
            pendings = new ArrayList<>();
            recordedGaps = new ArrayList<>();
            recordedQueryGaps = new java.util.TreeSet<>();
            landedValues = new HashMap<>();
            lastSummary = null;
            afterEntrypoints = null;
            nextHandle = 1L;
            rootCauses = new RootCauses();
        }
    }

    /**
     * 登记一条延迟项（由 {@code DeferredRegister.register(String, Supplier)} 调用）：只记账，不落地。
     *
     * @return 句柄，{@code RegistryObject} 用它问落地状态
     */
    public static long deferred(String namespace, String path, Object registry, Supplier<?> factory) {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(factory, "factory");
        synchronized (LOCK) {
            requireInstalled();
            long handle = nextHandle++;
            String modId = modIdOf(namespace);
            pendings.add(new Pending(
                    handle, modId, namespace, path, registry, factory,
                    "DeferredRegister#" + namespace + ":" + path));
            return handle;
        }
    }

    /**
     * 立刻落一条（由垫片 {@code net.minecraftforge.registries.RegisterEvent} 调用）：走 {@link #landOne}
     * 同一条落地路，不另写一份注册逻辑。
     *
     * <p>为什么需要它：{@code RegisterEvent#register} 的语义就是「现在写进这张表」，而延迟项那条路是「先记账、
     * 等落地时刻」。两者共用同一个落地实现与同一条缺口出口，只是触发时点不同。
     * 落不成时缺口进 {@code recordedGaps}，随报告逐条打印——不吞、不 no-op。
     */
    public static void registerNow(Object registry, String namespace, String path, Supplier<?> factory) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(factory, "factory");
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            throw new IllegalStateException("registerNow 时 TCCL 为空：原版类型只能在宿主加载器里解析，"
                    + "拿应用加载器去解析会把游戏类装成第二份");
        }
        String declaration = "RegisterEvent#" + namespace + ":" + path;
        Pending pending = new Pending(0L, modIdOf(namespace), namespace, path, registry, factory, declaration);
        List<Landed> landed = new ArrayList<>();
        List<HostRunner.Gap> gaps = new ArrayList<>();
        try {
            landOne(loader, registerMethod(loader), vanillaRegistries(loader), pending, landed, gaps);
        } catch (Absent absent) {
            refuseLanding(gaps, pending, absent.code, absent.detail);
        }
        if (landed.isEmpty() && gaps.isEmpty()) {
            throw new IllegalStateException("registerNow 既没落地也没记缺口：" + declaration
                    + " —— 这条注册会凭空消失");
        }
        if (!gaps.isEmpty()) {
            synchronized (LOCK) {
                recordedGaps.addAll(gaps);
            }
        }
    }

    /**
     * 延迟项落地时刻（由 {@code DeferredRegister.register(IEventBus)} 调用）：我们的事件总线还没接进启动路径，
     * 这一路产出带码的缺口并点名 {@code DeferredRegister@<modId>}，绝不 no-op 静默通过。
     */
    public static void deferredToBus(String namespace, int deferredEntries) {
        Objects.requireNonNull(namespace, "namespace");
        synchronized (LOCK) {
            requireInstalled();
            String modId = modIdOf(namespace);
            String declaration = "DeferredRegister@" + modId + " 的 " + deferredEntries + " 条延迟项（" + namespace + "）";
            recordedGaps.add(gap(
                    UNMAPPED_GAP_CODE,
                    modId,
                    declaration,
                    declaration,
                    "延迟项要等事件总线派发 RegisterEvent 才落地，我们的事件总线还没接进启动路径；"
                            + "这些项由注册桥直接落地并单独记账"));
        }
    }

    /**
     * 可选标签的默认成员落地时刻（由 {@code DeferredRegister#register(IEventBus)} 调用）。
     *
     * <p>与延迟项同一处缺口、同一个码：这批默认值要等标签加载时才用得上，而我们没有那条路径。
     * 单独记一行，是因为「有 N 条延迟项」与「另有 M 条标签默认值」是两件事实——并进一行之后，
     * 读日志的人会以为标签默认值已经处理过了。
     */
    public static void deferredOptionalTags(String namespace, int tags, int members) {
        Objects.requireNonNull(namespace, "namespace");
        synchronized (LOCK) {
            requireInstalled();
            String modId = modIdOf(namespace);
            String declaration = "DeferredRegister@" + modId + " 的可选标签默认值 " + tags + " 个标签 / "
                    + members + " 条成员（" + namespace + "）";
            recordedGaps.add(gap(
                    UNMAPPED_GAP_CODE,
                    modId,
                    declaration,
                    declaration,
                    "可选标签的默认成员要在标签加载时并入，我们还没有标签加载这条路径；"
                            + "这批默认值当前只记账、不落地"));
        }
    }

    /**
     * 某个垫片成员被调用、而我们实现不了它（缺口码 {@link HostFailure#SHIM_MEMBER_UNIMPLEMENTED}）。
     *
     * <p>记一行再抛：抛出点给的是「这一次调用失败了」，台账给的是「本次启动放弃了哪些能力」。
     * 只抛不记，玩家看到的是一行异常；只记不抛，模组会拿着假值继续走。
     */
    public static void shimMemberUnimplemented(String namespace, String member, String capability) {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(member, "member");
        synchronized (LOCK) {
            requireInstalled();
            String modId = modIdOf(namespace);
            String declaration = member + "@" + modId;
            recordedGaps.add(gap(
                    HostFailure.SHIM_MEMBER_UNIMPLEMENTED,
                    modId,
                    declaration,
                    declaration,
                    "这个成员已在垫片上声明（链接得过），但它需要 " + capability + "，我们还没有这一块；"
                            + "调用处按同一码抛 UnsupportedOperationException，不返回假值"));
        }
    }

    /**
     * 只给用例读：本次运行记下的缺口行。
     *
     * <p><b>产品路径不调</b>——产品读的是 {@link #survey} / {@link #summaryLine} 那一份，
     * 两者都由同一个 {@code recordedGaps} 派生，不会出现两份事实。
     */
    static List<HostRunner.Gap> gapsForTest() {
        synchronized (LOCK) {
            return List.copyOf(recordedGaps);
        }
    }

    /** 只给用例读：已落地的句柄 → 值。产品路径不调（产品走 {@link #landedValue}）。 */
    static Map<Long, Object> landedValuesForTest() {
        synchronized (LOCK) {
            return Map.copyOf(landedValues);
        }
    }

    /** 一个句柄对应的落地值；没落地时是空的（{@code RegistryObject#get()} 据此按上游语义抛 NPE）。 */
    public static Optional<Object> landedValue(long handle) {
        synchronized (LOCK) {
            return Optional.ofNullable(landedValues.get(handle));
        }
    }

    /**
     * 按注册表键（{@code minecraft:item}）取这一次运行的原版注册表实例。
     *
     * <p>这是 <b>读</b> 的那一面：{@code ForgeRegistries.ITEMS.getValue(id)} 这类调用要的是一张真表，
     * 不是空表也不是 null。索引与落地用的是同一份 {@link #vanillaRegistries(ClassLoader)}——
     * 「哪个字段是哪张表」只许有一份判断，两处各算一遍必然在某天分叉。
     *
     * @return 表实例；这张表不存在（或是本版本没有的注册表）时为空
     */
    public static Optional<Object> registryByName(String registryName) {
        Objects.requireNonNull(registryName, "registryName");
        return Optional.ofNullable(registryIndex().get(registryName));
    }

    /**
     * 表里按标识符取值。
     *
     * @return 注册到那个标识符的值；**表里没有这一条时为空**（上游 {@code getValue} 此时给 null，
     *         「没有」是真实答案，不是我们的缺口）
     */
    public static Optional<Object> valueOf(String registryName, String namespace, String path) {
        Object registry = registryByName(registryName).orElseThrow(() -> absentQuery(
                registryName, namespace + ":" + path, "本版本没有这张原版注册表"));
        ClassLoader loader = requireLoader();
        Object identifier = vanillaIdentifier(loader, namespace, path);
        Method get = method(load(loader, VANILLA_REGISTRY), REGISTRY_GET_METHOD,
                load(loader, VANILLA_IDENTIFIER));
        return Optional.ofNullable(invoke(get, registry, identifier));
    }

    /**
     * 一个值在某张表里的键。
     *
     * @return 那条值的标识符；值不在这张表里时为空（上游 {@code getKey} 此时给 null）
     */
    public static Optional<Object> keyOf(String registryName, Object value) {
        Objects.requireNonNull(value, "value");
        Object registry = registryByName(registryName).orElseThrow(() -> absentQuery(
                registryName, "值 " + valueName(value), "本版本没有这张原版注册表"));
        ClassLoader loader = requireLoader();
        Method key = method(load(loader, VANILLA_REGISTRY), REGISTRY_GET_KEY_METHOD, Object.class);
        return Optional.ofNullable(invoke(key, registry, value));
    }

    /**
     * 模板入口的另一种形态：句柄要「全部键 / 全部值 / 全部条目」时读这张表的 {@code entrySet()}。
     *
     * <p>为什么三样都从 {@code entrySet} 一处取：{@code getKeys} / {@code getValues} / {@code getEntries} 三者
     * 必须描述**同一份内容**，分三条反射路径去读就会出现「键表里有它、值表里没有」这种自相矛盾的行。
     * 这也符合上游 {@code IForgeRegistry}:48-50 的语义——它们本来就是同一张表的三面。
     *
     * @return 这一次运行里那张表的 {@code entrySet()}（**活视图**，调用方要复制成不可变集合再交出去）；
     *         表不存在或宿主没挂上时带码抛（与 {@link #valueOf} 同一口径）
     */
    public static Set<?> entriesOf(String registryName) {
        Objects.requireNonNull(registryName, "registryName");
        Object registry = registryByName(registryName).orElseThrow(() -> absentQuery(
                registryName, "全部条目", "本版本没有这张原版注册表"));
        ClassLoader loader = requireLoader();
        Method entries = method(load(loader, VANILLA_REGISTRY), REGISTRY_ENTRIES_METHOD);
        Object raw = invoke(entries, registry);
        if (!(raw instanceof Set<?> set)) {
            throw new Absent(LANDING_GAP_CODE, "注册表 " + registryName + " 的 " + REGISTRY_ENTRIES_METHOD
                    + "() 返回的不是 Set（拿到 " + (raw == null ? "null" : raw.getClass().getName())
                    + "）：我们的 intermediary 名与这一份客户端 jar 对不上");
        }
        return set;
    }

    /** 这张表自身的注册表键（{@code ResourceKey}）；表不存在或读不到时带码抛。 */
    public static Object registryKeyOf(String registryName) {
        Objects.requireNonNull(registryName, "registryName");
        Object registry = registryByName(registryName).orElseThrow(() -> absentQuery(
                registryName, "这张表自身的注册表键", "本版本没有这张原版注册表"));
        ClassLoader loader = requireLoader();
        return invoke(method(load(loader, VANILLA_REGISTRY), REGISTRY_KEY_METHOD), registry);
    }

    /**
     * 把一个标识符包成这张表的 {@code ResourceKey}（上游 {@code Registry#getResourceKey} 用的就是这个形态）。
     *
     * <p>按「形参类型」找静态入口，不按名字猜：{@code ResourceKey} 里有两个同名 {@code create}，
     * 只按名字找会命中「两个 ResourceLocation」那一条，编出来的键指向错误的表。
     */
    public static Object resourceKeyOf(String registryName, Object identifier) {
        Objects.requireNonNull(identifier, "identifier");
        Object registryKey = registryKeyOf(registryName);
        ClassLoader loader = requireLoader();
        Class<?> resourceKeyType = load(loader, VANILLA_RESOURCE_KEY);
        Class<?> identifierType = load(loader, VANILLA_IDENTIFIER);
        for (Method candidate : resourceKeyType.getMethods()) {
            Class<?>[] parameters = candidate.getParameterTypes();
            if (candidate.getName().equals(RESOURCE_KEY_CREATE_METHOD)
                    && Modifier.isStatic(candidate.getModifiers())
                    && parameters.length == 2
                    && parameters[0] == resourceKeyType
                    && parameters[1] == identifierType) {
                return invoke(candidate, null, registryKey, identifier);
            }
        }
        throw new Absent(LANDING_GAP_CODE, "宿主加载器里的 " + VANILLA_RESOURCE_KEY
                + " 没有静态入口 " + RESOURCE_KEY_CREATE_METHOD
                + "(ResourceKey, ResourceLocation)，包不出 ResourceKey");
    }

    /**
     * 一张表里**已绑定**的标签名（{@code TagKey} 实例，例如 {@code #minecraft:planks} 那个键）。
     *
     * <p>为什么空集合是**真值**而不是缺口：标签由数据包绑定，绑定之前原版这一层本来就没有名字，
     * 上游 {@code Registry#getTagNames()} 这时也返回空流。这里照抄上游，不把「还没绑定」说成「我们没取到」；
     * 只有「这张表不存在」或「宿主没挂上」才带码抛——那两种情形下的空集合会被模组读成「这个标签没有人用」。
     */
    public static Set<Object> tagNamesOf(String registryName) {
        Objects.requireNonNull(registryName, "registryName");
        Object registry = requireRegistry(registryName, "标签名");
        ClassLoader loader = requireLoader();
        Object raw = invoke(method(load(loader, VANILLA_REGISTRY), TAG_NAMES_METHOD), registry);
        java.util.LinkedHashSet<Object> names = new java.util.LinkedHashSet<>();
        if (raw instanceof java.util.stream.Stream<?> stream) {
            stream.forEach(names::add);
            return Set.copyOf(names);
        }
        throw absentQuery(registryName, "标签名", "Registry." + TAG_NAMES_METHOD
                + "() 返回的不是 Stream（拿到 " + (raw == null ? "null" : raw.getClass().getName())
                + "）：我们的 intermediary 名与这一份客户端 jar 对不上");
    }

    /**
     * 一张表里某个标签的持有者集合。
     *
     * @return 标签已绑定时的 {@code HolderSet.Named}；标签存在但还没绑定（没有数据包）时为空——
     *         这是上游 {@code Registry#getTag} 的同一个答案，模组据此走 {@code isBound()==false} 那一支
     */
    public static Optional<Object> tagOf(String registryName, Object tagKey) {
        Objects.requireNonNull(tagKey, "tagKey");
        Object registry = requireRegistry(registryName, "标签 " + tagKeyText(tagKey));
        ClassLoader loader = requireLoader();
        Object raw = invoke(
                method(load(loader, VANILLA_REGISTRY), TAG_METHOD, load(loader, VANILLA_TAG_KEY)),
                registry, tagKey);
        if (raw instanceof Optional<?> optional) {
            return optional.map(value -> (Object) value);
        }
        throw absentQuery(registryName, "标签 " + tagKeyText(tagKey), "Registry." + TAG_METHOD
                + "(TagKey) 返回的不是 Optional（拿到 " + (raw == null ? "null" : raw.getClass().getName())
                + "）：我们的 intermediary 名与这一份客户端 jar 对不上");
    }

    /**
     * 一个持有者集合里的值（按集合自己的顺序，逐个 {@code Holder#value()} 取出来）。
     *
     * <p>用 {@code stream()} 而不是 {@code iterator()}：{@code class_6885} 的 {@code iterator()} 来自
     * {@code Iterable} 的默认实现，而 {@code stream()} 在它自己的成员表里（{@code method_40239}），
     * 名字是按位次核对过的。
     */
    public static List<Object> tagValues(Object holderSet) {
        Objects.requireNonNull(holderSet, "holderSet");
        ClassLoader loader = requireLoader();
        Object raw = invoke(
                method(load(loader, VANILLA_HOLDER_SET), HOLDER_SET_STREAM_METHOD), holderSet);
        if (!(raw instanceof java.util.stream.Stream<?> holders)) {
            throw new Absent(LANDING_GAP_CODE, "HolderSet." + HOLDER_SET_STREAM_METHOD
                    + "() 返回的不是 Stream（拿到 " + (raw == null ? "null" : raw.getClass().getName()) + "）");
        }
        java.lang.reflect.Method value = method(load(loader, VANILLA_HOLDER), HOLDER_VALUE_METHOD);
        List<Object> values = new java.util.ArrayList<>();
        holders.forEach(holder -> values.add(invoke(value, holder)));
        return List.copyOf(values);
    }

    /**
     * 标签里的一个随机值：走原版 {@code HolderSet#getRandomElement(RandomSource)} 那一条，
     * 不在我们这边另写一份抽样（那样同一个随机源会给出与上游不同的序列）。
     *
     * @return 标签已绑定且非空时的一个值；未绑定或空标签时为空
     */
    public static Optional<Object> tagRandomValue(String registryName, Object tagKey, Object randomSource) {
        Objects.requireNonNull(tagKey, "tagKey");
        Objects.requireNonNull(randomSource, "randomSource");
        Optional<Object> holderSet = tagOf(registryName, tagKey);
        ClassLoader loader = requireLoader();
        java.lang.reflect.Method pick = method(
                load(loader, VANILLA_HOLDER_SET), HOLDER_SET_RANDOM_METHOD, load(loader, "net.minecraft.class_5819"));
        java.lang.reflect.Method value = method(load(loader, VANILLA_HOLDER), HOLDER_VALUE_METHOD);
        return holderSet
                .map(set -> invoke(pick, set, randomSource))
                .filter(Optional.class::isInstance)
                .map(picked -> ((Optional<?>) picked).orElse(null))
                .filter(Objects::nonNull)
                .map(holder -> invoke(value, holder));
    }

    /**
     * 把 {@code namespace:path} 包成这张表的标签键（{@code TagKey.create(registryKey, id)}）。
     *
     * <p>按「名字 + 形参个数 + static」找：{@code TagKey} 里还有一个同名的实例方法
     * {@code isFor(ResourceKey)}，按形参类型查会命中错的成员。
     */
    public static Object tagKeyOf(String registryName, Object identifier) {
        Objects.requireNonNull(identifier, "identifier");
        Object registryKey = registryKeyOf(registryName);
        ClassLoader loader = requireLoader();
        for (java.lang.reflect.Method candidate : load(loader, VANILLA_TAG_KEY).getMethods()) {
            if (candidate.getName().equals(TAG_KEY_CREATE_METHOD)
                    && java.lang.reflect.Modifier.isStatic(candidate.getModifiers())
                    && candidate.getParameterCount() == 2) {
                return invoke(candidate, null, registryKey, identifier);
            }
        }
        throw absentQuery(registryName, String.valueOf(identifier),
                "TagKey 里没有静态入口 " + TAG_KEY_CREATE_METHOD + "(ResourceKey, ResourceLocation)");
    }

    /** 标签键的人话形态（{@code #namespace:path}）：台账与异常里都用它，别让人去猜一个 {@code TagKey} 是什么。 */
    public static String tagKeyText(Object tagKey) {
        ClassLoader loader = requireLoader();
        Object location = invoke(method(load(loader, VANILLA_TAG_KEY), TAG_KEY_LOCATION_METHOD), tagKey);
        return "#" + location;
    }

    /** 一张表本身；不存在时带码抛，并且台账里留一条指名「哪张表、查什么、为什么没有」。 */
    private static Object requireRegistry(String registryName, String what) {
        return registryByName(registryName).orElseThrow(() -> absentQuery(
                registryName, what, "本版本没有这张原版注册表"));
    }

    /**
     * 一次**查询**答不出时的异常：消息里带码、带表名、带被查的键、带原因。
     *
     * <p>为什么查询失败也要进缺口台账：这些查询发生在模组代码里，异常会顺着模组自己的栈抛出去，
     * 玩家只看到一段模组的栈；台账里那一条才是我们能负责的形态——「哪个表、哪个键、为什么没有」。
     * 同一次运行里同一组三元组只记一条（查询可能每帧发生），台账不跟着涨。
     */
    private static Absent absentQuery(String registryName, String what, String reason) {
        recordQueryGap(registryName, what, reason);
        return new Absent(LANDING_GAP_CODE, "注册表 " + registryName + " 查 " + what + " 答不出：" + reason);
    }

    private static void recordQueryGap(String registryName, String what, String reason) {
        synchronized (LOCK) {
            if (!recordedQueryGaps.add(registryName + "|" + what + "|" + reason)) {
                return;
            }
            recordedGaps.add(gap(LANDING_GAP_CODE, HOST_SELF, what, registryName, reason));
        }
    }

    /** 值的人话形态：用类名，不用 {@code Object#toString}（模组可以把它写成任何东西，甚至抛）。 */
    private static String valueName(Object value) {
        return value.getClass().getName();
    }

    /**
     * 投递 {@code FMLCommonSetupEvent}：模组的 {@code event.enqueueWork(...)} 与通用初始化回调在这里真正被执行。
     *
     * <p><b>为什么由本类发起</b>：事件类型 {@code net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent} 由
     * 宿主加载器独占定义，父加载器引用它就是两个不同的 {@code Class}。本类早就是那条边界的唯一反射入口
     * （{@code load}/{@code method}/{@code invoke}），所以投递也挂在这里，不另造一个反射帮工。
     *
     * <p><b>投递方式</b>（与上游一致的那部分）：<b>按模组各投一次</b>，每次事件的
     * {@code ModContainer} 就是那个模组的容器——监听器里写
     * {@code if (event.getContainer().getModId().equals("mymod"))} 的模组能在自己那一次命中。
     * 单总线上做到这一点靠 {@code EventDispatch.postModBus}：投 N 次，但每次只派发给「登记时模组上下文
     * 就是这个 id」的监听器，所以没有监听器会收到重复投递。
     *
     * <p><b>仍然与上游不同的两处，写进返回值那一行</b>：
     * <ol>
     *   <li>上游每个模组有自己的 mod bus 对象；我们全进程一个 {@code ForgeEventBus.INSTANCE}，
     *       {@code bus == otherBus} 这类身份比较在两模组之间会成立（上游为假）；</li>
     *   <li>{@code owner} 为空的登记项（宿主/集成自己登记、当时没有模组上下文）收不到按模组投递的事件，
     *       条数单独报出来（{@code ownerless=}），不静默。</li>
     * </ol>
     *
     * @param modIds 这一次要为其投递的模组 id（按启动计划给出，顺序即投递顺序）
     * @return 一行自证（投了几个模组、可收的监听器总数、多少条没有归属），供启动摘要打印
     */
    public static String postCommonSetup(java.util.Collection<String> modIds) {
        ClassLoader loader = requireLoader();
        Class<?> eventType = load(loader, "net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent");
        Class<?> stageType = load(loader, "net.minecraftforge.fml.ModLoadingStage");
        Class<?> containerType = load(loader, "net.minecraftforge.fml.ModContainer");
        Class<?> containers = load(loader, "dev.unimute.host.shims.ForgeModContainers");
        Method forMod = method(containers, "forMod", String.class);
        Object stage = stageOf(stageType, "COMMON_SETUP");
        int posted = 0;
        int canceled = 0;
        for (String modId : modIds) {
            Object container = invoke(forMod, null, modId);
            Object event = construct(eventType, containerType, container, stage);
            if (EventDispatch.postModBus(modId, event)) {
                canceled++;
            }
            posted++;
        }
        return "forge-lifecycle stage=COMMON_SETUP mods=" + modIds.size() + " posted=" + posted
                + " canceled=" + canceled + " listeners=" + EventDispatch.subscribers().size()
                + " ownerless=" + EventDispatch.ownerless()
                + " divergence=上游每模组一条 mod bus（身份不等），我们单总线按 owner 过滤投递";
    }

    /** {@code ModLoadingStage} 的常量按名字取：按序号取会在上游插入常量时静默错位。 */
    private static Object stageOf(Class<?> stageType, String name) {
        Object[] constants = stageType.getEnumConstants();
        if (constants == null) {
            throw new Absent(LANDING_GAP_CODE, stageType.getName() + " 不是枚举，取不到 " + name);
        }
        for (Object constant : constants) {
            if (constant instanceof Enum<?> value && value.name().equals(name)) {
                return constant;
            }
        }
        throw new Absent(LANDING_GAP_CODE,
                "ModLoadingStage 里没有常量 " + name + "：我们的垫片与这一份 Forge API 面对不上");
    }

    /** 按「容器 + 阶段」构造生命周期事件：形参类型精确匹配，避免命中同名的其它构造器。 */
    private static Object construct(Class<?> eventType, Class<?> containerType, Object container, Object stage) {
        for (Constructor<?> candidate : eventType.getConstructors()) {
            Class<?>[] parameters = candidate.getParameterTypes();
            if (parameters.length == 2 && parameters[0] == containerType
                    && parameters[1] == stage.getClass()) {
                try {
                    return candidate.newInstance(container, stage);
                } catch (InstantiationException | IllegalAccessException | InvocationTargetException failed) {
                    throw new Absent(LANDING_GAP_CODE, "构造 " + eventType.getName() + " 失败：" + failed);
                }
            }
        }
        throw new Absent(LANDING_GAP_CODE, eventType.getName() + " 没有 (ModContainer, ModLoadingStage) 构造器："
                + "我们的垫片与上游形状不一致");
    }

    /** 造一个原版标识符实例（{@code namespace:path}）；句柄返回 {@code ResourceLocation} 时用它，避免自己拼字段。 */
    public static Object identifierOf(String namespace, String path) {
        return vanillaIdentifier(requireLoader(), namespace, path);
    }

    /** 「键 → 注册表实例」索引，按加载器缓存：同一进程换加载器才重建（换加载器意味着换了一次装载）。 */
    private static Map<String, Object> registryIndex() {
        ClassLoader loader = requireLoader();
        Map<String, Object> cached = vanillaIndex;
        if (cached != null && vanillaIndexLoader == loader) {
            return cached;
        }
        Map<String, Object> built = vanillaRegistries(loader);
        vanillaIndex = built;
        vanillaIndexLoader = loader;
        return built;
    }

    private static ClassLoader requireLoader() {
        ClassLoader loader = HostLoaderHandle.get();
        if (loader == null) {
            throw new Absent(LANDING_GAP_CODE,
                    "宿主加载器还没挂上（HostLoaderHandle 为空），取不到原版注册表——这是一次过早的查询，不是模组的错");
        }
        return loader;
    }

    /** 零形参版的 {@link #method(Class, String, Class)}：{@code getMethod(name)} 只认零元，不会命中重载。 */
    private static Method method(Class<?> owner, String name) {
        try {
            return owner.getMethod(name);
        } catch (NoSuchMethodException absent) {
            throw new Absent(LANDING_GAP_CODE, owner.getName() + " 里没有零形参的 " + name + "()："
                    + "我们的 intermediary 名与这一份客户端 jar 对不上");
        }
    }

    /** 按「名字 + 形参类型」取方法：只按名字取会命中同名的重载（同描述符两个成员在这个版本里是常态）。 */
    private static Method method(Class<?> owner, String name, Class<?> parameterType) {
        try {
            return owner.getMethod(name, parameterType);
        } catch (NoSuchMethodException absent) {
            throw new Absent(LANDING_GAP_CODE, owner.getName() + " 里没有 " + name + "(" + parameterType.getName()
                    + ")：我们的 intermediary 名与这一份客户端 jar 对不上");
        }
    }

    /**
     * 把账上的延迟项真的塞进原版注册表。
     *
     * @param loader 宿主加载器：原版类型只能在这里解析，不允许出现在应用加载器的常量池里
     */
    public static Result land(ClassLoader loader) {
        Objects.requireNonNull(loader, "loader");
        List<Pending> snapshot;
        List<HostRunner.Gap> gaps = new ArrayList<>();
        synchronized (LOCK) {
            snapshot = List.copyOf(pendings);
            gaps.addAll(recordedGaps);
        }
        List<Landed> landed = new ArrayList<>();
        if (!snapshot.isEmpty()) {
            landAll(loader, snapshot, landed, gaps);
        }
        landed.sort(Comparator.comparing(Landed::identifier).thenComparing(Landed::registryId));
        return new Result(landed, gaps);
    }

    /**
     * 一条注册缺口：先过 {@link CapabilityGap} 的校验（码必须已登记、理由不许空泛），再折成报告行。
     * 校验留在这一处，产出点就不会出现「编一个码」或「一句『不支持』」。
     */
    static HostRunner.Gap gap(String code, String modId, String declaration, String location, String reason) {
        CapabilityGap checked = new CapabilityGap(code, declaration, location, reason);
        return new HostRunner.Gap(checked.code(), modId, checked.declaration() + " —— " + checked.reason());
    }

    private static void landAll(
            ClassLoader loader, List<Pending> snapshot, List<Landed> landed, List<HostRunner.Gap> gaps) {
        try {
            Method register = registerMethod(loader);
            Map<String, Object> registries = vanillaRegistries(loader);
            for (Pending pending : snapshot) {
                landOne(loader, register, registries, pending, landed, gaps);
            }
        } catch (Absent absent) {
            for (Pending pending : snapshot) {
                refuseLanding(gaps, pending, absent.code, absent.detail);
            }
        }
    }

    private static void landOne(
            ClassLoader loader,
            Method register,
            Map<String, Object> registries,
            Pending pending,
            List<Landed> landed,
            List<HostRunner.Gap> gaps) {
        try {
            String registryId = registryIdOf(loader, pending);
            Object registry = Optional.ofNullable(registries.get(registryId))
                    .orElseThrow(() -> new Absent(
                            LANDING_GAP_CODE,
                            "宿主里没有键为 " + registryId + " 的原版注册表（现有 "
                                    + registries.keySet() + "），这条注册没有落点"));
            Object identifier = vanillaIdentifier(loader, pending.namespace(), pending.path());
            Object value = factoryValue(pending);
            register.invoke(null, registry, identifier, value);
            synchronized (LOCK) {
                landedValues.put(pending.handle(), value);
            }
            landed.add(new Landed(registryId, pending.namespace() + ":" + pending.path(), pending.modId()));
        } catch (Absent absent) {
            refuseLanding(gaps, pending, absent.code, absent.detail);
        } catch (InvocationTargetException thrown) {
            refuseLanding(gaps, pending, LANDING_GAP_CODE,
                    "原版注册入口 " + REGISTER_METHOD + " 抛了异常；首因 " + rootCause(thrown.getCause(), thrown));
        } catch (IllegalAccessException denied) {
            refuseLanding(gaps, pending, LANDING_GAP_CODE,
                    "原版注册入口不可访问；首因 " + rootCause(denied, denied));
        } catch (FactoryFailed failed) {
            // 模组自己的工厂失败：折成这条注册的缺口，其余条目继续落，绝不穿到 Main.main。
            refuseLanding(gaps, pending, LANDING_GAP_CODE, failed.getMessage()
                    + (failed.getCause() == null ? "" : "；首因 " + rootCause(failed.getCause(), failed)));
        } catch (LinkageError broken) {
            refuseLanding(gaps, pending, LANDING_GAP_CODE, "落地时链接失败；首因 " + rootCause(broken, broken));
        } catch (RuntimeException broken) {
            refuseLanding(gaps, pending, LANDING_GAP_CODE,
                    "这条注册在取值或落地时抛了异常；首因 " + rootCause(broken, broken));
        }
    }

    /**
     * 一条缺口行的首因片段：{@code #N <最内层类: 消息 @ 前 3 帧>}，同一首因第二次起写 {@code （同 #N）}。
     *
     * <p>{@code fallback} 只在原始异常为空时用（{@code InvocationTargetException} 没有 cause 这种形态）：
     * 那说明失败发生在反射层本身，原因就是这条包装异常，不许把「没有首因」写成空串。
     */
    private static String rootCause(Throwable thrown, Throwable fallback) {
        return rootCauses.describe(thrown == null ? fallback : thrown);
    }

    /**
     * 本次运行「按首因分组」的计数行，供启动输出在缺口之后打印一行。
     *
     * <p>为什么不逐行给：209 行各带一份完整首因会淹掉日志，而逐行只写「（同 #3）」又读不出有几族——
     * 分组计数是唯一能同时回答「一共几族」「每族几条」的那一行。
     */
    static List<String> rootCauseSummary() {
        return rootCauses.summary();
    }

    /**
     * 取一条延迟项的值：**模组自己的工厂抛异常不许穿到 {@code Main.main}**。
     *
     * <p>真机：ponder 的 {@code ForgePonder.lambda$static$0} 在 {@code <clinit>} 里抛
     * {@code NoSuchMethodError}，从 {@code factory.get()} 一路冒到 {@code Main.main}，于是「一个模组的静态块失败」
     * 被记成「加载器崩溃 {@code GAME_MAIN_THREW}」并带走了整局——比那件制品自己失败严重得多，而且归因是错的：
     * 失败的是模组，被记成崩溃的是我们。
     *
     * <p>所以取不到值折成 {@link FactoryFailed}，由 {@link #landOne} 的那条 catch 记成这条注册自己的缺口
     * （带码、点名到声明与 modId）。**绝不用 {@code null} 去碰注册表**——那会把「没落地」变成
     * 「落地了一个空对象」，两种事实就分不开了。
     *
     * <p>三条来源各自带自己的措辞，互不合并：工厂抛链接错误、工厂抛运行时异常、工厂返回 {@code null}。
     */
    private static Object factoryValue(Pending pending) {
        Object value;
        try {
            value = pending.factory().get();
        } catch (LinkageError broken) {
            throw new FactoryFailed("模组自己的工厂在链接期失败（" + broken.getClass().getName() + "）；"
                    + "这条注册没有落地，但不再是加载器崩溃", broken);
        } catch (RuntimeException broken) {
            throw new FactoryFailed("模组自己的工厂抛了异常（" + broken.getClass().getName() + "）；"
                    + "这条注册没有落地，但不再是加载器崩溃", broken);
        }
        if (value == null) {
            throw new FactoryFailed("模组自己的工厂返回了 null：没有值可落，这条注册没有落地", null);
        }
        return value;
    }

    /**
     * 「这条延迟项的值取不到」：只为把异常路径换成一条带证据的缺口，不出本类。
     *
     * <p><b>原始异常必须带上</b>：缺口的可读性全在首因链上——r31 的 209 条缺口里有 200 多条只写着
     * {@code ExceptionInInitializerError: null}，因为这一层当初把 cause 丢掉了，{@code getException()} 里
     * 那个真正的类再也读不回来。
     */
    private static final class FactoryFailed extends RuntimeException {
        private static final long serialVersionUID = 1L;

        FactoryFailed(String detail, Throwable cause) {
            super(detail, cause, false, false);
        }
    }

    /** 落地失败的唯一出口：带码记缺口，随后由报告逐条打印。 */
    private static void refuseLanding(List<HostRunner.Gap> gaps, Pending pending, String code, String reason) {
        gaps.add(gap(code, pending.modId(), pending.declaration(), "registry/" + pending.path(), reason));
    }

    /** 目标注册表的键：先问实例自报的名字，再读原版 {@code ResourceKey}；两条都读不出就带码拒绝这一条。 */
    private static String registryIdOf(ClassLoader loader, Pending pending) {
        return Optional.ofNullable(pending.registry())
                .map(registry -> registryIdOf(loader, registry))
                .orElseThrow(() -> new Absent(
                        LANDING_GAP_CODE,
                        "延迟项 " + pending.declaration() + " 的目标注册表没有句柄（上游 ForgeRegistries 我们还没提供），"
                                + "识别不出该进哪张表"));
    }

    private static String registryIdOf(ClassLoader loader, Object registry) {
        Optional<String> byName = publicMethod(registry.getClass(), REGISTRY_NAME_METHOD, 0)
                .map(method -> String.valueOf(invoke(method, registry)));
        return byName.or(() -> registryKeyLocation(loader, registry))
                .orElseThrow(() -> new Absent(
                        LANDING_GAP_CODE,
                        "注册表实例 " + registry.getClass().getName() + " 既没有 " + REGISTRY_NAME_METHOD + "()，"
                                + "也读不出自身的注册表键"));
    }

    /** 注册表实例自身的键：{@code Registry#getKey()} → {@code ResourceKey#location()}。 */
    private static Optional<String> registryKeyLocation(ClassLoader loader, Object registry) {
        return publicMethod(load(loader, VANILLA_REGISTRY), REGISTRY_KEY_METHOD, 0)
                .flatMap(key -> publicMethod(load(loader, VANILLA_RESOURCE_KEY), KEY_LOCATION_METHOD, 0)
                        .map(location -> String.valueOf(invoke(location, invoke(key, registry)))));
    }

    /** 原版注册表实例清单：键（标识符）→ 注册表。键读不出来的字段不参与匹配，也不静默当成空表。 */
    /**
     * 内建注册表：**按注册表自己登记的键**建索引（{@code minecraft:item} 这类），而不是按字段名列表。
     *
     * <p>为什么包内可见：读回（{@link RegistryReadbackWiring}）要用同一份对照，否则「哪个字段是哪张表」
     * 会在两个地方各写一遍——那种漂移今天已经出现过好几次。
     */
    static Map<String, Object> vanillaRegistries(ClassLoader loader) {
        Class<?> registries = load(loader, VANILLA_REGISTRIES);
        Class<?> registryType = load(loader, VANILLA_REGISTRY);
        Map<String, Object> byKey = new TreeMap<>();
        for (Field field : registries.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || !registryType.isAssignableFrom(field.getType())) {
                continue;
            }
            Object value = staticValue(field);
            registryKeyLocation(loader, value).ifPresent(location -> byKey.putIfAbsent(location, value));
        }
        return byKey;
    }

    /** 一个静态字段的值；读不动、或静态初始化器炸了都折算成带码的 {@link Absent}，不返回 null 装成功。 */
    private static Object staticValue(Field field) {
        try {
            field.setAccessible(true);
            return field.get(null);
        } catch (IllegalAccessException denied) {
            throw new Absent(LANDING_GAP_CODE, "读不到原版注册表字段 " + field.getName() + "：" + denied);
        } catch (ExceptionInInitializerError broken) {
            throw new Absent(LANDING_GAP_CODE, "原版注册表集合的静态初始化失败（引导尚未发生？）：" + broken.getException());
        }
    }

    /**
     * 原版注册入口 {@code method_10230(Registry, Identifier, Object)}：按签名找，不按名字猜。
     *
     * <p>为什么包内可见：包装式拦截（{@code HostBridge#method_10230}）要在记账之后原样调用同一个方法，
     * 两处各找一遍就会出现「记账记的是 A、转调的是 B」。
     */
    static Method registerMethod(ClassLoader loader) {
        Class<?> registryType = load(loader, VANILLA_REGISTRY);
        Class<?> identifierType = load(loader, VANILLA_IDENTIFIER);
        for (Method method : registryType.getMethods()) {
            Class<?>[] parameters = method.getParameterTypes();
            if (method.getName().equals(REGISTER_METHOD)
                    && Modifier.isStatic(method.getModifiers())
                    && parameters.length == 3
                    && parameters[0] == registryType
                    && parameters[1] == identifierType
                    && parameters[2] == Object.class) {
                return method;
            }
        }
        throw new Absent(
                LANDING_GAP_CODE,
                "宿主加载器里的 " + VANILLA_REGISTRY + " 没有静态入口 " + REGISTER_METHOD
                        + "(Registry, Identifier, Object)，注册没法落到原版表里");
    }

    /** 构造原版资源标识符：{@code new ResourceLocation(namespace, path)}。 */
    private static Object vanillaIdentifier(ClassLoader loader, String namespace, String path) {
        Class<?> identifier = load(loader, VANILLA_IDENTIFIER);
        try {
            Constructor<?> constructor = identifier.getConstructor(String.class, String.class);
            return constructor.newInstance(namespace, path);
        } catch (NoSuchMethodException | InstantiationException | IllegalAccessException | InvocationTargetException absent) {
            throw new Absent(
                    LANDING_GAP_CODE, "构造原版资源标识符 " + namespace + ":" + path + " 失败：" + absent);
        }
    }

    /** 在宿主加载器里解析一个原版类型；解析不到就是带码的缺口，不是「没有这个类所以跳过」。 */
    private static Class<?> load(ClassLoader loader, String binaryName) {
        try {
            return Class.forName(binaryName, false, loader);
        } catch (ClassNotFoundException absent) {
            throw new Absent(
                    LANDING_GAP_CODE,
                    "宿主加载器 " + loader + " 里没有原版类型 " + binaryName + "（" + absent.getMessage() + "）");
        }
    }

    /** 某个公开方法；没有就空着——「没有这个方法」是合法形态（原版键与 Forge 自报名两条路各走各的）。 */
    private static Optional<Method> publicMethod(Class<?> owner, String name, int parameterCount) {
        for (Method method : owner.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == parameterCount) {
                return Optional.of(method);
            }
        }
        return Optional.empty();
    }

    /** 调用一个无参方法；抛了或不可访问都是带码缺口，不吞。 */
    private static Object invoke(Method method, Object target) {
        try {
            return method.invoke(target);
        } catch (IllegalAccessException denied) {
            throw new Absent(LANDING_GAP_CODE, "调不到 " + method + "：" + denied);
        } catch (InvocationTargetException thrown) {
            throw new Absent(LANDING_GAP_CODE, method + " 抛了：" + thrown.getCause());
        }
    }

    /** 调用一个单参方法；抛了或不可访问都是带码缺口，不吞。 */
    private static Object invoke(Method method, Object target, Object first, Object second) {
        try {
            return method.invoke(target, first, second);
        } catch (IllegalAccessException denied) {
            throw new Absent(LANDING_GAP_CODE, "调不到 " + method + "：" + denied);
        } catch (InvocationTargetException thrown) {
            throw new Absent(LANDING_GAP_CODE, method + " 抛了：" + thrown.getCause());
        }
    }

    private static Object invoke(Method method, Object target, Object argument) {
        try {
            return method.invoke(target, argument);
        } catch (IllegalAccessException denied) {
            throw new Absent(LANDING_GAP_CODE, "调不到 " + method + "：" + denied);
        } catch (InvocationTargetException thrown) {
            throw new Absent(LANDING_GAP_CODE, method + " 抛了：" + thrown.getCause());
        }
    }

    private static String modIdOf(String namespace) {
        return Optional.ofNullable(HostBridge.currentMod()).orElse(namespace);
    }

    private static void requireInstalled() {
        if (!installed) {
            throw new IllegalStateException(
                    "注册桥没有安装：RegistryBridge.install 未调用就发生了延迟登记——那是执行器的缺陷，不是模组的");
        }
    }

    /**
     * 一条失败：**带码** + 具体细节，由调用点的 catch 折成缺口台账。
     *
     * <p>消息里带码是刻意的：这个异常会顺着模组自己的栈抛出去，日志里那一行如果不写码，
     * 报表就把它算成「未登记码」，一条真实失败从此消失在「其它」里。
     */
    private static final class Absent extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final String code;
        private final String detail;

        private Absent(String code, String detail) {
            super(code + ": " + detail);
            this.code = code;
            this.detail = detail;
        }
    }
}
