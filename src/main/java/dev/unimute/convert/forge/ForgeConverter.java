package dev.unimute.convert.forge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.convert.BreaksDeclaration;
import dev.unimute.convert.DescriptorVersion;
import dev.unimute.convert.GapLedger;
import dev.unimute.convert.MemberNamespace;
import dev.unimute.convert.TargetProjection;
import dev.unimute.convert.MixinClassReader;
import dev.unimute.convert.MixinOrdering;
import dev.unimute.convert.MixinSliceEndpoint;
import dev.unimute.convert.ModAuthors;
import dev.unimute.convert.MixinVersion;
import dev.unimute.convert.RefMap;
import dev.unimute.convert.member.MemberAnnotations;
import dev.unimute.convert.SourceJar;
import dev.unimute.convert.SrgMapping;
import dev.unimute.convert.TargetClassMapping;
import dev.unimute.convert.TargetVersion;
import dev.unimute.depend.DependencyMappingResult;
import dev.unimute.depend.ForgeModsToml;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.preflight.host.MappingProfile;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Forge 1.20.1 → UMIR v1 转换器：{@code META-INF/mods.toml} 的声明映射到与 Fabric / NeoForge 同形的中间表示。
 *
 * <p>输出形状与 {@code NeoForgeConverter} 一字不差地同形：身份（{@code [[mods]]} 的 modId/version/displayName）、
 * 入口点（{@code @Mod} 类的构造器落在 {@link UmIr.Slot#INIT}）、Mixin 配置引用与 Mixin 类的注入目标、
 * 依赖声明，以及一条侧别声明。差别只在方言：
 *
 * <ul>
 *   <li>元数据入口是 {@code META-INF/mods.toml}（不是 NeoForge 的 {@code META-INF/neoforge.mods.toml}）；</li>
 *   <li>{@code @Mod} 注解是 {@code Lnet/minecraftforge/fml/common/Mod;}，且没有 {@code dist} 元素；</li>
 *   <li>侧别来自元数据顶层的 {@code clientSideOnly} 布尔，不来自注解；</li>
 *   <li>依赖强弱用 {@code mandatory=true/false} 布尔，不是 NeoForge 的 {@code type} 枚举。</li>
 * </ul>
 *
 * <h2>能力白名单（不在表内的键一律记未映射并拒绝，CLS-006）</h2>
 *
 * <p><b>映射进 UMIR 的键</b>：
 *
 * <ul>
 *   <li>{@code [[mods]]}：{@code modId} → 身份标识，{@code version} → 身份版本（支持 {@code ${file.jarVersion}}），
 *       {@code displayName} → 展示名；</li>
 *   <li>{@code [[mixins]].config} 与 MANIFEST 的 {@code MixinConfigs} → {@link UmIr.MixinConfig}
 *       （配置文件本身按 Mixin 规范白名单解析；两条来源按配置路径合并去重）；</li>
 *   <li>{@code [[dependencies.<modid>]]}：{@code modId}、{@code mandatory}（true→REQUIRED，false→RECOMMENDS）、
 *       {@code type}（required/optional/incompatible/discouraged → REQUIRED/RECOMMENDS/BREAKS/SUGGESTS）、
 *       {@code versionRange}（逐字符保留）；{@code ordering="NONE"} 与 {@code side="BOTH"} 与缺省同义；</li>
 *   <li>顶层 {@code clientSideOnly} → {@link UmIr.Side}（true→CLIENT，false→BOTH）；本制品依赖块里一致的
 *       单侧 {@code side} 声明作为模组侧别的旁证（见 {@code resolveSide}）；</li>
 *   <li>顶层 {@code modLoader} 必须是 {@code javafml}（其它语言加载器的入口不是 {@code @Mod} 类）。</li>
 * </ul>
 *
 * <p><b>识别但不承载、只留痕的声明</b>（{@link Outcome#ignoredDeclarations()}）：顶层与 {@code [[mods]]} 里的
 * 展示性键（{@code logoFile}、{@code authors}、{@code modUrl}、{@code namespace}、{@code bannerFile}、
 * {@code iconFile}、{@code showAsResourcePack} 等）、{@code [modproperties.<modid>]} 的每条私有数据、
 * {@code [[mods]].provides} 的身份别名、依赖块的 {@code ordering}（{@code NONE} 以外）与逐条 {@code side}
 * 声明、以及表头声明方不是本制品的依赖块。判定依据统一是：它们不改变本宿主上「加载哪些类、注入哪里、
 * 依赖谁」。留痕不是可选项——这些字段静默消失后，审计时没人能回答它们去哪了。
 *
 * <p><b>能力缺口的三种去处，不是一律拒绝</b>（{@link Outcome#ignoredDeclarations()} 之外的未承载声明由
 * {@code convert/GapLedger#split} 分桶，判据是「我们打算怎么处置」而不是「从哪儿产出」）：
 *
 * <ul>
 *   <li><b>记缺口、继续加载</b>：声明名在 {@code GapLedger#codeOf} 里有已登记的缺口码（例如
 *       {@code [[accessTransformers]]} 的 {@code ACCESS_TRANSFORMER_UNSUPPORTED}、{@code [[mods]]} 未知键与
 *       {@code schemaVersion=}/{@code environment=} 一类元数据键的 {@code METADATA_KEY_UNSUPPORTED}）——
 *       那是「我们没实现」，台账逐条点名、判决 PARTIALLY_EFFECTIVE，{@code --strict} 才中止；</li>
 *   <li><b>整件拒绝</b>：没有已登记码的声明（{@code codeOf} 返回 null）或分桶判为 BLOCKED（{@code CLS-006}），
 *       理由里写清「我们没实现，不是制品缺陷」；</li>
 *   <li><b>只留痕</b>：制品没声明的键（观测），进 {@code notes}，不进缺口桶——把「没声明」记成缺口等于
 *       给每个正常模组造一条假债。</li>
 * </ul>
 *
 * <p>{@code modLoader} 不是 {@code javafml}（例如 Kotlin 的 {@code klf}）与依赖映射器判定的格式违规仍在
 * 第二类里逐条判定。
 *
 * <h2>入口点：{@code @Mod} 类的构造器即 INIT 插槽</h2>
 *
 * <p>与 NeoForge 同一条映射：FML 在模组构造阶段反射实例化 {@code @Mod} 类，构造器就是模组拿到的第一段代码。
 * 因此「恰好一个带 {@code @Mod} 的类」的唯一 public 构造器映射成 {@link UmIr.Slot#INIT} 上的 {@code <init>}，
 * 描述符取字节码里实测的那个——真实 Forge 模组的构造器普遍带参数（{@code IEventBus} 等），把描述符写成
 * {@code ()V} 等于编一个不存在的约定；记录实测描述符，宿主能否提供实参由宿主侧能力决定
 * （{@link dev.unimute.preflight.EntrypointArgumentPreflight} 会在 PREFLIGHT 阶段按
 * {@code ENTRYPOINT_ARGUMENT_UNSUPPORTED} 明确拒绝）。
 *
 * <p>构造器的选择规则来自 Forge 自己的 {@code FMLModContainer.constructMod}：先取收
 * {@code FMLJavaModLoadingContext} 的构造器，取不到才退回无参构造器。因此「无参 + 一个收上下文」这两个
 * public 构造器并存时，入口点记录的是带上下文的那个（见 {@code chooseConstructor}）。
 *
 * <p>下列情形一律拒绝而不是当作可加载：没有 {@code @Mod} 类、多于一个双侧 {@code @Mod} 类、
 * {@code @Mod} 取值与本制品 modId 不一致、public 构造器既不是唯一一个也不是「无参 + 上下文」这一组合、
 * 类文件不可读。
 *
 * <h2>多模组制品</h2>
 *
 * <p>Forge 允许一个 jar 用多个 {@code [[mods]]} 声明多个模组：{@code embeddium} 就同时声明了
 * {@code embeddium} 与 {@code rubidium}（后者是只为让 {@code IsModLoaded("rubidium")} 为真的 stub，
 * 整个制品里没有第二个 {@code @Mod} 类）。这类制品<b>照常接受</b>，一个 modId 一份
 * {@link UmIr.Mod}，全部指向同一个制品文件（{@link Outcome.Converted#irs()}）。
 *
 * <p>三条判据：{@code @Mod} 注解取值决定入口类归哪个 modId（取值不在 {@code [[mods]]} 里、或多模组制品里
 * 出现不声明取值的 {@code @Mod} 类，都无法归属，拒绝）；没有 {@code @Mod} 类的模组只在多模组制品里被当作
 * metadata-only stub 装载（入口点为空），单模组制品缺入口点仍是制品缺陷；Mixin 配置与缺口台账属于整个
 * jar，只挂到「首个带入口点的模组」那一份 IR 上，避免同一份配置在注入层被应用多次。
 *
 * <p>同一个 modId 在一个制品里声明两次是身份不唯一（元数据缺陷）；两个<b>不同制品</b>声明同一个 modId
 * 属于冲突判定，由装载集一侧负责，不在本类。
 */
public final class ForgeConverter {

    public static final String SOURCE_LOADER = ForgeModsToml.SOURCE_LOADER;
    public static final String METADATA_SPEC = ForgeModsToml.PLATFORM_SPEC + " + [[mods]] + [[mixins]]";

    private static final String MODS_TOML = ForgeModsToml.PATH;

    /** Forge 1.20.1 {@code FMLModContainer.constructMod} 优先取用的构造器参数类型。 */
    private static final String LOADING_CONTEXT_DESCRIPTOR =
            "(Lnet/minecraftforge/fml/javafmlmod/FMLJavaModLoadingContext;)V";

    private static final String NO_ARG_DESCRIPTOR = "()V";
    private static final String INIT_METHOD = "<init>";

    private static final Pattern MOD_ID = Pattern.compile("^[a-z0-9_-]{2,64}$");

    /** FML 从制品 MANIFEST 的 {@code Implementation-Version} 取值的版本占位符。 */
    private static final String JAR_VERSION_PLACEHOLDER = "${file.jarVersion}";

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{[^}]*}");

    private static final String MANIFEST_ENTRY = "META-INF/MANIFEST.MF";
    private static final String IMPLEMENTATION_VERSION = "Implementation-Version";

    /**
     * MANIFEST 里声明 Mixin 配置的属性名（FML 的 {@code MixinConfigs}）。
     *
     * <p>Forge 主流写法把 Mixin 配置写在这条属性里，而不是 {@code mods.toml} 的 {@code [[mixins]]}：
     * 语料里的 ForgeConfigAPIPort、ImmediatelyFast、dynamic-fps、Entity Model/Texture Features、Xaero 系、
     * geckolib 都是只有这条属性。FML 在模组构造前按它加载配置，因此它与 {@code [[mixins]]} 是同一件事的
     * 两种写法，两边一并读、按配置路径去重。
     */
    private static final String MIXIN_CONFIGS_ATTRIBUTE = "MixinConfigs";

    /** 一条 MANIFEST 主节属性：名字、拼接续行后的值、起始行号（1 基）。 */
    private record ManifestAttribute(String name, String value, int lineNumber) {}

    /** {@code [[mixins]]} 之外可映射的 Mixin 配置键；{@code client} / {@code server} 是额外的 Mixin 类清单。 */
    private static final Set<String> MIXIN_CONFIG_SUPPORTED_KEYS =
            Set.of("package", "mixins", "client", "server", "required", "injectors", "refmap",
                    "priority", "mixinPriority", "setSourceFile", "minVersion", "compatibilityLevel", "plugin");

    private static final List<String> MIXIN_CLASS_LISTS = List.of("mixins", "client", "server");

    /** 对 UMIR v1 语义无影响的 Mixin 配置元数据键：不改变注入目标集合。 */
    private static final Set<String> MIXIN_CONFIG_IGNORED_KEYS =
            Set.of("verbose", "setSourceFile");
    private static final String DEPENDENCIES_PREFIX = "dependencies.";

    /**
     * 一条「已识别、对本宿主上加载判定没有影响、因此既不承载也不拒绝」的声明。
     *
     * <p>它与 {@link UmIr.UnmappedDeclaration} 的区别是结论：那条意味着我们无法忠实表达，按 CLS-006 拒绝；
     * 这条意味着我们已经读懂并判定它对「加载哪些类、注入哪里、依赖谁」没有影响，于是放行——但必须留痕。
     * UMIR v1 的 {@code Mod} 没有专门的留痕字段（schema 冻结，只有 {@code unmappedDeclarations} 且必须为空），
     * 所以留痕挂在转换结论上；把这一栏持久化进中间表示需要契约改动，见交付报告。
     */
    public record IgnoredDeclaration(String declaration, String pointer, String reason) {
        public IgnoredDeclaration {
            for (String value : new String[] {declaration, pointer, reason}) {
                if (value == null || value.isBlank()) {
                    throw new IllegalArgumentException("留痕声明字段不得为空: " + declaration);
                }
            }
        }
    }

    /** 转换结果。拒绝时若已产出部分 IR，会随结果返回以便审计（与 Fabric / NeoForge 同形）。 */
    public sealed interface Outcome {

        /** 已识别但不承载的声明，按 declaration → pointer 排序；两种结论都带着它，禁止静默丢弃。 */
        List<IgnoredDeclaration> ignoredDeclarations();

        /**
         * 转换成功。
         *
         * @param source {@code FRESH} 表示这次真的转换了，{@code CACHE} 表示复用缓存（报表据此区分来源）
         */
        /**
         * 转换成功：IR + 缺口台账 + 观察项 + 被忽略的声明。
         *
         * <p>缺口与观察不进 {@code ir.unmappedDeclarations()}（schema 里该字段 {@code maxItems: 0}，
         * 装配层见到非空就整件拒绝）：缺口是债，判决 REFUSED 但默认继续加载；观察是制品没声明。
         */
        /**
         * 转换成功：制品里每个模组一份 IR（{@link #irs()}），加缺口台账、观察项与被忽略的声明。
         *
         * <p>一个 jar 声明多个模组时（{@code embeddium} 里同时有 {@code embeddium} 与 {@code rubidium}）
         * 每个 modId 各自一份 {@link UmIr.Mod}，它们指向同一个制品文件：拆成一份 IR 会把身份合并，
         * 只产出第一份会让其余 modId 在我们的装载集里消失（依赖它们的人被判「没装」）。
         */
        record Converted(
                List<UmIr.Mod> irs,
                List<dev.unimute.failure.CapabilityGap> gaps,
                List<UmIr.UnmappedDeclaration> observations,
                List<IgnoredDeclaration> ignoredDeclarations,
                String source,
                Map<String, GapLedger.DeclarationSurface> surfaces) implements Outcome {

            public Converted {
                source = source == null || source.isBlank() ? "FRESH" : source;
                observations = List.copyOf(observations == null ? List.of() : observations);
                irs = List.copyOf(irs);
                surfaces = Map.copyOf(surfaces == null ? Map.of() : surfaces);
            }

            /**
             * 这个模组的对账分母。
             *
             * <p>取不到就抛，不给一个空 surface：多模组制品里某个 modId 没有分母，说明汇出这一步漏了它，
             * 而「没有分母」被当成「对过账了」正是这条判据以前失效的方式。
             */
            public GapLedger.DeclarationSurface surfaceFor(UmIr.Mod ir) {
                GapLedger.DeclarationSurface surface = surfaces.get(ir.mod().id());
                if (surface == null) {
                    throw new IllegalStateException("模组 " + ir.mod().id() + " 没有对账分母：逐段声明面对账无从谈起");
                }
                return surface;
            }

            public Converted(
                    UmIr.Mod ir,
                    List<dev.unimute.failure.CapabilityGap> gaps,
                    List<IgnoredDeclaration> ignoredDeclarations) {
                this(
                        List.of(ir),
                        gaps,
                        List.of(),
                        ignoredDeclarations,
                        "FRESH",
                        Map.of(ir.mod().id(), GapLedger.DeclarationSurface.unavailable("便捷构造没有带原件清单计数")));
            }

            public Converted(
                    UmIr.Mod ir,
                    List<dev.unimute.failure.CapabilityGap> gaps,
                    List<UmIr.UnmappedDeclaration> observations,
                    List<IgnoredDeclaration> ignoredDeclarations) {
                this(
                        List.of(ir),
                        gaps,
                        observations,
                        ignoredDeclarations,
                        "FRESH",
                        Map.of(ir.mod().id(), GapLedger.DeclarationSurface.unavailable("便捷构造没有带原件清单计数")));
            }

            /**
             * 单模组制品的唯一中间表示。
             *
             * <p>多模组制品读这里直接抛而不是取第一份：取第一份会让其余 modId 静默消失，
             * 依赖它们的人被我们判成「没装」——那是把我们的少算算到别的制品头上。
             * 消费方要全部模组就读 {@link #irs()}。
             */
            public UmIr.Mod ir() {
                if (irs.size() != 1) {
                    throw new IllegalStateException("该制品转换出 " + irs.size()
                            + " 个模组（" + irs.stream().map(ir -> ir.mod().id()).toList()
                            + "），不能当作单模组结果读取，请消费 Converted.irs()");
                }
                return irs.get(0);
            }

            /** 声明面对账：声明 N 条 / 承载 M 个 / gaps K 条，供 PASS 行自证。 */
            public GapLedger.Reconciliation reconciliation() {
                return reconciliationOf(ir());
            }

            /** 同上，但按传入的那一份 IR 取分母：多模组制品逐份对账。 */
            public GapLedger.Reconciliation reconciliationOf(UmIr.Mod ir) {
                return GapLedger.reconcile(ir, gaps, surfaceFor(ir));
            }

            /** 被忽略的 Mixin 配置键（{@code <配置>#<键>}），供 PASS 行逐条列出。 */
            public List<String> ignoredConfigKeys() {
                return GapLedger.ignoredConfigKeys(ir());
            }
        }

        record Refused(
                LoadRefusal refusal, Optional<UmIr.Mod> auditIr, List<IgnoredDeclaration> ignoredDeclarations)
                implements Outcome {}
    }

    private final MappingProfile profile;

    /** 目标类名的命名空间归位（refmap 之后的第二条来源）；判据只在 TargetProjection 一处。 */
    private final TargetProjection targetProjection;

    /** 用 1.20.1 的真实档案：命名空间与 refmap 表名都由它给，转换器不自己决定「哪个版本」。 */
    public ForgeConverter() {
        this(MappingProfile.minecraft1201());
    }

    public ForgeConverter(MappingProfile profile) {
        this(profile, TargetProjection.shared(profile));
    }

    /** 装配层传表的入口：与属性来源共用同一份判据，本层只把表往下传。 */
    public ForgeConverter(MappingProfile profile, TargetProjection targetProjection) {
        this.profile = java.util.Objects.requireNonNull(profile, "profile");
        this.targetProjection = java.util.Objects.requireNonNull(targetProjection, "targetProjection");
    }

    public Outcome convert(Path jarPath) throws IOException {
        return convert(SourceJar.open(jarPath));
    }

    public Outcome convert(SourceJar jar) {
        if (!jar.has(MODS_TOML)) {
            LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                    Refusals.NOT_A_FORGE_MOD_ARTIFACT,
                    jar.fileName(),
                    "CLS-006",
                    "制品缺少 " + MODS_TOML + "：没有可判定的 Forge 模组元数据",
                    new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, List.of(MODS_TOML))));
            return new Outcome.Refused(refusal, Optional.empty(), List.of());
        }
        try {
            return new Session(jar, profile).run();
        } catch (ForgeRefusalSignal signal) {
            return refuseOutcome(signal);
        }
    }

    private Outcome.Refused refuseOutcome(ForgeRefusalSignal signal) {
        return new Outcome.Refused(signal.refusal(), signal.auditIr(), List.of());
    }

    /** 一次转换的累积状态。所有列表最后统一按 UMIR 排序键排序，输出与遍历顺序无关（CLS-008）。 */
    private final class Session {

        private final SourceJar jar;
        private final ModsTomlScan.Scanned scan;
        private final List<UmIr.MixinConfig> mixins = new ArrayList<>();
        /** 依赖声明按 {@code [[dependencies.<modid>]]} 的表头归属保存，供每个模组只取自己那几条。 */
        private DependencyMappingResult dependencyMapping = new DependencyMappingResult(
                "forge-converter", METADATA_SPEC, List.of(), List.of());

        /** 入口点扫描覆盖的类条目数，缺入口点时原样报出来（否则「没找到」与「没扫描」分不清）。 */
        private int scannedClassEntries;
        private final List<UmIr.UnmappedDeclaration> unmapped = new ArrayList<>();
        /**
         * 逐段「原件里写了多少条」——对账的分母。只在读原件的那一处数
         * （{@code [[mods]]} 表、{@code [[mixins]]} 与 manifest 里声明的配置）。
         */
        private final Map<GapLedger.Segment, Integer> declaredCounts =
                new java.util.EnumMap<>(GapLedger.Segment.class);
        /**
         * 每个模组在制品里扫描到几个 {@code @Mod} 类——入口点段的分母。零个是合法形态
         * （多模组制品里某个 modId 没有入口类），所以它不能被写成「恒为 1」。
         */
        private final Map<String, Integer> declaredEntrypointsByMod = new TreeMap<>();
        /** 我们没映射的元数据键的声明名；键走缺口台账，不走 CLS-006 硬拒（见 {@link GapLedger#split(List, Set)}）。 */
        private final Set<String> metadataKeys = new java.util.LinkedHashSet<>();
        private final List<IgnoredDeclaration> ignored = new ArrayList<>();
        /** 依赖块里每一条 side 声明：键是 {@code owner|pointer}，值是取值。 */
        private final Map<String, String> dependencySides = new TreeMap<>();
        private List<ManifestAttribute> manifest;

        private final String toml;

        Session(SourceJar jar, MappingProfile profile) {
            this.jar = jar;
            this.toml = new String(jar.requireEntry(MODS_TOML), StandardCharsets.UTF_8);
            this.scan = ModsTomlScan.Scanned.of(toml);
        }

        Outcome run() {
            if (scan.modTables().isEmpty()) {
                refuseModDefect(
                        "FORGE_MOD_METADATA_MISSING_FIELD",
                        MODS_TOML + " 缺少 [[mods]] 表：Forge 用 [[mods]] 声明 modId 与 version，"
                                + "没有它就无法确定模组身份",
                        List.of(MODS_TOML + "#[[mods]]"));
            }
            refuseOnIssues();
            List<UmIr.Identity> identities = identitiesOf();
            List<List<UmIr.Entrypoint>> entrypoints = resolveEntrypoints(identities);
            // 版本闸门必须早于任何内容转换，见 DescriptorVersion 的类注释。
            enforceTargetVersion();
            convertMixins();
            convertDependencies();

            unmapped.addAll(scan.unmapped());
            metadataKeys.addAll(scan.metadataKeys());
            unmapped.sort(Comparator.comparing(UmIr.UnmappedDeclaration::declaration)
                    .thenComparing(UmIr.UnmappedDeclaration::pointer));
            for (ModsTomlScan.Ignored item : scan.ignored()) {
                ignored.add(new IgnoredDeclaration(item.declaration(), item.pointer(), item.reason()));
            }
            ignored.sort(Comparator.comparing(IgnoredDeclaration::declaration)
                    .thenComparing(IgnoredDeclaration::pointer));
            GapLedger.Split split = GapLedger.split(unmapped, metadataKeys);
            if (!split.blocked().isEmpty()) {
                // 审核 IR 只装「导致这次拒绝的声明」（blocked），不装观察项：观测不是制品声明。
                UmIr.Mod audit = assemble(
                        identities.get(0),
                        entrypoints.get(0),
                        resolveSide(identities.get(0).id()),
                        mixins,
                        dependencyMapping.dependencies(),
                        split.blocked());
                LoadRefusal refusal = Refusals.capabilityGap(
                        "forge-converter",
                        "还有未登记能力缺口码的声明：不许编码，也不许静默跳过，只能拒绝",
                        "CLS-006",
                        Refusals.UNMAPPED_DECLARATIONS,
                        jar.fileName(),
                        dev.unimute.failure.RefusalDetails.summarise(
                                "存在 " + split.blocked().size() + " 条既没有已登记的缺口码、也无法承载的声明，按 CLS-006 拒绝加载",
                                split.blocked().stream()
                                        .map(item -> new dev.unimute.failure.RefusalDetails.Item(
                                                Refusals.UNMAPPED_DECLARATIONS, item.declaration(),
                                                item.declaration() + " @ " + item.pointer(),
                                                item.reason()))
                                        .toList()));
                return new Outcome.Refused(refusal, Optional.of(audit), List.copyOf(ignored));
            }
            List<UmIr.Mod> mods = assembleMods(identities, entrypoints);
            Set<String> declaredIds = identities.stream()
                    .map(UmIr.Identity::id)
                    .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
            String carrierModId = mods.stream()
                    .filter(mod -> !mod.entrypoints().isEmpty())
                    .map(mod -> mod.mod().id())
                    .findFirst()
                    .orElse(mods.get(0).mod().id());
            return new Outcome.Converted(
                    mods,
                    split.gaps(),
                    split.notes(),
                    List.copyOf(ignored),
                    "FRESH",
                    surfacesFor(mods, declaredIds, carrierModId));
        }

        /** 每个 {@code [[mods]]} 表一条身份；同一个 modId 在同一制品里出现两次是元数据缺陷（身份不唯一）。 */
        private List<UmIr.Identity> identitiesOf() {
            List<UmIr.Identity> identities = new ArrayList<>();
            Map<String, Integer> declared = new TreeMap<>();
            for (ModsTomlScan.ParsedTable table : scan.modTables()) {
                UmIr.Identity identity = identityOf(table);
                Integer previous = declared.putIfAbsent(identity.id(), table.startLine());
                if (previous != null) {
                    refuseModDefect(
                            "FORGE_MOD_METADATA_INVALID",
                            "[[mods]] 在第 " + previous + " 行与第 " + table.startLine() + " 行都声明了 modId="
                                    + identity.id() + "：同一制品内两个模组身份相同，无法判定哪一个是该模组",
                            List.of(MODS_TOML + "#line " + previous, MODS_TOML + "#line " + table.startLine()));
                }
                identities.add(identity);
            }
            return List.copyOf(identities);
        }

        /**
         * 每个模组一份 IR，全部指向同一个制品文件。
         *
         * <p>制品的 Mixin 配置属于<b>整个 jar</b>（FML 按配置文件路径加载一次，不按 modId 加载），
         * 所以只挂到「首个带入口点的模组」那一份 IR 上：每份都挂会让同一份配置在注入层被应用多次。
         * 其余模组只带自己的身份、入口点与依赖。
         */
        private List<UmIr.Mod> assembleMods(
                List<UmIr.Identity> identities, List<List<UmIr.Entrypoint>> entrypoints) {
            int carrier = 0;
            for (int index = 0; index < identities.size(); index++) {
                if (!entrypoints.get(index).isEmpty()) {
                    carrier = index;
                    break;
                }
            }
            Set<String> declaredIds = identities.stream()
                    .map(UmIr.Identity::id)
                    .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
            List<UmIr.Mod> mods = new ArrayList<>();
            for (int index = 0; index < identities.size(); index++) {
                boolean carriesArtifactScope = index == carrier;
                mods.add(assemble(
                        identities.get(index),
                        entrypoints.get(index),
                        resolveSide(identities.get(index).id()),
                        carriesArtifactScope ? mixins : List.of(),
                        dependenciesFor(identities.get(index).id(), declaredIds, carriesArtifactScope),
                        List.of()));
            }
            return List.copyOf(mods);
        }

        /**
         * 每个模组一份对账分母（读原件时数出来的条数）。
         *
         * <p>口径——每段为什么能对、或者为什么不能：
         * <ul>
         *   <li>{@code entrypoints}：本模组在扫描里命中几个 {@code @Mod} 类（0 或 1；超过 1 已整件拒绝），
         *       与 IR 里的 {@code entrypoints} 条数比。</li>
         *   <li>{@code mixins}：{@code [[mixins]]} 与 manifest 里声明了几条配置。mixin 配置是**制品级**的：
         *       只有承接制品作用域的那一份 IR 带着它们，所以其余模组这一栏的分母是 0。</li>
         *   <li>{@code dependencies}：{@code [[dependencies.<modid>]]} 的<b>块数</b>，按表头（声明方）归到各模组。
         *       表头写的是本制品之外的 modId、或表头判不出来的块，与承载口径一致地归给承接制品作用域的那个模组。
         *       一个块就是一个依赖点；{@code side}/{@code ordering} 是它的子字段留痕，不进分子分母。</li>
         * </ul>
         */
        /**
         * 这个模组在原件里声明了几个依赖点（{@code [[dependencies.<modid>]]} 块）。
         *
         * <p>归属规则与 {@link #dependenciesFor} 完全一致：表头写着这个 modId 的算它自己的；表头写了本制品之外的
         * modId（真实制品 xaerominimap 就这样）、或表头判不出来的块（{@link DependencyMappingResult#UNOWNED}），
         * 由承接制品作用域的那一份 IR 认领。规则只写一份，分母与分子才不会各说一套。
         */
        private int declaredDependencyPoints(String modId, Set<String> declaredIds, boolean carrier) {
            int own = 0;
            int unattributed = 0;
            for (Map.Entry<String, Integer> entry : dependencyMapping.declaredPointsByOwner().entrySet()) {
                if (modId.equals(entry.getKey())) {
                    own += entry.getValue();
                } else if (!declaredIds.contains(entry.getKey())) {
                    unattributed += entry.getValue();
                }
            }
            return own + (carrier ? unattributed : 0);
        }

        private Map<String, GapLedger.DeclarationSurface> surfacesFor(
                List<UmIr.Mod> mods, Set<String> declaredIds, String carrierModId) {
            int declaredMixins = declaredCounts.getOrDefault(GapLedger.Segment.MIXIN_CONFIGS, 0);
            Map<String, GapLedger.DeclarationSurface> surfaces = new TreeMap<>();
            for (UmIr.Mod mod : mods) {
                String modId = mod.mod().id();
                int declaredEntrypointCount =
                        declaredEntrypointsByMod.getOrDefault(modId, mod.entrypoints().size());
                int declaredMixinCount = mod.mixins().isEmpty() ? 0 : declaredMixins;
                boolean carrier = modId.equals(carrierModId);
                surfaces.put(
                        modId,
                        new GapLedger.DeclarationSurface(
                                Map.of(
                                        GapLedger.Segment.ENTRYPOINTS,
                                        declaredEntrypointCount,
                                        GapLedger.Segment.MIXIN_CONFIGS,
                                        declaredMixinCount,
                                        GapLedger.Segment.DEPENDENCIES,
                                        declaredDependencyPoints(modId, declaredIds, carrier)),
                                Map.of(),
                                Map.of(),
                                Map.of()));
            }
            return Map.copyOf(surfaces);
        }

        /**
         * 属于这个模组的依赖：表头写着它的那些。
         *
         * <p>表头写的 modId 不在本制品 {@code [[mods]]} 里（真实制品 xaerominimap 就这么写）或格式不携带归属时，
         * 按声明原样承载到主模组上——与单模组制品一直以来的口径一致，不因为变成多模组就丢掉这几条。
         */
        private List<UmIr.Dependency> dependenciesFor(String modId, Set<String> declaredIds, boolean carrier) {
            List<UmIr.Dependency> owned = new ArrayList<>();
            for (dev.unimute.depend.DependencyDeclaration declaration : dependencyMapping.mapped()) {
                boolean own = modId.equals(declaration.declaredBy());
                boolean unattributed = declaration.declaredBy() == null
                        || !declaredIds.contains(declaration.declaredBy());
                if (own || (carrier && unattributed)) {
                    owned.add(declaration.toIrDependency());
                }
            }
            return owned;
        }


        /**
         * 制品对 Minecraft 的版本要求：顶层 {@code minecraftVersion} 或描述符里
         * {@code modId = "minecraft"} 那条依赖的范围。
         *
         * <p>直接读描述符文本，不读转换出来的依赖表——闸门要跑在内容转换之前。
         */
        private List<String> minecraftRange() {
            return DescriptorVersion.minecraftRange(toml).map(List::of).orElse(List.of());
        }

        /**
         * 加载器版本证据：顶层 {@code loaderVersion} 在前，加载器依赖行（{@code modId = "forge"}）在后。
         *
         * <p>顶层那个常写成 {@code "[1,)"} 这类恒真下限，反推不出 MC 版本线；编码了版本线的是依赖行
         * （例如 {@code versionRange = "[47,)"} 就是 1.20.1 线）。两条都读、按可信度取第一条能反推出的。
         */
        private List<TargetVersion.LoaderVersion> loaderVersionEvidence(String loaderModId) {
            List<TargetVersion.LoaderVersion> evidence =
                    new ArrayList<>(TargetVersion.loaderVersions(scan.topLevelScalars().get("loaderVersion"), MODS_TOML));
            DescriptorVersion.loaderDependency(toml, loaderModId).ifPresent(dependency -> evidence.add(
                    new TargetVersion.LoaderVersion(
                            MODS_TOML + " 的依赖行 modId=\"" + dependency.modId() + "\" 的 versionRange",
                            dependency.versionRange())));
            return List.copyOf(evidence);
        }

        /** 目标版本闸门：对不上就拒绝并给出是哪条证据判的。 */
        private void enforceTargetVersion() {
            TargetVersion verdict = TargetVersion.decide(
                    minecraftRange(), "forge", loaderVersionEvidence("forge"), MODS_TOML);
            if (verdict instanceof TargetVersion.Mismatch mismatch) {
                refuseModDefect(
                        dev.unimute.failure.Refusals.TARGET_VERSION_MISMATCH,
                        "目标版本闸门拒绝： " + mismatch.detail(),
                        List.of(MODS_TOML + "#loaderVersion"));
            }
            if (verdict instanceof TargetVersion.UnknownLine unknown) {
                refuseLoaderDefect(
                        dev.unimute.failure.Refusals.TARGET_VERSION_UNKNOWN_LINE,
                        "目标版本闸门拒绝： " + unknown.detail(),
                        List.of(MODS_TOML + "#loaderVersion"));
            }
            if (verdict instanceof TargetVersion.Unparseable unparseable) {
                refuseModDefect(
                        dev.unimute.depend.DependencyGraph.CODE_DEPENDENCY_RANGE_UNPARSEABLE,
                        "目标版本闸门拒绝：制品声明的 minecraftVersion 语法不合法，原文 \""
                                + unparseable.raw() + "\"，读不懂的子句 " + unparseable.clauses()
                                + "（本加载器只解析点分数字端点与 [ ] ( ) 区间符号）",
                        List.of(MODS_TOML + "#minecraftVersion"));
            }
            if (verdict instanceof TargetVersion.Undeclared undeclared) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "mc-version-undeclared",
                        MODS_TOML + "#minecraftVersion",
                        undeclared.detail()));
            }
        }

        private void refuseOnIssues() {
            List<ModsTomlScan.Issue> issues = scan.issues();
            if (issues.isEmpty()) {
                return;
            }
            ModsTomlScan.Issue first = issues.get(0);
            refuseModDefect(first.code(), first.detail(), first.locations());
        }

        private UmIr.Identity identityOf(ModsTomlScan.ParsedTable table) {
            ModsTomlScan.Field modId = table.require("modId");
            ModsTomlScan.Field version = table.require("version");
            if (!MOD_ID.matcher(modId.value()).matches()) {
                refuseModDefect(
                        "FORGE_MOD_METADATA_INVALID",
                        "[[mods]] 的 modId=\"" + modId.value() + "\" 不满足 UMIR 的模组标识规则 ^[a-z0-9_-]{2,64}$"
                                + "（Forge 的资源位置同样只允许小写字母、数字、下划线与连字符）",
                        List.of(MODS_TOML + "#line " + modId.lineNumber()));
            }
            String displayName = Optional.ofNullable(table.fields().get("displayName"))
                    .map(ModsTomlScan.Field::value)
                    .orElse(null);
            // authors 是 [[mods]] 段的自由文本：整串一个元素，不按逗号拆（拆开会把「Smith, John」改名）。
            String declaredAuthors = java.util.Optional.ofNullable(table.fields().get("authors"))
                    .map(ModsTomlScan.Field::value)
                    .orElse(null);
            return new UmIr.Identity(
                    modId.value(),
                    resolveVersion(version),
                    displayName,
                    ModAuthors.toml(declaredAuthors),
                    List.of(),
                    List.of(),
                    List.of());
        }

        /**
         * 把 {@code [[mods]]} 的 version 解析成真实版本号。
         *
         * <p>Forge 允许 {@code version="${file.jarVersion}"}：FML 用制品 MANIFEST 主节的 {@code Implementation-Version}
         * 代入（Jade、Patchouli、Curios 等真实制品都这么写）。我们做同一件事，并把两种失败分别报出：
         * 没有可代入的属性与占位符本身不在平台定义内。绝不把带 {@code ${...}} 的文本当版本号放行。
         */
        private String resolveVersion(ModsTomlScan.Field version) {
            String declared = version.value();
            List<String> placeholders = new ArrayList<>();
            Matcher matcher = PLACEHOLDER.matcher(declared);
            while (matcher.find()) {
                placeholders.add(matcher.group());
            }
            if (placeholders.isEmpty()) {
                return declared;
            }
            List<String> unsupported = placeholders.stream()
                    .filter(placeholder -> !JAR_VERSION_PLACEHOLDER.equals(placeholder))
                    .distinct()
                    .toList();
            if (!unsupported.isEmpty()) {
                refuseModDefect(
                        "FORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED",
                        "[[mods]] 的 version=\"" + declared + "\" 含占位符 " + unsupported + "；Forge 只定义 "
                                + JAR_VERSION_PLACEHOLDER + "（取 " + MANIFEST_ENTRY + " 的 " + IMPLEMENTATION_VERSION
                                + "），其余占位符没有可判定的取值来源，拒绝把未解析的文本当版本号放行",
                        List.of(MODS_TOML + "#line " + version.lineNumber()));
            }
            return declared.replace(
                    JAR_VERSION_PLACEHOLDER, jarImplementationVersion(declared, version.lineNumber()));
        }

        private String jarImplementationVersion(String declared, int lineNumber) {
            if (!jar.has(MANIFEST_ENTRY)) {
                refuseModDefect(
                        "FORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED",
                        "[[mods]] 的 version=\"" + declared + "\" 依赖 " + JAR_VERSION_PLACEHOLDER + "，但制品里没有 "
                                + MANIFEST_ENTRY + "：没有 " + IMPLEMENTATION_VERSION + " 可代入，拒绝把占位符当版本号",
                        List.of(MODS_TOML + "#line " + lineNumber, MANIFEST_ENTRY + " (缺失)"));
            }
            List<ManifestAttribute> attributes = manifestAttributes();
            for (ManifestAttribute attribute : attributes) {
                if (IMPLEMENTATION_VERSION.equalsIgnoreCase(attribute.name()) && !attribute.value().strip().isEmpty()) {
                    return attribute.value().strip();
                }
            }
            refuseModDefect(
                    "FORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED",
                    "[[mods]] 的 version=\"" + declared + "\" 依赖 " + JAR_VERSION_PLACEHOLDER + "，" + MANIFEST_ENTRY
                            + " 存在但主节没有可用的 " + IMPLEMENTATION_VERSION + "（实测主节属性："
                            + (attributes.isEmpty() ? "无" : attributes.stream().map(ManifestAttribute::name).toList())
                            + "），拒绝把占位符当版本号",
                    List.of(MANIFEST_ENTRY, MODS_TOML + "#line " + lineNumber));
            throw new IllegalStateException("拒绝记录必须终止流程");
        }

        /** MANIFEST 主节属性，按需读一次；没有 MANIFEST 时为空表（缺失由各自的调用点分别定性）。 */
        private List<ManifestAttribute> manifestAttributes() {
            if (manifest == null) {
                manifest = jar.has(MANIFEST_ENTRY) ? manifestMainSection() : List.of();
            }
            return manifest;
        }

        /**
         * 读取 MANIFEST 主节属性（JAR 规范：主节以空行结束，续行以单个空格开头；编码 ISO-8859-1）。
         *
         * <p>不做「读不出来就当没有」：续行出现在任何属性之前、或主节里有一行既不是续行也没有
         * {@code 名字:} 分隔符，都按 {@code FORGE_MANIFEST_MALFORMED} 显式拒绝——这类字节下，
         * 任何一条属性的归属都不可判定，包括 {@code MixinConfigs} 与 {@code Implementation-Version}。
         *
         * <p>名字与值之间的单个空格按 JAR 规范是可选的：值前恰好一个空格被去掉，其余原样保留。
         */
        private List<ManifestAttribute> manifestMainSection() {
            String text = new String(jar.requireEntry(MANIFEST_ENTRY), StandardCharsets.ISO_8859_1);
            List<ManifestAttribute> attributes = new ArrayList<>();
            String[] lines = text.split("\\r\\n|\\n|\\r", -1);
            for (int index = 0; index < lines.length; index++) {
                String line = lines[index];
                int lineNumber = index + 1;
                if (line.isEmpty()) {
                    if (!attributes.isEmpty()) {
                        break;
                    }
                    continue;
                }
                if (line.startsWith(" ")) {
                    if (attributes.isEmpty()) {
                        refuseModDefect(
                                "FORGE_MANIFEST_MALFORMED",
                                MANIFEST_ENTRY + " 第 " + lineNumber + " 行以空格开头，是续行形态，但它前面没有任何属性行；"
                                        + "JAR 规范里续行只能接续上一条属性，这段字节属于哪条属性不可判定",
                                List.of(MANIFEST_ENTRY + "#line " + lineNumber));
                    }
                    int last = attributes.size() - 1;
                    ManifestAttribute previous = attributes.get(last);
                    attributes.set(last, new ManifestAttribute(
                            previous.name(), previous.value() + line.substring(1), previous.lineNumber()));
                    continue;
                }
                int colon = line.indexOf(':');
                if (colon <= 0) {
                    refuseModDefect(
                            "FORGE_MANIFEST_MALFORMED",
                            MANIFEST_ENTRY + " 第 " + lineNumber + " 行既不是续行也没有 \"名字:\" 分隔符："
                                    + "主节属性无法读取，无法判定 Mixin 配置与版本占位符的取值来源",
                            List.of(MANIFEST_ENTRY + "#line " + lineNumber));
                }
                String value = line.substring(colon + 1);
                if (value.startsWith(" ")) {
                    value = value.substring(1);
                }
                attributes.add(new ManifestAttribute(line.substring(0, colon).strip(), value, lineNumber));
            }
            return attributes;
        }

        /**
         * MANIFEST 的 {@code MixinConfigs}：逗号分隔的配置路径，允许引号与前后空白。
         *
         * <p>每条取值都要是可判定的制品内路径：空条目、带空白的条目、绝对路径、含 {@code ..} 的路径、
         * 反斜杠或盘符、不以 {@code .json} 结尾的条目都按 {@code FORGE_MANIFEST_MIXIN_CONFIGS_INVALID} 拒绝。
         * 理由是这些形态下「FML 会去加载哪份配置」不可判定，猜一个等于替制品编造注入清单。
         */
        private List<String> manifestMixinConfigs() {
            for (ManifestAttribute attribute : manifestAttributes()) {
                if (MIXIN_CONFIGS_ATTRIBUTE.equalsIgnoreCase(attribute.name())) {
                    return parseMixinConfigs(attribute);
                }
            }
            return List.of();
        }

        private List<String> parseMixinConfigs(ManifestAttribute attribute) {
            String pointer = MANIFEST_ENTRY + "#" + attribute.name() + " line " + attribute.lineNumber();
            List<String> entries = new ArrayList<>();
            for (String raw : attribute.value().split(",", -1)) {
                String entry = stripQuotes(raw.strip(), pointer, raw);
                validateMixinConfigEntry(entry, pointer, raw);
                entries.add(entry);
            }
            return entries;
        }

        private String stripQuotes(String candidate, String pointer, String raw) {
            boolean quoted = candidate.startsWith("\"") || candidate.startsWith("'");
            boolean closed = candidate.endsWith("\"") || candidate.endsWith("'");
            if (!quoted && !closed) {
                return candidate;
            }
            if (!quoted || !closed || candidate.length() < 2 || candidate.charAt(0) != candidate.charAt(candidate.length() - 1)) {
                refuseMixinConfigsInvalid(
                        pointer,
                        "条目 \"" + raw.strip() + "\" 的引号不成对：FML 会把引号当路径的一部分去查找配置，"
                                + "这段取值下配置路径不可判定");
            }
            return candidate.substring(1, candidate.length() - 1).strip();
        }

        private void validateMixinConfigEntry(String entry, String pointer, String raw) {
            if (entry.isEmpty()) {
                refuseMixinConfigsInvalid(pointer, "逗号分隔的条目里有空项（原始取值 \"" + raw.strip() + "\"）：无法判定它指向哪份配置");
            }
            if (!entry.equals(entry.strip()) || entry.chars().anyMatch(Character::isWhitespace)) {
                refuseMixinConfigsInvalid(pointer, "条目 \"" + entry + "\" 含空白：Mixin 配置路径不含空白，这段取值不可判定");
            }
            if (entry.startsWith("/") || entry.contains("\\") || entry.indexOf(':') >= 0) {
                refuseMixinConfigsInvalid(
                        pointer,
                        "条目 \"" + entry + "\" 是绝对路径或含盘符/反斜杠：配置路径必须是制品内的相对路径");
            }
            for (String segment : entry.split("/", -1)) {
                if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                    refuseMixinConfigsInvalid(
                            pointer, "条目 \"" + entry + "\" 含空的或 \".\"/\"..\" 路径段：制品内路径必须逐段可判定，不允许跳出制品");
                }
            }
            if (!entry.endsWith(".json")) {
                refuseMixinConfigsInvalid(pointer, "条目 \"" + entry + "\" 不以 .json 结尾：Mixin 配置是 JSON 文件，无法判定该条目的类型");
            }
        }

        private void refuseMixinConfigsInvalid(String pointer, String detail) {
            refuseModDefect(
                    "FORGE_MANIFEST_MIXIN_CONFIGS_INVALID",
                    MANIFEST_ENTRY + " 的 " + MIXIN_CONFIGS_ATTRIBUTE + " 属性无法读取：" + detail,
                    List.of(pointer));
        }

        /**
         * 扫描制品内全部主条目（跳过 {@code META-INF/}），找出带 {@code @Mod} 的类。
         *
         * <p>入口点按每个模组分派，不假设整份制品只有一个 {@code @Mod} 类：Forge 用注解取值把类归到
         * modId，一个 jar 里多个模组时每个模组各有自己的 {@code @Mod} 类（或者干脆没有，见
         * {@link #resolveEntrypoints(List)}）。
         */
        private List<ForgeModClass> scanModClasses() {
            List<ForgeModClass> annotated = new ArrayList<>();
            int scanned = 0;
            for (String entry : jar.entryNames()) {
                if (!entry.endsWith(".class") || entry.startsWith("META-INF/")) {
                    continue;
                }
                scanned++;
                ForgeModClass candidate;
                try {
                    candidate = ForgeModClass.read(entry, jar.requireEntry(entry));
                } catch (ForgeModClass.UnreadableClass malformed) {
                    refuseModDefect("FORGE_MOD_CLASS_UNREADABLE", malformed.getMessage(), List.of(entry));
                    continue;
                }
                if (candidate.annotated()) {
                    annotated.add(candidate);
                }
            }
            this.scannedClassEntries = scanned;
            return annotated;
        }

        /**
         * 每个 {@code [[mods]]} 表各自的入口点，与 {@code identities} 一一对应。
         *
         * <p>三种形态分开处理，因为它们在我们的判据里意味完全不同的东西：
         *
         * <ul>
         *   <li><b>单模组制品</b>：与既有口径完全一致——没有 {@code @Mod} 类即 {@code FORGE_ENTRYPOINT_ABSENT}
         *       （制品里没有可执行的模组代码），多个即歧义；</li>
         *   <li><b>多模组制品里没有 {@code @Mod} 类的那个模组</b>：这是 Forge 的 metadata-only stub
         *       （{@code embeddium} 里的 {@code rubidium} 只为让 {@code IsModLoaded("rubidium")} 为真）。
         *       身份照常装载，入口点为空——把这类制品判成元数据缺陷是把正常制品判死；</li>
         *   <li>其余形态（同一 modId 两个 {@code @Mod} 类、注解取值不在 {@code [[mods]]} 里、
         *       多模组制品里出现不声明 modId 的 {@code @Mod} 类）判不出归属，拒绝。</li>
         * </ul>
         */
        private List<List<UmIr.Entrypoint>> resolveEntrypoints(List<UmIr.Identity> identities) {
            List<ForgeModClass> annotated = scanModClasses();
            if (identities.size() == 1) {
                UmIr.Identity only = identities.get(0);
                if (annotated.isEmpty()) {
                    refuseModDefect(
                            dev.unimute.failure.CapabilityGapCodes.Code.FORGE_ENTRYPOINT_ABSENT.code(),
                            "扫描了 " + scannedClassEntries + " 个类条目（共 " + jar.entryNames().size()
                                    + " 个条目；META-INF/ 下的模块描述符与多版本目录不参与扫描）都没有找到带 @"
                                    + ForgeModClass.MOD_ANNOTATION_NAME + " 的类；Forge 的模组入口就是这个注解的类，"
                                    + "缺失时没有可加载的入口点",
                            List.of(MODS_TOML));
                }
                if (annotated.size() > 1) {
                    refuseModDefect(
                            "FORGE_ENTRYPOINT_AMBIGUOUS",
                            "找到 " + annotated.size() + " 个 @" + ForgeModClass.MOD_ANNOTATION_NAME + " 类（"
                                    + annotated.stream().map(ForgeModClass::describe).toList()
                                    + "）：Forge 的 @Mod 没有侧别元素可分派，多重入口在 v1 里没有表达，"
                                    + "无法在不猜测的前提下选出唯一入口点",
                            annotated.stream().map(ForgeModClass::entry).toList());
                }
                declaredEntrypointsByMod.put(only.id(), annotated.size());
                return List.of(List.of(entrypointOf(only, annotated.get(0))));
            }
            Map<String, List<ForgeModClass>> byDeclaredId = new TreeMap<>();
            List<ForgeModClass> unattributed = new ArrayList<>();
            for (ForgeModClass candidate : annotated) {
                String declaredId = candidate.annotationValue();
                if (declaredId == null || declaredId.isBlank()) {
                    unattributed.add(candidate);
                    continue;
                }
                byDeclaredId.computeIfAbsent(declaredId, unused -> new ArrayList<>()).add(candidate);
            }
            Set<String> declared = identities.stream().map(UmIr.Identity::id).collect(java.util.stream.Collectors.toCollection(TreeSet::new));
            for (Map.Entry<String, List<ForgeModClass>> entry : byDeclaredId.entrySet()) {
                if (!declared.contains(entry.getKey())) {
                    refuseModDefect(
                            "FORGE_ENTRYPOINT_MOD_ID_MISMATCH",
                            "@Mod(\"" + entry.getKey() + "\") 声明的模组标识不在本制品的 [[mods]] 里（"
                                    + declared + "）：两份身份声明互相矛盾，无法判定哪一个是该模组的真实标识",
                            entry.getValue().stream()
                                    .map(candidate -> candidate.entry() + "#@Mod")
                                    .collect(java.util.stream.Collectors.toCollection(ArrayList::new)));
                }
            }
            if (!unattributed.isEmpty()) {
                refuseModDefect(
                        "FORGE_ENTRYPOINT_AMBIGUOUS",
                        "制品声明了 " + identities.size() + " 个模组（" + declared + "），而这些 @"
                                + ForgeModClass.MOD_ANNOTATION_NAME + " 类没有声明取值（"
                                + unattributed.stream().map(ForgeModClass::describe).toList()
                                + "）：无法判定它们属于哪个模组",
                        unattributed.stream().map(ForgeModClass::entry).toList());
            }
            List<List<UmIr.Entrypoint>> perMod = new ArrayList<>();
            for (UmIr.Identity identity : identities) {
                List<ForgeModClass> candidates = byDeclaredId.getOrDefault(identity.id(), List.of());
                if (candidates.size() > 1) {
                    refuseModDefect(
                            "FORGE_ENTRYPOINT_AMBIGUOUS",
                            "modId=\"" + identity.id() + "\" 有 " + candidates.size() + " 个 @"
                                    + ForgeModClass.MOD_ANNOTATION_NAME + " 类（"
                                    + candidates.stream().map(ForgeModClass::describe).toList()
                                    + "）：一个模组只能有一个入口类，无法在不猜测的前提下选出唯一入口点",
                            candidates.stream().map(ForgeModClass::entry).toList());
                }
                declaredEntrypointsByMod.put(identity.id(), candidates.size());
                perMod.add(candidates.isEmpty()
                        ? List.of()
                        : List.of(entrypointOf(identity, candidates.get(0))));
            }
            return List.copyOf(perMod);
        }

        /**
         * 把这个模组的 {@code @Mod} 类映射成 {@link UmIr.Slot#INIT} 上的 {@code <init>}，
         * 描述符取字节码里实测的那个。
         */
        private UmIr.Entrypoint entrypointOf(UmIr.Identity identity, ForgeModClass only) {
            String declaredId = only.annotationValue();
            if (declaredId != null && !declaredId.isBlank() && !declaredId.equals(identity.id())) {
                refuseModDefect(
                        "FORGE_ENTRYPOINT_MOD_ID_MISMATCH",
                        "@Mod(\"" + declaredId + "\") 声明的模组标识与 [[mods]] 的 modId=\"" + identity.id()
                                + "\" 不一致：两份身份声明互相矛盾，无法判定哪一个是该模组的真实标识",
                        List.of(only.entry() + "#@Mod", MODS_TOML + "#[[mods]]"));
            }
            ForgeModClass.ConstructorFact chosen = chooseConstructor(only);
            return new UmIr.Entrypoint(
                    UmIr.Slot.INIT,
                    only.className(),
                    INIT_METHOD,
                    chosen.descriptor(),
                    ForgeModClass.MOD_ANNOTATION_NAME,
                    only.entry(),
                    new UmIr.Origin(SOURCE_LOADER, only.entry(), "#@Mod"));
        }

        /**
         * 在一个 {@code @Mod} 类的 public 构造器里选出宿主 INIT 阶段要调用的那个。
         *
         * <p>规则来自 Forge 1.20.1 的实际行为，不是我们的偏好：{@code FMLModContainer.constructMod()}
         * 先取 {@code modClass.getDeclaredConstructor(FMLJavaModLoadingContext.class)}，取不到才退回
         * {@code getDeclaredConstructor()}（无参），随后按参数个数决定是用 {@code newInstance()} 还是
         * {@code newInstance(context)}。因此：
         *
         * <ul>
         *   <li>只有一个 public 构造器 → 就是它；</li>
         *   <li>恰好两个 public 构造器，且一个无参、另一个只收 {@code FMLJavaModLoadingContext}
         *       → 取带上下文的那一个（Forge 的优先级）；无参构造器不会被调用，留痕记录；</li>
         *   <li>其它形态（零个、三个以上、或两个都不是这个组合）→ 拒绝：Forge 自己的取值优先级也判不出唯一解，
         *       我们不猜。</li>
         * </ul>
         *
         * <p>真实制品 entityculling / notenoughanimations / skinlayers3d 都是第二种形态：无参构造器 +
         * 一个收 {@code FMLJavaModLoadingContext} 的构造器。宿主能不能提供该实参由
         * {@code EntrypointArgumentPreflight} 在 PREFLIGHT 阶段按宿主能力声明回答，与这里的选择无关。
         */
        private ForgeModClass.ConstructorFact chooseConstructor(ForgeModClass only) {
            List<ForgeModClass.ConstructorFact> publicConstructors = only.publicConstructors();
            if (publicConstructors.size() == 1) {
                return publicConstructors.get(0);
            }
            if (publicConstructors.size() == 2) {
                Optional<ForgeModClass.ConstructorFact> loadingContext = publicConstructors.stream()
                        .filter(constructor -> LOADING_CONTEXT_DESCRIPTOR.equals(constructor.descriptor()))
                        .findFirst();
                Optional<ForgeModClass.ConstructorFact> noArg = publicConstructors.stream()
                        .filter(constructor -> NO_ARG_DESCRIPTOR.equals(constructor.descriptor()))
                        .findFirst();
                if (loadingContext.isPresent() && noArg.isPresent()) {
                    ignored.add(new IgnoredDeclaration(
                            only.className() + "#" + NO_ARG_DESCRIPTOR,
                            only.entry() + "#<init>",
                            "该类同时有无参构造器与 " + LOADING_CONTEXT_DESCRIPTOR + " 构造器：Forge 1.20.1 的 "
                                    + "FMLModContainer.constructMod 先取带 FMLJavaModLoadingContext 的那个，"
                                    + "取不到才退回无参，因此无参构造器不会被调用，入口点按 Forge 的选择记录"));
                    return loadingContext.get();
                }
            }
            refuseModDefect(
                    "FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE",
                    "@Mod 类 " + only.className() + " 有 " + publicConstructors.size()
                            + " 个 public 构造器（实测全部构造器："
                            + (only.constructors().isEmpty()
                                    ? "无"
                                    : only.constructors().stream()
                                            .map(ForgeModClass.ConstructorFact::render)
                                            .toList())
                            + "）；Forge 只在「唯一构造器」与「无参 + " + LOADING_CONTEXT_DESCRIPTOR
                            + " 两个」两种形态下有确定的取值优先级，这一形态判不出唯一解",
                    List.of(only.entry()));
            throw new IllegalStateException("拒绝记录必须终止流程");
        }

        /**
         * 模组侧别：两个来源，优先级分明。
         *
         * <ol>
         *   <li>顶层 {@code clientSideOnly}：FML 读到它就<b>把模组文件本身</b>标记为仅客户端，是真正的模组级声明。
         *       {@code true} → {@link UmIr.Side#CLIENT}；{@code false} → {@link UmIr.Side#BOTH}。</li>
         *   <li>本制品自己那些依赖块里的 {@code side}：Forge 的 {@code verifyDependencyVersions} 用它过滤
         *       <b>依赖检查</b>，语义上是「这条依赖在哪一侧才检查」，不是模组侧别。只有当本制品所有依赖块里的
         *       单侧声明都指向同一侧、且没有一条写着 {@code BOTH} 时，才把它当作该模组整体只在那一侧需要的
         *       旁证；声明混在一起（jei 就有 {@code BOTH} 与 {@code CLIENT} 混排）时不推定，模组侧别留在
         *       {@link UmIr.Side#BOTH}。</li>
         * </ol>
         *
         * <p>两个来源同时在且结论不同时，以 {@code clientSideOnly} 为准（它是模组级字段），并留痕记录这次分歧。
         */
        private UmIr.Side resolveSide(String ownModId) {
            Map<String, String> sides = dependencySides;
            List<String> ownSides = sides.entrySet().stream()
                    .filter(entry -> entry.getKey().startsWith(ownModId + "|"))
                    .map(Map.Entry::getValue)
                    .distinct()
                    .sorted()
                    .toList();
            // 混排（含 BOTH）不推定：只有全部声明指向同一侧时才算模组侧别的旁证。
            Optional<UmIr.Side> fromDependencies = ownSides.size() == 1 && !"BOTH".equals(ownSides.get(0))
                    ? Optional.of(UmIr.Side.valueOf(ownSides.get(0)))
                    : Optional.empty();
            Optional<UmIr.Side> declared = scan.clientSideOnly()
                    .map(both -> both ? UmIr.Side.CLIENT : UmIr.Side.BOTH);
            if (declared.isPresent() && fromDependencies.isPresent() && declared.get() != fromDependencies.get()) {
                ignored.add(new IgnoredDeclaration(
                        "clientSideOnly",
                        MODS_TOML + "#clientSideOnly",
                        "clientSideOnly 声明 " + declared.get() + "，而依赖块的 side 声明一致指向 "
                                + fromDependencies.get() + "：两处声明不一致，以模组级字段 clientSideOnly 为准，"
                                + "这条分歧留痕以便复核"));
            }
            return declared.orElseGet(() -> fromDependencies.orElse(UmIr.Side.BOTH));
        }

        /**
         * Mixin 配置的两条来源合并：{@code mods.toml} 的 {@code [[mixins]]} 与 MANIFEST 的 {@code MixinConfigs}。
         *
         * <p>同一条声明（同一配置路径）在两边都出现只算一条：FML 就是按路径去重加载的，两边各读一次也只会
         * 加载一份。{@code mods.toml} 内部重复声明同一路径仍然是元数据缺陷（TOML 表内重复），合并去重不覆盖它。
         */
        private void convertMixins() {
            Map<String, String> declared = new TreeMap<>();
            for (ModsTomlScan.ParsedTable table : scan.mixinTables()) {
                ModsTomlScan.Field config = table.require("config");
                String pointer = MODS_TOML + "#line " + config.lineNumber();
                if (declared.putIfAbsent(config.value(), pointer) != null) {
                    refuseModDefect(
                            "FORGE_MOD_METADATA_INVALID",
                            "[[mixins]] 重复声明 config=\"" + config.value() + "\"（第 " + config.lineNumber()
                                    + " 行）：同一份 Mixin 配置被声明两次，无法判定哪一次生效",
                            List.of(pointer));
                }
            }
            for (String configEntry : manifestMixinConfigs()) {
                declared.putIfAbsent(configEntry, MANIFEST_ENTRY + "#" + MIXIN_CONFIGS_ATTRIBUTE);
            }
            declaredCounts.put(GapLedger.Segment.MIXIN_CONFIGS, declared.size());
            for (Map.Entry<String, String> entry : declared.entrySet()) {
                convertMixinConfig(entry.getKey(), entry.getValue());
            }
        }

        private void convertMixinConfig(String configEntry, String declaredPointer) {
            if (!jar.has(configEntry)) {
                refuseModDefect(
                        "MIXIN_CONFIG_ABSENT",
                        "[[mixins]] 指向的 Mixin 配置 " + configEntry + " 在制品中不存在",
                        List.of(declaredPointer, configEntry));
            }
            JsonNode config = readMixinConfig(configEntry);
            rejectUnsupportedMixinKeys(config, configEntry);
            readMixinVersionGates(config, configEntry);

            JsonNode packageNode = config.get("package");
            if (packageNode == null || !packageNode.isTextual() || packageNode.asText().isBlank()) {
                refuseModDefect(
                        "MIXIN_CONFIG_MISSING_FIELD",
                        "Mixin 配置 " + configEntry + " 缺少必填字段 package",
                        List.of(configEntry + "#/package"));
            }
            String packageName = packageNode.asText();
            loadRefMap(config, configEntry);
            boolean required = resolveRequired(config, configEntry);
            int requiredCount = resolveRequiredCount(config, configEntry);
            List<UmIr.MixinClass> mixinClasses = new ArrayList<>();
            Map<String, String> declaredIn = new TreeMap<>();
            for (String listKey : MIXIN_CLASS_LISTS) {
                readMixinList(
                        configEntry, packageName, listKey, config, declaredIn, mixinClasses, requiredCount);
            }
            mixinClasses.sort(Comparator.comparing(UmIr.MixinClass::className)
                    .thenComparing(UmIr.MixinClass::classEntry));
            if (config.path("plugin").isTextual()) {
                // 配置声明了 plugin：上游由插件的 shouldApplyMixin/shouldApplyEnvironment 决定哪些 mixin 应用，
                // 插件把可选兼容的 mixin 排除掉时目标类缺席不会报错（modernfix/oculus 打进 sodium、cofh 的那些）。
                // 我们不执行插件（能力缺口照旧记一条），但适用性按上游那一档走：缺目标类按「条件适用」跳过并留痕。
                mixinClasses.replaceAll(UmIr.MixinClass::asOptional);
            }
            mixins.add(new UmIr.MixinConfig(
                    configEntry,
                    configEntry,
                    packageName,
                    required,
                    requiredCount,
                    ignoredKeys(config),
                    List.copyOf(mixinClasses),
                    new UmIr.Origin(SOURCE_LOADER, configEntry, declaredPointer),
                    MixinOrdering.weight(config, "priority"),
                    MixinOrdering.weight(config, "mixinPriority")));
        }

        private JsonNode readMixinConfig(String configEntry) {
            try {
                return new ObjectMapper().readTree(jar.requireEntry(configEntry));
            } catch (IOException unreadable) {
                refuseModDefect(
                        "MIXIN_CONFIG_UNREADABLE",
                        "Mixin 配置 " + configEntry + " 不是合法 JSON: " + unreadable.getMessage(),
                        List.of(configEntry));
                throw new IllegalStateException("拒绝记录必须终止流程");
            }
        }

        /**
         * required 只有配置自己写的那一个来源：上游 {@code MixinConfig#requiredValue} 是装箱的
         * {@code Boolean}（{@code MixinConfig.java:271}），解析时
         * {@code this.required = this.requiredValue != null && this.requiredValue.booleanValue() && …}
         * （{@code MixinConfig.java:467}）——**键不存在就是 false**。写反的代价是配置级误杀：
         * 把「没写」读成 true，等于让每个没写这个键的配置都变成「必须生效」，其中任何一处 target
         * 解析不到都会硬拒整件制品。
         *
         * <p>{@code injectors.defaultRequire} 是**另一个字段**（每条注入至少匹配几处，见
         * {@link #resolveRequiredCount}），不折进这里：前者讲「目标类缺席时跳过整个配置」，
         * 后者讲「目标类在、注入点零匹配要不要报错」。
         */
        private boolean resolveRequired(JsonNode config, String configEntry) {
            boolean required = false;
            JsonNode declared = config.get("required");
            if (declared != null) {
                if (!declared.isBoolean()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 required 必须是布尔值",
                            List.of(configEntry + "#/required"));
                }
                required = declared.asBoolean();
            }
            JsonNode injectors = config.get("injectors");
            if (injectors != null) {
                if (!injectors.isObject()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 injectors 必须是对象",
                            List.of(configEntry + "#/injectors"));
                }
                for (String key : asMap(injectors).keySet()) {
                    if (!"defaultRequire".equals(key)) {
                        unsupportedMetadataKey(
                                "mixinConfig.injectors." + key + " (" + configEntry + ")",
                                configEntry + "#/injectors/" + key,
                                "injectors 的逐注解覆盖（按注解改写 defaultRequire）没有 v1 等价表达");
                    }
                }
            }
            return required;
        }

        /**
         * {@code injectors.defaultRequire}：**每条注入至少匹配几处**，上游缺省 0（没有计数要求，
         * 见 {@code MixinConfig.java} 的 {@code defaultRequireValue}）。落在
         * {@link UmIr.MixinConfig#requiredCount()}，与 {@code required} 互不折算。
         *
         * <p>任何非负值都**原样承载**（上游语义就是「至少匹配 N 处」）：{@code >1} 曾由
         * {@code MIXIN_REQUIRE_COUNT_UNSUPPORTED} 拒绝，那是 IR 还没有 {@code requiredCount} 槽位时的过渡码；
         * 槽位与 {@code InjectionEngine.apply(..., requiredCount)} 都已就位，按主导者 2026-11-29 的决定退役。
         *
         * <p>退役的只是**配置级 N&gt;1 的拒绝**，这枚码本身还活着，管的是另一件事：一条注入的**注解级**
         * {@code require} 与配置级 {@code defaultRequire} 不相等时，IR 只有配置级一个槽位，这个逐注解覆盖
         * 表达不出来，于是写一条 {@code mixinRequire.override (<config>)} 未承载声明，
         * {@code GapLedger} 把它映射到 {@code MIXIN_REQUIRE_COUNT_UNSUPPORTED}——**能力缺口**（我方债，
         * 继续加载并在启动摘要里逐条点名，{@code --strict} 才中止）。
         *
         * <p>这两枚码经常被混，分界写在这里：
         * <ul>
         *   <li>{@code MIXIN_REQUIRE_COUNT_UNSUPPORTED} = 逐注解与配置级**不一致**，我们表达不出来 → 缺口；</li>
         *   <li>{@code MIXIN_REQUIRE_COUNT_UNMET} = 计数要求**没满足** → 硬拒（{@code MOD_DEFECT}）。</li>
         * </ul>
         */
        private int resolveRequiredCount(JsonNode config, String configEntry) {
            return java.util.Optional.ofNullable(config.get("injectors"))
                    .filter(JsonNode::isObject)
                    .map(injectors -> injectors.get("defaultRequire"))
                    .map(declared -> requireCountOf(declared, configEntry))
                    .orElse(0);
        }

        /** 读出来的计数要求：非整数是配置写坏（拒绝并点名键），负数按上游「用默认值」折成 0。 */
        private int requireCountOf(JsonNode declared, String configEntry) {
            if (!declared.isIntegralNumber()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 injectors.defaultRequire 必须是整数",
                            List.of(configEntry + "#/injectors/defaultRequire"));
            }
            return Math.max(declared.asInt(), 0);
        }

        /**
         * 三条「上游会因此跳过或改写、我们照旧应用」的声明：{@code minVersion}、{@code compatibilityLevel}、
         * {@code plugin}。
         *
         * <p>上游自身 Mixin 版本低于 {@code minVersion} 时**跳过整个配置**；{@code plugin} 的
         * {@code shouldApplyMixin}/{@code shouldApplyEnvironment} 决定哪些 mixin 真正应用；
         * {@code compatibilityLevel} 约束注入后字节码的目标级别。我们三条都不判定，照配置全文应用——
         * 那不是「已经支持」，所以逐条记缺口键（我方债），也不写进 {@code ignoredKeys}
         * （那一栏的语义是「没认出来、丢了」，而这三个我们认了、只是照旧应用）。
         */
        private void readMixinVersionGates(JsonNode config, String configEntry) {
            JsonNode minVersion = config.get("minVersion");
            if (minVersion != null) {
                if (!minVersion.isTextual()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 minVersion 必须是版本字符串",
                            List.of(configEntry + "#/minVersion"));
                }
                String declared = minVersion.asText();
                java.util.Optional<Boolean> exceeds = MixinVersion.exceedsImplemented(declared);
                if (exceeds.isEmpty()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 minVersion \"" + declared + "\" 不是可比较的版本串（形如 0.8.5）",
                            List.of(configEntry + "#/minVersion"));
                } else if (exceeds.get()) {
                    unsupportedMetadataKey(
                            "mixinConfig.minVersion (=" + declared + ") (" + configEntry + ")",
                            configEntry + "#/minVersion",
                            "制品要求 Mixin 至少 " + declared + "，我们自报 " + MixinVersion.IMPLEMENTED
                                    + "：上游会跳过整个配置，我们照旧应用（能力缺口）");
                }
            }
            JsonNode compatibility = config.get("compatibilityLevel");
            if (compatibility != null) {
                if (!compatibility.isTextual()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 compatibilityLevel 必须是 JAVA_<n> 形态的字符串",
                            List.of(configEntry + "#/compatibilityLevel"));
                }
                java.util.OptionalInt level = MixinVersion.compatibilityLevel(compatibility.asText());
                if (level.isEmpty()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 compatibilityLevel \"" + compatibility.asText() + "\" 不是 JAVA_<n> 形态",
                            List.of(configEntry + "#/compatibilityLevel"));
                } else if (MixinVersion.aboveTargetLevel(level.getAsInt())) {
                    unsupportedMetadataKey(
                            "mixinConfig.compatibilityLevel (=" + compatibility.asText() + ") ("
                                    + configEntry + ")",
                            configEntry + "#/compatibilityLevel",
                            "上游按该级别约束注入字节码的目标版本，我们不施加（目标 MC 1.20.1 = Java 17）");
                }
            }
            JsonNode plugin = config.get("plugin");
            if (plugin != null) {
                if (!plugin.isTextual()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 plugin 必须是插件类名的字符串",
                            List.of(configEntry + "#/plugin"));
                }
                unsupportedMetadataKey(
                        "mixinConfig.plugin (=" + plugin.asText() + ") (" + configEntry + ")",
                        configEntry + "#/plugin",
                        "配置声明了 Mixin 插件 " + plugin.asText()
                                + "：它的 shouldApplyMixin/shouldApplyEnvironment 会决定哪些 mixin 应用，"
                                + "本加载器不调用插件；目标类缺席的 mixin 按上游的「条件适用」跳过并留痕"
                                + "（不判整件制品），其余 mixin 照配置全部应用");
            }
        }

        private List<String> ignoredKeys(JsonNode config) {
            List<String> keys = new ArrayList<>();
            for (String key : MIXIN_CONFIG_IGNORED_KEYS) {
                if (config.has(key)) {
                    keys.add(key);
                }
            }
            return List.copyOf(keys);
        }

        /**
         * 读一个 Mixin 类清单（{@code mixins} / {@code client} / {@code server}）。
         *
         * <p>三个键的取值都是「{@code package} 内的类简单名」数组，差别只在单侧可见性：v1 的宿主是
         * 客户端与服务端同进程的整合宿主，客户端专用 Mixin 类在该宿主上同样适用，因此三者一并映射进
         * {@link UmIr.MixinConfig#mixins()}。同一个类出现在两个清单里说明配置自相矛盾，拒绝而不是取其一。
         */
        private void readMixinList(
                String configEntry,
                String packageName,
                String listKey,
                JsonNode config,
                Map<String, String> declaredIn,
                List<UmIr.MixinClass> sink,
                int requiredCount) {
            JsonNode list = config.path(listKey);
            if (!list.isArray()) {
                if (!list.isMissingNode()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 " + listKey + " 必须是数组",
                            List.of(configEntry + "#/" + listKey));
                }
                return;
            }
            for (int index = 0; index < list.size(); index++) {
                JsonNode mixinName = list.get(index);
                if (!mixinName.isTextual()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 " + listKey + "[" + index + "] 必须是字符串",
                            List.of(configEntry + "#/" + listKey + "/" + index));
                }
                String simpleName = mixinName.asText();
                String previous = declaredIn.put(simpleName, listKey + "[" + index + "]");
                if (previous != null) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 类 " + simpleName + " 在 " + configEntry + " 的 " + previous + " 与 " + listKey + "["
                                    + index + "] 中重复声明：同一份注入被两条清单同时声明，无法判定该按哪一清单生效",
                            List.of(configEntry + "#/" + previous, configEntry + "#/" + listKey + "/" + index));
                }
                readMixinClass(configEntry, packageName, simpleName, "/" + listKey + "/" + index, requiredCount)
                        .ifPresent(sink::add);
            }
        }

        private void rejectUnsupportedMixinKeys(JsonNode config, String configEntry) {
            // 取值校验与折默认值的规则只有一份（{@link MixinOrdering}），三个转换器共用。
            for (String orderingKey : MixinOrdering.KEYS) {
                String problem = MixinOrdering.problem(config, orderingKey);
                if (problem != null) {
                    refuseModDefect("MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 " + orderingKey + " " + problem,
                            List.of(configEntry + "#/" + orderingKey));
                }
            }

            for (Map.Entry<String, JsonNode> field : asMap(config).entrySet()) {
                if (MIXIN_CONFIG_SUPPORTED_KEYS.contains(field.getKey())
                        || MIXIN_CONFIG_IGNORED_KEYS.contains(field.getKey())) {
                    continue;
                }
                unsupportedMetadataKey(
                        "mixinConfig." + field.getKey() + " (" + configEntry + ")",
                        configEntry + "#/" + field.getKey(),
                        "v1 未映射的 Mixin 配置键：该键不在白名单内，无法判定它对注入目标集合没有影响");
            }
        }

        /** 当前这份 mixin 配置的 refmap；没有声明、声明成 null、或声明了但解析不了时是空表。 */
        private RefMap activeRefMap = RefMap.empty();

        /**
         * 读 {@code refmap} 并装载：它是混合类里命名成员 → intermediary 成员的唯一映射来源。
         *
         * <p>{@code "refmap": null} 是合法的「没有重映射表」声明，不拒绝；声明了文件名但制品里没有该条目时
         * 记一条元数据缺口（开发期 jar 常这样），不整件拒绝——真正依赖它的命名成员会在预检里以能力缺口出码，
         * 不会静默通过。JSON 本身读不出来才拒绝：那是制品缺陷。
         */
        private void loadRefMap(JsonNode config, String configEntry) {
            activeRefMap = RefMap.empty();
            JsonNode declared = config.get("refmap");
            if (declared == null || declared.isNull()) {
                String conventional = firstExistingRefMap(configEntry);
                if (conventional != null) {
                    loadRefMapFile(conventional, configEntry);
                }
                return;
            }
            if (!declared.isTextual() || declared.asText().isBlank()) {
                refuseModDefect(
                        "MIXIN_CONFIG_INVALID",
                        "Mixin 配置 " + configEntry + " 的 refmap 必须是字符串或 null，实际是 "
                                + declared.getNodeType(),
                        List.of(configEntry + "#/refmap"));
                return;
            }
            loadRefMapFile(declared.asText(), configEntry);
        }

        /** 约定文件名里第一个真实存在的 refmap；都没有返回 {@code null}。 */
        private String firstExistingRefMap(String configEntry) {
            for (String candidate : RefMap.conventionalCandidates(configEntry)) {
                if (jar.has(candidate)) {
                    return candidate;
                }
            }
            return null;
        }

        /** 装载一份 refmap；写明了却不带要留痕，约定找到的不带就跳过。 */
        private void loadRefMapFile(String entry, String configEntry) {
            if (!jar.has(entry)) {
                // 主导者 2026-11-30 裁：声明了 refmap 而不带，上游 ReferenceMapper 缺表时退到 DEFAULT_MAPPER
                // 继续跑，我们硬拒比上游更严，是误杀而非「模组打包遗漏」。所以记能力缺口 + 继续转换，
                // 缺口行点名制品与条目；--strict 由入口按 unmappedDebts 拒绝（LoaderMain:342）。
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "mixinConfig.refmap-absent",
                        configEntry + "#/refmap",
                        "制品 " + jar.fileName() + " 的 Mixin 配置 " + configEntry
                                + " 声明了 refmap \"" + entry + "\"，制品里没有这个文件："
                                + "选择器会落到没有映射的名字上（我方能力缺口）"));
                return;
            }
            // 先取 SRG 投影表：它读不出来要归加载器缺陷，不能被下面这个「refmap 读不出来 = 制品缺陷」的
            // catch 接走——我们的映射表坏了，不是这个模组写错了任何一行。
            java.util.Optional<SrgMapping> srgMapping = SrgMapping.shared();
            try {
                activeRefMap = RefMap.parse(jar.requireEntry(entry), srgMapping, profile);
                // SRG 条目现在逐条走投影（{@link SrgMapping}）：投出来的变成官方名、由索引侧的投影接手，
                // 投不出来的才留在这里，而且逐条点名——「整张表我们都不认」与「这 3 条在表里查不到」是两种债。
                java.util.List<String> unprojected = activeRefMap.unprojectedSrg();
                if (!unprojected.isEmpty()) {
                    unsupportedMetadataKey(
                            "mixinConfig.refmap-srg (" + configEntry + ")",
                            configEntry + "#/refmap",
                            "refmap \"" + entry + "\"（整表都是 SRG=" + activeRefMap.mapsToSrgOnly() + "）有 "
                                    + unprojected.size()
                                    + " 条成员映射落在 SRG、且 SRG→官方名映射表里查不到：" + unprojected
                                    + "（映射表按 -Dunimute.srgMapping / UNIMUTE_SRG_MAPPING / libs/ / Forge 缓存取，"
                                    + "拿不到时这几条就是全部条目）");
                }
                java.util.List<String> unreadable = activeRefMap.unreadableValues();
                if (!unreadable.isEmpty()) {
                    unsupportedMetadataKey(
                            "mixinConfig.refmap-unreadable (" + configEntry + ")",
                            configEntry + "#/refmap",
                            "refmap \"" + entry + "\" 有 " + unreadable.size()
                                    + " 条条目的值形态我们读不懂：" + unreadable
                                    + "（这些键下的选择器会停在源码名上，是能力缺口不是制品缺陷；"
                                    + "读不懂的条目一条都不许静默丢，否则它们的症状会在下游长成「成员不存在」）");
                }
            } catch (java.io.IOException | RuntimeException unreadable) {
                refuseModDefect(
                        "MIXIN_CONFIG_INVALID",
                        "Mixin 配置 " + configEntry + " 的 refmap \"" + entry + "\" 无法解析（"
                                + unreadable.getClass().getSimpleName() + ": " + unreadable.getMessage() + "）",
                        List.of(configEntry + "#/refmap", entry));
            }
        }

        /**
         * 不解释的 {@code @Slice} 端点：按「我们怎么处置」分两档，判据在 {@link MixinSliceEndpoint}。
         *
         * <p>种类词合法、我们没实现（{@code @At("STORE")} 这类）：记一条缺口、<b>继续转换</b>，
         * 只把这条注入整条丢下；<b>绝不按全方法注入</b>——那会把注入范围从一段放大到整个方法。
         *
         * <p>种类词根本不是一个标识符：端点写法不成立，按 {@code MOD_DEFECT} 整件拒绝。
         * 拒绝码在契约里叫 {@code MIXIN_SLICE_MALFORMED}，由 L1 那笔改名落地；那笔把旧常量名
         * {@link dev.unimute.failure.Refusals#MIXIN_SLICE_UNSUPPORTED} 留成指向新值的别名，正是为这三处
         * 产出点编译不断。所以这里引用旧名：本笔的树印 {@code MIXIN_SLICE_UNSUPPORTED}，L1 那笔合入后
         * 同一个常量印 {@code MIXIN_SLICE_MALFORMED}。
         */
        private void recordUnrecognizedSlice(
                String className,
                String classEntry,
                MixinClassReader.Injection injection,
                String configEntry) {
            UmIr.Slice slice = injection.slice();
            String where = MixinSliceEndpoint.side(slice);
            String kind = MixinSliceEndpoint.kind(MixinSliceEndpoint.unrecognized(slice));
            String who = "混合类 " + className + " 的 @" + injection.strategy().name()
                    + "（" + injection.targetMember() + "）";
            if (!MixinSliceEndpoint.isKindToken(kind)) {
                refuseModDefect(
                        dev.unimute.failure.Refusals.MIXIN_SLICE_UNSUPPORTED,
                        who + " 声明了 " + where + " 的 @At(\"" + kind + "\")：这一段不是合法的注入点种类词，"
                                + "整段注入范围读不出边界，按模组缺陷拒绝",
                        List.of(configEntry, classEntry));
                return;
            }
            unmapped.add(new UmIr.UnmappedDeclaration(
                    "mixinSlice.at (" + kind + ") (" + configEntry + ")",
                    classEntry,
                    who + " 声明了 " + where + " 的 @At(\"" + kind + "\")：这个注入点种类我们不解释，"
                            + "这条注入整条不落地（不按全方法注入，那会把范围放大到整个方法），"
                            + "制品其余部分照常加载"));
        }

        private Optional<UmIr.MixinClass> readMixinClass(
                String configEntry, String packageName, String simpleName, String pointer, int requiredCount) {
            String className = packageName + "." + simpleName;
            String classEntry = className.replace('.', '/') + ".class";
            if (!jar.has(classEntry)) {
                refuseModDefect(
                        dev.unimute.failure.Refusals.MIXIN_CLASS_ABSENT,
                        "Mixin 类 " + className + " 在制品中不存在（" + classEntry + "）",
                        List.of(configEntry + "#" + pointer, classEntry));
                return Optional.empty();
            }
            MemberAnnotations.Enrichment enrichment =
                    MemberAnnotations.enrich(SOURCE_LOADER, className, classEntry, jar.requireEntry(classEntry));
            MixinClassReader.Declared declared = enrichment.declared();
            if (!declared.declaresMixinTargets()) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "mixin-class-without-target", classEntry, "@Mixin 未声明任何目标类，注入点不可判定"));
            }
            for (MixinClassReader.Unmapped item : declared.unmappable()) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        item.declaration(), classEntry + "#" + item.location(), item.reason()));
            }
            List<UmIr.InjectionTarget> targets = new ArrayList<>();
            for (String rawTarget : declared.targetClasses()) {
                // refmap 的类级映射必须贴到目标类名上：@Mixin 与配置里的 targets 写的常常是 yarn 名，
                // 宿主索引只有 intermediary 名，不贴就会报成「vanilla 类解析不到」——那是我们的转换没做，
                // 不是索引缺类。没命中映射时原样保留，由预检按缺口报。
                // 目标类的投影顺序只有一处（TargetClassMapping）：refmap 类级条目优先，装配层投影表接手，
                // 都换不出来保持原样——「我们换不出来」不是「目标不存在」，由预检按缺口报，绝不在这里自造债行。
                String targetClass = TargetClassMapping.toRuntime(activeRefMap, targetProjection, className, rawTarget);
                for (MixinClassReader.Injection injection : declared.injections()) {
                    Integer declaredRequire = injection.requireCount();
                    if (declaredRequire != null && declaredRequire != requiredCount) {
                        // 上游 @Inject(require = N) 是逐注解的计数要求，而 IR v1 每条注入没有独立槽位，
                        // 只有配置级 requiredCount：两者不一致时我们做不到「这条按 N、那条按 M」，
                        // 只能按配置值执行——差一处就是通过/失败之别，所以记我方债并点名，不静默少做。
                        unmapped.add(new UmIr.UnmappedDeclaration(
                                "mixinRequire.override (" + configEntry + ")",
                                classEntry,
                                "注入 " + injection.targetMember() + " 声明了 require = " + declaredRequire
                                        + "，配置的 injectors.defaultRequire = " + requiredCount
                                        + "：这一条的计数要求已随 InjectionTarget.requiredCount 带进 IR，"
                                        + "但注入引擎当前只按配置级计数执行，这条实际按配置值 "
                                        + requiredCount + " 落地（我方债；注入侧读该槽位后这条缺口退役）"));
                    }
                    if (injection.slice() != null && injection.slice().hasUnrecognized()) {
                        recordUnrecognizedSlice(className, classEntry, injection, configEntry);
                        // 走坏的端点已在 recordUnrecognizedSlice 里抛出（整件拒绝）；到这一行只有「记了缺口」：
                        // 这条注入整条不落地，其余声明继续转换。
                        continue;
                    }
                    // 归属限定形态 Lowner;member：成员声明在那个 owner 上，落点也应该是它。
                    java.util.Optional<MemberNamespace.QualifiedSelector> qualified =
                            MemberNamespace.parseQualified(injection.targetMember());
                    // 选择器自带的声明类与 @Mixin(targets=…) 是同一个问题：同一条投影顺序，不许两条路各写一遍。
                    String memberTarget = qualified
                            .map(target -> TargetClassMapping.toRuntime(
                                    activeRefMap, targetProjection, className, target.owner()))
                            .orElse(targetClass);
                    String member = qualified.map(MemberNamespace.QualifiedSelector::member).orElse(injection.targetMember());
                    RefMap.Resolved mapped =
                            activeRefMap.resolve(classEntry.substring(0, classEntry.length() - 6), member);
                    if (mapped != null) {
                        member = mapped.member();
                        if (mapped.wildcard()) {
                            // 前缀通配是 Mixin 的正常语义（"setupAnim*" 命中多个），我们没有多值入口：
                            // 记缺口、不猜具体成员，也不让下游把它说成"成员不存在"。
                            unmapped.add(new UmIr.UnmappedDeclaration(
                                    "mixinSelector.wildcard (" + configEntry + ")",
                                    classEntry,
                                    "选择器 \"" + injection.targetMember() + "\" 是 Mixin 的前缀通配（合法语法，键以 * 结尾），"
                                            + "前缀 \"" + mapped.prefix() + "\" 下每个同名方法都是落点，命中多个是正常语义；"
                                            + "我们缺的是「一条注入对应多个落点」的多值入口，不是目标不存在。"
                                            + "refmap 给出的代表落点: " + mapped.member()));
                            continue;
                        }
                    }
                    if (MemberNamespace.classify(member, List.of(packageName)) == MemberNamespace.SRG) {
                        // 这里才到的 SRG 名是 refmap 那一步没投影出来的（最常见的是字段条目：refmap 里不带声明类，
                        // 只能拿 @Mixin 的目标当 owner 再试一次）。投影成功就换成官方名继续承载，
                        // 失败才记账并跳过——「我们投影不了」与「成员不存在」是两种结论，不许合并。
                        String srgSelector = member;
                        java.util.Optional<String> projected =
                                SrgMapping.shared().flatMap(mapping -> mapping.projectMember(
                                        TargetClassMapping.beforeProjection(
                                                activeRefMap,
                                                className,
                                                qualified.map(MemberNamespace.QualifiedSelector::owner).orElse(rawTarget)),
                                        srgSelector));
                        if (projected.isEmpty()) {
                            unmapped.add(new UmIr.UnmappedDeclaration(
                                    "mixinSelector.srg (" + member + ") (" + configEntry + ")",
                                    classEntry,
                                    "选择器 \"" + member + "\" 落在 SRG 命名空间，而 SRG→官方名映射表里查不到它"
                                            + "（映射表按 -Dunimute.srgMapping / UNIMUTE_SRG_MAPPING / libs/ / "
                                            + "Forge 的 gradle 缓存取）：这是我们的投影缺口，不是该成员不存在"));
                            continue;
                        }
                        member = projected.get();
                    }
                    // refmap 给出过映射的成员不算「认不出的形态」：那张表本身就是「这个成员存在于目标类」的证据，
                    // 投影之后它已经是官方名，交给索引侧的官方名↔intermediary 投影，不再记我方债。
                    // 官方名（mojmap）不再记债：预检注册表实测能把 MC 类上的官方名解析到真实声明
                    // （探针：AbstractArrow#tick()V / Entity#getBoundingBox()… 27 条全部 Resolved），
                    // 照旧记账会把正常模组的落点判成我们的债。剩下的 UNKNOWN / MOD_OWN 形仍然记账。
                    MemberNamespace space = MemberNamespace.classify(member, List.of(packageName));
                    if (mapped == null
                            && space != MemberNamespace.MOJMAP
                            && MemberNamespace.unrecognizedShape(targetClass, member, packageName)) {
                        // 第三桶：MC 类 + 命名空间成员名 + refmap 无条目。我们认不出这个形态（我方债），
                        // 但它不是「成员不存在」——预检若拿它去查索引，查不到也证明不了不存在（索引缺接口/父类成员视图）。
                        // 反过来，intermediary 形（method_/field_）即使索引里查不到也**不在这里记账**：
                        // 那是「我们没索引到」，出处是索引，不该由转换期判定。
                        unmapped.add(new UmIr.UnmappedDeclaration(
                                "mixinSelector.named-without-refmap (" + member + ") (" + configEntry + ")",
                                classEntry,
                                "选择器 \"" + member + "\" 既不是 intermediary（method_/field_）也不是 SRG（m_/f_），"
                                        + "制品自带的 refmap 里也没有它的条目，形态判不出来（我方债）："
                                        + "不能据此断言 " + targetClass + " 上没有该成员"));
                    }
                    targets.add(new UmIr.InjectionTarget(
                            memberTarget,
                            member,
                            injection.strategy(),
                            new UmIr.Origin(SOURCE_LOADER, classEntry, injection.location()),
                            injection.slice(),
                            space.ir(),
                            declaredRequire));
                }
            }
            targets.sort(Comparator.comparing(UmIr.InjectionTarget::targetClass)
                    .thenComparing(UmIr.InjectionTarget::member)
                    .thenComparing(target -> target.strategy().name()));
            return Optional.of(new UmIr.MixinClass(
                    className,
                    classEntry,
                    declared.side() == UmIr.Side.BOTH ? UmIr.Side.BOTH : declared.side(),
                    List.copyOf(targets),
                    new UmIr.Origin(SOURCE_LOADER, classEntry, pointer),
                    enrichment.declared().optional(),
                    // @Shadow 的成员名同样写在源码命名空间里，Forge 制品的生产形态是 SRG（Jade 的五个
                    // @Shadow 是 `f_92940_F` … `f_92944_F`：SRG 名 + MCP 类型后缀）。不贴映射，合入阶段会拿
                    // SRG 原文去宿主索引里找，找不到就报 MERGE_SHADOW_MEMBER_ABSENT——看起来像「成员不存在」，
                    // 其实是我们没投影。三条来源依次贴：refmap 精确键 → SRG 表（剥类型后缀）→ 原样保留。
                    projectShadowMembers(
                            enrichment.shadowMembers(),
                            classEntry,
                            packageName,
                            declared.targetClasses().isEmpty() ? "" : declared.targetClasses().get(0)),
                    // @Final 与 @Shadow 是同一个成员上的两件事：影子清单换过名、优先级那一栏不换，
                    // effectivePriority(config, member) 就永远拿不到这条事实（它按成员键逐字比）。
                    projectShadowMembers(
                            enrichment.finalMembers(),
                            classEntry,
                            packageName,
                            declared.targetClasses().isEmpty() ? "" : declared.targetClasses().get(0)),
                    enrichment.declared().priority()));
        }

        /**
         * {@code @Shadow} 成员换名：refmap 精确键优先，其次 SRG 表（{@code f_92940_F} 这类带类型后缀的写法
         * 先剥后缀再查），都查不到就原样保留——查不到是「表里没有」，不是「成员不存在」，由下游按缺口报。
         *
         * <p>为什么必须在这里做而不是留给合入阶段：合入阶段拿到的只有成员名，没有 {@code @Mixin} 的目标类，
         * 而 SRG 表是按「声明类 + 成员」查的。漏了这一格，正常 Forge 制品的 {@code @Shadow} 会被判成
         * 「宿主里没有这个成员」。
         */
        private java.util.List<String> projectShadowMembers(
                java.util.List<String> shadows, String classEntry, String packageName, String targetClass) {
            String mixinInternal = classEntry.substring(0, classEntry.length() - ".class".length());
            java.util.TreeSet<String> projected = new java.util.TreeSet<>();
            for (String shadow : shadows) {
                String renamed = activeRefMap.renameMemberExact(mixinInternal, shadow).orElse(shadow);
                if (MemberNamespace.classify(renamed, java.util.List.of(packageName)) == MemberNamespace.SRG
                        && !targetClass.isBlank()) {
                    String srgSelector = renamed;
                    renamed = SrgMapping.shared()
                            .flatMap(mapping -> mapping.projectMember(targetClass, srgSelector))
                            .orElse(srgSelector);
                }
                projected.add(renamed);
            }
            return java.util.List.copyOf(projected);
        }

        /**
         * 依赖声明由 {@link ForgeModsToml} 负责：这里只做搬运与归属校验。
         *
         * <p>交给它的是按行对齐的投影（非依赖块的行被替换成空行），{@code #line N} 定位仍指向制品里的真实行号；
         * 被投影掉的行已经由 {@link ModsTomlScan} 逐条记录，不存在被悄悄丢弃的声明。
         */
        private void convertDependencies() {
            DependencyMappingResult mapped = new ForgeModsToml().parse(scan.dependencyView());
            for (DependencyMappingResult.Unmapped item : mapped.unmapped()) {
                String detail = item.declaration() + " @ " + item.pointer() + ": " + item.reason();
                if (item.kind() == FailureKind.MOD_DEFECT) {
                    refuseModDefect(DependencyMappingResult.CODE_METADATA_INVALID, detail, List.of(item.pointer()));
                }
                unmapped.add(item.toIrUnmapped());
            }
            for (DependencyMappingResult.Ignored item : mapped.ignored()) {
                ignored.add(new IgnoredDeclaration(item.declaration(), item.pointer(), item.reason()));
            }
            for (DependencyMappingResult.SideDeclaration side : mapped.sideDeclarations()) {
                dependencySides.put(side.owner() + "|" + side.pointer(), side.side());
                if ("BOTH".equals(side.side())) {
                    continue;
                }
                ignored.add(new IgnoredDeclaration(
                        "[[" + DEPENDENCIES_PREFIX + side.owner() + "]].side",
                        side.pointer(),
                        "side=\"" + side.side() + "\" 说的是「这条依赖在该侧才检查」（Forge 的 "
                                + "verifyDependencyVersions 按 IModInfo$DependencySide 过滤依赖检查），"
                                + "UMIR v1 的 dependency 没有 side 字段；本宿主是客户端与服务端同进程的整合宿主，"
                                + "两侧都装同一批模组，因此这条限定不改变加载判定，只作为模组侧别的旁证参与判定"));
            }
            dependencyMapping = mapped;
            Set<String> ownIds = scan.modTables().stream()
                    .map(table -> table.require("modId").value())
                    .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
            for (Map.Entry<String, Integer> owner : scan.dependencyOwners().entrySet()) {
                if (!ownIds.contains(owner.getKey())) {
                    ignored.add(new IgnoredDeclaration(
                            "[[" + DEPENDENCIES_PREFIX + owner.getKey() + "]]",
                            MODS_TOML + "#line " + owner.getValue(),
                            "该依赖块的表头声明方是 " + owner.getKey() + "，而本制品 [[mods]] 只声明了 " + ownIds
                                    + "（真实制品 xaerominimap 就这么写）；块内条目按声明原样承载为依赖条目"
                                    + "（多模组制品里由主模组承接），不对 " + owner.getKey() + " 是否存在做任何假设，"
                                    + "归属差异在此留痕"));
                }
            }
        }

        private UmIr.Mod assemble(
                UmIr.Identity identity,
                List<UmIr.Entrypoint> entrypoints,
                UmIr.Side side,
                List<UmIr.MixinConfig> attachedMixins,
                List<UmIr.Dependency> attachedDependencies,
                List<UmIr.UnmappedDeclaration> leftover) {
            List<UmIr.MixinConfig> sortedMixins = new ArrayList<>(attachedMixins);
            sortedMixins.sort(Comparator.comparing(UmIr.MixinConfig::configId));
            List<UmIr.Dependency> sortedDependencies = new ArrayList<>(attachedDependencies);
            sortedDependencies.sort(Comparator.comparing(UmIr.Dependency::modId)
                    .thenComparing(dependency -> dependency.kind().name()));
            List<UmIr.UnmappedDeclaration> sortedUnmapped = new ArrayList<>(leftover);
            sortedUnmapped.sort(Comparator.comparing(UmIr.UnmappedDeclaration::declaration)
                    .thenComparing(UmIr.UnmappedDeclaration::pointer));
            return new UmIr.Mod(
                    UmIr.VERSION,
                    SOURCE_LOADER,
                    side,
                    new UmIr.Artifact(
                            jar.fileName(), jar.sha256(), jar.sizeBytes(), BreaksDeclaration.irBreaks(sortedDependencies)),
                    identity,
                    entrypoints,
                    List.copyOf(sortedMixins),
                    List.copyOf(sortedDependencies),
                    List.copyOf(sortedUnmapped));
        }

        /** 未承载的元数据键：进缺口台账（我方债），不挤压 {@code unmappedDeclarations}。 */
        private void unsupportedMetadataKey(String declaration, String pointer, String detail) {
            metadataKeys.add(declaration);
            unmapped.add(new UmIr.UnmappedDeclaration(declaration, pointer, detail));
        }

        private void refuseModDefect(String code, String detail, List<String> locations) {
            LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                    code,
                    jar.fileName(),
                    "CLS-006",
                    detail,
                    new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, locations)));
            throw new ForgeRefusalSignal(refusal, Optional.empty());
        }

        /**
         * 我方缺陷：我们的编号表缺了一代，制品给的是真证据（和 {@link #refuseModDefect} 同一套闸门），
         * 但缺的东西在我们这边。<b>没有可指向制品的证据</b>，所以归因走 {@code LoaderInternal}——
         * 拿 {@code SingleModArtifact} 报它会把我们的表缺口算成模组写了坏版本。
         */
        private void refuseLoaderDefect(String code, String detail, List<String> locations) {
            LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                    code,
                    "depend/LoaderVersionLine",
                    "CLS-028",
                    detail + "（证据位置：" + locations + "）",
                    new Attribution.LoaderInternal(
                            "depend/LoaderVersionLine",
                            "加载器编号表之外的更新编号线必须拒绝，不许放行到运行期再看",
                            true)));
            throw new ForgeRefusalSignal(refusal, Optional.empty());
        }

        private void refuseCapabilityGap(String code, String detail, List<String> locations) {
            LoadRefusal refusal = Refusals.capabilityGap(
                    "forge-converter",
                    "同族制品形态之间不得因为我们的表达能力不足被判成缺陷",
                    "CLS-006",
                    code,
                    jar.fileName(),
                    detail + "（证据位置：" + locations + "）");
            throw new ForgeRefusalSignal(refusal, Optional.empty());
        }

        private Map<String, JsonNode> asMap(JsonNode node) {
            Map<String, JsonNode> map = new TreeMap<>();
            node.properties().forEach(entry -> map.put(entry.getKey(), entry.getValue()));
            return map;
        }
    }

}
