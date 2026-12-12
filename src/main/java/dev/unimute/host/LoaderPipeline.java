package dev.unimute.host;

import dev.unimute.convert.FabricConverter;
import dev.unimute.convert.GapLedger;
import dev.unimute.convert.LoaderClaims;
import dev.unimute.convert.LoadUnits;
import dev.unimute.convert.NestedModules;
import dev.unimute.depend.DependencyGraph;
import dev.unimute.depend.DependencySources;
import dev.unimute.convert.NeoForgeConverter;
import dev.unimute.convert.SourceJar;
import dev.unimute.convert.TargetProjection;
import dev.unimute.preflight.host.MappingProfile;
import dev.unimute.convert.forge.ForgeConverter;
import dev.unimute.depend.NeoForgeModsToml;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.RefusalTally;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.EntrypointArgumentPreflight;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.MixinPreflight;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 启动阶段的最小装配：制品 → UMIR → 对照宿主插槽预检 → 静态计划，或拒绝。
 *
 * <p>这一层只做编排：来源加载器按**制品内容**分派（含 {@code fabric.mod.json} 走 {@link FabricConverter}，
 * 含 {@code META-INF/neoforge.mods.toml} 走 {@link NeoForgeConverter}，
 * 含 {@code META-INF/mods.toml} 走 {@link ForgeConverter}；多份描述符并存是跨平台制品的正常形态，
 * 由编号信号选主描述符，只有两份都自洽、编号信号也区分不了才判 {@code MOD_METADATA_AMBIGUOUS}），
 * 插槽解析由宿主注册表负责（{@link JarInjectionTargetRegistry} 读宿主 jar 的类结构），
 * 冲突判定由 {@link MixinPreflight} 负责。判决只看条目内容，不看文件名或后缀。
 *
 * <p>预检分两步，顺序固定：先判每个入口点的参数能否被宿主提供（{@link EntrypointArgumentPreflight}
 * 对 {@link NeoForgeEntrypointArguments#declared()} 的能力声明），再判注入目标与冲突（{@link MixinPreflight}）。
 * 入口点参数这一步不允许「不知道怎么办」：要么每个参数类型都在宿主清单内，要么按
 * {@code ENTRYPOINT_ARGUMENT_UNSUPPORTED} 明确拒绝。
 *
 * <p>确定性：制品按文件名排序后依次处理。**「拒绝」的粒度是制品，不是整批**：单件被拒只拒它自己
 * （{@link ArtifactOutcome} 逐件一行，其余继续），能力缺口则摘掉那个模组的注入声明继续加载、
 * 逐条进「本次放弃了什么」，产物是 {@link Verdict.PartiallyRefused}；只有冲突类才整批停。
 */
public final class LoaderPipeline {

    static final String FABRIC_METADATA = "fabric.mod.json";
    static final String NEOFORGE_METADATA = NeoForgeModsToml.PATH;
    /** 旧 Forge（mods.toml）的元数据入口：走 {@link ForgeConverter}，与另外两种元数据并列。 */
    static final String FORGE_METADATA = "META-INF/mods.toml";
    /**
     * 宿主按来源格式作答、因此不在「本次加载集合」里的身份：依赖它们等于依赖我们或依赖平台，恒满足。
     *
     * <p>这张表是「哪些依赖不该判缺失」的唯一判据，逐条写明身份而不是靠记忆维护：
     * <ul>
     *   <li>{@code java} —— <b>虚拟依赖</b>：Fabric/Forge 都当它恒满足（Java 版本要求另行判定），
     *       漏了它会把生态里最基础的件直接判死；</li>
     *   <li>{@code minecraft} —— 平台身份：游戏本体由宿主提供；</li>
     *   <li>{@code fabric} / {@code fabricloader} —— 平台身份：Fabric 的元数据 id 与加载器 id，
     *       由我们按来源格式作答（{@code fabric} 出现在 4 件真实制品的依赖里）；</li>
     *   <li>{@code forge} / {@code neoforge} —— 平台身份：两种 Forge 系的加载器 id；</li>
     *   <li>{@code quilt_loader} —— 平台身份：Quilt 的加载器 id；</li>
     *   <li>{@code unimute} —— 我们自己的身份：模组可以声明依赖本加载器。</li>
     * </ul>
     *
     * <p>防回归用例：{@code HostProvidedDependenciesTest} 断言「只声明 java 与 minecraft 的制品必须通过」。
     * 这张表的长期归属是 L2 的 {@code depend/**}，重载落地后从这里切过去，不留两份判据。
     */
    private static final java.util.Set<String> HOST_PROVIDED = java.util.Set.of(
            "java",
            "minecraft",
            "fabric",
            "fabricloader",
            "forge",
            "neoforge",
            "quilt_loader",
            "unimute");

    /**
     * 第 5 档的素材：被我们的 API 面等价物顶上的依赖 id → 垫片名。
     *
     * <p><b>今天是零，而且是查过的零</b>：{@code contracts/version-identity.json} 里我们作答的五个身份
     * （{@code minecraft} / {@code forge} / {@code neoforge} / {@code fabricloader} / {@code fabric}）全部已经写在
     * {@link #HOST_PROVIDED} 里，由第 0 档作答、走不到垫片这一档；除它们之外我们没有对任何 modId 出等价物
     * ——{@code net/fabricmc/**}、{@code net/minecraftforge/**} 那些垫片是**类**，不是 modId。
     *
     * <p>空表不等于「这一档没看」：素材里它是全档可见的，`all-tiers` 因此仍为 true，证据行印 {@code shims=0}。
     * 将来真给某个 modId 出了等价物就加在这一行，不在求值器里特判。
     */
    private static final Map<String, String> SHIMS = Map.of();

    private static final String METADATA_SPEC =
            "fabric.mod.json、META-INF/neoforge.mods.toml 与 META-INF/mods.toml（按内容三选一）";

    /** 来源格式判定留下的观测量（选了哪一侧、忽略了哪份描述符桩），由入口写进启动摘要。 */
    private final List<String> formatNotes = new ArrayList<>();
    /** 计划期唯一性合并掉的单元（A3）：它们不交给下游，台账里逐条说明了与谁同字节。 */
    private final List<String> mergedUnits = new ArrayList<>();
    /** 嵌套展开留下的观测，按**产出它的那件制品**（jar 文件名）归组：报表要挂到那一行上。 */
    private final Map<String, List<String>> nestedNotes = new LinkedHashMap<>();

    /**
     * 夹带清单：外层制品文件名 → （它夹带的载荷 modId → 载荷版本）。
     *
     * <p>依赖求值第 3 档（制品自带 / JiJ）的素材。这份清单只能由 {@link NestedModules} 出——
     * 「哪些条目算载荷、外层是谁」那条判据在它那儿；我们在这里按 {@code outer!/inner} 字符串再解析一遍，
     * 就是同一条判据的第二份实现，而分叉的表现恰好是「夹带里明明带着的依赖被判成缺失」。
     */
    private final Map<String, Map<String, String>> bundledByArtifact = new LinkedHashMap<>();

    /** 嵌套载荷的内层路径：{@code 外层制品文件名|载荷 modId} → {@code META-INF/jars/…}。只用于候选的来源行。 */
    private final Map<String, String> nestedInnerPath = new LinkedHashMap<>();

    /** 依赖求值留下的证据行（档位分布、素材覆盖面），由入口 {@code LoaderMain} 打印。 */
    private final List<String> dependencyNotes = new ArrayList<>();

    /** 判不出来时问谁。默认「不问」：命令行、无人值守、无界面都靠它，且它绝不阻塞。 */
    private ModLoaderPrompt prompt = ModLoaderPrompt.none();

    /**
     * 逐件判决：组模式下每件制品都要有一行，被拒的那件只记它自己，其余制品继续处理。
     *
     * <p>此前转换聚合处遇到第一件拒绝就整批结束，45 件语料那次只有 1 件拿到判决行、44 件连转换都没做——
     * **没有逐件判决就没有通过率**，而通过率是最终口径。
     */
    private final List<ArtifactOutcome> artifactOutcomes = new ArrayList<>();

    /** 能力缺口造成的欠账（{@code UNMAPPED_DECLARATIONS} 一族）：默认继续加载，进启动摘要逐条写。 */
    private final List<String> unmappedDebts = new ArrayList<>();

    /**
     * 同一批欠账按**制品**归档：逐件判决行的 {@code gaps=} 就是从这里数出来的。
     *
     * <p>为什么按制品而不是按模组：一个模组 id 可以被两份制品同时声明（fabric/forge 同 id 那一类），
     * 按模组归档会把同一条欠账算到两件制品头上——本地 45 件整批就出现过 `attributed=3320 > total=2747`。
     * 制品就是判决行的单位，归档键跟着它走。欠账只有一处产生（{@link #recordDebt}），不解析任何文字。
     */
    private final Map<String, List<String>> debtsByArtifact = new LinkedHashMap<>();

    /**
     * 本次转换成功的全部模组 id：预检一族的拒绝记录把模组 id 写在 {@code subject} 里（结构化字段，
     * 不是从 detail 文字里猜），这个集合用来确认「subject 确实是个模组 id」再据它归件。
     */
    private final java.util.Set<String> knownModIds = new java.util.LinkedHashSet<>();

    /** 同一批欠账的结构化形态：{@link #unmappedDebts()} 的那一行由它生成，两者不会各说一套。 */
    private final List<ConversionGap> conversionGaps = new ArrayList<>();

    /**
     * P5 的输入事实：哪些单元往哪个 owner 上新加了哪个成员（由转换期收集，计划期裁定）。
     *
     * <p>为什么在转换期收：混合类的字节只有那里拿得到（{@link SourceJar}），而裁定必须发生在任何字节被
     * 改写之前。收集只记事实，不判冲突——判在 {@link #preflight}。
     */
    private final List<dev.unimute.plan.MemberAddition> memberAdditions = new ArrayList<>();

    /**
     * P5 事实的去重键：{@code unit|owner#name descriptor}。
     *
     * <p>同一个混合类可能在多份配置里被列两次、同一个成员也可能被同一单元的两条声明各收一次；
     * 不去重就会让「同一单元的两条事实」在裁定里被当成冲突，于是出现
     * {@code from=krypton to=krypton$field_11651}（两侧同一个单元）这种误改名——主验收实测。
     */
    private final java.util.Set<String> memberAdditionKeys = new java.util.HashSet<>();

    /** 单元 → 本轮确定性排序位次（转换顺序 = 输入制品的确定性顺序；落盘保证跨运行稳定）。 */
    private final Map<String, Integer> memberNamespaceRanks = new LinkedHashMap<>();

    /**
     * P5 的裁定结果，**一次装载只算一次**。
     *
     * <p>缺口轮次会重复调 {@link #preflight}（摘掉注入声明再判一次），裁定若每轮重算，就会把
     * 已经套上前缀的名字再套一层（{@code lithium$…} → {@code unimute$lithium$18d82641$…}），
     * 那不是「多算一遍」，那是改坏字节。
     */
    private dev.unimute.plan.MemberNamespacePlan.Decision memberNamespace;

    /**
     * 改名裁定的落盘根（游戏目录）。{@code null} = 这次不落盘（用例与无游戏目录的路径），
     * 裁定照常做，只是跨运行稳定那一条不生效——这一条会进摘要，不许静默。
     */
    private java.nio.file.Path configRoot;

    /** 归不到具体模组的能力缺口：留着给入口打印，不因此拒绝整组。 */
    private final List<LoadRefusal> misplacedGaps = new ArrayList<>();

    /**
     * 本次加载有没有真正评估过注入面（预检跑过没有）。
     *
     * <p>为什么它要进逐件判决行：整批在依赖/转换阶段就被拒时，预检一次都没跑，注入面欠账自然一条都没记——
     * 这时 `gaps=0` 说的是「我们没评过」，不是「它没有债」。判 PASS 的「全量欠账 = 0」，
     * 全量没算过就不成立，入口把这一格印出来，报表据此记「没跑」而不是 PASS。
     */
    private boolean injectionSurfaceEvaluated;

    /** 本次加载是否评估过注入面（假 = 预检没跑，逐件行的 `gaps=` 不含注入面欠账）。 */
    public boolean injectionSurfaceEvaluated() {
        return injectionSurfaceEvaluated;
    }

    /**
     * 能力缺口逐轮摘注入的上限（兜底，不是证明）。
     *
     * <p>每一轮要么摘掉全部归得到模组的注入声明、要么（归不到模组时）摘掉全部模组的注入声明，
     * 所以正常情况下两三轮就收敛；16 只是防止「摘了还在、还在还摘」的循环把启动拖住，
     * 它**不**断言「轮数 ≤ 模组数」——那个不变量代码里没有检查，别把它当判据读。 */
    private static final int MAX_GAP_ROUNDS = 16;

    /**
     * 一件制品的判决行。
     *
     * @param artifact 制品文件名
     * @param modIds   这件制品声明并转换成功的模组 id
     * @param refusals 这件制品的拒绝记录；空表示它被放行
     * @param debts    这件制品带的能力缺口（我方债），不构成拒绝
     */
    public record ArtifactOutcome(
            String artifact,
            List<String> modIds,
            List<LoadRefusal> refusals,
            List<String> debts,
            List<UmIr.LoadUnit> units) {

        public ArtifactOutcome {
            modIds = List.copyOf(modIds);
            refusals = List.copyOf(refusals);
            debts = List.copyOf(debts);
            units = List.copyOf(units);
        }

        /** 老的四参形态：{@code units} 缺省为空表（＝这次没有展开出单元）。 */
        public ArtifactOutcome(
                String artifact, List<String> modIds, List<LoadRefusal> refusals, List<String> debts) {
            this(artifact, modIds, refusals, debts, List.of());
        }

        /** 这件制品是否被拒（缺口不算拒绝：缺口是债，我们仍然加载）。 */
        public boolean refused() {
            return !refusals.isEmpty();
        }
    }

    /** 本次转换的逐件判决，按制品文件名排序（与 {@link #ordered(List)} 同一顺序）。 */
    public List<ArtifactOutcome> artifactOutcomes() {
        // 「这件制品背了几条债」只在这里算一次：按制品名从同一份记录取，
        // 不解析欠账文字，也不让任何调用方自己再数一遍（两处各数一次就是两条事实）。
        List<ArtifactOutcome> joined = new ArrayList<>(artifactOutcomes.size());
        for (ArtifactOutcome outcome : artifactOutcomes) {
            List<String> debts = debtsByArtifact.getOrDefault(outcome.artifact(), List.of());
            joined.add(debts.equals(outcome.debts())
                    ? outcome
                    : new ArtifactOutcome(
                            outcome.artifact(), outcome.modIds(), outcome.refusals(), debts, outcome.units()));
        }
        return List.copyOf(joined);
    }

    /** 归到某件制品名下的欠账条数（{@link #unmappedDebts()} 里已按制品归进去的那部分）。 */
    public int attributedDebts() {
        return debtsByArtifact.values().stream().mapToInt(List::size).sum();
    }

    /**
     * 本次加载放弃的全部行：启动摘要「我们放弃了什么」那一节逐条打印。
     *
     * <p>两个来源进同一份清单：转换期未承载的声明（{@code UNMAPPED_DECLARATIONS} 一族）与预检期
     * 摘掉注入声明的那几轮（「放弃：<code> …」）。分两份清单就会出现「摘要说 13 条、台账 11 条」。
     */
    public List<String> unmappedDebts() {
        return List.copyOf(unmappedDebts);
    }

    /**
     * 一条**转换期**缺口的结构化形态。
     *
     * <p>为什么要有它：这些缺口此前只以一句话存在（{@link #unmappedDebts()} 的字符串），于是
     * {@code unimute-report.json}、Mods 屏、启动摘要三处只能各自再解析那句话——同一事实三个解析器，
     * 分叉只是时间问题。字符串仍然保留，但它由本记录生成，不再是独立的一份。
     *
     * <p>字段一个都不能少：缺了 {@code artifact} 就分不清是哪件制品，缺了 {@code declaration} 开发者无从复核，
     * 缺了 {@code reason} 只剩「我们没做到」而没有「为什么」。
     *
     * @param artifact    制品文件名（外层的那个；内层载荷沿用外层制品名）
     * @param modId       声明方模组 id
     * @param code        缺口码（{@code UNMAPPED_DECLARATIONS} 一族）
     * @param declaration 未承载的声明原文
     * @param reason      我们为什么没承载
     */
    public record ConversionGap(
            String artifact, String modId, String code, String declaration, String reason) {

        public ConversionGap {
            artifact = artifact == null ? "" : artifact;
            modId = modId == null ? "" : modId;
            code = code == null ? "" : code;
            declaration = declaration == null ? "" : declaration;
            reason = reason == null ? "" : reason;
        }

        /** 给人看的一行（启动摘要与 Mods 屏都印它，措辞与结构化字段同源）。 */
        public String line() {
            return "模组 " + modId + " 的声明 " + declaration + " 没有承载（" + code + "）：" + reason;
        }
    }

    /**
     * 本次转换期缺口的**结构化**清单（单通道单读者：装配层与报表层取这一份，不解析字符串）。
     *
     * <p>与 {@link #unmappedDebts()} 同源同序：那批字符串就是这批记录逐条 {@link ConversionGap#line()} 出来的。
     */
    public List<ConversionGap> conversionGaps() {
        return List.copyOf(conversionGaps);
    }

    /**
     * 目标类名的命名空间归位表：装配层（{@code LoaderMain}）拿到宿主投影表之后装进来。
     *
     * <p>为什么默认是「没有表」：{@code TargetProjection.shared()} 只在两个属性都给齐时才建表，
     * 而真实启动走的是装配路径（宿主索引 + 成员投影），那条路必须显式传进来。
     * 没有表时装配层会印一行自述，不会静默地「什么都没投影」。
     */
    /**
     * 目标版本的档案：<b>整个装配只有一个取档点</b>。
     *
     * <p>取档走 {@link MappingProfile#requireForVersion(String)}——缺档时它抛出带码的拒绝
     * （{@code MAPPING_PROFILE_ABSENT}），不退回默认版本；三个转换器与投影都从这一份档案取值，
     * 于是「转换器按 A 版、投影按 B 版」这种半接线在结构上不可能出现。
     *
     * <p>本字段必须声明在用到它的字段之前：字段初始化按声明顺序执行。
     */
    private final MappingProfile profile =
            MappingProfile.requireForVersion(dev.unimute.convert.TargetVersion.TARGET_MINECRAFT);

    // 运行期命名空间按**目标版本**的档案给（制品自己的版本声明由转换器逐件判）。
    private TargetProjection targetProjection = TargetProjection.shared(profile);

    private FabricConverter fabricConverter = new FabricConverter(profile, targetProjection);

    private NeoForgeConverter neoForgeConverter = new NeoForgeConverter(profile, targetProjection);

    private ForgeConverter forgeConverter = new ForgeConverter(profile, targetProjection);

    /**
     * 装配层传宿主投影表：三个转换器一起换，避免出现「一族有表、另一族没有」的半接线。
     *
     * <p>必须在 {@link #load} 之前调用；转换器是无状态的，重建它们不丢任何已转换结果。
     */
    /** 装配层给「改名裁定」的落盘根（游戏目录）。不给就只在本轮生效，并在摘要里说明。 */
    public LoaderPipeline useConfigRoot(java.nio.file.Path root) {
        this.configRoot = root;
        return this;
    }

    public LoaderPipeline useTargetProjection(TargetProjection projection) {
        TargetProjection installed = java.util.Objects.requireNonNull(projection, "projection");
        this.targetProjection = installed;
        this.fabricConverter = new FabricConverter(profile, installed);
        this.neoForgeConverter = new NeoForgeConverter(profile, installed);
        this.forgeConverter = new ForgeConverter(profile, installed);
        return this;
    }

    /** 本次装配用的目标版本档案（装配层建投影表时取同一份，不许各自再取一次）。 */
    public MappingProfile profile() {
        return profile;
    }

    /** 本次装配进来的投影表有没有真表（没有时转换器按「不投影」走，摘要里要说明这一点）。 */
    public boolean hasTargetProjection() {
        return targetProjection.present();
    }
    private final EntrypointArgumentPreflight entrypointArguments = new EntrypointArgumentPreflight();
    private final EntrypointArgumentProvider entrypointArgumentProvider = NeoForgeEntrypointArguments.declared();
    // 预检与注入共用同一个懒加载 SRG 实例：两处各建一份，就会出现「预检说成员在、注入说不在」。
    private final MixinPreflight preflight = new MixinPreflight(
            dev.unimute.inject.SrgMemberProjection.ofMemberTables(
                    ModByteProjection.srgBridge().map(ModByteProjection.SrgBridge::tables)
                            .orElse(java.util.List.of())));

    public sealed interface Verdict {
        /**
         * 全部转换通过且预检通过。计划是确定性的静态计划；{@code mods} 是这次放行的 UMIR 本体，
         * 供执行层（{@link HostRunner}）在同一个判决上继续做事——执行不需要重新转换一遍。
         */
        record Planned(
                List<String> modIds,
                MixinPreflight.Plan plan,
                List<UmIr.Mod> mods,
                Map<String, GapLedger.Reconciliation> reconciliations,
                LoadClassSet classSet)
                implements Verdict {

            public Planned {
                modIds = List.copyOf(modIds);
                mods = List.copyOf(mods);
                reconciliations = Map.copyOf(reconciliations);
            }

            /** 某个制品的声明面对账；没登记时返回 {@code null}，不编一个 0 出来。 */
            public GapLedger.Reconciliation reconciliationOf(String modId) {
                return reconciliations.get(modId);
            }
        }

        /**
         * 拒绝时给出全部拒绝记录（定序），不返回任何部分计划。
         *
         * @param converted 本次已经转换成功的制品（转换阶段就失败时为空）。它<b>不是</b>「部分计划」——
         *                  没有任何一件被放行；它存在只是因为拒绝记录的归因常常只写「模组 id 或制品标识」，
         *                  而报表要按制品分行，得有个把文件名对回模组 id 的对照。拿不到 id 时不许编。
         */
        /**
         * 一部分制品被拒、其余放行（组模式）。**这是装配形态，不是判决取值**：首行判决仍然只有
         * {@code PASS} / {@code REFUSED} 两个值——多一个值等于让所有外部脚本在「读到没见过的词」时
         * 自己决定怎么办，那就是「多一个值 = 少一个契约」。
         *
         * <p>真相由逐件明细行承担；通过率永远按**制品**算，不按组算。
         */
        record PartiallyRefused(
                List<String> modIds,
                MixinPreflight.Plan plan,
                List<UmIr.Mod> mods,
                Map<String, GapLedger.Reconciliation> reconciliations,
                LoadClassSet classSet,
                List<LoadRefusal> refusals)
                implements Verdict {

            public PartiallyRefused {
                modIds = List.copyOf(modIds);
                mods = List.copyOf(mods);
                reconciliations = Map.copyOf(reconciliations);
                refusals = List.copyOf(refusals);
            }
        }

        record Refused(List<LoadRefusal> refusals, List<UmIr.Mod> converted) implements Verdict {

            public Refused {
                // 空记录的拒绝是一个说不出口的判决：拒绝必须带码带证据，这条规则反过来也成立——
                // 没有记录就不是拒绝。此前 survivors 为空时会在这里造出 Refused([], [])，
                // 上游把它读成「预检拒绝但没给记录」并判 INTERNAL_DEFECT，加载器把自己拒了、客户端根本没起。
                if (refusals.isEmpty()) {
                    throw new IllegalArgumentException(
                            "Refused 必须带至少一条拒绝记录：零模组不是拒绝，全部被拒才走这条路");
                }
                refusals = List.copyOf(refusals);
                converted = List.copyOf(converted);
            }

            /**
             * 拒绝的固定口径统计：能力缺口（我们没实现/没索引）与真实的加载器缺陷、模组缺陷、冲突分开计数，
             * 缺口绝不并入 {@link RefusalTally.Bucket#LOADER_DEFECT}（CLS-005 的默认拒绝不是缺陷证据）。
             */
            public RefusalTally tally() {
                return RefusalTally.of(refusals);
            }
        }
    }

    /** CONVERT / PREFLIGHT 两个阶段的输出：要么给出该阶段的产物，要么给出该阶段的拒绝记录。 */
    public sealed interface Stage {
        /** CONVERT 成功：UMIR 模组列表，按模组标识排序由调用方决定是否再排。 */
        record Converted(
                List<UmIr.Mod> mods,
                Map<String, GapLedger.Reconciliation> reconciliations,
                LoadClassSet classSet,
                List<UmIr.LoadUnit> units)
                implements Stage {

            public Converted {
                mods = List.copyOf(mods);
                reconciliations = Map.copyOf(reconciliations);
                java.util.Objects.requireNonNull(classSet, "converted.classSet");
                units = List.copyOf(units);
            }

            /** 老的三参形态：{@code units} 缺省为空表（＝调用方还没接单元层）。 */
            public Converted(
                    List<UmIr.Mod> mods,
                    Map<String, GapLedger.Reconciliation> reconciliations,
                    LoadClassSet classSet) {
                this(mods, reconciliations, classSet, List.of());
            }
        }

        /** PREFLIGHT 成功：确定性的静态计划。 */
        record Planned(MixinPreflight.Plan plan) implements Stage {}

        /** 该阶段拒绝：给出全部拒绝记录（定序），不返回部分产物。 */
        record Refused(List<LoadRefusal> refusals) implements Stage {}
    }

    /**
     * 来源格式判定留下的观测量：选了哪一侧、忽略了哪份描述符桩、为什么判它是桩。
     *
     * <p>启动摘要里必须有这一节（用户口径：本次加载我们放弃了什么，一行一条）。
     */
    public List<String> formatNotes() {
        return List.copyOf(formatNotes);
    }

    /**
     * 嵌套展开留下的观测：{@code NestedModules.Result.Collected#notes()} 里那些行，按 jar 文件名归组。
     *
     * <p>此前它们<b>整段被丢掉</b>（只有测试读过），于是「这一个内嵌 jar 我们没装」在日志、报表、
     * Mods 屏三处出口里一个字都没有——玩家的模组少了一块功能，而三处都说「没有放弃任何东西」。
     * 每条都以码开头（{@code NESTED_LIBRARY_SKIPPED …}），归属由 {@code NestedModules} 写在行内。
     */
    public Map<String, List<String>> nestedNotes() {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        nestedNotes.forEach((artifact, notes) -> copy.put(artifact, List.copyOf(notes)));
        return java.util.Collections.unmodifiableMap(copy);
    }

    /**
     * 装上「问人」的出口。实现由界面层提供；不装就是 {@link ModLoaderPrompt#none()}，
     * 也就是「问不出就按现状拒」，不阻塞启动。
     */
    public void usePrompt(ModLoaderPrompt prompt) {
        java.util.Objects.requireNonNull(prompt, "prompt");
        this.prompt = prompt;
    }

    public static Verdict loadAgainstHostJar(List<Path> modJars, Path hostJar) throws IOException {
        return new LoaderPipeline().load(modJars, JarInjectionTargetRegistry.fromHostJar(hostJar));
    }

    /** 对账表只放真有值的条目：转换器没给出对账时不下结论，也不编一个 0。 */
    private static Map<String, GapLedger.Reconciliation> reconciliationOf(
            UmIr.Mod ir, GapLedger.Reconciliation reconciliation) {
        return java.util.Optional.ofNullable(reconciliation)
                .map(found -> Map.of(ir.mod().id(), found))
                .orElseGet(Map::of);
    }

    /**
     * 依赖求值：把「手上有哪些东西可以满足依赖」整份交给 {@link DependencyGraph}，不在装配层判版本。
     *
     * <p>为什么不是「先把宿主自带的身份从声明里扣掉，再按装载集合求值」：那条路上看不见第 3 档（制品自带 /
     * JiJ）与第 5 档（我们的垫片），于是「找不到」只能记我方债——create 把 {@code flywheel} 打进
     * {@code jarjar} 这类正常形态会被判成 {@code DEPENDENCY_MISSING}，那是**误杀**。素材给全之后，
     * 「找不到」才是模组真的没带，才允许归到模组头上。
     *
     * <p>宿主作答的身份（{@code minecraft} / {@code forge} / …）不扣掉声明，改为按「已提供 id」交给求值器：
     * 同一条结论，但会留下第 0 档的解析记录——扣掉的做法让「这件声明为谁满足」在报表里不存在。
     */
    private DependencyGraph.Outcome resolveDependencies(List<UmIr.Mod> mods) {
        List<String> missingBundled = new ArrayList<>();
        List<DependencySources.Candidate> candidates = new ArrayList<>();
        for (UmIr.Mod mod : mods) {
            String modId = mod.mod().id();
            String fileName = mod.artifact().fileName();
            // 内嵌模块（JiJ）的 `artifact().fileName()` 是**内层 jar 名**，而 `bundledByArtifact` 与
            // `nestedInnerPath` 都按**外层制品名**登记：直接拿内层名去查必然落空，于是内嵌载荷被当成
            // 「外层没交出夹带清单」，整批 `allTiers` 降成 false——这一批所有落空的必需依赖都从模组缺陷
            // 翻成我方债，条数不变、性质变坏。
            String innerPath = nestedInnerPath.getOrDefault(fileName + "|" + modId, "");
            String owner = fileName;
            if (innerPath.isEmpty()) {
                // 内层件：按 modId 反查它的外层。键是 `外层!/内层|modId` 那种形态里的「外层|modId」，
                // 取最后一个 `|` 之前那段为外层名——modId 不含 `|`，所以切法唯一。
                for (Map.Entry<String, String> entry : nestedInnerPath.entrySet()) {
                    if (entry.getKey().endsWith("|" + modId)) {
                        owner = entry.getKey().substring(0, entry.getKey().lastIndexOf('|'));
                        innerPath = entry.getValue();
                        break;
                    }
                }
            }
            Map<String, String> bundled = bundledByArtifact.get(owner);
            if (bundled == null) {
                // 这一件（外层制品）没留下夹带清单：第 3 档对它没看，整份素材就不算全档可见——那一栏必须
                // 显式降级，而不是拿「空表」冒充满载。内嵌载荷不算缺（它归在外层那份清单里）。
                bundled = Map.of();
                if (innerPath.isEmpty() && !missingBundled.contains(fileName)) {
                    missingBundled.add(fileName);
                }
            }
            candidates.add(new DependencySources.Candidate(
                    fileName,
                    DependencySources.formatOf(mod),
                    modId,
                    mod.mod().version(),
                    innerPath,
                    bundled));
        }
        boolean allTiers = missingBundled.isEmpty();
        DependencySources sources = new DependencySources(candidates, SHIMS, allTiers);
        DependencyGraph.Outcome outcome =
                DependencyGraph.resolve(mods, sources, HOST_PROVIDED, Map.of());
        dependencyNotes.add(evidenceOf(outcome, SHIMS.size(), allTiers, missingBundled));
        return outcome;
    }

    /**
     * 依赖求值的一行证据：每条依赖落在了哪一档，素材的覆盖面是多少。
     *
     * <p>七档全打印（哪怕为 0）：报表要能一眼看出「这一档我们看过、是空的」与「这一档我们没看」的差别，
     * 后者才是把我们的视野缺口算到模组头上的那个入口。
     */
    private static String evidenceOf(
            DependencyGraph.Outcome outcome, int shims, boolean allTiers, List<String> missingBundled) {
        Map<DependencyGraph.Tier, Integer> counts = new java.util.EnumMap<>(DependencyGraph.Tier.class);
        for (DependencyGraph.Tier tier : DependencyGraph.Tier.values()) {
            counts.put(tier, 0);
        }
        for (DependencyGraph.Resolution resolution : outcome.resolutions()) {
            counts.merge(resolution.tier(), 1, Integer::sum);
        }
        StringBuilder tiers = new StringBuilder();
        for (DependencyGraph.Tier tier : DependencyGraph.Tier.values()) {
            if (tiers.length() > 0) {
                tiers.append(',');
            }
            tiers.append(tier.label()).append('→').append(counts.get(tier));
        }
        return "resolutions=" + outcome.resolutions().size()
                + " tiers=" + tiers
                + " bundled=" + (allTiers ? "all" : "incomplete")
                + " shims=" + shims
                + " all-tiers=" + allTiers
                + (missingBundled.isEmpty() ? "" : " missing-bundled=" + String.join(",", missingBundled));
    }

    /**
     * 依赖求值的证据行，由入口打印。
     *
     * <p>为什么它必须露出来：这一节回答的是「当我们说某件模组缺依赖时，我们看到了几档」。
     * 只打印判决而不打印视野，读者无法分辨「模组真没带」与「我们没看夹带那一档」。
     */
    public List<String> dependencyNotes() {
        return List.copyOf(dependencyNotes);
    }

    /**
     * 同名判定：按作用域分成「真冲突」与「跨父同名库」两档，判据只有 {@link ModIdScopes} 一份。
     *
     * <p>真冲突属于用户写死的冲突类：主流加载器在同一加载器里遇到重名也一样会崩，所以不做
     * 「先到者胜 / 跳过后者 / 记降级台账继续跑」，直接停，并让人从一行里看出是哪个制品和谁撞了。
     *
     * <p>跨父同名库**不是冲突**：两个父制品各自把同一个库打进来是生态常态（实测 45 件批里 15 个 id）。
     * 它们走「隔离缺口」这一档——默认继续加载，但必须把两份来源与版本显式打出来。
     * 判定点只能在这里：只有这一层同时看得到全部制品。
     */
    private Optional<Stage> duplicateModId(List<UmIr.Mod> mods) {
        // 输入列表里同一个文件出现两次的那一档先摘掉（见 skipRepeatedArtifacts）：那不是冲突。
        skipRepeatedArtifacts(mods);
        // 剩下的才是真撞车，而见证成员按「制品名#内容哈希前 8 位」命名、不按文件名。
        // 理由：文件名不是身份——两个不同目录里的同名制品按文件名去重后冲突集只剩一个成员，
        // FailureClassifier 判 CONFLICT_SET_TOO_SMALL 并降级成 ATTRIBUTION_UNPROVEN，
        // 于是「两份不同的制品撞了同一个 id」被记成加载器缺陷。哈希是这两件东西真正的区分点。
        Map<String, String> shaByArtifact = new LinkedHashMap<>();
        for (UmIr.Mod mod : mods) {
            shaByArtifact.putIfAbsent(mod.artifact().fileName(), mod.artifact().sha256());
        }
        List<ModIdScopes.Collision> collisions = ModIdScopes.classify(ModIdScopes.claimsOf(mods));
        List<ModIdScopes.Collision.Duplicate> duplicates = new ArrayList<>();
        for (ModIdScopes.Collision collision : collisions) {
            if (collision instanceof ModIdScopes.Collision.Duplicate duplicate) {
                duplicates.add(duplicate);
            } else if (collision instanceof ModIdScopes.Collision.Isolateless isolateless) {
                reportIsolateless(isolateless);
            } else {
                throw new IllegalStateException("未登记的作用域碰撞结论 " + collision.getClass().getName()
                        + "（id=" + collision.modId() + "）：判据加了分支却没有结算点");
            }
        }
        if (duplicates.isEmpty()) {
            return Optional.empty();
        }
        // 每一个都打一行：只报第一条会让「本批撞了几个」变成一句话里的数字，查不出其余是哪些 id。
        for (ModIdScopes.Collision.Duplicate duplicate : duplicates) {
            List<String> each = new ArrayList<>();
            for (ModIdScopes.Claim claim : duplicate.claims()) {
                each.add(witnessMember(claim, shaByArtifact) + "(" + claim.version() + ")");
            }
            System.out.println("mod-id-scope-duplicate id=" + duplicate.modId()
                    + " sources=" + String.join(",", each));
        }
        List<LoadRefusal> refusals = new ArrayList<>();
        for (ModIdScopes.Collision.Duplicate duplicate : duplicates) {
            refusals.add(refuseDuplicateId(duplicate, duplicates.size()));
        }
        return Optional.of(new Stage.Refused(List.copyOf(refusals)));
    }

    /**
     * 一个同 id 碰撞的拒绝，逐条产出。
     *
     * <p><b>「同一制品内的两处声明」这个事实在这里算出来，并写进 detail</b>：外层与它自己的内嵌层同 id、
     * 或同一件内嵌两次同 id，是**该制品自己的元数据把同一个名字写了两遍**，性质与「两件制品撞车」不同。
     * 归因桶今天仍会落到 {@code MOD_CONFLICT}：{@link RefusalTally#bucketOf} 对已登记的码只读
     * {@code AttributionTable}（按码定桶，不看这一条的归因），而 {@code MOD_ID_DUPLICATE} 在表里就是
     * {@code MOD_CONFLICT}。**一种码表达不了两种归属**，所以这条要由 L1 另立一个
     * {@code MOD_ID_DECLARED_TWICE}（表里记 {@code MOD_DEFECT}）；码一到位，这里只换码，判据不动。
     */
    private static LoadRefusal refuseDuplicateId(ModIdScopes.Collision.Duplicate duplicate, int total) {
        List<String> sources = new ArrayList<>();
        for (ModIdScopes.Claim claim : duplicate.claims()) {
            sources.add(claim.describe());
        }
        String detail = "模组 id " + duplicate.modId() + " 被 " + duplicate.claims().size() + " 个来源同时声明："
                + String.join("、", sources)
                + "；同场加载无法决定谁生效，按冲突类停止加载（不做先到者胜）"
                + (total > 1 ? "；本批共有 " + total + " 个 id 这样撞了" : "");
        List<String> artifacts = duplicate.claims().stream().map(ModIdScopes.Claim::artifact).toList();
        String singleArtifact = singleArtifactScope(duplicate);
        if (!singleArtifact.isEmpty()) {
            detail = detail + "；两处声明都在 " + singleArtifact
                    + " 里，是该制品自己的元数据问题（同一个名字写了两遍），不是两件制品撞车";
        }
        return HostFailure.refuseConflict(Refusals.MOD_ID_DUPLICATE, "CLS-022", detail, artifacts).asRefusal();
    }

    /**
     * 这两处声明是否同属一件制品：是则返回那个制品文件名，不是则返回空串。
     *
     * <p>判据用 {@link ModIdScopes.Claim#scope()}（外层制品文件名），不用「冲突集里有没有两个不同成员」——
     * 后者是识别「两个制品撞车」的条件，拿来判「一个制品内部撞车」会把责任判反。
     */
    private static String singleArtifactScope(ModIdScopes.Collision.Duplicate duplicate) {
        java.util.Set<String> scopes = new java.util.LinkedHashSet<>();
        for (ModIdScopes.Claim claim : duplicate.claims()) {
            scopes.add(claim.scope());
        }
        return scopes.size() == 1 ? scopes.iterator().next() : "";
    }

    /**
     * 输入列表里同一个文件出现两次：文件名与 sha256 都相同，是<b>同一件东西</b>，不是两个模组抢一个 id。
     *
     * <p>为什么在装载集合里只留一份：留两份会让静态计划与入口点各记两条，运行期把同一个注册项注册两次——
     * 那不是「玩家多装了一遍」（他装的是同一个文件），而是我们把一件东西当成两件执行。
     *
     * <p>为什么必须打这一行：静默去重属「做了但不留痕」，本项目只有三种合法结局（做了 / 不能做 / 做了一部分
     * 并说明），第四种不行。这行是「我们主动少装了一份」的唯一出口，写清路径与 sha256 供玩家自己核对。
     *
     * <p>判据是 {@code (文件名, sha256, modId)} 而不是路径：同一个文件被写成两种路径（绝对 / 相对 /
     * 符号链接）在启动器里很常见，按路径判会把它们当成两件输入。带 {@code modId} 是为了不把
     * 「一个 jar 声明两个模组」（{@code embeddium}+{@code rubidium}）的内嵌件按同一个 sha256 合并掉——
     * 那是两件模组，只是住在一个文件里。同名但 sha256 不同的**不**走这里：那是两份不同的制品撞了同一个 id，
     * 交给下面的冲突判定拒绝。
     */
    private static void skipRepeatedArtifacts(List<UmIr.Mod> mods) {
        Map<String, UmIr.Mod> kept = new LinkedHashMap<>();
        List<UmIr.Mod> repeated = new ArrayList<>();
        for (UmIr.Mod mod : mods) {
            String key = mod.artifact().fileName() + "#" + mod.artifact().sha256() + "#" + mod.mod().id();
            if (kept.putIfAbsent(key, mod) != null) {
                repeated.add(mod);
            }
        }
        for (UmIr.Mod mod : repeated) {
            System.out.println("DUPLICATE_ARTIFACT_SKIPPED path=" + mod.artifact().fileName()
                    + " sha256=" + mod.artifact().sha256()
                    + " —— 同一件制品被列了两次（文件名与 sha256 都相同），装载集合里只留一份");
            mods.remove(mod);
        }
    }

    /**
     * 冲突见证里的一个成员：{@code 制品名#哈希前 8 位}。
     *
     * <p>哈希取不到时退回裸制品名，并在那一行里带 {@code sha=absent}——宁可少一位，也不编一个哈希出来。
     * 这个函数是见证成员的唯一写法：判决里的冲突集与打印出来的来源行必须是同一个字符串，
     * 否则读者按日志里的名字无法复核判决里的成员。
     */
    private static String witnessMember(ModIdScopes.Claim claim, Map<String, String> shaByArtifact) {
        String sha = shaByArtifact.get(claim.artifact());
        return sha == null ? claim.artifact() + "#sha=absent" : claim.artifact() + "#" + sha.substring(0, 8);
    }

    /**
     * 跨父同名库：显式写出隔离缺口与两份来源，然后继续加载。
     *
     * <p>这条不是拒绝：制品没有做错什么，缺的是我们「同一 id 两份实现运行期隔离」的能力。
     * 但静默并进同一个类空间会让模组按另一份实现的版本走分支，而症状会在别人的代码里出现，
     * 所以两个父制品与各自版本必须在这一行里点出来。
     *
     * <p>缺口码 {@link dev.unimute.failure.CapabilityGapCodes.Code#NESTED_LIBRARY_UNISOLATED}：
     * 跨父内嵌同名库、各自识别得出但运行期隔离不了，归我方债——默认继续加载，{@code --strict} 中止。
     * 与 {@code NESTED_LIBRARY_SKIPPED}（我们主动没装）、{@code MOD_ID_DUPLICATE}（同一作用域内碰撞）
     * 是三种不同的结局，不许并成一个码。
     */
    private static void reportIsolateless(ModIdScopes.Collision.Isolateless isolateless) {
        List<String> sources = new ArrayList<>();
        for (ModIdScopes.Claim claim : isolateless.claims()) {
            sources.add(claim.describe());
        }
        // 行格式与主导者对齐：id 供报表聚合，a=/b= 是两份来源（各自 @版本）；
        // 超过两份时多出来的放进 extra=，不并进 a/b——否则「哪两份」这件事就没法从行里读回来。
        List<String> parents = isolateless.parents();
        String extra = parents.size() > 2
                ? " extra=" + (parents.size() - 2) + " " + String.join(",", sources.subList(2, sources.size()))
                : "";
        // 出口只有一个：与 `host-gap` 同一族（{@link ModByteProjection#recordHostGap}），进台账后在启动摘要
        // 「本次加载我们放弃了什么」里逐条打印。此前这里是裸 println——行是对的，但它只活在日志里，
        // 报表按码聚合时这一族缺口整批看不见，等于「我们放弃了什么」有一栏永远读不到。
        ModByteProjection.recordHostGap(dev.unimute.failure.CapabilityGapCodes.Code.NESTED_LIBRARY_UNISOLATED.code()
                + " id=" + isolateless.modId()
                + " a=" + (sources.isEmpty() ? "-" : sources.get(0))
                + " b=" + (sources.size() < 2 ? "-" : sources.get(1))
                + extra
                + " —— 两个父制品各带一份同名库，运行期未隔离（同一 id 的两份实现会并进同一个类空间）；"
                + "不是制品的问题，是我们缺隔离能力，按缺口继续加载");
    }

    /**
     * 制品处理顺序：按文件名排序，顺序本身是确定性的一部分。
     *
     * <p>空集合是合法输入（只给宿主 jar 的启动）：内置注入源与模组无关，零个模组的启动正是
     * 「我们自己的加载器拉起原版」的最小形态。这里不做「空集合等于通过」的判决，判决由
     * {@code planned.modIds()} 是否为空、以及注入台账里有没有 APPLIED 行来给出。
     */
    public static List<Path> ordered(List<Path> modJars) {
        List<Path> copy = new ArrayList<>(modJars);
        copy.sort(Comparator.comparing(path -> path.getFileName().toString()));
        return List.copyOf(copy);
    }

    /**
     * 同一件事的 UMIR 形态：五档装载顺序（机制修改 → 依赖 → 普通 → 附属 → 改别的模组）。
     *
     * <p>两个 {@code ordered} 管的是两件不同的事，谁都不替代谁：
     *
     * <ul>
     *   <li>{@link #ordered(List)} 是**转换顺序**——逐件独立，顺序只影响逐件判决行的排列，取文件名字典序；</li>
     *   <li>这一份是**装载顺序**——依赖判决已经出结论之后才排，吃 {@link DependencyGraph} 的边表，
     *       判据全部在 {@link LoadOrder}（那里是唯一的实现，这里只做边表搬运）。</li>
     * </ul>
     *
     * <p>边表从判决里取：接受侧与拒绝侧的边都在，被摘掉的单元靠它解释「为什么它原本排在后面」。
     */
    public static LoadOrder.Plan ordered(
            List<UmIr.Mod> mods, DependencyGraph.Verdict dependencies, LoadOrder.Evidence evidence) {
        return LoadOrder.order(mods, dependencyEdges(dependencies), evidence);
    }

    /** 依赖判决里的边表。两种结局都带边，拒绝那侧同样要用它解释顺序。 */
    private static List<DependencyGraph.Edge> dependencyEdges(DependencyGraph.Verdict dependencies) {
        return switch (dependencies) {
            case DependencyGraph.Verdict.Accepted accepted -> accepted.edges();
            case DependencyGraph.Verdict.Refused refused -> refused.edges();
        };
    }

    /**
     * 排序期装配层手上确实有的那部分证据。
     *
     * <p>只有类归属是现成的：本次加载的类集合就是「谁的类」这个问题的唯一来源，自己/别人的界限按制品文件名判
     * （嵌套件归外层制品，见 {@link ArtifactSources#outerFileName}）。两条机制证据都是
     * {@link LoadOrder.Signal#UNKNOWN}——**这是「我们没取到」，不是「制品没有」**：原版类索引要到预检阶段才进来，
     * 注册点扫描要读模组字节，装配层此时两样都没有。{@link LoadOrder} 见到 UNKNOWN 就退到普通档并留一行
     * 「证据不足，按普通档」，所以第 1 档在这里是**假阴性**而不是假绿——要把它变真，得把原版类集合与
     * 注册扫描接成这一层的入参，那是另一件事，不许拿一个恒假的布尔把它遮过去。
     */
    private static LoadOrder.Evidence loadOrderEvidence(LoadClassSet classes) {
        return new LoadOrder.Evidence() {
            @Override
            public LoadOrder.Owner ownerOf(String targetClass, String ownArtifact) {
                LoadClassSet.Lookup lookup = classes.lookup(targetClass.replace('.', '/'));
                if (lookup instanceof LoadClassSet.Lookup.Found found) {
                    String outer = ArtifactSources.outerFileName(ownArtifact);
                    String declared = found.entry().artifact();
                    return declared.equals(outer) || declared.equals(ownArtifact)
                            ? LoadOrder.Owner.OWN
                            : LoadOrder.Owner.OTHER_MOD;
                }
                // Absent / NotCovered 都只是「我们没看见」：目标可能是原版类（我们手上没有原版索引），
                // 也可能是没被载入的制品。两种情形都不许答成「不是原版」，那会把第 1 档判成第 5 档。
                return LoadOrder.Owner.UNKNOWN;
            }

            @Override
            public LoadOrder.Signal registersIntoVanillaRegistry(String artifact) {
                return LoadOrder.Signal.UNKNOWN;
            }

            @Override
            public LoadOrder.Signal overridesVanillaData(String artifact) {
                return LoadOrder.Signal.UNKNOWN;
            }
        };
    }

    /**
     * 把本次装载的 access widener 声明装进应用点（定义期放宽）。
     *
     * <p>范围取 {@code survivors} 而不是 {@code convertedMods}：被依赖判决摘掉的制品不进运行期，
     * 给它们放宽等于让一件没加载的制品影响了别人的字节。声明本身在 `Identity#accessWideners()` 上，
     * 与 IR 同源，不重新解析文件。
     */
    private static void installAccessWideners(List<UmIr.Mod> survivors) {
        List<UmIr.AccessWidener> wideners = new ArrayList<>();
        for (UmIr.Mod mod : survivors) {
            wideners.addAll(mod.mod().accessWideners());
        }
        AccessWidenerEngine.install(wideners);
    }

    /** CONVERT 阶段：制品 → UMIR。任一份制品被拒绝即整体拒绝（CLS-006）。 */
    public Stage convert(List<Path> ordered) throws IOException {
        List<UmIr.Mod> mods = new ArrayList<>();
        // 单元是制品级事实：逐件收，合并成这一批的清单（与 mods 的合并同源，不重新展开一遍）。
        List<UmIr.LoadUnit> units = new ArrayList<>();
        Map<String, GapLedger.Reconciliation> reconciliations = new java.util.LinkedHashMap<>();
        Map<String, Map<String, LoadClassSet.Entry>> containers = new java.util.LinkedHashMap<>();
        // 每个容器的字节读取口，与 containers 同步合并：条目与读取口是同一个身份的两面。
        Map<String, java.util.function.Function<String, byte[]>> readers = new java.util.LinkedHashMap<>();
        List<String> uncovered = new ArrayList<>();
        List<LoadRefusal> refusals = new ArrayList<>();
        List<String> debtLines = new ArrayList<>();
        for (Path path : ordered) {
            String artifact = path.getFileName().toString();
            Stage outcome = convertOne(path);
            if (outcome instanceof Stage.Refused refused) {
                // 单件被拒只记它自己那一行，**继续下一件**：整批停掉会让其余制品连转换都没做，
                // 于是「没有逐件判决」——而没有逐件判决就没有通过率。
                artifactOutcomes.add(new ArtifactOutcome(artifact, List.of(), refused.refusals(), List.of()));
                refusals.addAll(refused.refusals());
                continue;
            }
            if (outcome instanceof Stage.Converted converted) {
                mods.addAll(converted.mods());
                reconciliations.putAll(converted.reconciliations());
                containers.putAll(converted.classSet().byContainer());
                // 读取口与条目一起搬：合并后只留条目就成了「有名字、没读取口」的残废集合，
                // 那一条在我们读某个模组的第一个类时才炸，而且炸在启动路径上。
                readers.putAll(converted.classSet().readers());
                converted.classSet().uncoveredReason().ifPresent(uncovered::add);
                List<String> modIds = new ArrayList<>();
                List<String> debts = new ArrayList<>();
                for (UmIr.Mod mod : converted.mods()) {
                    modIds.add(mod.mod().id());
                    knownModIds.add(mod.mod().id());
                    debts.addAll(debtLinesOf(mod, debtLines));
                }
                units.addAll(converted.units());
                artifactOutcomes.add(new ArtifactOutcome(artifact, modIds, List.of(), debts, converted.units()));
                continue;
            }
            throw new IllegalStateException("单制品转换只能返回 Converted 或 Refused，实际 " + outcome);
        }
        if (!refusals.isEmpty()) {
            // 全跑完之后再落拒绝档：判决语义与退出码不变（EXIT=1），但每件制品都有了自己的一行。
            return new Stage.Refused(List.copyOf(refusals));
        }
        java.util.Optional<Stage> duplicateId = duplicateModId(mods);
        if (duplicateId.isPresent()) {
            // 首行说 REFUSED，逐件明细就不能写 PASS：两套事实会让按明细聚合的报表
            // 把一件被拒的制品算成通过。
            if (duplicateId.get() instanceof Stage.Refused refused) {
                blameConflictArtifacts(refused.refusals());
            }
            return duplicateId.get();
        }
        // 未承载声明从硬拒改成**能力缺口 + 继续加载**（我方债）：CLS-006 的「要么完整要么拒绝」说的是
        // 转换结果本身不完整，而一个我们不认识的声明键不等于制品不可加载——硬拒的后果是 trace 的 inputs 为空、
        // 比不了分歧，而 trace 是我们判断误杀的唯一工具。缺口逐条进启动摘要，--strict 下由入口中止。
        return new Stage.Converted(List.copyOf(mods), Map.copyOf(reconciliations),
                LoadClassSet.of(containers, Map.copyOf(readers), uncovered.isEmpty()
                        ? java.util.Optional.empty()
                        : java.util.Optional.of(uncovered.get(0))),
                units);
    }

    /**
     * 这条拒绝是不是「我们自己的债」。
     *
     * <p>两条判据并列：① 码在 `CapabilityGapCodes` 登记表里（构造器级注入、通配、正则、不可访问…）；
     * ② 归因本身写着 {@code Attribution.LoaderInternal}（SELF 债）。第二条是主判据——
     * 「凡是归因是我们的码，默认不许中止启动」，而按码列表判会漏掉尚未登记的新码。
     * 模组缺陷与冲突两类**不**在这里：它们违反的是硬条款，该拒就拒。
     */
    private static boolean ourDebt(LoadRefusal refusal) {
        if (dev.unimute.failure.CapabilityGapCodes.isCapabilityGap(refusal.code())) {
            return true;
        }
        return refusal.attribution() instanceof dev.unimute.failure.Attribution.LoaderInternal;
    }

    /** 摘掉一个模组的注入声明：入口点、注册、依赖都留着，只放弃我们这一代还不支持的注入。 */
    /**
     * 冲突类判定：模组与模组之间的形态（同 id 两处来源、同一个独占插槽被两个模组占、依赖冲突）。
     *
     * <p>这类必须整组拒绝，不许「摘掉一个继续走」。区别在归因而非严重性：能力缺口是我们没做到
     * （默认继续加载、逐条记账、--strict 才中止），冲突是模组之间自己打架（主流加载器同样是显式停下
     * 并显示两个来源）。把冲突按缺口处理，玩家看到的是「装上了、功能少一半」，报表里写着「部分加载」，
     * 两边都不对。
     */
    private static boolean isConflict(LoadRefusal refusal) {
        return refusal.kind() == dev.unimute.failure.FailureKind.MOD_CONFLICT;
    }

    private static UmIr.Mod withoutMixins(UmIr.Mod mod) {
        return new UmIr.Mod(mod.umirVersion(), mod.sourceLoader(), mod.side(), mod.artifact(), mod.mod(),
                mod.entrypoints(), List.of(), mod.dependencies(), mod.unmappedDeclarations());
    }

    /**
     * 组装「问什么」：全部取原文（描述符清单、声明的 id、候选），不加我们的推断。
     *
     * <p>模组名/版本/描述/图标这几样，本层只从描述符的**条目名**与声明 id 里取得到，
     * 更细的字段在转换器手里；界面层要用更全的字段时，从 {@code Claim} 的原文里读，不要另开一条解析路。
     */
    private static ModLoaderPrompt.Question question(SourceJar jar, LoaderClaims.Ambiguous ambiguous) {
        java.util.List<String> descriptors = new java.util.ArrayList<>();
        java.util.List<LoaderClaims.Format> candidates = new java.util.ArrayList<>();
        for (LoaderClaims.Claim claim : ambiguous.claims()) {
            descriptors.add(claim.descriptor() + " (claims " + claim.format().label()
                    + (claim.substantiated() ? "，已实质化" : "，未实质化") + ")");
            if (!candidates.contains(claim.format())) {
                candidates.add(claim.format());
            }
        }
        String declaredId = ambiguous.claims().isEmpty() ? "" : ambiguous.claims().get(0).declaredId();
        String icon = jar.entryNames().stream().filter(name -> name.endsWith(".png")).findFirst().orElse("");
        return new ModLoaderPrompt.Question(jar.fileName(), declaredId, "", "", icon,
                descriptors, candidates);
    }

    private Stage convertOne(Path path) throws IOException {
        SourceJar jar;
        switch (SourceJar.read(path)) {
            case SourceJar.Outcome.Opened opened -> jar = opened.jar();
            case SourceJar.Outcome.Refused refused -> {
                return new Stage.Refused(List.of(refused.refusal()));
            }
        }
        // 来源格式按「描述符有没有被 jar 里的代码实质化」判，不按描述符份数判：
        // 数份数会把作者故意放的桩（journeymap 的 fabric.mod.json 只有一个 preLaunch）判成冲突。
        switch (LoaderClaims.select(jar)) {
            case LoaderClaims.Ambiguous ambiguous -> {
                // 前两级判不出来时问一次人：用户的选择优先于前两级，并且记进 formatNotes。
                // 问不出（命令行 / 无人值守 / 用户取消）才按现状拒——不许阻塞、不许每件都问。
                ModLoaderPrompt.Question question = question(jar, ambiguous);
                java.util.Optional<LoaderClaims.Format> answered = prompt.ask(question);
                formatNotes.add(question.line());
                if (answered.isEmpty()) {
                    return new Stage.Refused(List.of(refuseAmbiguousMetadata(jar, ambiguous)));
                }
                formatNotes.add("来源格式由用户选择: " + answered.get().label() + "（file=" + jar.fileName() + "）");
                System.out.println("mod-format chosen-by-user file=" + jar.fileName()
                        + " format=" + answered.get().label() + "（前两级判不出来，由用户选定）");
                return withNestedModules(path, convertAs(jar, answered.get()));
            }
            case LoaderClaims.NotAMod notAMod -> {
                // 有正面证据说它不是模组（MANIFEST 声明为库 / 外层无描述符但装着内嵌 jar）：跳过。
                // 不是拒绝、不进缺口台账——把它记成 MOD_METADATA_MISSING 是给玩家造一个不存在的错。
                // 它的类仍进类集合：随包库的类可能被别的模组引用，丢掉就是又一例「我们视野里不存在」。
                String line = dev.unimute.failure.EventCodes.LIBRARY_ARTIFACT_SKIPPED
                        + " artifact=" + jar.fileName()
                        + " basis=" + notAMod.basis()
                        + " reason=" + notAMod.basisText();
                System.out.println(line);
                formatNotes.add(line);
                // 判定时写下的 notes（按哪条证据、忽略了哪份描述符桩……）同样要进摘要：
                // 它们此前只活在 LoaderClaims 的返回值里，产品侧一行都不印——「这件被跳过了」
                // 于是只剩我们这一行通用说明，而玩家要问的「为什么」在返回值里没有读者。
                for (String note : notAMod.notes()) {
                    System.out.println(note);
                    formatNotes.add(note);
                }
                return new Stage.Converted(List.of(), Map.of(), LoadClassSet.ofJar(path));
            }
            case LoaderClaims.Unreadable unreadable -> {
                // 描述符读不动是**制品侧**的问题（MOD_METADATA_UNREADABLE）。这里不另写一份理由：
                // 拒绝记录只由 LoaderClaims.refusalFor 产出，缺了就是内部缺陷（抛而不是静默）。
                return new Stage.Refused(List.of(LoaderClaims.refusalFor(jar, unreadable)
                        .orElseThrow(() -> new IllegalStateException(
                                "Unreadable 必须产出拒绝记录: " + jar.fileName()))));
            }
            case LoaderClaims.Unsubstantiated unsubstantiated -> {
                return new Stage.Refused(List.of(refuseMissingMetadata(jar, unsubstantiated.detail())));
            }
            case LoaderClaims.Chosen chosen -> {
                formatNotes.addAll(chosen.notes());
                return withNestedModules(path, convertAs(jar, chosen.format()));
            }
        }
    }

    /**
     * 把 jar-in-jar 内嵌模块并进转换结果。
     *
     * <p>为什么必须并：{@code NestedModules.collect} 早就把 {@code META-INF/jarjar/} 里的模块展开成清单项，
     * 但它此前<b>没有任何调用点</b>。于是 create 这类把 {@code flywheel}/{@code ponder} 放在 jarjar 里的制品，
     * 在依赖判定眼里根本没带这两个模组——一条「声明的依赖不在装载集里」的 {@code DEPENDENCY_MISSING}
     * 把正常模组判死。这是**误杀**，不是缺口。
     *
     * <p>合并顺序：外层在前（外层若已在转换结果里就跳过），内嵌按条目路径字典序——由
     * {@link NestedModules#collect(Path)} 给的顺序决定，本方法不再排一次。
     *
     * <p><b>同 id 的内嵌件不在这里去重。</b>去重会让一个真装了嵌套库的制品少掉整整一层，而日志里一个字都没有；
     * 判「同 id 算不算冲突」只有 {@link ModIdScopes} 一份判据：同一个父制品里两份同 id 是
     * {@code MOD_ID_DUPLICATE}（显式拒绝并写两个来源），不同父制品各带一份是跨父同名库（缺口继续加载）。
     *
     * <p>类集合不在这里重建：{@code Collector} 建类集合时已经遍历了 {@code jar.nestedJars()}，内嵌容器的
     * 类条目本来就在同一份 {@link LoadClassSet} 里。再建一份就回到「同一事实两个答案」的老路。
     */
    private Stage withNestedModules(Path path, Stage converted) throws IOException {
        if (converted instanceof Stage.Refused refused) {
            return refused;
        }
        if (!(converted instanceof Stage.Converted convertedStage)) {
            throw new IllegalStateException("单制品转换只能返回 Converted 或 Refused，实际 " + converted);
        }
        NestedModules.Result nested = NestedModules.collect(path);
        if (nested instanceof NestedModules.Result.Refused refused) {
            return new Stage.Refused(List.of(refused.refusal()));
        }
        if (!(nested instanceof NestedModules.Result.Collected collected)) {
            throw new IllegalStateException("嵌套展开只能返回 Collected 或 Refused，实际 " + nested);
        }
        if (!collected.notes().isEmpty()) {
            nestedNotes
                    .computeIfAbsent(path.getFileName().toString(), unused -> new ArrayList<>())
                    .addAll(collected.notes());
        }
        // 夹带清单与外层一一对应（连「什么都没夹带」的外层也在表里，值为空表）：依赖求值照文件名对得上，
        // 不必判空。内层路径单独留一份——候选的来源行要写成 `外层!/内层`，否则「夹带」与「同端同名」在报表里长一个样。
        bundledByArtifact.putAll(collected.bundledByArtifact());
        for (NestedModules.Entry entry : collected.entries()) {
            if (entry.nested()) {
                nestedInnerPath.putIfAbsent(entry.outerArtifact() + "|" + entry.modId(), entry.innerPath());
            }
        }
        // 精确重复只并一次：{@link NestedModules#collect(Path)} 会把同一份内嵌 jar 报两次（外层扫描与内嵌扫描
        // 各一次），那是同一句声明被读了两遍，不是两个来源。判据逐字段：同一件制品、同一个 id、同一个版本。
        // 不同的来源（外层 vs 内嵌、两个不同内嵌）一律并进装载集，由 {@link ModIdScopes} 判是不是冲突——
        // 那份作用域判据是唯一的，这里不许再有一份「谁赢」的私判。
        java.util.Set<String> claimed = new java.util.LinkedHashSet<>();
        for (UmIr.Mod mod : convertedStage.mods()) {
            claimed.add(claimKey(mod));
        }
        List<UmIr.Mod> merged = new ArrayList<>(convertedStage.mods());
        for (NestedModules.Entry entry : collected.entries()) {
            // 外层由 convertAs 转过了（convertAll 里也有它），这里只并真正的内嵌层。
            if (!entry.nested()) {
                continue;
            }
            // 同 id 不在这里丢弃：那等于静默少装一层，而日志里一个字都没有。
            if (claimed.add(claimKey(entry.ir()))) {
                merged.add(entry.ir());
            }
        }
        return new Stage.Converted(List.copyOf(merged), convertedStage.reconciliations(),
                convertedStage.classSet(), convertedStage.units());
    }

    /**
     * 一条声明的身份键：制品原文 + 模组 id + 版本。三样都相同，才是「同一句声明被读了两遍」。
     *
     * <p>为什么不只按 id 去重：外层与内嵌层同 id、或两个内嵌层同 id，是**两份来源**——玩家能看出该去掉哪一件，
     * 冲突行里也会印出两个制品。按 id 去重会把它们合成一条，于是冲突判据永远看不到第二次声明，
     * 那就是「静默少装一层」的形态。
     */
    private static String claimKey(UmIr.Mod mod) {
        return mod.artifact().fileName() + "#" + mod.mod().id() + "@" + mod.mod().version();
    }

    /**
     * 按判定出的来源格式走对应转换器——**取该制品的全部模块**，不只外层。
     *
     * <p>为什么必须走 {@code convertAll}：一个制品可以装多个模组（Fabric 的地基 {@code fabric-api}、
     * 以及 c2me 这类把 26 个模块放进 {@code META-INF/jars/} 的制品）。只转外层会得到「0 个混入、
     * 0 个入口点」，于是依赖校验看见的是「同包的模块不存在」，把一次**我们没转**记成模组的
     * {@code DEPENDENCY_MISSING}——性质错，玩家还会去装一个不需要装的 jar。
     */
    private Stage convertAs(SourceJar jar, LoaderClaims.Format format) throws IOException {
        // 装载单元是**制品级**的展开：一个制品里有几份声明、各归哪个加载器，与「这一次按哪种格式转换」无关。
        // 所以它在这里算一次，结果随 Stage.Converted 一起交出去；转换器不认识它，也不需要认识。
        LoadUnits.Plan unitPlan = LoadUnits.expand(jar);
        formatNotes.addAll(unitPlan.notes());
        if (unitPlan instanceof LoadUnits.Refused unitRefused) {
            // 同 id 两份实质化声明写了两个版本：带码原样交出，不在这里另包一层异常、也不换成别的码。
            return new Stage.Refused(List.of(unitRefused.refusal()));
        }
        java.util.Optional<Stage> uniqueness = planUniqueness(jar, unitPlan.units());
        if (uniqueness.isPresent()) {
            return uniqueness.get();
        }
        Collector collector;
        try {
            // 归一在装载层面的落点：只有主人单元被交给下游；被合并的单元不进单元清单。
            List<UmIr.LoadUnit> survivingUnits = new ArrayList<>();
            for (UmIr.LoadUnit unit : unitPlan.units()) {
                if (!mergedUnits.contains(unit.unitId())) {
                    survivingUnits.add(unit);
                }
            }
            collector = new Collector(jar, survivingUnits);
        } catch (LinkageError unreachable) {
            // 「我们的类取不到」与「制品有问题」必须分开：前者是环境（类目录在加载期间被换掉），
            // 后者才是要写进逐件判决的那一类。真实事故：EXIT=3 崩在 `new Collector(jar)`，
            // 报 NoClassDefFoundError: dev/unimute/host/LoaderPipeline$Collector，
            // 而同一时刻 build/classes/java/main 里那个 class 文件在盘上。
            throw selfClassUnreachable(jar, unreachable);
        }
        switch (format) {
            case FORGE -> {
                // 一个 jar 可以声明多个模组：`mods.toml` 里多段 `[[mods]]`（实测 `embeddium` 的 jar 同时声明
                // `embeddium` 与 `rubidium`），转换器按 modId 各出一份 IR，全部指向同一个制品文件。
                // 所以这里必须遍历 `irs()`——`Converted#ir()` 在多模组上直接抛（L2 故意这么设计），
                // 而「只取第一份」会让 `rubidium` 在我们的装载集里静默消失，依赖它的制品被判「没装」。
                // 对账也逐份做：`reconciliation()` 内部同样走 `ir()`，多模组下会从另一处再抛一次。
                ForgeConverter.Outcome outcome = forgeConverter.convert(jar);
                if (outcome instanceof ForgeConverter.Outcome.Converted converted) {
                    for (UmIr.Mod ir : converted.irs()) {
                        collector.converted(
                                ir,
                                converted.reconciliationOf(ir),
                                converted.gaps(),
                                converted.surfaceFor(ir));
                    }
                } else if (outcome instanceof ForgeConverter.Outcome.Refused refused) {
                    collector.refused(refused.refusal());
                } else {
                    collector.unknown(outcome);
                }
            }
            case NEOFORGE -> {
                for (NeoForgeConverter.Outcome outcome : neoForgeConverter.convertAll(jar)) {
                    if (outcome instanceof NeoForgeConverter.Outcome.Converted converted) {
                        collector.converted(
                                converted.ir(),
                                converted.reconciliation(),
                                converted.gaps(),
                                converted.surface());
                    } else if (outcome instanceof NeoForgeConverter.Outcome.Refused refused) {
                        collector.refused(refused.refusal());
                    } else {
                        collector.unknown(outcome);
                    }
                }
            }
            case FABRIC -> {
                for (FabricConverter.Outcome outcome : fabricConverter.convertAll(jar)) {
                    if (outcome instanceof FabricConverter.Outcome.Converted converted) {
                        collector.converted(
                                converted.ir(),
                                converted.reconciliation(),
                                converted.gaps(),
                                converted.surface());
                    } else if (outcome instanceof FabricConverter.Outcome.Refused refused) {
                        collector.refused(refused.refusal());
                    } else {
                        collector.unknown(outcome);
                    }
                }
            }
        }
        return collector.stage();
    }

    /**
     * 计划期唯一性（A3）：把制品展开出的单元按**代码字节**归一，同字节只留一个主人。
     *
     * <p>类摘要取的是**这一次读到的字节**（{@link SourceJar#requireEntry}），不读盘上第二遍、也不从路径推：
     * 「加载几份代码」这件事只能由字节本身回答。
     *
     * <p>注册项 id 那一档的事实来源还没接上——它需要「哪一份声明声称了哪个注册项」，而今天的识别器是按类字节
     * 认出意图、并不知道那个类归哪个单元；在这个归属判据落地之前，这里传空表，并且**不假装判过**：
     * 空表意味着「没有注册事实要合并」，不是「合并过了、结果干净」。
     */
    private java.util.Optional<Stage> planUniqueness(SourceJar jar, List<UmIr.LoadUnit> units)
            throws java.io.IOException {
        List<dev.unimute.plan.UnitCode> codes = new ArrayList<>();
        int namedBefore = 0;
        for (UmIr.LoadUnit unit : units) {
            // **单元级**事实：只取这一份声明自己点名的类（Fabric 是入口点类、Forge/NeoForge 是 @Mod 类），
            // 不许把整件制品的类表复制给每个单元——那样 N 个单元的摘要必然相等，台账上那句「同字节」
            // 就是一句从没比较过的话。
            java.util.Optional<dev.unimute.convert.LoaderClaims.Format> format = unitFormat(unit.loader());
            if (format.isEmpty()) {
                throw new IllegalStateException("装载单元的 loader 不是已知来源格式：" + unit.loader());
            }
            Map<String, String> digests = new java.util.TreeMap<>();
            List<String> declared = dev.unimute.convert.LoaderClaims.declaredClasses(jar, format.get());
            for (String internal : declared) {
                String entry = internal + ".class";
                if (!jar.has(entry)) {
                    // 点名的类不在制品里：那是另一条判据的事（入口点/注入类缺失），这里不为它编摘要。
                    continue;
                }
                digests.put(internal, dev.unimute.plan.UnitCode.digest(jar.requireEntry(entry)));
            }
            namedBefore += digests.size();
            codes.add(new dev.unimute.plan.UnitCode(unit.unitId(), digests));
        }
        dev.unimute.plan.PlanUniqueness.Outcome outcome =
                dev.unimute.plan.PlanUniqueness.apply(jar.fileName(), codes, List.of());
        formatNotes.addAll(outcome.ledger());
        if (outcome instanceof dev.unimute.plan.PlanUniqueness.Refused refused) {
            return java.util.Optional.of(new Stage.Refused(List.of(refused.refusal())));
        }
        dev.unimute.plan.PlanUniqueness.Applied applied =
                (dev.unimute.plan.PlanUniqueness.Applied) outcome;
        int namedAfter = 0;
        for (List<String> owned : applied.owners().values()) {
            namedAfter += owned.size();
        }
        // 归一在装载层面的**可观测作用**：被合并掉的单元不再出现在交给下游的单元清单里，
        // 它们点名的类也只在主人那份里算一次。两个数不相等时留一行，读的人能算出「省了几份」。
        mergedUnits.clear();
        for (UmIr.LoadUnit unit : units) {
            if (!applied.owners().containsKey(unit.unitId())) {
                mergedUnits.add(unit.unitId());
            }
        }
        if (!mergedUnits.isEmpty()) {
            formatNotes.add("MERGE_UNIT_CLASSES artifact=" + jar.fileName()
                    + " before=" + namedBefore + " after=" + namedAfter
                    + " mergedUnits=" + String.join(",", new java.util.TreeSet<>(mergedUnits)));
        }
        return java.util.Optional.empty();
    }

    /** 单元的 loader 标签 → 来源格式枚举。标签集合由 {@code ir.UmIr.LoadUnit#LOADERS} 唯一规定。 */
    private static java.util.Optional<dev.unimute.convert.LoaderClaims.Format> unitFormat(String loader) {
        for (dev.unimute.convert.LoaderClaims.Format format : dev.unimute.convert.LoaderClaims.Format.values()) {
            if (format.name().equals(loader)) {
                return java.util.Optional.of(format);
            }
        }
        return java.util.Optional.empty();
    }

    /**
     * 我们自己的类在运行期取不到：类目录被重建、或类路径上少了那一格。
     *
     * <p><b>这是环境不满足，不是制品的问题，也不是「类没编出来」。</b>判据：异常里缺失的名字以
     * {@code dev.unimute.} 开头（制品里的类不会出现在这条路径上），且 {@code LoaderPipeline} 本身已经
     * 初始化成功——同一个类加载器、同一个 code source 下，外层类能取到、它的内部类取不到，只可能是
     * 那份字节在两次解析之间从类路径上消失了。
     *
     * <p>证据一起进消息：定义加载器、{@code LoaderPipeline} 的 code source、以及缺失名字在**同一个加载器**
     * 下的资源解析结果。这三样能在下一次复现时把「两份 LoaderPipeline」与「一份但被换掉」直接分开。
     */
    private IllegalStateException selfClassUnreachable(SourceJar jar, LinkageError unreachable) {
        String missing = missingSelfClass(unreachable);
        Class<?> self = LoaderPipeline.class;
        ClassLoader loader = self.getClassLoader();
        String resource = missing.isEmpty() || loader == null
                ? "<未取到缺失类名>"
                : String.valueOf(loader.getResource(missing.replace('.', '/') + ".class"));
        return new IllegalStateException(dev.unimute.failure.HostCodes.LOADER_SELF_CLASS_UNREACHABLE
                + " artifact=" + jar.fileName()
                + " 取不到的类=" + (missing.isEmpty() ? unreachable.getMessage() : missing)
                + " loader=" + loader
                + " codeSource=" + self.getProtectionDomain().getCodeSource()
                + " resource=" + resource
                + " —— 环境不满足：运行期类目录必须是稳定的（本次加载期间类目录被重建或替换，"
                + "已加载的外层类与它引用的内部类分处两个时刻）；"
                + "产品发行版从 jar 运行没有这个形态，构建目录在加载期间被重建时才会有", unreachable);
    }

    /** 异常链上第一个「我们自己」的缺失类名（点分）；链上没有就返回空串，不猜。 */
    private static String missingSelfClass(LinkageError error) {
        Throwable current = error;
        while (current != null) {
            String message = current.getMessage() == null ? "" : current.getMessage().trim();
            if (message.startsWith("dev.unimute.") || message.startsWith("dev/unimute/")) {
                return message.replace('/', '.');
            }
            Throwable next = current.getCause();
            current = next == current ? null : next;
        }
        return "";
    }

    /**
     * 一个制品的全部模块结果：任何一个模块被拒，整个制品被拒（要么完整要么拒绝）。
     *
     * <p>顺序按转换器给的固定顺序（外层在前、嵌套按路径字典序），不依赖调用顺序。
     */
    private final class Collector {

        private final SourceJar jar;
        /** 装载单元：制品级展开的结果，与模块数量无关（一份描述符就是一份声明）。 */
        private final List<UmIr.LoadUnit> units;
        private final List<UmIr.Mod> mods = new ArrayList<>();
        private final Map<String, GapLedger.Reconciliation> reconciliations = new LinkedHashMap<>();
        private final List<LoadRefusal> refusals = new ArrayList<>();
        private final Map<String, Map<String, LoadClassSet.Entry>> containers = new LinkedHashMap<>();
        private final Map<String, java.util.function.Function<String, byte[]>> readers = new LinkedHashMap<>();
        private java.util.Optional<String> uncovered = java.util.Optional.empty();

        Collector(SourceJar jar, List<UmIr.LoadUnit> units) {
            this.jar = jar;
            this.units = List.copyOf(units);
            // 类集合与转换同源：条目来自**这一次**读到的容器，不重新打开制品再扫。
            recordContainer(jar);
            for (String nested : jar.nestedJars()) {
                java.util.Optional<SourceJar> view = jar.sub(nested);
                if (view.isEmpty()) {
                    // 读不开就不能声称「这批制品里没有这个类」——那是把视野缺口说成事实。
                    uncovered = java.util.Optional.of("嵌套容器读不开: " + nested);
                    continue;
                }
                recordContainer(view.get());
            }
        }

        private void recordContainer(SourceJar container) {
            Map<String, LoadClassSet.Entry> entries = new LinkedHashMap<>();
            for (String name : container.entryNames()) {
                if (!name.endsWith(".class")) {
                    continue;
                }
                String internal = name.substring(0, name.length() - ".class".length());
                entries.put(internal, new LoadClassSet.Entry(
                        internal, jar.fileName(), container.fileName(), name));
            }
            containers.put(container.fileName(), entries);
            // 字节读取口就是这一次读取用的那份容器视图：不重新打开制品，也不另存一份字节。
            readers.put(container.fileName(), container::requireEntry);
        }

        /**
         * 转换期的能力缺口逐条进「本次放弃了什么」。
         *
         * <p>只把 {@code reconciliation} 的**条数**传下去是不够的：条数只说明「欠了几条」，说不出欠的是哪一条，
         * 而玩家与模组作者要的是「哪个声明没承载、为什么」。这里把缺口本体一起收下，逐条落成一行。
         */
        void converted(UmIr.Mod ir, GapLedger.Reconciliation reconciliation,
                List<dev.unimute.failure.CapabilityGap> gaps, GapLedger.DeclarationSurface surface) {
            for (dev.unimute.failure.CapabilityGap gap : gaps) {
                recordDebt(java.util.Optional.of(jar.fileName()), "放弃：" + gap.code() + " 模组=" + ir.mod().id()
                        + " 声明=" + gap.declaration() + " 位置=" + gap.location() + " 原因=" + gap.reason());
            }
            // 「哪一段没被核对」必须进启动摘要：写在代码注释里没人读，而读报表的人有权知道
            // 这一栏的数字是不是对过账的。但它**不进**「本次放弃了什么」那份清单——那一栏说的是
            // 「我们放弃了什么」，塞一条观测量进去等于把观测挤进制品声明通道；改走独立观测行。
            for (String line : surface.unaccountableLines()) {
                formatNotes.add(line + " 模组=" + ir.mod().id());
            }
            collectMemberAdditions(jar, ir);
            mods.add(ir);
            reconciliations.putAll(reconciliationOf(ir, reconciliation));
        }

        void refused(LoadRefusal refusal) {
            refusals.add(refusal);
        }

        void unknown(Object outcome) {
            refusals.add(refuseUnknownOutcome(jar, outcome));
        }

        Stage stage() {
            if (!refusals.isEmpty()) {
                return new Stage.Refused(List.copyOf(refusals));
            }
            return new Stage.Converted(List.copyOf(mods), Map.copyOf(reconciliations),
                    LoadClassSet.of(containers, readers, uncovered), units);
        }
    }

    /** P5 的规则集指纹：规则改了就该重算，不许沿用旧裁定。 */
    private static final String MEMBER_NAMESPACE_RULES =
            dev.unimute.plan.UnitCode.digest("member-namespace-rules-v1".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    /**
     * 渲染 allowlist 的规模（known-only）：实测 {@code client/renderer/**} 462 + {@code com/mojang/blaze3d/**} 128
     * = 590 个类行（{@code mojmap-intermediary-a577a487.tiny}）。这两个前缀在 1.20.1 上是全部渲染类，
     * {@code client/render/**} 是 0 行（派活文本里的笔误）。
     */
    private static final int RENDER_ALLOWLIST_CLASSES = 590;

    /** 已知会替换渲染管线的 modid（known-only 名单；新族出现要加在这里，不许按名字猜）。 */
    private static final java.util.Set<String> RENDER_PIPELINE_REPLACING =
            java.util.Set.of("sodium", "iris", "embeddium", "rubidium", "oculus");

    /**
     * 收集 P5 的事实：混合类往哪个 owner 上新加了哪个成员。
     *
     * <p>只记事实、不判冲突。事实来源是细的，边界写在下面几条 note 里而不是靠读者猜：混合类条目读不到时记一行
     * {@code fact-skipped}（不当「没有新增成员」）；只有 {@code @Unique}、没有任何注入声明的混合类拿不到 targets，
     * 本次收集不到它；覆写判据需要覆盖链，计划期拿不到，先按「可改名」登记。
     */
    private void collectMemberAdditions(SourceJar jar, UmIr.Mod ir) {
        String unitId = unitIdOf(ir.mod().id());
        int rank = memberNamespaceRanks.computeIfAbsent(unitId, id -> memberNamespaceRanks.size());
        String sha = ir.artifact().sha256();
        String identity = ir.mod().id() + "@" + ir.mod().version() + "#"
                + (sha == null || sha.length() < 12 ? sha : sha.substring(0, 12));
        boolean overrideCheckNoted = false;
        boolean uniqueOnlyNoted = false;
        int reboundMembers = 0;
        for (UmIr.MixinConfig config : ir.mixins()) {
            for (UmIr.MixinClass mixin : config.mixins()) {
                java.util.Set<String> targets = new java.util.TreeSet<>();
                for (UmIr.InjectionTarget target : mixin.injectionTargets()) {
                    targets.add(target.targetClass().replace('.', '/'));
                }
                if (targets.isEmpty()) {
                    if (!uniqueOnlyNoted) {
                        uniqueOnlyNoted = true;
                        formatNotes.add("member-namespace fact-note 混合类 " + mixin.className()
                                + " 没有任何注入声明：只带 @Unique 成员的那种本次收集不到"
                                + "（这是覆盖边界，不是「它没有新增成员」）");
                    }
                    continue;
                }
                String entry = mixin.classEntry();
                if (entry == null || entry.isBlank() || !jar.has(entry)) {
                    formatNotes.add("member-namespace fact-skipped mixin=" + mixin.className() + " entry=" + entry
                            + " —— 混合类条目不在制品里，这一份「新增成员」事实没取到（不是没有）");
                    continue;
                }
                if (!overrideCheckNoted) {
                    overrideCheckNoted = true;
                    formatNotes.add("member-namespace override-check=unavailable —— 计划期没有覆盖链，"
                            + "覆写/接口实现这类「不许改名」的判据在事实收集这一步不生效（撞上时由落点裁定暴露）");
                }
                for (DeclaredMember member : declaredMembers(jar.requireEntry(entry))) {
                    if (!member.additive()) {
                        reboundMembers++;
                        continue;
                    }
                    for (String target : targets) {
                        dev.unimute.plan.MemberKey key = new dev.unimute.plan.MemberKey(
                                target, member.name(), member.descriptor(), member.kind());
                        if (!memberAdditionKeys.add(unitId + "|" + key.slot())) {
                            continue;
                        }
                        memberAdditions.add(new dev.unimute.plan.MemberAddition(
                                unitId,
                                ir.artifact().fileName(),
                                identity,
                                rank,
                                key,
                                mixin.className() + "#" + member.name() + member.descriptor(),
                                true));
                    }
                }
            }
        }
        if (reboundMembers > 0) {
            formatNotes.add("member-namespace fact-note 制品=" + ir.artifact().fileName()
                    + " rebound-members=" + reboundMembers
                    + " —— @Shadow/@Overwrite/@Accessor/@Invoker 的声明是宿主已有成员的重述，不计「新增」"
                    + "（把它们当新增就会给真实模组误改名）");
        }
    }

    /**
     * 一条「名字 + 描述符 + 种类」的声明事实：owner 由调用方按 target 填，不在这里造空 owner 的键。
     *
     * @param additive 这条声明是不是「往宿主类上新增一个成员」。{@code false} = 它重述或替换宿主已有成员
     *                 （{@code @Shadow}/{@code @Overwrite}/{@code @Accessor}/{@code @Invoker}），不能当新增
     */
    record DeclaredMember(
            String name, String descriptor, dev.unimute.plan.MemberKey.Kind kind, boolean additive) {}

    /**
     * 一条成员的注解只看这一个问题：它是不是宿主已有成员的再声明。
     *
     * <p>{@code @Shadow} 是空声明（目标成员已经在宿主类里）、{@code @Overwrite} 是替换、{@code @Accessor}/
     * {@code @Invoker} 生成的桥也指向已有成员。四类都不是新增——把它们记成新增，就会在「两个单元撞同一个
     * 新成员」这条判据上把只读的影子和真实的新增混在一起，结果是给正常模组改名（主验收实测）。
     */
    private static final java.util.Set<String> REBOUND_ANNOTATIONS = java.util.Set.of(
            "Lorg/spongepowered/asm/mixin/Shadow;",
            "Lorg/spongepowered/asm/mixin/Overwrite;",
            "Lorg/spongepowered/asm/mixin/gen/Accessor;",
            "Lorg/spongepowered/asm/mixin/gen/Invoker;");

    /**
     * 一个混合类自己声明的字段与方法（去掉 {@code <init>}/{@code <clinit>} 与合成 lambda 体）。
     *
     * <p>包内可读：{@code @Shadow} 那一类被判成「重述」还是「新增」，只能用同一份字节加/不加注解各验一次，
     * 从制品那一头造不出这条对照。
     */
    static java.util.List<DeclaredMember> declaredMembers(byte[] bytes) {
        java.util.List<DeclaredMember> declared = new java.util.ArrayList<>();
        new org.objectweb.asm.ClassReader(bytes)
                .accept(new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9) {
                    @Override
                    public org.objectweb.asm.FieldVisitor visitField(
                            int access, String name, String descriptor, String signature, Object value) {
                        return new org.objectweb.asm.FieldVisitor(org.objectweb.asm.Opcodes.ASM9) {
                            private boolean rebound;

                            @Override
                            public org.objectweb.asm.AnnotationVisitor visitAnnotation(
                                    String annotationDescriptor, boolean visible) {
                                rebound |= REBOUND_ANNOTATIONS.contains(annotationDescriptor);
                                return null;
                            }

                            @Override
                            public void visitEnd() {
                                if (renamableMemberName(name)) {
                                    declared.add(new DeclaredMember(name, descriptor,
                                            dev.unimute.plan.MemberKey.Kind.FIELD, !rebound));
                                }
                            }
                        };
                    }

                    @Override
                    public org.objectweb.asm.MethodVisitor visitMethod(
                            int access, String name, String descriptor, String signature, String[] exceptions) {
                        return new org.objectweb.asm.MethodVisitor(org.objectweb.asm.Opcodes.ASM9) {
                            private boolean rebound;

                            @Override
                            public org.objectweb.asm.AnnotationVisitor visitAnnotation(
                                    String annotationDescriptor, boolean visible) {
                                rebound |= REBOUND_ANNOTATIONS.contains(annotationDescriptor);
                                return null;
                            }

                            @Override
                            public void visitEnd() {
                                if (renamableMemberName(name)) {
                                    declared.add(new DeclaredMember(name, descriptor,
                                            dev.unimute.plan.MemberKey.Kind.METHOD, !rebound));
                                }
                            }
                        };
                    }
                }, org.objectweb.asm.ClassReader.SKIP_CODE | org.objectweb.asm.ClassReader.SKIP_DEBUG
                        | org.objectweb.asm.ClassReader.SKIP_FRAMES);
        return declared;
    }

    /** 可改名成员名：构造器/类初始化器永不改（不是成员名），合成 lambda 体改了也没意义。 */
    private static boolean renamableMemberName(String name) {
        return name != null && !name.isBlank() && !name.startsWith("<") && !name.startsWith("lambda$");
    }

    /** 模组 id → 单元标识；找不到就退回 modId（单元展开与 IR 的 modId 应一一对应）。 */
    private String unitIdOf(String modId) {
        for (String unitId : memberNamespaceRanks.keySet()) {
            if (unitId.equals(modId) || unitId.endsWith("|" + modId) || unitId.endsWith(":" + modId)) {
                return unitId;
            }
        }
        return modId;
    }

    /**
     * P5 的裁定与它那几行摘要：**一次装载只做一次**，结果留在 {@link #memberNamespace}。
     *
     * <p>为什么单独一个方法而不是写在 {@code preflight} 里：{@code preflight} 会被缺口轮次重复调用，
     * 而这里必须只有第一次到达。
     */
    private void judgeMemberNamespace() {
        dev.unimute.plan.MemberNamespacePlan.Decision members =
                dev.unimute.plan.MemberNamespacePlan.decide(MEMBER_NAMESPACE_RULES, memberAdditions, configRoot);
        members.ledger().forEach(line -> formatNotes.add("member-namespace " + line));
        members.risks().forEach(line -> formatNotes.add("member-namespace " + line));
        // 渲染档风险行：单独一节，带既有码；**只做展示**，不参与 gaps 计数、不改变任何判决。
        // 与 decide() 同处一次判定，所以每次加载只打一遍（重判不重复打印）。
        java.util.List<dev.unimute.plan.MemberNamespacePlan.RenderRiskLine> renderRisks =
                dev.unimute.plan.MemberNamespacePlan.renderRiskLines(memberAdditions);
        renderRisks.forEach(line -> formatNotes.add("member-namespace-render " + line.code() + " " + line.text()));
        formatNotes.add("member-namespace-render rows=" + renderRisks.size() + " gaps-source=unchanged");
        formatNotes.add("member-namespace renamed=" + members.renamed() + " facts=" + memberAdditions.size()
                + " store=" + members.store().map(java.nio.file.Path::toString).orElse("none"));
        if (configRoot == null) {
            formatNotes.add("member-namespace store=none —— 本次没有游戏目录，改谁不落盘，"
                    + "下次启动可能改另一个人（这是事实，不是警告）");
        }
        memberNamespace = members;
    }

    /** 渲染档：known-only 覆盖 + 三查，结论全部进摘要（不拒；是否在 strict 下转拒绝由调用方决定）。 */
    private void renderTierLines(List<UmIr.Mod> mods) {
        java.util.List<dev.unimute.plan.RenderTier.Subject> subjects = new java.util.ArrayList<>();
        for (UmIr.Mod ir : mods) {
            java.util.Set<String> targets = new java.util.TreeSet<>();
            java.util.List<String> landings = new java.util.ArrayList<>();
            boolean threadEntryNamed = false;
            boolean clinitLanding = false;
            for (UmIr.MixinConfig config : ir.mixins()) {
                for (UmIr.MixinClass mixin : config.mixins()) {
                    for (UmIr.InjectionTarget target : mixin.injectionTargets()) {
                        String owner = target.targetClass().replace('.', '/');
                        targets.add(owner);
                        landings.add(owner + "#" + target.member());
                        // 两个事实都从 IR 里的真实目标算出来，不许再传常量：传常量会让
                        // RENDER_INIT_ORDER_UNPROVEN 永远产不出来（一条从没分类过的判决路径）。
                        String memberName = target.member();
                        int paren = memberName.indexOf('(');
                        String bareName = paren < 0 ? memberName : memberName.substring(0, paren);
                        threadEntryNamed |= dev.unimute.plan.RenderTier.THREAD_ENTRY_MEMBERS.contains(bareName);
                        clinitLanding |= bareName.startsWith("<clinit>");
                    }
                }
            }
            java.util.Set<String> provided = new java.util.TreeSet<>();
            for (UmIr.Provided each : ir.mod().provides()) {
                provided.add(each.modId());
            }
            subjects.add(new dev.unimute.plan.RenderTier.Subject(
                    ir.mod().id(), targets, threadEntryNamed, provided, clinitLanding, landings));
        }
        int renderUnits = 0;
        for (dev.unimute.plan.RenderTier.Subject subject : subjects) {
            if (RENDER_PIPELINE_REPLACING.contains(subject.unitId())) {
                formatNotes.add("render-tier pipeline-replacing unit=" + subject.unitId() + " source=self-id");
            }
        }
        for (dev.unimute.plan.RenderTier.Verdict verdict
                : dev.unimute.plan.RenderTier.classify(subjects, RENDER_PIPELINE_REPLACING)) {
            if (verdict.renderTarget()) {
                renderUnits++;
            }
            for (String line : verdict.risks()) {
                formatNotes.add("render-tier " + line);
            }
        }
        formatNotes.add("render-tier " + dev.unimute.plan.RenderTier.coverageLine(
                RENDER_ALLOWLIST_CLASSES, "HostClassIndex+mapping-table", renderUnits));
    }

    /** PREFLIGHT 阶段：入口点参数 → 注入目标 → 冲突。顺序固定，任一步拒绝即整体拒绝。 */
    public Stage preflight(List<UmIr.Mod> mods, InjectionTargetRegistry host) {
        // 注入面从这里起就算评估过：哪怕本次结论是拒绝，欠账也已经逐条记过了。
        injectionSurfaceEvaluated = true;
        EntrypointArgumentPreflight.Result arguments = entrypointArguments.check(mods, entrypointArgumentProvider);
        if (arguments instanceof EntrypointArgumentPreflight.Result.Refused refused) {
            return new Stage.Refused(refused.refusals());
        }
        // P5：成员命名空间的裁定必须在任何字节被改写之前做完，结果装进字节层（ModByteProjection / InjectionWiring）。
        // 只做一次：本方法在缺口轮次里会被再调（摘掉注入声明再判一次），重算会把同一批事实再裁定一遍，
        // 而字节层已经按上一轮的结论改过名——两层前缀就是这么叠出来的。事实在转换期已经收齐，不会因再判而变。
        if (memberNamespace == null) {
            judgeMemberNamespace();
        }
        MemberNamespace.install(memberNamespace.renames());
        renderTierLines(mods);
        MixinPreflight.Result result = preflight.check(mods, host);
        if (result instanceof MixinPreflight.Result.Refused refused) {
            return new Stage.Refused(refused.refusals());
        }
        if (result instanceof MixinPreflight.Result.Accepted accepted) {
            return new Stage.Planned(accepted.plan());
        }
        return new Stage.Refused(List.of(refuseUnknownOutcome(mods.get(0).artifact().fileName(), result)));
    }

    public Verdict load(List<Path> modJars, InjectionTargetRegistry host) throws IOException {
        Stage converted = convert(ordered(modJars));
        if (converted instanceof Stage.Refused refused) {
            return new Verdict.Refused(refused.refusals(), List.of());
        }
        if (!(converted instanceof Stage.Converted convertedMods)) {
            return new Verdict.Refused(List.of(refuseUnknownOutcome("load", converted)), List.of());
        }
        // 依赖校验在预检之前。宿主作答的身份不扣掉声明，而是按「已提供 id」交给求值器；夹带清单（第 3 档）
        // 与垫片面（第 5 档）一并给全，「找不到」才算模组真的没带。只给装载集合的旧口径会把 create 这类
        // 把 flywheel 打进 jarjar 的正常制品判死——那是误杀，不是缺口。
        List<UmIr.Mod> survivors = new ArrayList<>(convertedMods.mods());
        List<LoadRefusal> preflightRefusals = new ArrayList<>();
        // 依赖判定本身是「先收全部 modIds 与依赖声明、再一次判」——跨集合依赖（A 依赖 B、B 只是排在后面）
        // 因此成立；单件隔离才会产生「A 缺 B」那种假拒。收齐之后按 modId 归因，被拒的剔出去、其余继续。
        DependencyGraph.Verdict dependencies = resolveDependencies(survivors).verdict();
        if (dependencies instanceof DependencyGraph.Verdict.Refused refusedDependencies) {
            // 冲突类（依赖冲突）一律整组拒绝：不做「先到者胜、后者摘掉」，那等于替玩家挑一个模组。
            if (refusedDependencies.refusals().stream().anyMatch(LoaderPipeline::isConflict)) {
                return new Verdict.Refused(refusedDependencies.refusals(), convertedMods.mods());
            }
            for (LoadRefusal refusal : refusedDependencies.refusals()) {
                java.util.Optional<String> blamed = blamedModOf(refusal);
                if (blamed.isEmpty()) {
                    // 归不到具体模组的依赖拒绝不许就地吞掉：整组按拒绝处理，理由原样带出去。
                    return new Verdict.Refused(refusedDependencies.refusals(), convertedMods.mods());
                }
                // 被拒的若是**外层制品**，它的嵌套件一律不进运行期：外层被拒而嵌套件照跑入口点，
                // 是「半加载」——玩家看到的是「装了，功能没有」，报表里却写成 REFUSED。整件拒绝是判决，
                // 半加载是事故，两者不能混。嵌套件自己的 id 与外层不同，光按 modId 摘不掉它们。
                java.util.Optional<UmIr.Mod> victim = survivors.stream()
                        .filter(mod -> mod.mod().id().equals(blamed.get()))
                        .findFirst();
                survivors.removeIf(mod -> mod.mod().id().equals(blamed.get()));
                victim.ifPresent(dropped -> dropNestedOf(dropped, survivors, refusal));
                preflightRefusals.add(refusal);
                blameArtifact(blamed.get(), refusal);
            }
        }
        // 装载顺序在这里定：依赖判决已经出结论（边表就是它给的），五档排序吃这份边表。
        // 逐件判据与例外原样打印——「顺序按普通档处理」这类结论必须能在日志里被读到，
        // 否则第 1 档的假阴性会静默消失，而它与「这批模组确实都是普通档」在报表上长得一模一样。
        LoadOrder.Plan loadOrder = ordered(survivors, dependencies, loadOrderEvidence(convertedMods.classSet()));
        // 就地改写而不是换一个列表：survivors 已经被上面几处闭包捕获，换引用等于让它们看旧顺序。
        survivors.clear();
        survivors.addAll(loadOrder.mods());
        for (String line : loadOrder.report()) {
            System.out.println("load-order " + line);
        }
        // access widener 在这里装：声明由本类自己带（`Identity#accessWideners()`），字节的落地在
        // `HostClassLoader` 定义原版类之前。装进来的范围就是「本次真的进运行期的那些单元」——
        // 被依赖判决摘掉的制品不再放宽（否则是给一件没加载的制品放宽）。
        installAccessWideners(survivors);
        // 零模组不是拒绝：没有制品，就没有可拒的东西。只有「带着拒绝记录」才是拒绝（全部制品被拒），
        // 否则空装载集合是一次合法的零模组启动，由 preflight 给出空计划继续往下走。
        if (survivors.isEmpty() && !preflightRefusals.isEmpty()) {
            // 全部制品都被摘掉了：那是「每件都各有它自己的一行」的拒绝，不是「这次没有模组」。
            return new Verdict.Refused(preflightRefusals, convertedMods.mods());
        }
        // 一个模组都没剩下、但也没有任何拒绝记录 = 本次加载的制品全都不是模组（库 jar、内嵌包装）。
        // 这不是拒绝：`convert()` 的契约写着空集合是合法输入，零模组启动也是放行（内核那一段的注释同理）。
        // 旧写法在这里返回 `Verdict.Refused(空)`，于是「全是库」的一次启动以 EXIT=1 + 一条 refusal 都没有
        // 收场——判决行缺席与「我们崩了」在脚本眼里是同一个数，正是「没有判决行不许记被拒绝」那条要防的形态。
        // 照常过预检：`preflight(List.of(), host)` 给出空计划，`Verdict.Planned` 如实说出「零个模组」。
        Stage planned = preflight(survivors, host);
        // 能力缺口（构造器级注入、通配、正则、不可访问……）不是「这个制品不能加载」，是「我们这一代数不完备」。
        // 处置：把涉及模组的注入声明摘掉（其入口点与注册仍然照跑），每条缺口单独记一行「放弃：…」，
        // 再判一次。绝不因为一个注入点我们不支持就把整个游戏挡在门外——玩家看到的是「游戏起不来了」，
        // 而日志里那条缺口本来只要一行。--strict 由入口按 unmappedDebts 中止，这里只管不中止。
        for (int round = 0; round < MAX_GAP_ROUNDS && planned instanceof Stage.Refused gapOnly; round++) {
            List<LoadRefusal> gaps = gapOnly.refusals().stream()
                    .filter(LoaderPipeline::ourDebt)
                    .toList();
            if (gaps.isEmpty() || gaps.size() != gapOnly.refusals().size()) {
                break;
            }
            java.util.Set<String> blamed = new java.util.TreeSet<>();
            for (LoadRefusal gap : gaps) {
                String line = "放弃：" + gap.code() + " " + dev.unimute.failure.RefusalLine.fields()
                        .clause(gap.clause()).subject(gap.subject()).detail(gap.detail()).render();
                java.util.Optional<String> blamee = debtOwnerOf(gap);
                if (blamee.isPresent()) {
                    blamed.add(blamee.get());
                }
                // 归得到模组的按那一件记，归不到的是组级事实：两种都只记一次。
                recordDebt(blamee.flatMap(this::artifactOf), line);
            }
            if (blamed.isEmpty()) {
                // 归不到具体模组：说明拒绝来自注入面之外（或我们算不出归属）。最后一招是把所有模组的
                // 注入声明一起摘掉再判一次——游戏能起来、缺口逐条在账上，比整组拒绝强。
                survivors.replaceAll(LoaderPipeline::withoutMixins);
                planned = preflight(survivors, host);
                continue;
            }
            survivors.replaceAll(mod -> blamed.contains(mod.mod().id()) ? withoutMixins(mod) : mod);
            planned = preflight(survivors, host);
        }
        if (planned instanceof Stage.Refused refused) {
            // 冲突类（同一个独占插槽被两个模组占）不许「摘掉一个继续走」：主流加载器遇到重名/独占冲突是
            // 直接停下并显示，我们也一样。摘掉后者会让玩家以为装上了、功能却缺一半，而报表里写着部分加载。
            if (refused.refusals().stream().anyMatch(LoaderPipeline::isConflict)) {
                return new Verdict.Refused(refused.refusals(), convertedMods.mods());
            }
            List<LoadRefusal> unattributed = new ArrayList<>();
            for (LoadRefusal refusal : refused.refusals()) {
                java.util.Optional<String> blamed = blamedModOf(refusal);
                if (blamed.isEmpty()) {
                    unattributed.add(refusal);
                    continue;
                }
                survivors.removeIf(mod -> mod.mod().id().equals(blamed.get()));
                preflightRefusals.add(refusal);
                blameArtifact(blamed.get(), refusal);
            }
            if (!unattributed.isEmpty()) {
                return new Verdict.Refused(refused.refusals(), convertedMods.mods());
            }
            if (survivors.isEmpty() && !preflightRefusals.isEmpty()) {
                return new Verdict.Refused(preflightRefusals, convertedMods.mods());
            }
            Stage recheck = preflight(survivors, host);
            if (recheck instanceof Stage.Refused stillRefused) {
                return new Verdict.Refused(stillRefused.refusals(), convertedMods.mods());
            }
            planned = recheck;
        }
        if (!(planned instanceof Stage.Planned accepted)) {
            return new Verdict.Refused(List.of(refuseUnknownOutcome("load", planned)), convertedMods.mods());
        }
        List<String> modIds = survivors.stream().map(mod -> mod.mod().id()).toList();
        requireSurvivorsWithinArtifacts(survivors, modJars, modIds);
        if (preflightRefusals.isEmpty()) {
            return new Verdict.Planned(
                    modIds, accepted.plan(), survivors, convertedMods.reconciliations(), convertedMods.classSet());
        }
        return new Verdict.PartiallyRefused(
                modIds, accepted.plan(), survivors, convertedMods.reconciliations(),
                convertedMods.classSet(), preflightRefusals);
    }

    /**
     * 计划期唯一性的出口守卫：**存活集合必须与输入制品清单一一对得上**。
     *
     * <p>为什么要有这一条：唯一性（{@code survivors}）是计划期的产出，而在此之前它只经 {@code modIds()}、
     * {@code mods()} 出去，没有任何人验过「留下来的这些确实来自这一次给进来的制品」。计划期一旦把一件制品的
     * 幸存者算成了别人家的、或者凭空虚增一个，下游拿到的是一个自洽但**不对应任何输入**的集合——那种形态
     * 不崩、只是加载了不该加载的东西。
     *
     * <p>判据三条，任一不成立当场抛（{@code LOADER_DEFECT} 形态的内部不变量，不许静默放过）：
     * ① 每个幸存者的制品文件名在输入清单里；② 每个幸存者的 modId 在 {@code modIds} 里；
     * ③ modId 不重复（同一个 modId 两个幸存者意味着唯一性没做完）。
     */
    static void requireSurvivorsWithinArtifacts(
            List<UmIr.Mod> survivors, List<Path> modJars, List<String> modIds) {
        java.util.Set<String> inputs = new java.util.LinkedHashSet<>();
        for (Path modJar : modJars) {
            inputs.add(modJar.getFileName().toString());
        }
        java.util.Set<String> seenIds = new java.util.LinkedHashSet<>();
        for (UmIr.Mod survivor : survivors) {
            String artifact = survivor.artifact().fileName();
            // 内嵌模块的制品名是 `外层!/内层`：它的外层必须来自本次输入。这不是「别人家的制品」，
            // 而是一件输入制品里夹带的那一层——容器前缀与 `NestedModules` 用的是同一种写法。
            String container = ArtifactSources.outerFileName(artifact);
            if (!inputs.contains(container)) {
                throw new IllegalStateException("计划期存活集合里出现了不属于本次输入的制品：" + artifact
                        + "（本次输入 " + inputs + "）——唯一性算到了别人家的制品上");
            }
            if (!modIds.contains(survivor.mod().id())) {
                throw new IllegalStateException("计划期存活集合里的模组不在 modIds 里：" + survivor.mod().id());
            }
            if (!seenIds.add(survivor.mod().id())) {
                throw new IllegalStateException("计划期存活集合里同一个 modId 出现了两次："
                        + survivor.mod().id() + "——唯一性没做完");
            }
        }
    }

    /**
     * 外层制品被拒时，把它子树里的嵌套件从放行清单里摘掉，并把「因外层被拒而未装载」记成一行。
     *
     * <p>只在外层自己（非嵌套名）被拒时摘：像 {@code fabric-api} 这种「外层是个壳、真正的模组在内层」的
     * 制品里，内层各件是彼此独立的模组，摘掉一个内层的不能连坐兄弟。
     */
    private void dropNestedOf(UmIr.Mod victim, List<UmIr.Mod> survivors, LoadRefusal refusal) {
        String victimArtifact = victim.artifact().fileName();
        if (victimArtifact.contains(ArtifactSources.NESTED_SEPARATOR)) {
            return;
        }
        String outer = ArtifactSources.outerFileName(victimArtifact);
        List<String> dropped = new ArrayList<>();
        survivors.removeIf(mod -> {
            boolean nestedOfVictim = mod.artifact().fileName().contains(ArtifactSources.NESTED_SEPARATOR)
                    && ArtifactSources.outerFileName(mod.artifact().fileName()).equals(outer);
            if (nestedOfVictim) {
                dropped.add(mod.mod().id() + " (" + mod.artifact().fileName() + ")");
            }
            return nestedOfVictim;
        });
        if (dropped.isEmpty()) {
            return;
        }
        java.util.Collections.sort(dropped);
        String line = "因外层被拒，未装载其嵌套件 " + dropped.size() + " 件: " + dropped
                + "（外层 " + outer + " 的拒绝码 " + refusal.code() + "）";
        nestedNotes.computeIfAbsent(outer, unused -> new ArrayList<>()).add(line);
        System.out.println("nested-of-refused-outer " + line);
    }

    /**
     * 结果类型的未知分支：CONVERT / PREFLIGHT 的实现被替换却忘了登记新分支时，
     * 必须在装配层响亮失败，而不是让某个默认值继续跑。
     */
    private LoadRefusal refuseUnknownOutcome(Object subject, Object outcome) {
        return Refusals.refuse(new FailureClassifier.Draft(
                Refusals.STAGE_OUTCOME_UNKNOWN,
                "loader-pipeline",
                "CLS-018",
                "装配层收到未登记的阶段结果类型 " + outcome.getClass().getName()
                        + "（subject=" + subject + "）：阶段的返回值必须落在 Converted / Planned / Refused 之一，"
                        + "未知形态不允许继续执行",
                new Attribution.LoaderInternal(
                        "loader-pipeline", "阶段返回值必须属于契约声明的结果类型集合", true)));
    }

    /** 两份以上加载器声明都被代码实质化、且 modId 不同：按哪一份转换都会丢掉另一份声明，不猜。 */
    /**
     * 一条拒绝该归到哪个模组：{@code SingleModArtifact} 直接给 modId；{@code ConflictWitness} 给最小冲突集，
     * 取第一方（冲突双方各自被拒，逐件明细因此每人一行）。归不出来就返回空——**不许就近归给第一个模组**。
     */
    private static java.util.Optional<String> blamedModOf(LoadRefusal refusal) {
        if (refusal.attribution() instanceof Attribution.SingleModArtifact single) {
            return java.util.Optional.of(single.modId());
        }
        if (refusal.attribution() instanceof Attribution.ConflictWitness witness) {
            return witness.minimalConflictSet().stream().findFirst();
        }
        return java.util.Optional.empty();
    }

    /**
     * 冲突类拒绝回填到逐件判决：冲突见证里装的是**制品原文**（{@code a.jar} / {@code a.jar!/inner.jar}），
     * 不是模组 id，所以走不了 {@link #blameArtifact} 那条按 id 匹配的路。
     *
     * <p>内嵌件归到它的外层制品上：明细行的单位是制品文件，内嵌层没有自己的明细行。
     */
    private void blameConflictArtifacts(List<LoadRefusal> refusals) {
        for (LoadRefusal refusal : refusals) {
            if (!(refusal.attribution() instanceof Attribution.ConflictWitness witness)) {
                continue;
            }
            for (String involved : witness.minimalConflictSet()) {
                String outer = ArtifactSources.outerFileName(involved);
                for (int index = 0; index < artifactOutcomes.size(); index++) {
                    ArtifactOutcome outcome = artifactOutcomes.get(index);
                    if (outcome.artifact().equals(outer) && !outcome.refused()) {
                        artifactOutcomes.set(index, new ArtifactOutcome(
                                outcome.artifact(), outcome.modIds(), List.of(refusal), outcome.debts()));
                    }
                }
            }
        }
    }

    /** 预检阶段的拒绝回填到逐件判决里：明细行必须与首行一致，否则审查员读到的是两套事实。 */
    private void blameArtifact(String modId, LoadRefusal refusal) {
        for (int index = 0; index < artifactOutcomes.size(); index++) {
            ArtifactOutcome outcome = artifactOutcomes.get(index);
            if (outcome.modIds().contains(modId) && !outcome.refused()) {
                artifactOutcomes.set(index, new ArtifactOutcome(
                        outcome.artifact(), outcome.modIds(), List.of(refusal), outcome.debts()));
                return;
            }
        }
    }

    /**
     * 一条欠账属于哪个模组：先看归因证据（单制品 / 冲突见证），再看预检一族写在 {@code subject} 里的模组 id。
     *
     * <p>为什么要第二条：注入面那几轮的拒绝记录挂的是 {@code Attribution.LoaderInternal}（「我们的视野不全」），
     * 这种证据形态按设计不带模组 id，而它们恰恰是「这件制品背了几条债」的主体。预检把模组 id 写进了
     * {@code subject}，这是记录里的结构化字段，据此归件不是从 detail 文字里猜。
     * 两条都取不到就返回空——归不到任何一件是**允许**的结局，它会计进观测行的 `unattributed`，
     * 绝不许就近塞给某一件制品来把那个数抹平。
     */
    private java.util.Optional<String> debtOwnerOf(LoadRefusal gap) {
        java.util.Optional<String> byEvidence = blamedModOf(gap);
        if (byEvidence.isPresent()) {
            return byEvidence;
        }
        return knownModIds.contains(gap.subject()) ? java.util.Optional.of(gap.subject()) : java.util.Optional.empty();
    }

    /**
     * 欠账的唯一入口：一行同时进「本次放弃了什么」与它所属制品的账。
     *
     * <p>逐件判决行的 {@code gaps=} 由 {@link #artifactOutcomes()} 从这份账按制品名取。
     * 归不到具体制品的只进全局清单——那是组级事实，不许就近塞给某一件。
     */
    private void recordDebt(java.util.Optional<String> artifact, String line) {
        unmappedDebts.add(line);
        artifact.filter(name -> !name.isBlank())
                .ifPresent(name -> debtsByArtifact.computeIfAbsent(name, key -> new ArrayList<>()).add(line));
    }

    /**
     * 模组 id → 制品文件名。两份制品声明同一个 id 时返回空（归不到唯一一件）——
     * 那种情况下按 id 归件会把同一条欠账算两次，宁可记成组级观测。
     */
    private java.util.Optional<String> artifactOf(String modId) {
        String found = null;
        for (ArtifactOutcome outcome : artifactOutcomes) {
            if (!outcome.modIds().contains(modId)) {
                continue;
            }
            if (found != null && !found.equals(outcome.artifact())) {
                return java.util.Optional.empty();
            }
            found = outcome.artifact();
        }
        return java.util.Optional.ofNullable(found);
    }

    /** 一件制品的能力缺口行：逐条写「哪个模组的哪个声明没承载」，进启动摘要。 */
    private List<String> debtLinesOf(UmIr.Mod mod, List<String> sink) {
        List<String> lines = new ArrayList<>();
        for (UmIr.UnmappedDeclaration declaration : mod.unmappedDeclarations()) {
            ConversionGap gap = new ConversionGap(
                    mod.artifact().fileName(),
                    mod.mod().id(),
                    UNMAPPED_DECLARATIONS,
                    declaration.declaration(),
                    declaration.reason());
            conversionGaps.add(gap);
            String line = gap.line();
            lines.add(line);
        }
        for (String line : lines) {
            sink.add(line);
            recordDebt(java.util.Optional.of(mod.artifact().fileName()), line);
        }
        return lines;
    }


    /** 未承载声明导致整件拒绝的码（与转换器同一个码，报表按码聚合才对得上）。 */
    static final String UNMAPPED_DECLARATIONS = Refusals.UNMAPPED_DECLARATIONS;

    private LoadRefusal refuseAmbiguousMetadata(SourceJar jar, LoaderClaims.Ambiguous ambiguous) {
        List<String> locations = ambiguous.claims().stream()
                .filter(LoaderClaims.Claim::substantiated)
                .map(claim -> claim.descriptor() + "(id=" + claim.declaredId() + ")")
                .toList();
        return Refusals.refuse(new FailureClassifier.Draft(
                Refusals.MOD_METADATA_AMBIGUOUS,
                jar.fileName(),
                "CLS-006",
                ambiguous.detail(),
                new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, locations)));
    }

    /**
     * 没有任何可判定的来源加载器：描述符一份都没有，或者有描述符但没有一份被 jar 里的代码实质化。
     *
     * <p>两种情况共用同一个码（码表在契约侧，新增码要走 `主`），但 {@code detail} 必须把
     * 「一份描述符都没有」与「描述符在、但没有代码证据」写清楚——那是两个不同的结论，混成一句
     * 「没有版本声明」会让外部脚本把「我们没读到」当成「制品没写」。
     */
    private LoadRefusal refuseMissingMetadata(SourceJar jar, String detail) {
        return Refusals.refuse(new FailureClassifier.Draft(
                Refusals.MOD_METADATA_MISSING,
                jar.fileName(),
                "CLS-006",
                detail + "（在 " + jar.entryNames().size() + " 个条目里核过 " + FABRIC_METADATA + "、"
                        + NEOFORGE_METADATA + "、" + FORGE_METADATA + "）",
                new Attribution.SingleModArtifact(
                        jar.fileName(),
                        METADATA_SPEC,
                        List.of(
                                FABRIC_METADATA + " (缺失)",
                                NEOFORGE_METADATA + " (缺失)",
                                FORGE_METADATA + " (缺失)"))));
    }
}
