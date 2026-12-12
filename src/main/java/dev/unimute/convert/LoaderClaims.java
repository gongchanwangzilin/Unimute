package dev.unimute.convert;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.convert.classification.ClassificationCache;
import dev.unimute.convert.classification.EvidenceLevel;
import dev.unimute.convert.classification.InstanceEvidence;
import dev.unimute.convert.classification.Prompt;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 多加载器描述符的归属判定：<b>先看实例属于哪个加载器，再看制品自己把哪一套写实了，最后才问人</b>。
 *
 * <h2>三级来源，逐级兜底</h2>
 *
 * <ol>
 *   <li><b>启动器元数据</b>（{@link InstanceEvidence}）：玩家把模组放进某个实例，启动器知道那个实例是哪个加载器。
 *       这一级<b>只筛不造</b>——只在制品自己声明过的描述符里选，绝不因为「这个目录是 Forge」就给一份只有
 *       {@code fabric.mod.json} 的制品判 Forge。筛完一条不剩 = 描述符与实例矛盾（{@code LAUNCHER_CONTRADICTS_ARTIFACT}），
 *       降到下一级。反例是真实存在的：journeymap 的 Forge 制品里带一份 {@code id=journeymap-wrongloader} 的
 *       {@code fabric.mod.json}，那是作者写给「装错加载器的 Fabric 玩家」看的报错桩。</li>
 *   <li><b>字节证据强度</b>（{@link EvidenceLevel}）：多份描述符并存时，按「描述的代码是否真实存在」排序——
 *       入口点类 / {@code @Mod} 类真的在制品里（E3）强于「有类调用这套 API」（E2），强于「声明的资产在」（E1），
 *       强于「只有元数据」（E0）。**只用有无，不比个数**：跨格式的实体个数不可比。</li>
 *   <li><b>用户确认</b>（{@link Prompt}）：前两级都判不了（真的平票）时才问，答案优先于两者并落缓存。
 *       非交互模式不问，按固定序取一个并记 {@code CLASSIFY_TIE}。</li>
 * </ol>
 *
 * <h2>为什么不能按「有几份描述符」判</h2>
 *
 * <p>真实制品里存在作者故意放的<b>桩描述符</b>：journeymap 的 jar 同时带一份 {@code fabric.mod.json}
 * （只有一个 {@code preLaunch} 入口，类名叫 {@code FabricError}），整个 jar 对 {@code net/fabricmc} 的引用是 0。
 * 作者要的是「Fabric 玩家装错了，给他看一行报错」，不是「这个模组是 Fabric 模组」。
 *
 * <h2>yacl：平票取枚举序的死因</h2>
 *
 * <p>{@code yet_another_config_lib_v3-3.6.6+1.20.1-fabric.jar} 同时带 {@code fabric.mod.json}、
 * {@code META-INF/mods.toml} 与 {@code META-INF/neoforge.mods.toml}，<b>三份声明同一个 modId</b>。
 * 旧实现把「{@code [[mods]]} 里有一个 modId」当成 Forge 侧实质化，于是三侧全部成立、走 hybrid 分支，
 * 而选中的是 {@code substantive.get(0)}——一个按 {@code Comparator.comparing(Claim::format)} 排的列表，
 * 也就是 {@code Format} 的<b>声明顺序</b>（FORGE, NEOFORGE, FABRIC）。一份 jar 里零 {@code net/minecraftforge}
 * 字节的制品因此被塞进 Forge 转换器，以 {@code FORGE_ENTRYPOINT_ABSENT} 被拒。
 *
 * <p>现在的判据给出：Fabric E3（入口点 {@code dev.isxander.yacl3.platform.PlatformEntrypoint} 在制品里、
 * 4 个类引用 {@code net/fabricmc}），Forge 与 NeoForge 都是 E0（没有 {@code @Mod} 类、零 API 引用）。
 *
 * <h2>平票的固定序是策略，不是证据</h2>
 *
 * <p>只有证据级完全相同才启用 {@link #TIE_ORDER}，并且必须留 {@code CLASSIFY_TIE} 一行。它排在
 * 「证据 → 缓存 → 用户」之后，永远不会成为先被走到的那条；真实语料里走到它的是
 * {@code BadOptimizations}（两侧都真的落地）——那也是唯一一个足以证明它必须存在的样本。
 *
 * <p>确定性：描述符按固定顺序扫描，类清单按名字排序，输出与枚举顺序、线程调度无关。
 */
public final class LoaderClaims {

    /** Fabric 的加载器元数据条目。 */
    public static final String FABRIC_DESCRIPTOR = "fabric.mod.json";

    /** NeoForge（1.20.2 起）的加载器元数据条目；1.20.1 的 NeoForge 仍沿用 {@link #FORGE_DESCRIPTOR}。 */
    public static final String NEOFORGE_DESCRIPTOR = "META-INF/neoforge.mods.toml";

    /** Forge（以及 1.20.1 的 NeoForge）的加载器元数据条目。 */
    public static final String FORGE_DESCRIPTOR = "META-INF/mods.toml";

    /** Fabric API 的内部包名：出现在类文件的常量池里，就说明这个 jar 真的调用了 Fabric 的 API。 */
    private static final String FABRIC_API_PACKAGE = "net/fabricmc";

    /** Forge API 的内部包名。 */
    private static final String FORGE_API_PACKAGE = "net/minecraftforge";

    /** NeoForge API 的内部包名。 */
    private static final String NEOFORGE_API_PACKAGE = "net/neoforged";

    /** Forge 的 {@code @Mod} 注解描述符。 */
    private static final String FORGE_MOD_ANNOTATION = "Lnet/minecraftforge/fml/common/Mod;";

    /** NeoForge 的 {@code @Mod} 注解描述符。 */
    private static final String NEOFORGE_MOD_ANNOTATION = "Lnet/neoforged/fml/common/Mod;";

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 判定所依据的元数据规范：拒绝理由里写清我们核过哪三份描述符。 */
    private static final String METADATA_SPEC =
            "fabric.mod.json、META-INF/neoforge.mods.toml 与 META-INF/mods.toml（按证据级判定）";

    /** 没有交互能力时的问号（命令行/服务器）：不弹、不阻塞，直接按固定序）。 */
    private static final Prompt.LoaderAsker NO_ASKER = prompt -> Optional.empty();

    /**
     * 完全平票时的固定序：<b>兜底，不是判据</b>。
     *
     * <p>平票的含义是「两侧的布尔证据都到了顶」，此时这条顺序<b>不解释</b>为什么某一侧更强——它只保证同一份输入
     * 永远给出同一个答案。正因为它是兜底，它必须与<b>独立证据</b>一致，不能与实测相反。取 FORGE 在前，依据是两条
     * 互相独立的来源指向同一答案：
     *
     * <ol>
     *   <li><b>语料实测</b>：45 件真实制品里 4 件带多份描述符，其中唯一走到平票的是
     *       {@code BadOptimizations-3.0.1-1.20.1.jar}（Fabric 侧入口点在制品里、Forge 侧 {@code @Mod} 在制品里，
     *       两侧都到 E3）。它的实质化侧在 L2 的实测里是 <b>forge</b>，也就是按 Forge 装载才是对的那一侧。</li>
     *   <li><b>冻结用例</b>：{@code LoaderClaimsTest#bothSubstantiatedUnderOneIdIsHybridAndPrefersForge} 断言
     *       {@code format=forge} 与 {@code notLoaded=[fabric]}，锁的是同一个决定。</li>
     * </ol>
     *
     * <p>反过来把 FABRIC 放前面，就要改掉那条冻结断言才能让代码通过——用期望迁就实现，是本项目明令禁止的方向。
     * 所以这条顺序的证据基础是「疑点实例的实质化侧实测分布」，不是偏好；出现了新的平票实例，先看它实质化的是哪一侧，
     * 再决定要不要重排这条表。想用赌的方式绕开它（例如按类个数或文件名加权）已经在
     * {@code BadOptimizations} 上失败过一次：按个数排会把它判成 FABRIC。
     *
     * <p>每次走到这里都必须打 {@link #CODE_CLASSIFY_TIE}，让「兜底被用过」这件事在启动摘要里可见，
     * 而不是变成一次看起来像证据判定的静默选择。
     *
     * <p>NEOFORGE 排在 FORGE 之后：1.20.1 的 NeoForge 是 Forge 的分叉，两者共用 {@code mods.toml} 与
     * {@code forgeclient} 启动目标；在没有任何证据差异时把 NeoForge 选在任何一侧之上都是没有依据的偏好。
     */
    private static final List<Format> TIE_ORDER = List.of(Format.FORGE, Format.NEOFORGE, Format.FABRIC);

    /** 证据级优先，其次固定序——固定序只用来打破证据级完全相同的情形。 */
    private static final Comparator<Claim> RANK = Comparator.comparing(Claim::level)
            .reversed()
            .thenComparingInt(claim -> TIE_ORDER.indexOf(claim.format()));

    // 事件码一律引用登记表，不许在这里手抄一遍字面量：抄对了只是今天对，改一处名字不会有编译错误，
    // 报表按码聚合时会静默分叉（审计器把这种形态叫 const-drift）。

    /** 事件码：有结论，但按的是固定序（证据级完全相同，且编号串没给答案）。 */
    public static final String CODE_CLASSIFY_TIE = dev.unimute.failure.EventCodes.CLASSIFY_TIE;

    /** 事件码：证据级平票，由编号串判开。 */
    public static final String CODE_CLASSIFY_TAG = dev.unimute.failure.EventCodes.CLASSIFY_VERSION_TAG;

    /** 事件码：编号串与更高级的证据相反。两条依据都打出来，不静默择一。 */
    public static final String CODE_CLASSIFY_TAG_CONTRADICTS =
            dev.unimute.failure.EventCodes.VERSION_TAG_CONTRADICTS_EVIDENCE;

    /** 事件码：有结论，来源是启动器实例、缓存或用户之一。 */
    public static final String CODE_CLASSIFY_CHOICE = dev.unimute.failure.EventCodes.CLASSIFY_CHOICE;

    /** 事件码：三级都没给证据，按固定序继续。 */
    public static final String CODE_CLASSIFY_UNKNOWN = dev.unimute.failure.EventCodes.CLASSIFY_UNKNOWN;

    /** 事件码：实例说的加载器与制品自己的描述符不兼容，实例证据被放弃。 */
    public static final String CODE_LAUNCHER_CONTRADICTS = dev.unimute.failure.EventCodes.LAUNCHER_CONTRADICTS_ARTIFACT;

    /** 来源格式。枚举顺序<b>不参与判定</b>；平票用 {@link #TIE_ORDER}。 */
    public enum Format {
        FORGE,
        NEOFORGE,
        FABRIC;

        /** 写进日志与台账的小写标签。 */
        public String label() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }

        /** 这个格式属于哪个加载器家族（1.20.1 的 NeoForge 与 Forge 共用描述符体系）。 */
        public boolean inFamily(Format family) {
            if (family == null) {
                return true;
            }
            return switch (family) {
                case FABRIC -> this == FABRIC;
                case FORGE, NEOFORGE -> this != FABRIC;
            };
        }
    }

    /** 判定来源。<b>按权威度排序</b>，缓存与用户的位置见 {@link #select} 的说明。 */
    public enum By {
        USER_CHOICE,
        LAUNCHER,
        CACHE,
        EVIDENCE,
        /** 编号串（声明版本 / 文件名里的 {@code forge}、{@code fabric}…）判的；只在证据级平票时启用。 */
        VERSION_TAG,
        TIE;

        public String label() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * 一份描述符的声明与它的证据级。
     *
     * @param format        这份描述符对应的来源格式
     * @param descriptor    描述符在制品里的条目名
     * @param declaredId    描述符声明的 modId（没声明就是空串）
     * @param substantiated 是否被 jar 里的代码实质化（E0 之外，或「一个都没指」的纯资源制品）
     * @param level         证据级，只用于多份声明之间的排序
     * @param evidence      判据本身：写清凭什么到这一级、或缺哪一条
     * @param entrypoints   这份描述符声明的入口点类（内部名，已排序；Forge 侧为空表）
     */
    public record Claim(
            Format format,
            String descriptor,
            String declaredId,
            boolean substantiated,
            EvidenceLevel level,
            String evidence,
            List<String> entrypoints,
            String declaredAccessWidener) {

        public Claim {
            entrypoints = List.copyOf(entrypoints);
            // 旧的四参形态（没有放宽声明）在这里补空串：那条路本来就只服务「没有 AW 可言」的夹具。
            declaredAccessWidener = declaredAccessWidener == null ? "" : declaredAccessWidener;
        }

        /** 没有放宽声明的写法：其它格式的描述符与既有夹具都走这一条。 */
        public Claim(
                Format format,
                String descriptor,
                String declaredId,
                boolean substantiated,
                EvidenceLevel level,
                String evidence,
                List<String> entrypoints) {
            this(format, descriptor, declaredId, substantiated, level, evidence, entrypoints, "");
        }
    }

    /** 归属结论。{@code notes} 是必须出现在启动摘要里的那一行行话（「这次放弃了什么」）。 */
    public sealed interface Selection {
        List<Claim> claims();

        List<String> notes();
    }

    /**
     * 判定完成：按 {@code format} 这一种格式加载。
     *
     * @param hybrid 两侧都实质化且 modId 相同，我们只选了其中一种
     * @param by     这个结论由哪一级给出
     * @param basis  判定依据行：证据级、命中那个描述符的理由、实例来源
     */
    public record Chosen(Format format, List<Claim> claims, boolean hybrid, List<String> notes, By by, String basis)
            implements Selection {

        public Chosen {
            claims = List.copyOf(claims);
            notes = List.copyOf(notes);
        }

        /**
         * 这次判定属于「Forge 线」：我们知道它是 Forge 家族，但**分不清 Forge 还是 NeoForge**。
         *
         * <p>1.20.1 的 NeoForge（47.x）是 Forge 47.x 的分叉，两者共用 {@code META-INF/mods.toml}、共用
         * {@code net.minecraftforge} 包名、依赖里都写 {@code modId="forge"}（逐字段对照见
         * {@code docs/real-mod-corpus.md}）。所以这个标记**不改变判定结论**——判 {@code forge} 是对的——
         * 它只把「结论之上还有一层分不清」这件事显式带出来，供身份作答与观测行使用
         * （{@link dev.unimute.adapt.identity.ForgeLineIdentity}）。
         *
         * <p>为什么不用它去推翻判定：换成一个「分不清」的新格式会让 {@code NEOFORGE} 与 {@code FORGE}
         * 两条转换路径的选择失去依据，而制品本身的字节只支持 Forge 那一套。
         */
        public boolean forgeLine() {
            return format == Format.FORGE;
        }
    }

    /**
     * 两份以上<b>不同 modId</b> 的声明都被代码实质化：调用方必须以 {@code MOD_METADATA_AMBIGUOUS} 拒绝。
     *
     * <p>实例证据不参与这种冲突的裁决：它回答「这个目录是哪个加载器」，不回答「作者想让我以为这是哪个模组」。
     *
     * @param detail 人话：两个 id、两份描述符路径都写进去
     */
    public record Ambiguous(List<Claim> claims, String detail, List<String> notes) implements Selection {

        public Ambiguous {
            claims = List.copyOf(claims);
            notes = List.copyOf(notes);
        }
    }

    /**
     * 有<b>正面证据</b>说明这个制品不是模组：随包库、语言提供者、或只是分发用的包装。
     *
     * <p>为什么它不是拒绝：把一件库记成 {@code MOD_METADATA_MISSING} 是给玩家造一个不存在的错——
     * 玩家会去换一个本来没问题的 jar。所以这条走「跳过 + 打印一行说明」，不进拒绝、不进缺口台账。
     *
     * <p>为什么它必须区分于「没有描述符」：{@link Unsubstantiated} 是「我们什么都没找到」，
     * 这条是「我们有证据说它本来就不是模组」。只有下面两种正面证据成立；纯粹缺席仍是拒绝。
     *
     * @param basis 依据（见 {@link Basis}）；报告里要写出来，否则「跳过」会变成静默少算
     */
    public record NotAMod(List<Claim> claims, Basis basis, List<String> notes) implements Selection {

        public NotAMod {
            claims = List.copyOf(claims);
            notes = List.copyOf(notes);
        }

        /** 一行说明用的依据原话（写进日志，玩家和开发者都不用猜）。 */
        public String basisText() {
            return basis.text();
        }

        /** 「不是模组」的两种正面证据。 */
        public enum Basis {
            /** Forge 侧的显式声明：{@code META-INF/MANIFEST.MF} 的 {@code FMLModType} 是库里那几类。 */
            MANIFEST_LIBRARY,
            /** 外层一份模组描述符都没有，却装着内嵌 jar：这是分发用的包装，不是模组本身。 */
            NESTED_LIBRARY_WRAPPER;

            /** 依据原话：谁在什么位置能看到它，决定这一行写给谁看。 */
            public String text() {
                return switch (this) {
                    case MANIFEST_LIBRARY ->
                            "MANIFEST.MF 的 FMLModType 声明本制品是 LIBRARY / GAMELIBRARY / LANGPROVIDER（随包库，不是模组）";
                    case NESTED_LIBRARY_WRAPPER ->
                            "外层没有任何模组描述符，但装着内嵌 jar：这是分发用的包装（随包库），不是模组";
                };
            }
        }
    }

    /**
     * 有描述符、但没有任何一份被代码实质化：既无法按某一种格式加载，也不该当成「读不到描述符」。
     *
     * @param detail 人话：哪几份描述符在、各自缺哪一条判据
     */
    public record Unsubstantiated(List<Claim> claims, String detail, List<String> notes) implements Selection {

        public Unsubstantiated {
            claims = List.copyOf(claims);
            notes = List.copyOf(notes);
        }
    }

    /** 一次判定的中间结果。 */
    private record Decision(Format format, By by, String basis) {}

    private LoaderClaims() {}

    /**
     * 制品里出现的<b>全部描述符声明</b>，不判谁赢——装载单元层展开时读它。
     *
     * <p>与 {@link #select} 的区别只有一个：{@code select} 回答「按哪一种格式装载」，这里回答
     * 「制品一共声明了几份、各是哪一份、各有没有被代码实质化」。一个制品可以同时被三份描述符声明
     * （真实语料里有），而装载格式只能选一种——把「选哪个」和「一共有几个」混成一个入口，
     * 第二份声明就会在选完之后从视野里消失。
     *
     * <p>顺序固定（{@code fabric.mod.json} → {@code META-INF/neoforge.mods.toml} →
     * {@code META-INF/mods.toml}），与该格式的枚举顺序无关，保证同一份输入永远给出同一个顺序。
     */
    public static List<Claim> allClaims(SourceJar jar) throws IOException {
        return List.copyOf(claims(jar));
    }

    /**
     * 一份描述符<b>点名了哪些类</b>（内部名，排序）——计划期唯一性用它把「单元」的代码事实落到单元自己身上。
     *
     * <p>口径按来源格式各取一处，两处都不是新判据：
     * <ul>
     *   <li>Fabric：{@code entrypoints} 里点名的类（与 {@link Claim#entrypoints()} 同一份，不重扫）；</li>
     *   <li>Forge / NeoForge：带本族 {@code @Mod} 注解的类，与实质化证据用的是同一次扫描（{@link #annotatedClasses}）。</li>
     * </ul>
     *
     * <p><b>「这份声明一个类都没点名」是合法结果</b>（纯资源模组、只放 mixin 配置的桩）：返回空表，
     * 由调用方把它当成「这一份没有可比的代码事实」，不许拿制品级摘要顶上去——那会让两个单元必然相等。
     */
    public static List<String> declaredClasses(SourceJar jar, Format format) throws IOException {
        if (format == Format.FABRIC) {
            if (!jar.has(FABRIC_DESCRIPTOR)) {
                return List.of();
            }
            // {@link Claim#entrypoints()} 里存的是**条目名**（带 {@code .class}）；本方法统一交出内部名，
            // 与 Forge/NeoForge 那一侧同一形态——两处形态不一致会让调用方拼出 `X.class.class`，然后一声不响地查不到。
            java.util.TreeSet<String> internal = new java.util.TreeSet<>();
            for (String entry : fabric(jar).entrypoints()) {
                internal.add(entry.endsWith(".class")
                        ? entry.substring(0, entry.length() - ".class".length())
                        : entry);
            }
            return List.copyOf(internal);
        }
        String descriptor = format == Format.NEOFORGE ? NEOFORGE_DESCRIPTOR : FORGE_DESCRIPTOR;
        if (!jar.has(descriptor)) {
            return List.of();
        }
        String annotation = format == Format.NEOFORGE ? NEOFORGE_MOD_ANNOTATION : FORGE_MOD_ANNOTATION;
        java.util.TreeSet<String> internal = new java.util.TreeSet<>();
        for (String entry : annotatedClasses(jar, annotation)) {
            internal.add(entry.substring(0, entry.length() - ".class".length()));
        }
        return List.copyOf(internal);
    }

    /** 只读制品自身：没有实例证据时走证据级（第二级）。 */
    public static Selection select(SourceJar jar) throws IOException {
        return select(jar, InstanceEvidence.unknown(), ClassificationCache.empty(), NO_ASKER);
    }

    /** 带实例证据：第一级只筛不造，筛不出来就落到证据级。 */
    public static Selection select(SourceJar jar, InstanceEvidence instance) throws IOException {
        return select(jar, instance, ClassificationCache.empty(), NO_ASKER);
    }

    /** 带实例证据与本地缓存；缓存命中直接采用，不再问玩家。 */
    public static Selection select(SourceJar jar, InstanceEvidence instance, ClassificationCache cache)
            throws IOException {
        return select(jar, instance, cache, NO_ASKER);
    }

    /**
     * 判定一个制品的来源格式。
     *
     * <p>顺序：实例证据（只筛）→ 本地缓存 → 字节证据级 → 用户确认 → 固定序。前三步任一给出唯一答案就停；
     * 只有证据级完全相同才轮到最后两步，而最后两步都必须留痕。
     *
     * <p>每一次有结论的判定都写进 {@code cache}（含来源与证据级），这样同一件制品下次是零成本，
     * 而玩家点的答案不会被后来的自动判定覆盖。
     */
    public static Selection select(
            SourceJar jar, InstanceEvidence instance, ClassificationCache cache, Prompt.LoaderAsker asker)
            throws IOException {
        List<Claim> claims;
        try {
            claims = claims(jar);
        } catch (UnreadableDescriptorException unreadable) {
            // 拒绝记录就在 catch 里造：这是「判不了」的第三种结局，但它有明确归属（模组缺陷）。
            return new Unreadable(unreadable.format, unreadable.descriptor, unreadable.getMessage(),
                    Refusals.refuse(new FailureClassifier.Draft(
                            Refusals.MOD_METADATA_UNREADABLE,
                            jar.fileName(),
                            "CLS-006",
                            unreadable.getMessage() + "；这是制品侧的问题（描述符写坏或被截断），不是加载器判不了",
                            new Attribution.SingleModArtifact(
                                    jar.fileName(), METADATA_SPEC, List.of(unreadable.descriptor)))));
        }
        java.util.Optional<NotAMod.Basis> notAMod = notAModBasis(jar, claims);
        if (notAMod.isPresent()) {
            return new NotAMod(claims, notAMod.get(), List.of(notAModLine(notAMod.get())));
        }
        if (claims.isEmpty()) {
            return new Unsubstantiated(
                    List.of(),
                    "制品里没有 " + FABRIC_DESCRIPTOR + "、" + NEOFORGE_DESCRIPTOR + "、" + FORGE_DESCRIPTOR
                            + " 任何一份：没有任何可判定的来源加载器声明",
                    List.of());
        }
        List<Claim> substantive =
                claims.stream().filter(Claim::substantiated).sorted(RANK).toList();
        if (substantive.isEmpty()) {
            return new Unsubstantiated(
                    claims, "有描述符，但没有任何一份被 jar 里的代码实质化：" + describeAll(claims), List.of());
        }
        Notes notes = new Notes();
        Set<String> ids = new TreeSet<>();
        substantive.forEach(claim -> ids.add(claim.declaredId()));
        if (ids.size() > 1) {
            if (instance.present()) {
                notes.contradiction(CODE_LAUNCHER_CONTRADICTS + " " + instance.basis()
                        + " reason=two-mod-ids ids=" + ids + "：实例回答的是加载器，不裁决两个模组的声明");
            }
            return new Ambiguous(claims, ambiguousDetail(substantive), notes.contradictions);
        }
        List<Claim> candidates = narrowed(substantive, instance, notes);
        Optional<Tag> tag = formatTag(jar, notes);
        Decision decision = launcherDecision(candidates, substantive, instance)
                .or(() -> cacheDecision(candidates, jar, cache))
                .orElseGet(() -> evidenceDecision(candidates, jar, cache, asker, notes, tag));
        cache.record(jar.sha256(), decision.format(), decision.by().name(), levelOf(candidates, decision.format()),
                descriptors(substantive));
        return chosen(claims, substantive, candidates, decision, notes);
    }

    /** 判不了或判成冲突时的拒绝记录：<b>判定只有一份实现，拒绝理由也只有一份实现</b>。 */
    public static Optional<LoadRefusal> refusalFor(SourceJar jar, Selection selection) {
        if (selection instanceof Ambiguous ambiguous) {
            List<String> locations = ambiguous.claims().stream()
                    .filter(Claim::substantiated)
                    .map(claim -> claim.descriptor() + "(id=" + claim.declaredId() + ")")
                    .toList();
            return Optional.of(Refusals.refuse(new FailureClassifier.Draft(
                    Refusals.MOD_METADATA_AMBIGUOUS,
                    jar.fileName(),
                    "CLS-006",
                    ambiguous.detail(),
                    new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, locations))));
        }
        if (selection instanceof Unreadable unreadable) {
            return Optional.of(unreadable.refusal());
        }
        if (selection instanceof Unsubstantiated unsubstantiated) {
            return Optional.of(Refusals.refuse(new FailureClassifier.Draft(
                    Refusals.MOD_METADATA_MISSING,
                    jar.fileName(),
                    "CLS-006",
                    unsubstantiated.detail() + "（在 " + jar.entryNames().size() + " 个条目里核过 "
                            + FABRIC_DESCRIPTOR + "、" + NEOFORGE_DESCRIPTOR + "、" + FORGE_DESCRIPTOR + "）",
                    new Attribution.SingleModArtifact(
                            jar.fileName(),
                            METADATA_SPEC,
                            List.of(FABRIC_DESCRIPTOR, NEOFORGE_DESCRIPTOR, FORGE_DESCRIPTOR)))));
        }
        return Optional.empty();
    }

    /**
     * 「跳过」也要留一行，否则跳过就退化成静默少算。
     *
     * <p>这一行必须由 {@link NotAMod#notes()} 承载：以前它只由 {@code describe()} 现拼，
     * 于是产品从不打印它，只有用例看得见——那等于跳过了却不留痕。
     */
    private static String notAModLine(NotAMod.Basis basis) {
        return "NOT_A_MOD basis=" + basis + " " + basis.text();
    }

    /**
     * 「不是模组」的正面证据：只有两条，都要求制品自己给出，不接受「查不到」当证据。
     *
     * <p>顺序是先看 MANIFEST 再看缺口：{@code FMLModType} 是作者显式写的类型，比「没有描述符」强；
     * 而 MANIFEST 里写了别的类型（{@code MOD}）时不许往下判——那件制品自称是模组，缺描述符就是缺陷。
     */
    private static java.util.Optional<NotAMod.Basis> notAModBasis(SourceJar jar, List<Claim> claims) {
        java.util.Optional<String> declared = manifestModType(jar);
        if (declared.isPresent()) {
            String type = declared.get().strip().toUpperCase(java.util.Locale.ROOT);
            if (type.equals("LIBRARY") || type.equals("GAMELIBRARY") || type.equals("LANGPROVIDER")) {
                return java.util.Optional.of(NotAMod.Basis.MANIFEST_LIBRARY);
            }
            return java.util.Optional.empty();
        }
        if (claims.isEmpty() && !jar.nestedJars().isEmpty()) {
            return java.util.Optional.of(NotAMod.Basis.NESTED_LIBRARY_WRAPPER);
        }
        return java.util.Optional.empty();
    }

    /**
     * {@code META-INF/MANIFEST.MF} 主节里的 {@code FMLModType}。
     *
     * <p>头名大小写不敏感（RFC 822 的头名规范上不区分大小写），值只取到行尾。
     *
     * <h2>为什么这里没有「读不出来 → 当作没这个键」那一支</h2>
     *
     * <p>{@link SourceJar#has(String)} 与 {@link SourceJar#requireEntry(String)} 查的是<b>同一张内存表</b>：
     * 解压（以及压缩炸弹、坏中央目录那些失败）都发生在 {@link SourceJar#read} 那一层，读不出来的制品在那里
     * 就已经是 {@code Outcome.Refused}，到不了这里。{@code new String(byte[], UTF_8)} 对畸形字节只做替换、
     * 不抛。所以「条目在、却取不出来」只剩一种解释——内存表与 {@code has()} 不一致，那是我们自己的一致性缺陷。
     * 把它降级成「没有这个键」正是这条链路最贵的错法：那会让一件自称 {@code LIBRARY} 的坏档案按
     * 「不是模组」被静默跳过，或者反过来把库判成模组。所以这一支抛出，不返回空。
     */
    private static java.util.Optional<String> manifestModType(SourceJar jar) {
        String entry = "META-INF/MANIFEST.MF";
        if (!jar.has(entry)) {
            return java.util.Optional.empty();
        }
        String text;
        try {
            text = new String(jar.requireEntry(entry), java.nio.charset.StandardCharsets.UTF_8);
        } catch (RuntimeException inconsistent) {
            throw new IllegalStateException(
                    "条目表说 " + entry + " 在 " + jar.fileName() + " 里，取出来却失败——"
                            + "这是 has() 与条目表不一致的内部缺陷，不许退化成「没有 FMLModType 这个键」",
                    inconsistent);
        }
        for (String line : text.lines().toList()) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            if (line.substring(0, colon).strip().equalsIgnoreCase("FMLModType")) {
                return java.util.Optional.of(line.substring(colon + 1));
            }
        }
        return java.util.Optional.empty();
    }

    private static List<Claim> claims(SourceJar jar) throws IOException {
        List<Claim> claims = new ArrayList<>();
        if (jar.has(FABRIC_DESCRIPTOR)) {
            claims.add(fabric(jar));
        }
        if (jar.has(NEOFORGE_DESCRIPTOR)) {
            claims.add(toml(jar, Format.NEOFORGE, NEOFORGE_DESCRIPTOR));
        }
        if (jar.has(FORGE_DESCRIPTOR)) {
            claims.add(toml(jar, Format.FORGE, FORGE_DESCRIPTOR));
        }
        return claims;
    }

    /**
     * 编号串信号：制品自己写的版本字符串（以及文件名）里出现的来源格式词。
     *
     * <p>它不是「换一套证据」，而是<b>描述符之外的第二种独立依据</b>：出版方在版本号上标
     * {@code 3.0.0+1.20.1.forge}、{@code 3.6.6+1.20.1-fabric}，与「哪个入口点类在制品里」是两条互不相干的线。
     * 两条一致时判定更可靠；不一致时说明这个制品横跨两种发行渠道（Sinytra Connector 就是这么打包的：
     * {@code mods.toml} 是给 Connector 的占位，代码仍是 Fabric 的），此时<b>按证据走并印出两条依据</b>，
     * 不许静默择一。
     *
     * <p>只在<b>证据级平票</b>时用它判开：平票意味着「布尔证据到了同一级」，编号串是那时唯一还没用上的数字。
     *
     * @param format 编号串指向的格式
     * @param text   命中的原文（写进依据行，供人核对）
     */
    private record Tag(Format format, String text) {}

    /**
     * 读编号串：只看描述符的 {@code version} 字段与制品文件名，不看描述与其它自由文本。
     *
     * <p>三类词只认一个（{@code neoforge} 先于 {@code forge}）：两个以上不同格式同时出现时编号串没有信号，
     * 返回空——那种制品确实不该靠名字判。
     */
    private static Optional<Tag> formatTag(SourceJar jar, Notes notes) throws IOException {
        List<String> texts = new ArrayList<>();
        texts.add(jar.fileName());
        if (jar.has(FABRIC_DESCRIPTOR)) {
            texts.add(JSON.readTree(jar.requireEntry(FABRIC_DESCRIPTOR)).path("version").asText(""));
        }
        for (String descriptor : List.of(NEOFORGE_DESCRIPTOR, FORGE_DESCRIPTOR)) {
            if (!jar.has(descriptor)) {
                continue;
            }
            DescriptorVersion version = versionOf(descriptor, jar);
            if (!version.reason().isEmpty()) {
                // 「我们主动不取」必须说出来：占位描述符的版本号是包装渠道的说明，不是格式信号。
                // 与「这个键根本不存在」是两件事——前者是决策，后者是事实，两栏不许合成一个空串。
                notes.decision(dev.unimute.failure.EventCodes.METADATA_STUB_IGNORED
                        + " stub=" + descriptor + " reason=" + version.reason());
            }
            texts.add(version.text());
        }
        Set<Format> found = new TreeSet<>();
        String matched = "";
        for (String text : texts) {
            Format format = tagFormatOf(text.toLowerCase(java.util.Locale.ROOT));
            if (format != null) {
                found.add(format);
                if (matched.isEmpty()) {
                    matched = text;
                }
            }
        }
        if (found.size() != 1) {
            return Optional.empty();
        }
        return Optional.of(new Tag(found.iterator().next(), matched));
    }

    /**
     * 一份 toml 的 {@code version} 字段，占位描述符除外——占位描述符是包装渠道的说明，不能当格式依据。
     *
     * <p><b>三态，不许折成一个空串</b>：{@code text} 有值 = 取到了；{@code text} 为空且
     * {@code reason} 为空 = 这份描述符里<b>本来就没有</b> version 键（事实，不构成「我们没取到」）；
     * {@code reason} 非空 = 我们<b>主动不取</b>（占位描述符），这条决策必须进启动摘要，
     * 否则「按定义不用它」和「读的时候失败了」在数据上长得一模一样。
     */
    private record DescriptorVersion(String text, String reason) {}

    private static DescriptorVersion versionOf(String descriptor, SourceJar jar) throws IOException {
        String text = new String(jar.requireEntry(descriptor), StandardCharsets.UTF_8);
        if (isPlaceholderDescriptor(text)) {
            return new DescriptorVersion(
                    "", "占位描述符（connector:placeholder=true）：version 描述的是包装/发行渠道，"
                            + "不是格式信号，因此不参与编号判定");
        }
        return new DescriptorVersion(firstModsTableValue(text, "version").orElse(""), "");
    }

    /** 一段文本里的来源格式词，{@code neoforge} 先判（它含 {@code forge}）。 */
    private static Format tagFormatOf(String text) {
        if (text.contains("neoforge")) {
            return Format.NEOFORGE;
        }
        if (text.contains("forge")) {
            return Format.FORGE;
        }
        if (text.contains("fabric")) {
            return Format.FABRIC;
        }
        return null;
    }

    /**
     * 第一级：只筛不造。
     *
     * <p>实例是 Fabric 家族就只剩 {@code fabric.mod.json} 那条；是 Forge 家族就只剩 toml 那两条
     * （NeoForge 实例优先 {@code neoforge.mods.toml}）。筛完一条不剩 = 制品与实例矛盾，记一行并放弃这一级，
     * <b>绝不给制品补一个它没写的声明</b>。
     */
    private static List<Claim> narrowed(List<Claim> substantive, InstanceEvidence instance, Notes notes) {
        if (!instance.present()) {
            return substantive;
        }
        // present() 已经保证家族在场；这里取不出来只可能是有人构造了一条自相矛盾的证据，
        // 那是我们自己的缺陷，不许悄悄按「全家族」放行（那等于把矛盾读成没矛盾）。
        Format family = instance.family().orElseThrow(() -> new IllegalStateException(
                "实例证据的来路是 " + instance.source().label() + " 却没有家族：" + instance.instancePath()));
        List<Claim> sameFamily =
                substantive.stream().filter(claim -> claim.format().inFamily(family)).toList();
        if (sameFamily.isEmpty()) {
            notes.contradiction(CODE_LAUNCHER_CONTRADICTS + " " + instance.basis() + " jar-descriptors="
                    + descriptors(substantive) + "：实例只能筛掉制品没做的声明，不许把它补成实例加载器");
            return substantive;
        }
        if (family == Format.NEOFORGE) {
            List<Claim> exact = sameFamily.stream()
                    .filter(claim -> claim.format() == Format.NEOFORGE)
                    .toList();
            if (!exact.isEmpty()) {
                return exact;
            }
        }
        return sameFamily;
    }

    private static Optional<Decision> launcherDecision(
            List<Claim> candidates, List<Claim> substantive, InstanceEvidence instance) {
        boolean narrowedByInstance = candidates.size() < substantive.size();
        if (!narrowedByInstance || candidates.size() != 1) {
            return Optional.empty();
        }
        Claim claim = candidates.get(0);
        return Optional.of(new Decision(
                claim.format(),
                By.LAUNCHER,
                "instance=" + instance.basis() + " descriptor=" + claim.descriptor()));
    }

    private static Optional<Decision> cacheDecision(
            List<Claim> candidates, SourceJar jar, ClassificationCache cache) {
        return cache.lookup(jar.sha256())
                .flatMap(entry -> candidates.stream()
                        .filter(claim -> claim.format().name().equals(entry.loader()))
                        .findFirst()
                        .map(claim -> new Decision(
                                claim.format(),
                                By.CACHE,
                                "cache by=" + entry.by() + " level=" + entry.level() + " loader=" + entry.loader())));
    }

    /**
     * 第二级：证据级；证据级完全相同才问用户，用户不答就按固定序。
     *
     * <p>「证据级唯一最高」是唯一不算猜的情形——同级之间没有任何数字能把它们分开，那就不是证据问题。
     */
    private static Decision evidenceDecision(
            List<Claim> candidates,
            SourceJar jar,
            ClassificationCache cache,
            Prompt.LoaderAsker asker,
            Notes notes,
            Optional<Tag> tag) {
        EvidenceLevel top = candidates.get(0).level();
        List<Claim> leaders = candidates.stream().filter(claim -> claim.level() == top).toList();
        if (leaders.size() == 1) {
            Claim claim = leaders.get(0);
            if (candidates.size() > 1) {
                // 只有一个候选时没有「选择」可交代：这一行在那种制品上恒为同义反复。
                notes.decision(CODE_CLASSIFY_CHOICE + " format=" + claim.format().label() + " by=" + By.EVIDENCE.label()
                        + " level=" + top + " evidence=" + claim.evidence());
            }
            if (tag.isPresent() && tag.get().format() != claim.format()) {
                notes.contradiction(CODE_CLASSIFY_TAG_CONTRADICTS + " format=" + claim.format().label() + " level=" + top
                        + " tag=" + tag.get().format().label() + " tag-text=\"" + tag.get().text()
                        + "\"：编号串说的是出版渠道，证据说的是制品的 API 面，这里按证据（更强的判据）走，"
                        + "两条依据都留在这里");
            }
            return new Decision(claim.format(), By.EVIDENCE, "level=" + top + " " + claim.evidence());
        }
        String why = "证据级完全相同（" + top + "），参与比较的是 " + formats(leaders) + "，没有任何数字能分开";
        Optional<Claim> tagged = tag.flatMap(found -> leaders.stream()
                .filter(claim -> claim.format() == found.format())
                .findFirst());
        if (tagged.isPresent()) {
            Claim claim = tagged.get();
            notes.decision(CODE_CLASSIFY_TAG + " format=" + claim.format().label() + " by=" + By.VERSION_TAG.label()
                    + " level=" + top + " tag-text=\"" + tag.get().text() + "\"：证据级平票时由编号串判开");
            return new Decision(claim.format(), By.VERSION_TAG,
                    "version-tag \"" + tag.get().text() + "\" level=" + top + " tie-with=" + formats(leaders));
        }
        return asker.ask(prompt(jar, leaders, why))
                .flatMap(answer -> leaders.stream()
                        .filter(claim -> claim.format() == answer)
                        .findFirst())
                .map(claim -> {
                    notes.decision(CODE_CLASSIFY_CHOICE + " format=" + claim.format().label() + " by="
                            + By.USER_CHOICE.label() + " level=" + top + "：玩家选的");
                    return new Decision(claim.format(), By.USER_CHOICE, "level=" + top + " user=" + claim.format().label());
                })
                .orElseGet(() -> {
                    Claim fallback = leaders.get(0);
                    notes.decision(CODE_CLASSIFY_TIE + " level=" + top + " candidates=" + formats(leaders)
                            + " chosen=" + fallback.format().label() + " order=" + labels(TIE_ORDER)
                            + "：固定序是策略不是证据，玩家未确认");
                    notes.decision(CODE_CLASSIFY_UNKNOWN + " decided=" + fallback.format().label()
                            + " reason=no-launcher-no-cache-tie " + why);
                    return new Decision(
                            fallback.format(), By.TIE, "tie level=" + top + " order=" + labels(TIE_ORDER));
                });
    }

    /**
     * 一路上的留痕，按<b>去向</b>分两栏，不按码名分。
     *
     * <p>为什么必须分：只有一份实质化声明时，摘要里带「矛盾」那一栏——两份证据互相矛盾必须可见；
     * 而「我们按证据级选了这个」在只有一个候选的制品上是噪声（{@code LoaderClaimsTest} 两条用例钉的就是这个）。
     * 此前这里是「码名白名单」，于是新加的留痕码在这一路上静默消失：{@code LAUNCHER_CONTRADICTS_ARTIFACT}
     * 就是这么丢的（两条用例在整合尖上红）。白名单与丢弃是同一种错——它要求每个新码都记得回来改这一处。
     */
    private static final class Notes {

        private final List<String> decisions = new ArrayList<>();
        private final List<String> contradictions = new ArrayList<>();

        void decision(String line) {
            decisions.add(line);
        }

        void contradiction(String line) {
            contradictions.add(line);
        }
    }

    private static Selection chosen(
            List<Claim> claims,
            List<Claim> substantive,
            List<Claim> candidates,
            Decision decision,
            Notes notes) {
        Claim chosen = candidates.stream()
                .filter(claim -> claim.format() == decision.format())
                .findFirst()
                .orElse(candidates.get(0));
        if (substantive.size() == 1) {
            // 只有一份实质化声明时，摘要里带「矛盾」那一栏与桩那一行：两份证据互相矛盾必须可见，
            // 而「我们按证据级选了这个」在只有一个候选时是噪声。
            List<String> singleNotes = new ArrayList<>(notes.contradictions);
            // 决策行也要带上：单候选时「按证据级选了哪个」是噪声，但「我们主动不取某条证据」（占位描述符、
            // 编号冲突）不是噪声——那是玩家要知道的「这次放弃了什么」。丢掉它，那条决策就只活在一次计算里。
            singleNotes.addAll(notes.decisions);
            // 这一行讲的是「谁输了、输在哪一级」。制品只有一份描述符时没有输家，losers= 恒为 <none>，
            // 对玩家与开发者都是噪声；有第二份声明（真的或桩）时它才是可复核的信息，必须出。
            if (claims.size() > 1) {
                singleNotes.add(evidenceLine(chosen, claims));
            }
            for (Claim other : claims) {
                if (!other.equals(chosen)) {
                    singleNotes.add("METADATA_STUB_IGNORED stub=" + other.format().label() + " id=" + other.declaredId()
                            + " descriptor=" + other.descriptor() + " reason=" + other.evidence());
                }
            }
            singleNotes.addAll(unselectedDeclarationNotes(claims, chosen));
            return new Chosen(chosen.format(), claims, false, singleNotes, decision.by(), decision.basis());
        }
        List<String> hybridNotes = new ArrayList<>();
        List<String> notLoaded = substantive.stream()
                .filter(claim -> claim != chosen)
                .map(claim -> claim.format().label())
                .toList();
        hybridNotes.add("HYBRID_FORMAT_CHOSEN format=" + chosen.format().label() + " id=" + chosen.declaredId()
                + " notLoaded=" + notLoaded + " entrypoints=" + chosen.entrypoints());
        hybridNotes.addAll(unselectedDeclarationNotes(claims, chosen));
        hybridNotes.add(evidenceLine(chosen, claims));
        hybridNotes.addAll(notes.decisions);
        hybridNotes.addAll(notes.contradictions);
        return new Chosen(chosen.format(), claims, true, hybridNotes, decision.by(), decision.basis());
    }

    /**
     * **未被选中的描述符**里出现的能力声明，逐条留痕。
     *
     * <p>为什么必须有这一行：选型只决定「谁是主描述符」（依赖、入口点、AW 语义以谁为准），
     * <b>不决定另一份里的声明就看不见</b>。真实制品 {@code BadOptimizations-3.0.1-1.20.1.jar} 同时带
     * {@code fabric.mod.json}（声明 {@code accessWidener = badoptimizations.accesswidener}）与 Forge 描述符，
     * 选型选了 forge，于是那份 AW 从来没有进入转换——而日志里只剩一句 {@code notLoaded=[fabric]}，
     * 读的人看不出「这件制品声明了我们没应用的一处放宽」。
     *
     * <p>默认**不应用**：应用哪一份属于选型语义（玩家装的是哪条加载器的制品），我们不做主。
     * 所以这里只记风险，让它在启动摘要里可读、可追。
     */
    private static List<String> unselectedDeclarationNotes(List<Claim> claims, Claim chosen) {
        List<String> lines = new ArrayList<>();
        for (Claim claim : claims) {
            if (claim.equals(chosen) || claim.declaredAccessWidener().isEmpty()) {
                continue;
            }
            lines.add(dev.unimute.failure.EventCodes.UNSELECTED_DESCRIPTOR_DECLARATION + " format=" + claim.format().label()
                    + " id=" + claim.declaredId()
                    + " key=accessWidener value=" + claim.declaredAccessWidener()
                    + " reason=这份描述符没被选型采用（见 notLoaded），它声明的放宽文件因此没有进入转换；"
                    + "我们按选型语义不擅自应用另一份描述符的声明，但这条声明不能只留一句 notLoaded");
        }
        return lines;
    }

    /**
     * 「凭什么算实质化」这一行：等级是<b>字段</b>，不是散文。
     *
     * <h2>为什么必须是一行独立的结构化记录</h2>
     *
     * <p>证据等级（E0–E3）回答的是「这条声明被 jar 里的什么代码实质化」：E3 是入口点类能落地、
     * E2 是 jar 里引用了对应 API、E1 只有 mixin/适配器/放宽文件落在地上、E0 是纯声明。
     * 它此前只寄生在某条决策行的 {@code evidence=} 自由文本里，散文里的字段既查不到也断言不了，
     * 于是「为什么这件被当成桩」只能靠人回头读代码。这一行把它变回字段。
     *
     * <p>{@code losers=} 必须带名字：只说「winner 是谁」的摘要答不出「谁输了、输在哪一级」，
     * 而那正是两份描述符并存时唯一的可复核信息。
     */
    private static String evidenceLine(Claim decisive, List<Claim> claims) {
        List<String> losers = new ArrayList<>();
        for (Claim other : claims) {
            if (other.equals(decisive)) {
                continue;
            }
            losers.add(other.format().label() + "@" + other.descriptor()
                    + (other.substantiated() ? "(" + other.level().name() + ")" : "(NOT_SUBSTANTIATED)"));
        }
        return "CLASSIFY_EVIDENCE Level=" + decisive.level().name()
                + " format=" + decisive.format().label()
                + " decisive=" + (decisive.substantiated() ? "SUBSTANTIATED" : "NOT_SUBSTANTIATED")
                + " losers=" + (losers.isEmpty() ? "<none>" : String.join(",", losers));
    }

    private static String levelOf(List<Claim> candidates, Format format) {
        return candidates.stream()
                .filter(claim -> claim.format() == format)
                .map(claim -> claim.level().name())
                .findFirst()
                .orElse(EvidenceLevel.E0.name());
    }

    private static String ambiguousDetail(List<Claim> substantive) {
        List<String> parts = new ArrayList<>();
        for (Claim claim : substantive) {
            parts.add(claim.format().label() + "(id=" + claim.declaredId() + ", " + claim.descriptor() + ")");
        }
        return "同一个制品里有两份以上被代码实质化的加载器声明，且 modId 不同：" + String.join(" 与 ", parts)
                + "：按哪一份转换都会把另一份的声明当成不存在，不许猜";
    }

    private static List<String> descriptors(List<Claim> claims) {
        return claims.stream().map(Claim::descriptor).toList();
    }

    private static List<String> formats(List<Claim> claims) {
        return claims.stream().map(claim -> claim.format().label()).toList();
    }

    private static List<String> labels(List<Format> formats) {
        return formats.stream().map(Format::label).toList();
    }

    private static String describeAll(List<Claim> claims) {
        List<String> parts = new ArrayList<>();
        for (Claim claim : claims) {
            parts.add(claim.format().label() + "(" + claim.descriptor() + "：" + claim.evidence() + ")");
        }
        return String.join("；", parts);
    }

    /** Fabric 侧证据级：入口点类（E3）&gt; 引用 {@code net/fabricmc}（E2）&gt; 资产在制品里（E1）。 */
    private static Claim fabric(SourceJar jar) throws IOException {
        JsonNode root = parseOrRefuse(jar, Format.FABRIC, FABRIC_DESCRIPTOR);
        String id = root.path("id").asText("");
        JsonNode entrypoints = root.path("entrypoints");
        Set<String> classes = new TreeSet<>();
        Set<String> keys = new TreeSet<>();
        Set<String> preLaunchOnly = new TreeSet<>();
        if (entrypoints.isObject()) {
            entrypoints.fieldNames().forEachRemaining(key -> {
                keys.add(key);
                for (String name : entrypointClassNames(entrypoints.path(key))) {
                    String entry = name.replace('.', '/') + ".class";
                    classes.add(entry);
                    if (key.equals("preLaunch")) {
                        preLaunchOnly.add(entry);
                    }
                }
            });
        }
        Set<String> available = availableEntries(jar);
        Set<String> present = new TreeSet<>();
        for (String entry : classes) {
            if (available.contains(entry)) {
                present.add(entry);
            }
        }
        // 只有一个 preLaunch 入口的制品不算实质化：preLaunch 是作者用来「先打一行报错」的钩子，
        // 它不注册任何游戏内容。journeymap 的桩正是这个形态。
        Set<String> live = new TreeSet<>(present);
        live.removeAll(preLaunchOnly);
        // 实质化对象是「描述符里任何一类声明所指的实体」，不只是入口点：语言适配器库、纯 mixin 库、
        // 只提供 API 的库都可能一条 entrypoint 都不声明。
        Set<String> mixinClasses = new TreeSet<>();
        int mixinConfigs = 0;
        for (String configEntry : mixinConfigEntries(root, jar)) {
            mixinConfigs++;
            mixinClasses.addAll(mixinClassesOf(jar, configEntry));
        }
        Set<String> mixinPresent = new TreeSet<>();
        for (String entry : mixinClasses) {
            if (available.contains(entry)) {
                mixinPresent.add(entry);
            }
        }
        List<String> adapters = new ArrayList<>();
        JsonNode declaredAdapters = root.path("languageAdapters");
        if (declaredAdapters.isObject()) {
            declaredAdapters
                    .fieldNames()
                    .forEachRemaining(key -> adapters.add(declaredAdapters.path(key).asText()));
        }
        Set<String> adaptersPresent = new TreeSet<>();
        for (String adapter : adapters) {
            String entry = adapter.replace('.', '/') + ".class";
            if (available.contains(entry)) {
                adaptersPresent.add(entry);
            }
        }
        String accessWidener = root.path("accessWidener").asText("");
        boolean accessWidenerPresent = !accessWidener.isEmpty() && available.contains(accessWidener);
        // 打包型制品（Fabric API 这种）把模块放在嵌套 jar 里，外层描述符一条入口点都不声明。
        boolean bundle = keys.isEmpty() && hasNestedDescriptor(jar);
        int references = countReferences(jar, FABRIC_API_PACKAGE);

        List<String> evidence = new ArrayList<>();
        evidence.add("entrypoints " + (classes.isEmpty()
                ? "未声明"
                : present.size() + "/" + classes.size() + " 个类在制品里（其中能落地到游戏的 " + live.size() + " 个）"));
        evidence.add("mixins " + (mixinConfigs == 0
                ? "未声明"
                : mixinConfigs + " 份配置列出的 " + mixinPresent.size() + "/" + mixinClasses.size() + " 个类在制品里"));
        evidence.add("languageAdapters " + (adapters.isEmpty()
                ? "未声明"
                : adaptersPresent.size() + "/" + adapters.size() + " 个适配器类在制品里"));
        evidence.add("accessWidener "
                + (accessWidener.isEmpty() ? "未声明" : (accessWidenerPresent ? "文件在制品里" : "声明的文件不在制品里")));
        evidence.add(references == 0
                ? "jar 内零 " + FABRIC_API_PACKAGE + " 引用"
                : "jar 内 " + references + " 个类引用 " + FABRIC_API_PACKAGE);

        // 判据只抓「桩」这一种形态，不要求「必须落地某一类」：
        // 一个合法模组可以一条 entrypoint、一份 mixin、一个适配器都不声明（纯资源/纯数据模组）。
        boolean onlyPreLaunch = keys.size() == 1 && keys.contains("preLaunch");
        boolean landed = !live.isEmpty() || !mixinPresent.isEmpty() || !adaptersPresent.isEmpty()
                || accessWidenerPresent || bundle;
        // 「指了东西却一个都不在制品里」就是桩：冒充件（forge 制品里塞一份 fabric.mod.json）正是这个形态。
        boolean declaresCode = !classes.isEmpty() || !mixinClasses.isEmpty() || !adapters.isEmpty()
                || !accessWidener.isEmpty();
        boolean substantiated = declaresCode ? landed : !onlyPreLaunch;
        EvidenceLevel level = EvidenceLevel.E0;
        if (!live.isEmpty()) {
            level = EvidenceLevel.E3;
        } else if (references > 0) {
            level = EvidenceLevel.E2;
        } else if (landed) {
            level = EvidenceLevel.E1;
        }
        return new Claim(
                Format.FABRIC,
                FABRIC_DESCRIPTOR,
                id,
                substantiated,
                level,
                String.join("，", evidence),
                List.copyOf(live),
                accessWidener);
    }

    /**
     * Forge / NeoForge 侧证据级：本族的 {@code @Mod} 类在（E3）&gt; 有类引用本族 API（E2）&gt; 只有元数据（E0）。
     *
     * <p>两侧各数各的：{@code net.minecraftforge} 的引用<b>不能</b>算 NeoForge 的证据，反过来也一样。
     * 1.20.1 的 NeoForge 模组用的是 Forge 包名，所以它们会落在 FORGE 那条声明上——那正是我们要的结论
     * （1.20.1 上它就是一个 Forge 格式的模组）。
     *
     * <p>「{@code mods.toml} 声明了 modId」只说明<b>它自己是谁</b>，不说明代码落地：yacl 的两份 toml 里
     * {@code modId = "forge"} / {@code modId = "neoforge"} 是<b>依赖</b>声明，真正的 {@code [[mods]] modId}
     * 是它自己的 id，两者在同一个文件里但是两个字段——只读后者、并且只把「有 id」当 E0。
     */
    private static Claim toml(SourceJar jar, Format format, String descriptor) throws IOException {
        String text = new String(jar.requireEntry(descriptor), StandardCharsets.UTF_8);
        Optional<String> id = firstModsTableValue(text, "modId");
        String annotation = format == Format.NEOFORGE ? NEOFORGE_MOD_ANNOTATION : FORGE_MOD_ANNOTATION;
        String apiPackage = format == Format.NEOFORGE ? NEOFORGE_API_PACKAGE : FORGE_API_PACKAGE;
        Set<String> annotated = annotatedClasses(jar, annotation);
        int references = countReferences(jar, apiPackage);
        List<String> evidence = new ArrayList<>();
        evidence.add(id.map(value -> "[[mods]] 声明 modId=" + value).orElse("没有可读的 [[mods]] modId"));
        evidence.add(annotated.isEmpty() ? "制品里没有本族的 @Mod 类" : "制品里有 " + annotated.size() + " 个本族 @Mod 类");
        evidence.add(references == 0 ? "jar 内零 " + apiPackage + " 引用" : "jar 内 " + references + " 个类引用 " + apiPackage);
        EvidenceLevel level = !annotated.isEmpty() ? EvidenceLevel.E3 : (references > 0 ? EvidenceLevel.E2 : EvidenceLevel.E0);
        if (isPlaceholderDescriptor(text)) {
            // 占位描述符（Sinytra Connector 的 `[properties] connector:placeholder = true`）声明的是
            // 「这个 jar 由谁打包发到这个渠道」，不是「代码针对哪套 API」。它既不能算实质化证据，
            // 也不能当格式依据——continuity 的 mods.toml 正是这种：代码全是 Fabric 的。
            evidence.add("占位描述符（connector:placeholder=true）：只声明包装/发行渠道，不构成实质化证据");
            level = EvidenceLevel.E0;
            return new Claim(format, descriptor, id.orElse(""), false, level, String.join("，", evidence), List.of());
        }
        // 描述符真的声明了 modId 才算「这条声明成立」；@Mod 只在证据级里区分强弱。
        return new Claim(
                format, descriptor, id.orElse(""), id.isPresent(), level, String.join("，", evidence), List.of());
    }

    /**
     * 这份 toml 是不是占位描述符：`[properties]` 里写着 {@code connector:placeholder = true}。
     *
     * <p>Sinytra Connector 用它把一份 Fabric 制品挂到 Forge 渠道上：`mods.toml` 只为了「能被 Forge 侧读到」，
     * 真正的代码、入口点、mixin 全在 Fabric 描述符里。把它当成实质化证据，等于用包装纸给制品判身份。
     *
     * <p>只认这一个键，不推而广之：别的 `[properties]` 键（例如 `connector:ignoreDeprecated`）不影响身份。
     */
    private static boolean isPlaceholderDescriptor(String toml) {
        for (String line : toml.lines().toList()) {
            String bare = line.strip();
            int comment = bare.indexOf('#');
            String content = (comment < 0 ? bare : bare.substring(0, comment)).strip();
            int separator = content.indexOf('=');
            if (separator < 0) {
                continue;
            }
            String key = content.substring(0, separator).strip().replace("\"", "");
            String value = content.substring(separator + 1).strip();
            if (key.equals("connector:placeholder") && value.equalsIgnoreCase("true")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 描述符声明的 mixin 配置文件条目：{@code mixins} 既可以是字符串也可以是字符串数组。
     *
     * <p>只取制品里真实存在的配置文件——声明了却不带是制品缺陷，由转换器自己的缺口记，这里不重复判定。
     */
    private static List<String> mixinConfigEntries(JsonNode root, SourceJar jar) {
        List<String> entries = new ArrayList<>();
        JsonNode declared = root.path("mixins");
        List<String> names = new ArrayList<>();
        if (declared.isTextual()) {
            names.add(declared.asText());
        } else if (declared.isArray()) {
            for (JsonNode item : declared) {
                if (item.isTextual()) {
                    names.add(item.asText());
                } else if (item.isObject() && item.path("config").isTextual()) {
                    names.add(item.path("config").asText());
                }
            }
        }
        for (String name : names) {
            if (jar.has(name)) {
                entries.add(name);
            }
        }
        return entries;
    }

    /**
     * 制品里「能找到的条目」：顶层条目 + 每个直接嵌套 jar 自己的条目。
     *
     * <p>为什么必须搜嵌套：Fabric 的 JiJ（jar-in-jar）把模组代码放进 {@code META-INF/jars/*.jar}
     * 是合法且常见的形态，只在顶层查会把这类正常制品判成「描述符里的实体一个都不在制品里」。
     */
    private static Set<String> availableEntries(SourceJar jar) throws IOException {
        Set<String> available = new TreeSet<>(jar.entryNames());
        for (String nested : jar.nestedJars()) {
            Optional<SourceJar> view = jar.sub(nested);
            if (view.isPresent()) {
                available.addAll(view.get().entryNames());
            }
        }
        return available;
    }

    private static Set<String> mixinClassesOf(SourceJar jar, String configEntry) throws IOException {
        Set<String> classes = new TreeSet<>();
        JsonNode config = JSON.readTree(jar.requireEntry(configEntry));
        // 包的两种书写（点分与内部名）在真实制品里都出现过；制品条目一律是内部名，
        // 所以这里统一成斜杠——否则「mixin 类在不在制品里」永远查不到，判据静默失效。
        String packageName = config.path("package").asText("").replace('.', '/');
        for (String key : List.of("mixins", "client", "server")) {
            JsonNode list = config.path(key);
            if (!list.isArray()) {
                continue;
            }
            for (JsonNode item : list) {
                if (item.isTextual()) {
                    classes.add((packageName.isEmpty() ? "" : packageName + "/") + item.asText().replace('.', '/') + ".class");
                }
            }
        }
        return classes;
    }

    /** 嵌套 jar 里有没有自己的 {@code fabric.mod.json}：打包型制品（Fabric API 这一类）的判据。 */
    private static boolean hasNestedDescriptor(SourceJar jar) throws IOException {
        for (String nestedPath : jar.nestedJars()) {
            Optional<SourceJar> nested = jar.sub(nestedPath);
            if (nested.isPresent() && nested.get().has(FABRIC_DESCRIPTOR)) {
                return true;
            }
        }
        return false;
    }

    /** 一个 entrypoint 槽位的值：字符串或字符串数组，取里面的类名。 */
    private static List<String> entrypointClassNames(JsonNode slot) {
        List<String> names = new ArrayList<>();
        if (slot.isTextual()) {
            names.add(slot.asText());
        } else if (slot.isArray()) {
            for (JsonNode item : slot) {
                if (item.isTextual()) {
                    names.add(item.asText());
                }
            }
        }
        return names;
    }

    /**
     * 数一遍有几个类文件引用了某个 API 包（常量池里的内部名就是纯 ASCII）。
     *
     * <p>打包型制品（Fabric API）的模块全在嵌套 jar 里，外层一个引用都没有——外层数不到就把嵌套 jar
     * 也算上，否则一件货真价实的 Fabric API 会因为「外层零引用」被判成桩。
     */
    private static int countReferences(SourceJar jar, String internalPackage) throws IOException {
        int count = countReferencesIn(jar, internalPackage);
        for (String nestedPath : jar.nestedJars()) {
            Optional<SourceJar> nested = jar.sub(nestedPath);
            if (nested.isPresent()) {
                count += countReferencesIn(nested.get(), internalPackage);
            }
        }
        return count;
    }

    private static int countReferencesIn(SourceJar jar, String internalPackage) throws IOException {
        byte[] marker = internalPackage.getBytes(StandardCharsets.US_ASCII);
        int count = 0;
        for (String entry : new TreeSet<>(jar.entryNames())) {
            if (!entry.endsWith(".class")) {
                continue;
            }
            if (contains(jar.requireEntry(entry), marker)) {
                count++;
            }
        }
        return count;
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        for (int start = 0; start + needle.length <= haystack.length; start++) {
            boolean same = true;
            for (int offset = 0; offset < needle.length; offset++) {
                if (haystack[start + offset] != needle[offset]) {
                    same = false;
                    break;
                }
            }
            if (same) {
                return true;
            }
        }
        return false;
    }

    /** {@code [[mods]]} 表里的第一个 {@code modId}；没有就空。 */
    private static Optional<String> firstModsTableValue(String text, String key) {
        boolean inMods = false;
        for (String rawLine : text.split("\n", -1)) {
            String line = stripComment(rawLine).trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("[")) {
                inMods = line.equals("[[mods]]");
                continue;
            }
            if (!inMods) {
                continue;
            }
            int equals = line.indexOf('=');
            if (equals < 0) {
                continue;
            }
            if (!line.substring(0, equals).trim().equals(key)) {
                continue;
            }
            String value = line.substring(equals + 1).trim();
            if (value.length() >= 2 && (value.charAt(0) == '"' || value.charAt(0) == '\'')) {
                value = value.substring(1, value.length() - 1);
            }
            if (!value.isEmpty()) {
                return Optional.of(value);
            }
        }
        return Optional.empty();
    }

    private static String stripComment(String line) {
        int hash = line.indexOf('#');
        return hash < 0 ? line : line.substring(0, hash);
    }

    /** 制品里带指定注解的类级注解的类（内部名，已排序）。 */
    private static Set<String> annotatedClasses(SourceJar jar, String annotation) throws IOException {
        Set<String> annotated = new LinkedHashSet<>();
        for (String entry : new TreeSet<>(jar.entryNames())) {
            if (!entry.endsWith(".class")) {
                continue;
            }
            boolean[] found = {false};
            new ClassReader(jar.requireEntry(entry))
                    .accept(
                            new ClassVisitor(Opcodes.ASM9) {
                                @Override
                                public org.objectweb.asm.AnnotationVisitor visitAnnotation(
                                        String descriptor, boolean visible) {
                                    if (annotation.equals(descriptor)) {
                                        found[0] = true;
                                    }
                                    return null;
                                }
                            },
                            ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            if (found[0]) {
                annotated.add(entry);
            }
        }
        return annotated;
    }

    /**
     * 平票时的确认界面内容：图标、名字、版本、我们看到了哪几份描述符，以及「为什么还来问你」。
     *
     * <p>只在真平票时构造（罕见路径），所以这里读描述符取展示字段是划算的：宿主不需要再去读 jar。
     */
    private static Prompt prompt(SourceJar jar, List<Claim> leaders, String whyNotDecided) {
        List<String> ids = new ArrayList<>();
        List<String> versions = new ArrayList<>();
        String icon = "";
        for (Claim claim : leaders) {
            ids.add(claim.declaredId());
            if (claim.format() == Format.FABRIC) {
                JsonNode root = parseDescriptor(jar, FABRIC_DESCRIPTOR);
                versions.add(root.path("version").asText(""));
                if (icon.isEmpty()) {
                    icon = root.path("icon").asText("");
                }
            } else {
                String text = new String(jar.requireEntry(claim.descriptor()), StandardCharsets.UTF_8);
                versions.add(firstModsTableValue(text, "version").orElse(""));
                if (icon.isEmpty()) {
                    icon = firstModsTableValue(text, "logoFile").orElse("");
                }
            }
        }
        return new Prompt(
                jar.sha256(),
                jar.fileName(),
                ids,
                versions,
                icon,
                descriptors(leaders),
                leaders.stream().map(Claim::format).toList(),
                whyNotDecided);
    }

    /**
     * 解析一份描述符；解析不了就抛 {@link UnreadableDescriptorException}，由 {@link #select} 折成
     * {@code MOD_METADATA_UNREADABLE} 的拒绝。
     *
     * <p><b>为什么必须在这里接住</b>：描述符被截断/写坏是<b>制品侧</b>的问题（模组缺陷），
     * 上游 Fabric 的 loader 也是这么判的。它此前直接冒到 {@code LoaderMain.execute} 被折成
     * {@code INTERNAL_DEFECT}——于是同一件坏制品在转换期归 `MOD_METADATA_UNREADABLE`（模组缺陷），
     * 在判定期却归「加载器自身崩溃」（EXIT=3、无判决行），两处判据给出相反的归属。
     */
    private static JsonNode parseOrRefuse(SourceJar jar, Format format, String descriptor) throws IOException {
        try {
            return JSON.readTree(jar.requireEntry(descriptor));
        } catch (com.fasterxml.jackson.core.JsonProcessingException broken) {
            throw new UnreadableDescriptorException(
                    format, descriptor, descriptor + " 解析失败（" + broken.getOriginalMessage() + "）", broken);
        }
    }

    /** 描述符读不动：归 {@code MOD_METADATA_UNREADABLE}（模组缺陷），不许冒到顶层。 */
    static final class UnreadableDescriptorException extends IOException {
        private static final long serialVersionUID = 1L;

        final Format format;
        final String descriptor;

        UnreadableDescriptorException(Format format, String descriptor, String detail, Throwable cause) {
            super(detail, cause);
            this.format = format;
            this.descriptor = descriptor;
        }
    }

    /**
     * 描述符读不动：Ambigous/Unsubstantiated 之外的第三种「判不了」，但它有明确归属（模组缺陷），
     * 所以不复用那两条——那两条的码分别是「两份不同 modId 的声明」与「有描述符但没有代码实质化」。
     */
    public record Unreadable(Format format, String descriptor, String detail, LoadRefusal refusal)
            implements Selection {

        @Override
        public List<Claim> claims() {
            return List.of();
        }

        @Override
        public List<String> notes() {
            return List.of("METADATA_UNREADABLE format=" + format.label() + " descriptor=" + descriptor
                    + " detail=" + detail);
        }
    }

    /**
     * 解析一份**已经在上一步成功解析过**的描述符。
     *
     * <p>失败只可能是「同一次判定里同一个条目两次给出不同结果」，那是我们自己的缺陷，
     * 不是制品的问题，所以抛出而不是当成「没有」——把它降级成空值会让确认界面无声地少显示字段。
     */
    private static JsonNode parseDescriptor(SourceJar jar, String entry) {
        try {
            return JSON.readTree(jar.requireEntry(entry));
        } catch (IOException broken) {
            throw new IllegalStateException("描述符第二次解析失败（内部缺陷）：" + entry + " in " + jar.fileName(), broken);
        }
    }
}
