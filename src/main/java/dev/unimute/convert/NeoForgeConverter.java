package dev.unimute.convert;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.convert.member.MemberAnnotations;
import dev.unimute.depend.DependencyMappingResult;
import dev.unimute.depend.NeoForgeModsToml;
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
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * NeoForge → UMIR v1 转换器（骨架，只覆盖 {@code META-INF/neoforge.mods.toml} 声明的最小能力集）。
 *
 * <p>能力边界是白名单式的：{@code [[mods]]} 的 modId/version 与展示性键、{@code [[mixins]]} 的 config、
 * {@code [[dependencies.<modid>]]} 子集（由 {@link NeoForgeModsToml} 负责）之外的一切——其它表块、
 * 其它键、非 {@code javafml} 的加载器——都记入 {@code unmappedDeclarations} 并导致拒绝加载。
 *
 * <h2>入口点：{@code @Mod} 类的构造器即 INIT 插槽（契约未定义的映射，此处显式定义）</h2>
 *
 * <p>NeoForge 没有 Fabric 那种 {@code entrypoints} 声明：FML 在模组构造阶段（mod construction）通过反射实例化
 * 每个模组类，类的构造器就是模组拿到的第一段代码，也是注册 {@code DeferredRegister} 之类内容的唯一时机。
 * 因此本转换器把「恰好一个带 {@code Lnet/neoforged/fml/common/Mod;} 注解的类」映射成
 * {@link UmIr.Slot#INIT} 上的 {@code <init>}，方法名取 JVM 语义本身（对象构造），描述符取<b>字节码里实测的那个</b>。
 *
 * <p>第四轮的真实制品修订了这里的一条旧约定（第三轮要求 {@code <init>::()V}）：真实 NeoForge 模组的
 * {@code @Mod} 类几乎总是带参数构造器——FML 会注入 {@code IEventBus}、{@code ModContainer}、{@code Dist} 等。
 * 实测三个制品：{@code AppleSkin <init>(IEventBus;ModContainer)V}、{@code Jade <init>(IEventBus)V}、
 * {@code JEI <init>(IEventBus;Dist)V}。把描述符写成 {@code ()V} 等于<b>编一个不存在的约定</b>、再把真实制品
 * 全部拒之门外；记录真实描述符则保证 IR 里的入口点与制品字节码逐字符一致，宿主能否调用由宿主侧能力决定。
 *
 * <p>这条映射在下列情形会失效，届时一律拒绝而不是当作可加载：
 *
 * <ul>
 *   <li>{@code @Mod} 类的 public 构造器不是恰好一个：零个或多于一个都无法在不猜测的前提下确定宿主该调用哪一个
 *       （detail 会写出实测到的全部构造器）；</li>
 *   <li>没有任何 {@code @Mod} 类，或存在多个：无法在不猜测的前提下选出唯一入口点；</li>
 *   <li>{@code @Mod} 注解的取值与本制品 {@code [[mods]]} 的 modId 不一致：两种身份声明互相矛盾。</li>
 * </ul>
 *
 * <p>宿主侧缺口（本轮只记录，不实现）：带参数构造器的实参由 FML 注入，需要 {@code IEventBus} /
 * {@code ModContainer} / {@code Dist} 的等价物；在宿主提供这些对象之前，带参数构造器的入口点<b>不可执行</b>。
 * 详见 {@code docs/neo-forge-capabilities.md}。
 *
 * <p>另有一条同类的边界：{@code META-INF/} 下的条目（{@code module-info.class} 与多版本目录）不参与入口点扫描，
 * 因为多版本条目是同一个类的变体，计入会与主条目重复计数。
 *
 * <p>顶层 {@code modLoader} 必须是 {@code javafml}；{@code loaderVersion}、{@code license}、
 * {@code issueTrackerURL}、{@code logoFile}、{@code logoBlur} 属于平台级元数据（展示性，不来自模组行为），
 * UMIR v1 没有等价字段，本宿主也不按它们做准入，因此既不映射也不产生未映射声明。
 *
 * <p>{@code [[mods]]} 的 {@code version} 允许写成 NeoForge 的 {@code ${file.jarVersion}}：它的取值来自制品
 * {@code META-INF/MANIFEST.MF} 主节的 {@code Implementation-Version}。解析不到就拒绝，绝不把占位符当版本号放行。
 */
public final class NeoForgeConverter {

    public static final String SOURCE_LOADER = NeoForgeModsToml.SOURCE_LOADER;
    public static final String METADATA_SPEC = "neoforge.mods.toml ([[mods]] + [[mixins]] + [[dependencies.<modid>]])";

    private static final String MODS_TOML = NeoForgeModsToml.PATH;
    private static final String MIXIN_SPEC = "Mixin 配置规范 (v1 支持子集)";
    private static final String MOD_ANNOTATION = "Lnet/neoforged/fml/common/Mod;";
    private static final String MOD_ANNOTATION_NAME = "net.neoforged.fml.common.Mod";
    private static final String DEFAULT_LOADER = "javafml";
    private static final String INIT_METHOD = "<init>";

    /** {@code @Mod.dist} 的两个单侧取值；缺省与 {@code BOTH} 都表示两侧。 */
    private static final String CLIENT_DIST = "CLIENT";
    private static final String SERVER_DIST = "DEDICATED_SERVER";

    private static final Pattern MOD_ID = Pattern.compile("^[a-z0-9_-]{2,64}$");

    /** FML 从制品 MANIFEST 的 {@code Implementation-Version} 取值的版本占位符。 */
    private static final String JAR_VERSION_PLACEHOLDER = "${file.jarVersion}";

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{[^}]*}");

    private static final String MANIFEST_ENTRY = "META-INF/MANIFEST.MF";
    private static final String IMPLEMENTATION_VERSION = "Implementation-Version";

    /**
     * 平台级元数据：不来自模组行为，UMIR v1 没有等价字段。
     *
     * <p>{@code displayName}/{@code description}/{@code authors}/{@code credits}/{@code displayURL} 在顶层是
     * NeoForge 允许的“所有 [[mods]] 的展示性默认值”，只有展示效果；{@code loaderVersion}/{@code license}/
     * {@code issueTrackerURL}/{@code logoFile}/{@code logoBlur} 同理。逐条理由见
     * {@code docs/neo-forge-capabilities.md}。
     */
    private static final Set<String> TOP_LEVEL_PLATFORM_KEYS = Set.of(
            "loaderVersion",
            "license",
            "issueTrackerURL",
            "logoFile",
            "logoBlur",
            "displayName",
            "description",
            "authors",
            "credits",
            "displayURL");

    /** {@code [[mods]]} 里被映射或被认定为展示性的键。 */
    private static final Set<String> MODS_KEYS = Set.of(
            "modId",
            "version",
            "displayName",
            "description",
            "authors",
            "credits",
            "logoFile",
            "displayURL",
            "issueTrackerURL",
            "license",
            "displayTest");

    private static final Set<String> MIXINS_KEYS = Set.of("config");

    /** {@code [[...]]} 之外可映射的 Mixin 配置键；其中 {@code client} / {@code server} 是额外的 Mixin 类清单。 */
    private static final Set<String> MIXIN_CONFIG_SUPPORTED_KEYS =
            Set.of("package", "mixins", "client", "server", "required", "injectors", "refmap",
                    "priority", "mixinPriority", "setSourceFile", "minVersion", "compatibilityLevel", "plugin");

    /** Mixin 类清单键：三者都是“包内类简单名”的数组，单侧可见性落到 {@link UmIr.MixinClass#side()}。 */
    private static final List<String> MIXIN_CLASS_LISTS = List.of("mixins", "client", "server");

    /**
     * 对 UMIR v1 语义无影响的 Mixin 配置元数据键（白名单，逐条理由见 {@code docs/neo-forge-capabilities.md}）：
     * {@code compatibilityLevel}（Mixin 字节码目标级别）、{@code minVersion}（Mixin 运行时版本下限）、
     * {@code verbose}（只控制 Mixin 自己的调试输出）、
     * {@code verbose}（只控制 Mixin 自己的调试输出）都不改变注入目标集合。
     */
    private static final Set<String> MIXIN_CONFIG_IGNORED_KEYS =
            Set.of("verbose", "setSourceFile");
    private static final Map<String, Set<String>> REQUIRED_KEYS =
            Map.of("mods", Set.of("modId", "version"), "mixins", Set.of("config"));

    private static final Map<String, String> REQUIRED_REASONS = Map.of(
            "modId", "模组标识是 IR 身份的一半，缺失即无法确定我们加载的是谁",
            "version", "模组版本是 IR 身份的另一半，缺失即无法审计加载了哪个版本",
            "config", "没有 config 就不知道这块 [[mixins]] 指向哪份 Mixin 配置");

    private static final String DEPENDENCIES_PREFIX = "dependencies.";

    /** 转换结果。拒绝时若已产出部分 IR，会随结果返回以便审计（与 {@link FabricConverter} 同形）。 */
    public sealed interface Outcome {
        /**
         * 转换成功。
         *
         * @param ir     中间表示
         * @param gaps   能力缺口台账（债，不是通过）
         * @param source {@code FRESH} 表示这次真的转换了，{@code CACHE} 表示复用缓存；
         *               报表据此区分「这次真转了」和「这次捡了旧的」
         */
        /**
         * 转换成功：IR + 缺口台账 + 观察项。
         *
         * <p>缺口与观察不进 {@code ir.unmappedDeclarations()}（schema 里该字段 {@code maxItems: 0}，
         * 装配层见到非空就整件拒绝）：缺口是债，判决 REFUSED 但默认继续加载；观察是制品没声明。
         */
        record Converted(
                UmIr.Mod ir,
                List<dev.unimute.failure.CapabilityGap> gaps,
                List<UmIr.UnmappedDeclaration> observations,
                String source,
                GapLedger.DeclarationSurface surface) implements Outcome {

            public Converted {
                source = source == null || source.isBlank() ? "FRESH" : source;
                observations = List.copyOf(observations == null ? List.of() : observations);
            }

            public Converted(UmIr.Mod ir, List<dev.unimute.failure.CapabilityGap> gaps) {
                this(ir, gaps, List.of(), "FRESH", GapLedger.DeclarationSurface.unavailable("便捷构造没有带原件清单计数"));
            }

            public Converted(UmIr.Mod ir, List<dev.unimute.failure.CapabilityGap> gaps, String source) {
                this(ir, gaps, List.of(), source, GapLedger.DeclarationSurface.unavailable("便捷构造没有带原件清单计数"));
            }

            /** 逐段对账：原件条数 vs 承载 + 缺口 + 留痕，差一条就抛（判据见 {@link GapLedger#reconcile}）。 */
            public GapLedger.Reconciliation reconciliation() {
                return GapLedger.reconcile(ir, gaps, surface);
            }

            /** 被忽略的 Mixin 配置键（{@code <配置>#<键>}），供 PASS 行逐条列出。 */
            public List<String> ignoredConfigKeys() {
                return GapLedger.ignoredConfigKeys(ir);
            }
        }

        record Refused(LoadRefusal refusal, Optional<UmIr.Mod> auditIr) implements Outcome {}
    }

    private final MappingProfile profile;

    /** 目标类名的命名空间归位（refmap 之后的第二条来源）；判据只在 TargetProjection 一处。 */
    private final TargetProjection targetProjection;

    /** 用 1.20.1 的真实档案：命名空间与 refmap 表名都由它给，转换器不自己决定「哪个版本」。 */
    public NeoForgeConverter() {
        this(MappingProfile.minecraft1201());
    }

    public NeoForgeConverter(MappingProfile profile) {
        this(profile, TargetProjection.shared(profile));
    }

    /** 装配层传表的入口：与属性来源共用同一份判据，本层只把表往下传。 */
    public NeoForgeConverter(MappingProfile profile, TargetProjection targetProjection) {
        this.profile = java.util.Objects.requireNonNull(profile, "profile");
        this.targetProjection = java.util.Objects.requireNonNull(targetProjection, "targetProjection");
    }

    public Outcome convert(Path jarPath) throws IOException {
        return convert(SourceJar.open(jarPath));
    }

    public Outcome convert(SourceJar jar) {
        if (!jar.has(MODS_TOML)) {
            LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                    Refusals.NOT_A_NEOFORGE_MOD_ARTIFACT,
                    jar.fileName(),
                    "CLS-006",
                    "制品缺少 " + MODS_TOML + "：没有可判定的 NeoForge 模组元数据",
                    new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, List.of(MODS_TOML))));
            return new Outcome.Refused(refusal, Optional.empty());
        }
        try {
            return new Session(jar, profile).run();
        } catch (ModDefectSignal signal) {
            return refuseOutcome(signal.refusal());
        }
    }

    /**
     * 一个制品可以装多个模组：{@code META-INF/jarjar/}（NeoForge / Forge 的 jar-in-jar）里的嵌套 jar 也可能各带
     * 一份 {@code neoforge.mods.toml}。只读外层会把它们读成「没有元数据」，与 Fabric 侧的
     * {@link FabricConverter#convertAll(SourceJar)} 同形。
     *
     * <p>没有元数据的嵌套 jar 是随包依赖（普通库），不是模组；外层与全部嵌套都没有元数据时才以
     * {@code NOT_A_NEOFORGE_MOD_ARTIFACT} 拒绝，理由里写明检查过几个容器。
     */
    public List<Outcome> convertAll(SourceJar jar) {
        List<Outcome> outcomes = new ArrayList<>();
        if (jar.has(MODS_TOML)) {
            outcomes.add(convert(jar));
        }
        List<String> nested = jar.nestedJars();
        for (String nestedPath : nested) {
            SourceJar view = jar.sub(nestedPath).orElseThrow(() -> new IllegalStateException(
                    "嵌套 jar " + nestedPath + " 已被枚举却取不到视图：" + jar.fileName()));
            if (view.has(MODS_TOML)) {
                outcomes.add(convert(view));
            }
        }
        if (!outcomes.isEmpty()) {
            return List.copyOf(outcomes);
        }
        LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                Refusals.NOT_A_NEOFORGE_MOD_ARTIFACT,
                jar.fileName(),
                "CLS-006",
                "外层与 " + nested.size() + " 个嵌套 jar 都没有 " + MODS_TOML + "：没有可判定的 NeoForge 模组元数据",
                new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, List.of(MODS_TOML))));
        return List.of(new Outcome.Refused(refusal, Optional.empty()));
    }

    private Outcome.Refused refuseOutcome(LoadRefusal refusal) {
        return new Outcome.Refused(refusal, Optional.empty());
    }

    /**
     * 一次转换的累积状态。所有列表最后统一按 UMIR 排序键排序，输出与遍历顺序无关（CLS-008）。
     */
    private final class Session {

        private final SourceJar jar;
        private final Scan scan;
        private final List<UmIr.MixinConfig> mixins = new ArrayList<>();
        private final List<UmIr.Dependency> dependencies = new ArrayList<>();
        /** 依赖映射结果：对账要读它的 {@code declaredPoints}（读原件时数出来的块数）。 */
        private DependencyMappingResult dependencyMapping =
                new DependencyMappingResult("neoforge-converter", METADATA_SPEC, List.of(), List.of());
        private final List<UmIr.UnmappedDeclaration> unmapped = new ArrayList<>();
        /**
         * 逐段「原件里写了多少条」——对账的分母。只在读原件的那一处数（{@code [[mods]]} 表、{@code [[mixins]]}
         * 与 manifest 里声明的配置），不从产出的 IR 反推。
         */
        private final java.util.Map<GapLedger.Segment, Integer> declaredCounts =
                new java.util.EnumMap<>(GapLedger.Segment.class);
        /** 我们没映射的元数据键的声明名；键走缺口台账，不走 CLS-006 硬拒（见 {@link GapLedger#split(List, Set)}）。 */
        private final Set<String> metadataKeys = new java.util.LinkedHashSet<>();

        private final String toml;

        Session(SourceJar jar, MappingProfile profile) {
            this.jar = jar;
            this.toml = new String(jar.requireEntry(MODS_TOML), StandardCharsets.UTF_8);
            this.scan = Scan.of(toml);
        }

        Outcome run() {
            if (scan.modTables().isEmpty()) {
                refuseModDefect(
                        "NEOFORGE_MOD_METADATA_MISSING_FIELD",
                        MODS_TOML + " 缺少 [[mods]] 表：NeoForge 用 [[mods]] 声明 modId 与 version，"
                                + "没有它就无法确定模组身份",
                        List.of(MODS_TOML + "#[[mods]]"),
                        METADATA_SPEC);
            }
            if (scan.modTables().size() > 1) {
                refuseModDefect(
                        "NEOFORGE_MOD_METADATA_INVALID",
                        "存在 " + scan.modTables().size() + " 个 [[mods]] 表（起始行 "
                                + scan.modTables().stream().map(ParsedTable::startLine).toList()
                                + "）：v1 只表达单模组制品，无法在不猜测的前提下把它们归属到一个模组",
                        scan.modTables().stream()
                                .map(table -> MODS_TOML + "#line " + table.startLine())
                                .toList(),
                        METADATA_SPEC);
            }
            refuseOnIssues();
            UmIr.Identity identity = identityOf(scan.modTables().get(0));
            EntrypointRead entrypoint = readEntrypoint(identity);
            // 版本闸门必须早于任何内容转换，见 DescriptorVersion 的类注释。
            enforceTargetVersion();
            convertMixins();
            convertDependencies();

            unmapped.addAll(scan.unmapped());
            metadataKeys.addAll(scan.metadataKeys());
            unmapped.sort(Comparator.comparing(UmIr.UnmappedDeclaration::declaration)
                    .thenComparing(UmIr.UnmappedDeclaration::pointer));
            GapLedger.Split split = GapLedger.split(unmapped, metadataKeys);
            if (!split.blocked().isEmpty()) {
                // 审核 IR 只装「导致这次拒绝的声明」（blocked），不装观察项：观测不是制品声明。
                UmIr.Mod audit = assemble(identity, entrypoint.entrypoint(), entrypoint.side(), split.blocked());
                LoadRefusal refusal = Refusals.capabilityGap(
                        "neoforge-converter",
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
                return new Outcome.Refused(refusal, Optional.of(audit));
            }
            return new Outcome.Converted(
                    assemble(identity, entrypoint.entrypoint(), entrypoint.side(), List.of()),
                    split.gaps(),
                    split.notes(),
                    "FRESH",
                    surface());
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
         * 加载器版本证据：顶层 {@code loaderVersion} 在前，加载器依赖行（{@code modId = "neoforge"}）在后。
         *
         * <p>顶层那个常写成 {@code "[1,)"}——恒真，反推不出 MC 版本线；编码了版本线的是依赖行，
         * 例如 {@code versionRange = "[21.0.110-beta,)"} 就是 1.21 线。两条都读、按可信度取第一条能反推出的。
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
                    minecraftRange(), "neoforge", loaderVersionEvidence("neoforge"), MODS_TOML);
            if (verdict instanceof TargetVersion.Mismatch mismatch) {
                refuseModDefect(
                        dev.unimute.failure.Refusals.TARGET_VERSION_MISMATCH,
                        "目标版本闸门拒绝： " + mismatch.detail(),
                        List.of(MODS_TOML + "#loaderVersion"),
                        METADATA_SPEC);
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
                        List.of(MODS_TOML + "#minecraftVersion"),
                        METADATA_SPEC);
            }
            if (verdict instanceof TargetVersion.Undeclared undeclared) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "mc-version-undeclared",
                        MODS_TOML + "#minecraftVersion",
                        undeclared.detail()));
            }
        }

        private void refuseOnIssues() {
            List<Issue> issues = scan.issues();
            if (issues.isEmpty()) {
                return;
            }
            Issue first = issues.get(0);
            refuseModDefect(first.code(), first.detail(), first.locations(), METADATA_SPEC);
        }

        private UmIr.Identity identityOf(ParsedTable table) {
            Field modId = table.require("modId");
            Field version = table.require("version");
            if (!MOD_ID.matcher(modId.value()).matches()) {
                refuseModDefect(
                        "NEOFORGE_MOD_METADATA_INVALID",
                        "[[mods]] 的 modId=\"" + modId.value() + "\" 不满足 UMIR 的模组标识规则 ^[a-z0-9_-]{2,64}$"
                                + "（NeoForge 的资源位置同样只允许小写字母、数字、下划线与连字符）",
                        List.of(MODS_TOML + "#line " + modId.lineNumber()),
                        METADATA_SPEC);
            }
            String displayName =
                    Optional.ofNullable(table.fields().get("displayName")).map(Field::value).orElse(null);
            // authors 是 [[mods]] 段的自由文本：整串一个元素，不按逗号拆（拆开会把「Smith, John」改名）。
            String declaredAuthors = java.util.Optional.ofNullable(table.fields().get("authors"))
                    .map(Field::value)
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
         * <p>NeoForge 允许 {@code version="${file.jarVersion}"}：FML 用制品 MANIFEST 主节的
         * {@code Implementation-Version} 代入。我们做同一件事，并把两种失败分别报出：没有可代入的属性
         * （{@code ..._PLACEHOLDER_UNRESOLVED}）与占位符本身不在平台定义内（{@code ..._PLACEHOLDER_UNSUPPORTED}）。
         * 绝不把带 {@code ${...}} 的文本当版本号放行——那会让 IR 声称一个制品里并不存在的版本。
         */
        private String resolveVersion(Field version) {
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
                        "NEOFORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED",
                        "[[mods]] 的 version=\"" + declared + "\" 含占位符 " + unsupported + "；NeoForge 只定义 "
                                + JAR_VERSION_PLACEHOLDER + "（取 " + MANIFEST_ENTRY + " 的 " + IMPLEMENTATION_VERSION
                                + "），其余占位符没有可判定的取值来源，拒绝把未解析的文本当版本号放行",
                        List.of(MODS_TOML + "#line " + version.lineNumber()),
                        METADATA_SPEC);
            }
            return declared.replace(JAR_VERSION_PLACEHOLDER, jarImplementationVersion(declared, version.lineNumber()));
        }

        private String jarImplementationVersion(String declared, int lineNumber) {
            if (!jar.has(MANIFEST_ENTRY)) {
                refuseModDefect(
                        "NEOFORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED",
                        "[[mods]] 的 version=\"" + declared + "\" 依赖 " + JAR_VERSION_PLACEHOLDER + "，但制品里没有 "
                                + MANIFEST_ENTRY + "：没有 " + IMPLEMENTATION_VERSION + " 可代入，拒绝把占位符当版本号",
                        List.of(MODS_TOML + "#line " + lineNumber, MANIFEST_ENTRY + " (缺失)"),
                        METADATA_SPEC);
            }
            List<String> attributes = manifestMainSection();
            List<String> values = new ArrayList<>();
            for (String attribute : attributes) {
                int colon = attribute.indexOf(':');
                if (colon > 0 && IMPLEMENTATION_VERSION.equalsIgnoreCase(attribute.substring(0, colon).strip())) {
                    values.add(attribute.substring(colon + 1).strip());
                }
            }
            if (values.isEmpty() || values.get(0).isEmpty()) {
                refuseModDefect(
                        "NEOFORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED",
                        "[[mods]] 的 version=\"" + declared + "\" 依赖 " + JAR_VERSION_PLACEHOLDER + "，" + MANIFEST_ENTRY
                                + " 存在但主节没有可用的 " + IMPLEMENTATION_VERSION + "（实测主节属性："
                                + (attributes.isEmpty() ? "无" : attributes)
                                + "），拒绝把占位符当版本号",
                        List.of(MANIFEST_ENTRY, MODS_TOML + "#line " + lineNumber),
                        METADATA_SPEC);
            }
            return values.get(0);
        }

        /**
         * 读取 MANIFEST 主节属性行（JAR 规范：主节以空行结束，续行以单个空格开头；编码 ISO-8859-1）。
         * 只做“名字: 值”的形式读取，不改写任何取值。
         */
        private List<String> manifestMainSection() {
            String text = new String(jar.requireEntry(MANIFEST_ENTRY), StandardCharsets.ISO_8859_1);
            List<String> attributes = new ArrayList<>();
            for (String line : text.split("\\r\\n|\\n|\\r", -1)) {
                if (line.isEmpty() && !attributes.isEmpty()) {
                    break;
                }
                if (line.startsWith(" ") && !attributes.isEmpty()) {
                    int last = attributes.size() - 1;
                    attributes.set(last, attributes.get(last) + line.substring(1));
                    continue;
                }
                if (!line.isEmpty()) {
                    attributes.add(line);
                }
            }
            return attributes;
        }

        /**
         * 扫描制品内全部主条目（跳过 {@code META-INF/}），找出唯一带 {@code @Mod} 的类，
         * 并把它的唯一 public 构造器映射成 {@link UmIr.Slot#INIT} 上的 {@code <init>}，
         * 描述符取字节码里实测的那个。
         */
        private EntrypointRead readEntrypoint(UmIr.Identity identity) {
            List<ModClass> annotated = new ArrayList<>();
            int scanned = 0;
            for (String entry : jar.entryNames()) {
                if (!entry.endsWith(".class") || entry.startsWith("META-INF/")) {
                    continue;
                }
                scanned++;
                ModClass candidate = ModClass.read(entry, jar.requireEntry(entry));
                if (candidate.annotated()) {
                    annotated.add(candidate);
                }
            }
            if (annotated.isEmpty()) {
                refuseModDefect(
                        dev.unimute.failure.CapabilityGapCodes.Code.NEOFORGE_ENTRYPOINT_ABSENT.code(),
                        "扫描了 " + scanned + " 个类条目（共 " + jar.entryNames().size()
                                + " 个条目；META-INF/ 下的模块描述符与多版本目录不参与扫描）都没有找到带 @"
                                + MOD_ANNOTATION_NAME + " 的类；NeoForge 的模组入口就是这个注解的类，缺失时没有可加载的入口点",
                        List.of(MODS_TOML),
                        METADATA_SPEC);
            }
            // NeoForge 允许同一个 modId 声明多个 @Mod 类并按 dist 分工：不带 dist（或 dist=BOTH）的类在两侧都存在，
            // 带 dist=CLIENT / DEDICATED_SERVER 的类只在单侧存在。优先取双侧声明的那个；
            // 只有单侧声明时按单侧处理（不因“多出来一个类”而判歧义），并把它的 dist 作为模组侧别写进 IR。
            List<ModClass> bothSides = annotated.stream().filter(ModClass::bothSides).toList();
            List<ModClass> candidates = bothSides.isEmpty() ? annotated : bothSides;
            if (candidates.size() > 1) {
                refuseModDefect(
                        "NEOFORGE_ENTRYPOINT_AMBIGUOUS",
                        "找到 " + candidates.size() + " 个双侧声明的 @" + MOD_ANNOTATION_NAME + " 类（"
                                + candidates.stream().map(ModClass::describe).toList()
                                + "）：多模组 jar 与多重入口在 v1 里没有表达，无法在不猜测的前提下选出唯一入口点",
                        candidates.stream().map(ModClass::entry).toList(),
                        METADATA_SPEC);
            }
            ModClass only = candidates.get(0);
            String declaredId = only.annotationValue();
            if (declaredId != null && !declaredId.isBlank() && !declaredId.equals(identity.id())) {
                refuseModDefect(
                        "NEOFORGE_ENTRYPOINT_MOD_ID_MISMATCH",
                        "@Mod(\"" + declaredId + "\") 声明的模组标识与 [[mods]] 的 modId=\""
                                + identity.id() + "\" 不一致：两份身份声明互相矛盾，无法判定哪一个是该模组的真实标识",
                        List.of(only.entry() + "#@Mod", MODS_TOML + "#[[mods]]"),
                        METADATA_SPEC);
            }
            if (only.publicConstructors().size() != 1) {
                refuseModDefect(
                        "NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE",
                        "@Mod 类 " + only.className() + " 有 " + only.publicConstructors().size()
                                + " 个 public 构造器（实测全部构造器："
                                + (only.constructors().isEmpty()
                                        ? "无"
                                        : only.constructors().stream().map(ConstructorFact::render).toList())
                                + "）；宿主 INIT 阶段要实例化该类，入口点必须唯一可判定，"
                                + "零个或多个 public 构造器都无法在不猜测的前提下确定该调用哪一个",
                        List.of(only.entry()),
                        METADATA_SPEC);
            }
            UmIr.Entrypoint entrypoint = new UmIr.Entrypoint(
                    UmIr.Slot.INIT,
                    only.className(),
                    INIT_METHOD,
                    only.publicConstructors().get(0).descriptor(),
                    MOD_ANNOTATION_NAME,
                    only.entry(),
                    new UmIr.Origin(SOURCE_LOADER, jar.qualify(only.entry()), "#@Mod"));
            return new EntrypointRead(entrypoint, sideOf(only));
        }

        /**
         * {@code @Mod.dist} 是 NeoForge 自己的侧别声明：{@code CLIENT} / {@code DEDICATED_SERVER} 单侧可见，
         * {@code BOTH} 或不声明则两侧都存在。这是 v1 唯一可判定来源的侧别证据——{@code mods.toml} 里
         * 没有侧别字段（Forge 的 {@code clientSideOnly} 不在 NeoForge 的元数据规范内）。
         */
        private UmIr.Side sideOf(ModClass modClass) {
            boolean client = modClass.distSides().contains(CLIENT_DIST);
            boolean server = modClass.distSides().contains(SERVER_DIST);
            if (client && server) {
                return UmIr.Side.BOTH;
            }
            if (client) {
                return UmIr.Side.CLIENT;
            }
            if (server) {
                return UmIr.Side.SERVER;
            }
            return UmIr.Side.BOTH;
        }

        /**
         * 收集 Mixin 配置声明：{@code mods.toml} 的 {@code [[mixins]]} 表与 {@code META-INF/MANIFEST.MF} 的
         * {@code MixinConfigs:} 头**合并去重**。
         *
         * <p>两条路径在生态里同时存在，且 manifest 才是 Forge / NeoForge 的主流写法；只读 toml 会让 manifest
         * 声明的整批注入静默消失、制品却报「干净」。同一条配置在两处都出现只算一条（两处声明同一份配置不是矛盾），
         * 但同一条 toml 表里重复声明同 config 仍是矛盾，照旧拒绝。
         */
        /**
         * 对账的分母：读原件时数出来的逐段条数。
         *
         * <p>口径（每段为什么能对、或者为什么不能）：
         * <ul>
         *   <li>{@code entrypoints}：一个 {@code [[mods]]} 表 ⇔ 一个 {@code @Mod} 入口点。多一个/少一个都在
         *       {@code readEntrypoint} 里整件拒绝，所以段等式只有「1 对 1」这一种成立形态。</li>
         *   <li>{@code mixins}：{@code [[mixins]]} 与 manifest 里声明了几条配置（按不同路径数，重复声明直接拒绝），
         *       每一条要么产出一份 {@code MixinConfig}，要么整件拒绝。</li>
         *   <li>{@code dependencies}：{@code [[dependencies.<modid>]]} 的<b>块数</b>。一个块在原文里就是一个
         *       依赖点，映射成一条依赖或一条未映射；{@code side}/{@code ordering} 是同一个块的子字段留痕，
         *       不是独立的声明点，因此既不进分母也不进分子。</li>
         * </ul>
         */
        private GapLedger.DeclarationSurface surface() {
            declaredCounts.putIfAbsent(GapLedger.Segment.ENTRYPOINTS, scan.modTables().size());
            declaredCounts.putIfAbsent(
                    GapLedger.Segment.DEPENDENCIES, dependencyMapping.declaredPoints());
            return new GapLedger.DeclarationSurface(
                    java.util.Map.copyOf(declaredCounts), java.util.Map.of(), java.util.Map.of(), java.util.Map.of());
        }

        private void convertMixins() {
            Map<String, String> declared = new java.util.LinkedHashMap<>();
            for (ParsedTable table : scan.mixinTables()) {
                Field config = table.require("config");
                String pointer = MODS_TOML + "#line " + config.lineNumber();
                if (declared.putIfAbsent(config.value(), pointer) != null) {
                    refuseModDefect(
                            "NEOFORGE_MOD_METADATA_INVALID",
                            "[[mixins]] 重复声明 config=\"" + config.value() + "\"（第 " + config.lineNumber()
                                    + " 行）：同一份 Mixin 配置被声明两次，无法判定哪一次生效",
                            List.of(MODS_TOML + "#line " + config.lineNumber()),
                            METADATA_SPEC);
                }
            }
            try {
                for (String configEntry : ManifestMixinConfigs.read(jar).configs()) {
                    declared.putIfAbsent(configEntry, ManifestMixinConfigs.POINTER);
                }
            } catch (ManifestMixinConfigs.Malformed malformed) {
                refuseModDefect(
                        "NEOFORGE_MANIFEST_INVALID",
                        malformed.getMessage(),
                        malformed.evidence(),
                        ManifestMixinConfigs.MANIFEST_ENTRY);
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
                        "声明的 Mixin 配置 " + configEntry + " 在制品中不存在（来源见证据指针）",
                        List.of(declaredPointer, configEntry),
                        MIXIN_SPEC);
            }
            JsonNode config;
            try {
                config = new ObjectMapper().readTree(jar.requireEntry(configEntry));
            } catch (IOException e) {
                refuseModDefect(
                        "MIXIN_CONFIG_UNREADABLE",
                        "Mixin 配置 " + configEntry + " 不是合法 JSON: " + e.getMessage(),
                        List.of(configEntry),
                        MIXIN_SPEC);
                return;
            }
            if (!config.isObject()) {
                refuseModDefect(
                        "MIXIN_CONFIG_ROOT_NOT_OBJECT",
                        "Mixin 配置 " + configEntry + " 的根必须是对象（JSON object），实际是 " + config.getNodeType()
                                + "：数组或标量根没有 package/mixins 可读，是形态错误而不是缺字段",
                        List.of(configEntry + "#"),
                        MIXIN_SPEC);
            }
            rejectUnsupportedMixinKeys(config, configEntry);
            readMixinVersionGates(config, configEntry);

            JsonNode packageNode = config.get("package");
            if (packageNode == null || !packageNode.isTextual() || packageNode.asText().isBlank()) {
                refuseModDefect(
                        "MIXIN_CONFIG_MISSING_FIELD",
                        "Mixin 配置 " + configEntry + " 缺少必填字段 package",
                        List.of(configEntry + "#/package"),
                        MIXIN_SPEC);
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
                // 插件把可选兼容的 mixin 排除掉时目标类缺席不会报错。我们不执行插件（能力缺口照旧记一条），
                // 但适用性按上游那一档走：缺目标类按「条件适用」跳过并留痕，不判整件制品。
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
                    new UmIr.Origin(SOURCE_LOADER, jar.qualify(configEntry), declaredPointer),
                    MixinOrdering.weight(config, "priority"),
                    MixinOrdering.weight(config, "mixinPriority")));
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
                            List.of(configEntry + "#/required"),
                            MIXIN_SPEC);
                }
                required = declared.asBoolean();
            }
            JsonNode injectors = config.get("injectors");
            if (injectors != null) {
                if (!injectors.isObject()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 injectors 必须是对象",
                            List.of(configEntry + "#/injectors"),
                            MIXIN_SPEC);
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
                            List.of(configEntry + "#/injectors/defaultRequire"),
                            MIXIN_SPEC);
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
                            List.of(configEntry + "#/minVersion"),
                            MIXIN_SPEC);
                }
                String declared = minVersion.asText();
                java.util.Optional<Boolean> exceeds = MixinVersion.exceedsImplemented(declared);
                if (exceeds.isEmpty()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 minVersion \"" + declared + "\" 不是可比较的版本串（形如 0.8.5）",
                            List.of(configEntry + "#/minVersion"),
                            MIXIN_SPEC);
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
                            List.of(configEntry + "#/compatibilityLevel"),
                            MIXIN_SPEC);
                }
                java.util.OptionalInt level = MixinVersion.compatibilityLevel(compatibility.asText());
                if (level.isEmpty()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 compatibilityLevel \"" + compatibility.asText() + "\" 不是 JAVA_<n> 形态",
                            List.of(configEntry + "#/compatibilityLevel"),
                            MIXIN_SPEC);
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
                            List.of(configEntry + "#/plugin"),
                            MIXIN_SPEC);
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
         * <p>三个键的取值都是“{@code package} 内的类简单名”数组，差别只在单侧可见性：{@code mixins} 两侧、
         * {@code client} 仅客户端、{@code server} 仅服务端。后两者的单侧可见性落到
         * {@link UmIr.MixinClass#side()}，由预检按宿主侧别逐类裁剪——服务端宿主上不再应用客户端 mixin。
         * 同一个类出现在两个清单里说明配置自相矛盾，拒绝而不是取其一。
         */
        private void readMixinList(
                String configEntry,
                String packageName,
                String listKey,
                JsonNode config,
                Map<String, String> declaredIn,
                List<UmIr.MixinClass> sink,
                int requiredCount) {
            UmIr.Side classSide = "client".equals(listKey)
                    ? UmIr.Side.CLIENT
                    : "server".equals(listKey) ? UmIr.Side.SERVER : UmIr.Side.BOTH;
            JsonNode list = config.path(listKey);
            if (!list.isArray()) {
                if (!list.isMissingNode()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 " + listKey + " 必须是数组",
                            List.of(configEntry + "#/" + listKey),
                            MIXIN_SPEC);
                }
                return;
            }
            for (int index = 0; index < list.size(); index++) {
                JsonNode mixinName = list.get(index);
                if (!mixinName.isTextual()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 " + listKey + "[" + index + "] 必须是字符串",
                            List.of(configEntry + "#/" + listKey + "/" + index),
                            MIXIN_SPEC);
                }
                String simpleName = mixinName.asText();
                String previous = declaredIn.put(simpleName, listKey + "[" + index + "]");
                if (previous != null) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 类 " + simpleName + " 在 " + configEntry + " 的 " + previous + " 与 " + listKey + "["
                                    + index + "] 中重复声明：同一份注入被两条清单同时声明，无法判定该按哪一清单生效",
                            List.of(configEntry + "#/" + previous, configEntry + "#/" + listKey + "/" + index),
                            MIXIN_SPEC);
                }
                Optional<UmIr.MixinClass> declared =
                        readMixinClass(
                                configEntry, packageName, simpleName, "/" + listKey + "/" + index, classSide,
                                requiredCount);
                declared.ifPresent(sink::add);
            }
        }

        private void rejectUnsupportedMixinKeys(JsonNode config, String configEntry) {
            // 取值校验与折默认值的规则只有一份（{@link MixinOrdering}），三个转换器共用。
            for (String orderingKey : MixinOrdering.KEYS) {
                String problem = MixinOrdering.problem(config, orderingKey);
                if (problem != null) {
                    refuseModDefect("MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 " + orderingKey + " " + problem,
                            List.of(configEntry + "#/" + orderingKey),
                            MIXIN_SPEC);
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
                        List.of(configEntry + "#/refmap"),
                        MIXIN_SPEC);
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
                        List.of(configEntry + "#/refmap", entry),
                        MIXIN_SPEC);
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
                        List.of(configEntry, classEntry),
                        MIXIN_SPEC);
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
                String configEntry,
                String packageName,
                String simpleName,
                String pointer,
                UmIr.Side classSide,
                int requiredCount) {
            String className = packageName + "." + simpleName;
            String classEntry = className.replace('.', '/') + ".class";
            if (!jar.has(classEntry)) {
                refuseModDefect(
                        dev.unimute.failure.Refusals.MIXIN_CLASS_ABSENT,
                        "Mixin 类 " + className + " 在制品中不存在（" + classEntry + "）",
                        List.of(configEntry + "#" + pointer, classEntry),
                        MIXIN_SPEC);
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
                            new UmIr.Origin(SOURCE_LOADER, jar.qualify(classEntry), injection.location()),
                            injection.slice(),
                            space.ir(),
                            declaredRequire));
                }
            }
            targets.sort(Comparator.comparing(UmIr.InjectionTarget::targetClass)
                    .thenComparing(UmIr.InjectionTarget::member)
                    .thenComparing(target -> target.strategy().name()));
            String mixinInternal = classEntry.substring(0, classEntry.length() - ".class".length());
            return Optional.of(new UmIr.MixinClass(
                    className,
                    classEntry,
                    declared.side() == UmIr.Side.BOTH ? classSide : declared.side(),
                    List.copyOf(targets),
                    new UmIr.Origin(SOURCE_LOADER, jar.qualify(classEntry), pointer),
                    declared.optional(),
                    activeRefMap.renameMembersExact(mixinInternal, enrichment.shadowMembers()),
                    // @Final 与 @Shadow 写在同一个成员名上：影子清单换过名、优先级查询那一栏不换，
                    // effectivePriority(config, member) 就永远拿不到这条事实（它按成员键逐字比）。
                    activeRefMap.renameMembersExact(mixinInternal, enrichment.finalMembers()),
                    declared.priority()));
        }

        /**
         * 依赖声明由 M3（{@link NeoForgeModsToml#parse(String)}）负责：这里只做搬运与归属校验。
         *
         * <p>交给 M3 的是按行对齐的投影（非依赖块的行被替换成空行），这样 M3 的 {@code #line N} 定位仍指向
         * 制品里的真实行号；被投影掉的行已经由 {@link Scan} 逐条记录，不存在被悄悄丢弃的声明。
         */
        private void convertDependencies() {
            DependencyMappingResult mapped = new NeoForgeModsToml().parse(scan.dependencyView());
            dependencyMapping = mapped;
            for (DependencyMappingResult.Unmapped item : mapped.unmapped()) {
                String detail = item.declaration() + " @ " + item.pointer() + ": " + item.reason();
                if (item.kind() == FailureKind.MOD_DEFECT) {
                    refuseModDefect(
                            DependencyMappingResult.CODE_METADATA_INVALID,
                            detail,
                            List.of(item.pointer()),
                            METADATA_SPEC);
                }
                unmapped.add(item.toIrUnmapped());
            }
            dependencies.addAll(mapped.dependencies());
            String ownId = scan.modTables().get(0).require("modId").value();
            for (Map.Entry<String, Integer> owner : scan.dependencyOwners().entrySet()) {
                if (!owner.getKey().equals(ownId)) {
                    unmapped.add(new UmIr.UnmappedDeclaration(
                            "[[" + DEPENDENCIES_PREFIX + owner.getKey() + "]]",
                            MODS_TOML + "#line " + owner.getValue(),
                            "该依赖块声明的是 " + owner.getKey() + " 的依赖，而本制品 [[mods]] 只声明了 " + ownId
                                    + "；并进本模组等于篡改依赖归属，v1 不做推断"));
                }
            }
        }

        private UmIr.Mod assemble(
                UmIr.Identity identity, UmIr.Entrypoint entrypoint, UmIr.Side side, List<UmIr.UnmappedDeclaration> leftover) {
            List<UmIr.MixinConfig> sortedMixins = new ArrayList<>(mixins);
            sortedMixins.sort(Comparator.comparing(UmIr.MixinConfig::configId));
            List<UmIr.Dependency> sortedDependencies = new ArrayList<>(dependencies);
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
                    List.of(entrypoint),
                    List.copyOf(sortedMixins),
                    List.copyOf(sortedDependencies),
                    List.copyOf(sortedUnmapped));
        }

        /**
         * 我方缺陷：我们的编号表缺了一代。与 {@link #refuseModDefect} 共用同一道闸门，
         * 但缺的东西在我们这边，归因必须是 {@code LoaderInternal}——
         * 报成 {@code SingleModArtifact} 等于把我们的表缺口算成模组写了坏版本。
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
            throw new ModDefectSignal(refusal);
        }

        private void refuseModDefect(String code, String detail, List<String> locations, String platformSpec) {
            LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                    code,
                    jar.fileName(),
                    "CLS-006",
                    detail,
                    new Attribution.SingleModArtifact(jar.fileName(), platformSpec, locations)));
            throw new ModDefectSignal(refusal);
        }

        /**
         * 未承载的元数据键：进缺口台账（我方债），不挤压 {@code unmappedDeclarations}。
         *
         * <p>与 {@link ScanBuilder} 里的同名方法各一份：那边收集 TOML 表级缺口、随 {@link Scan} 交上来，
         * 这边收集 Mixin 配置级缺口，落进 {@code Session} 自己的 {@code metadataKeys}。两处不能互相调用——
         * 那两个类是兄弟，跨类调私有方法编译不过（整合树实测过）。
         */
        private void unsupportedMetadataKey(String declaration, String pointer, String detail) {
            metadataKeys.add(declaration);
            unmapped.add(new UmIr.UnmappedDeclaration(declaration, pointer, detail));
        }

        private Map<String, JsonNode> asMap(JsonNode node) {
            Map<String, JsonNode> map = new TreeMap<>();
            node.properties().forEach(entry -> map.put(entry.getKey(), entry.getValue()));
            return map;
        }
    }

    /** 一次结构扫描的结果：可映射的区块、被拒绝的区块与给 M3 的依赖投影。 */
    private record Scan(
            List<ParsedTable> modTables,
            List<ParsedTable> mixinTables,
            List<Issue> issues,
            List<UmIr.UnmappedDeclaration> unmapped,
            Set<String> metadataKeys,
            Map<String, Integer> dependencyOwners,
            String dependencyView,
            Map<String, String> topLevelScalars) {

        static Scan of(String toml) {
            return new ScanBuilder(toml).build();
        }
    }

    /** 区块在 UMIR 侧的去向。 */
    private enum Kind {
        TOP_LEVEL,
        MODS,
        MIXINS,
        DEPENDENCIES,
        /** {@code [[accessTransformers]]}：1.21 的「文件 + 命名空间 + 类型」三元组，仍是能力缺口。 */
        ACCESS_TRANSFORMERS,
        UNSUPPORTED
    }

    /**
     * 按 {@link NeoForgeModsToml#scan(String)} 的语句流累积扫描状态。
     *
     * <p>依赖投影按物理行对齐：只有 {@code [[dependencies.<modid>]]} 的表头行与它的赋值行被复制回去，其余行留空。
     * M3 因此在制品原文的行号上定位；被投影掉的行已在这里逐条记录，不存在被悄悄丢弃的声明。
     */
    private static final class ScanBuilder {

        private final String toml;
        private final List<String> lines;
        private final List<String> view;
        private final List<ParsedTable> modTables = new ArrayList<>();
        private final List<ParsedTable> mixinTables = new ArrayList<>();
        private final List<Issue> issues = new ArrayList<>();
        private final List<UmIr.UnmappedDeclaration> unmapped = new ArrayList<>();
        /** 我们没映射的元数据键的声明名，向下传给 Session（{@link GapLedger#split(List, Set)}）。 */
        private final Set<String> metadataKeys = new java.util.LinkedHashSet<>();
        private final Map<String, Integer> owners = new TreeMap<>();
        /** 顶层 {@code key = "value"} 原文：目标版本闸门要读 loaderVersion。 */
        private final Map<String, String> scalars = new TreeMap<>();

        /** {@code [[accessTransformers]]} 块里读到的证据：文件（可能数组）、命名空间、类型。 */
        private final List<String> accessTransformerFiles = new ArrayList<>();
        private String accessTransformerNamespace = "";
        private String accessTransformerType = "";
        private final List<String> accessTransformerUndecoded = new ArrayList<>();

        private Kind kind = Kind.TOP_LEVEL;
        /** 表头本身写坏了（不是「我们不支持这块」）：归因不同，到这里只为把两种形态分开。 */
        private boolean headerBroken;
        private String name = "";
        private boolean arrayOfTables;
        private int startLine = 1;
        private int endLine = 1;
        private Map<String, Field> fields = new TreeMap<>();

        ScanBuilder(String toml) {
            this.toml = toml;
            this.lines = toml.lines().toList();
            this.view = new ArrayList<>(Collections.nCopies(lines.size(), ""));
        }

        Scan build() {
            for (NeoForgeModsToml.Statement statement : NeoForgeModsToml.scan(toml)) {
                switch (statement) {
                    case NeoForgeModsToml.Statement.Table table -> openTable(table);
                    case NeoForgeModsToml.Statement.BrokenHeader broken -> {
                        closeTable();
                        kind = Kind.UNSUPPORTED;
                        issues.add(new Issue(
                                "NEOFORGE_MOD_METADATA_INVALID",
                                MODS_TOML + " 第 " + broken.lineNumber() + " 行不是合法的表头：" + broken.problem(),
                                List.of(MODS_TOML + "#line " + broken.lineNumber())));
                    }
                    case NeoForgeModsToml.Statement.Field field -> acceptField(field);
                }
            }
            closeTable();
            return new Scan(
                    List.copyOf(modTables),
                    List.copyOf(mixinTables),
                    List.copyOf(issues),
                    List.copyOf(unmapped),
                    Set.copyOf(metadataKeys),
                    Map.copyOf(owners),
                    String.join("\n", view),
                    Map.copyOf(scalars));
        }

        private void openTable(NeoForgeModsToml.Statement.Table table) {
            closeTable();
            kind = classify(table);
            name = table.name();
            arrayOfTables = table.arrayOfTables();
            startLine = table.lineNumber();
            endLine = table.lineNumber();
            fields = new TreeMap<>();
            if (kind == Kind.DEPENDENCIES) {
                String owner = name.substring(DEPENDENCIES_PREFIX.length()).strip();
                if (isBareModId(owner)) {
                    owners.putIfAbsent(owner, table.lineNumber());
                }
                view.set(table.lineNumber() - 1, lines.get(table.lineNumber() - 1));
            }
        }

        private static Kind classify(NeoForgeModsToml.Statement.Table table) {
            if (!table.arrayOfTables()) {
                return Kind.UNSUPPORTED;
            }
            if ("mods".equals(table.name())) {
                return Kind.MODS;
            }
            if ("mixins".equals(table.name())) {
                return Kind.MIXINS;
            }
            if (table.name().startsWith(DEPENDENCIES_PREFIX)) {
                return Kind.DEPENDENCIES;
            }
            if ("accessTransformers".equals(table.name())) {
                return Kind.ACCESS_TRANSFORMERS;
            }
            return Kind.UNSUPPORTED;
        }

        private void acceptField(NeoForgeModsToml.Statement.Field field) {
            endLine = Math.max(endLine, field.lastLine());
            String rawLine = field.firstLine() >= 1 && field.firstLine() <= lines.size()
                    ? lines.get(field.firstLine() - 1).strip()
                    : "";
            if (kind == Kind.TOP_LEVEL && rawLine.startsWith("mods") && rawLine.contains("{")) {
                acceptInlineModTables(rawLine, field.firstLine());
                return;
            }
            if (kind == Kind.TOP_LEVEL) {
                acceptTopLevel(field);
            } else if (kind == Kind.MODS || kind == Kind.MIXINS) {
                acceptMappedField(field);
            } else if (kind == Kind.DEPENDENCIES) {
                for (int line = field.firstLine(); line <= field.lastLine(); line++) {
                    view.set(line - 1, lines.get(line - 1));
                }
            } else if (kind == Kind.ACCESS_TRANSFORMERS) {
                acceptAccessTransformerField(field);
            }
            // Kind.UNSUPPORTED：整个区块已由一条区块级未映射声明覆盖，区块内键值不再重复定责。
        }

        private void closeTable() {
            if (kind == Kind.MODS || kind == Kind.MIXINS) {
                for (String required : REQUIRED_KEYS.getOrDefault(name, Set.of())) {
                    if (!fields.containsKey(required)) {
                        issues.add(new Issue(
                                "NEOFORGE_MOD_METADATA_MISSING_FIELD",
                                header() + " 块（第 " + startLine + " 行）缺少必填字段 " + required + "（"
                                        + REQUIRED_REASONS.get(required) + "）",
                                List.of(MODS_TOML + "#line " + startLine)));
                    }
                }
                ParsedTable parsed = new ParsedTable(name, startLine, Map.copyOf(fields));
                if (kind == Kind.MODS) {
                    modTables.add(parsed);
                } else {
                    mixinTables.add(parsed);
                }
            } else if (kind == Kind.ACCESS_TRANSFORMERS) {
                // 判决不变（我们仍然没有 AT 执行器、这一块仍是缺口），变的是证据：缺口行要点名
                // 具体文件、命名空间与类型，否则补上执行器的人无法复用，玩家也判断不了影响面。
                unmapped.add(new UmIr.UnmappedDeclaration(
                        accessTransformerDeclarationName(), pointer(), accessTransformerReason()));
                accessTransformerFiles.clear();
                accessTransformerNamespace = "";
                accessTransformerType = "";
                accessTransformerUndecoded.clear();
            } else if (kind == Kind.UNSUPPORTED) {
                // 整块未承载的表是「上游有这个语义、我们没实现」= 缺口（我方债），继续加载。
                // 坏表头不是这一族：它已经记了 *_METADATA_INVALID，那块按制品缺陷走。
                if (headerBroken) {
                    unmapped.add(new UmIr.UnmappedDeclaration(header(), pointer(), unsupportedReason()));
                } else {
                    unsupportedMetadataKey(header(), pointer(), unsupportedReason());
                }
            }
            headerBroken = false;
            kind = Kind.TOP_LEVEL;
            fields = new TreeMap<>();
        }

        /**
         * NeoForge 允许把 {@code [[mods]]} 写成行内数组：{@code mods = [{ modId = "x", version = "1" }]}。
         * 这是**合法 TOML**，语义与 [[mods]] 表完全相同；按“合法写法不许判死”的口径把它展开成表，
         * 缺 modId/version 时才按缺字段拒绝。
         */
        private void acceptInlineModTables(String literal, int line) {
            int index = 0;
            while (index < literal.length()) {
                int open = literal.indexOf('{', index);
                if (open < 0) {
                    break;
                }
                int close = literal.indexOf('}', open);
                if (close < 0) {
                    issues.add(new Issue(
                            "NEOFORGE_MOD_METADATA_INVALID",
                            MODS_TOML + " 第 " + line + " 行的 mods 行内表没有闭合的 }",
                            List.of(MODS_TOML + "#line " + line)));
                    return;
                }
                Map<String, Field> parsed = new TreeMap<>();
                for (String pair : literal.substring(open + 1, close).split(",")) {
                    int equals = pair.indexOf('=');
                    if (equals < 0) {
                        continue;
                    }
                    String key = pair.substring(0, equals).trim();
                    String value = pair.substring(equals + 1).trim();
                    if (value.length() > 1 && value.startsWith("\"") && value.endsWith("\"")) {
                        value = value.substring(1, value.length() - 1);
                    }
                    parsed.put(key, new Field(value, line));
                }
                modTables.add(new ParsedTable("mods", line, Map.copyOf(parsed)));
                index = close + 1;
            }
        }

        private void acceptTopLevel(NeoForgeModsToml.Statement.Field field) {
            switch (field.assignment()) {
                case NeoForgeModsToml.Assignment.Values values -> {
                    if ("mods".equals(values.key()) && values.value().contains("{")) {
                        acceptInlineModTables(values.value(), field.firstLine());
                        return;
                    }
                    scalars.put(values.key(), values.value());
                    classifyTopLevelKey(values, field.firstLine());
                }
                case NeoForgeModsToml.Assignment.NonText nonText -> {
                    if ("mods".equals(nonText.key()) && nonText.literal().contains("{")) {
                        acceptInlineModTables(nonText.literal(), field.firstLine());
                        return;
                    }
                    if (!TOP_LEVEL_PLATFORM_KEYS.contains(nonText.key())) {
                        unsupportedMetadataKey(
                                nonText.key(),
                                MODS_TOML + "#line " + field.firstLine(),
                                "顶层键 " + nonText.key() + " = " + nonText.literal() + " 是 TOML "
                                        + nonText.type().label() + " 字面量：v1 没有该顶层键的映射，其行为语义会随搬运丢失");
                    }
                }
                case NeoForgeModsToml.Assignment.MalformedLine malformed -> issues.add(new Issue(
                        "NEOFORGE_MOD_METADATA_INVALID",
                        MODS_TOML + " 第 " + field.firstLine() + " 行不是可解析的键值对：" + malformed.problem(),
                        List.of(MODS_TOML + "#line " + field.firstLine())));
                case NeoForgeModsToml.Assignment.MalformedValue malformed -> issues.add(new Issue(
                        "NEOFORGE_MOD_METADATA_INVALID",
                        MODS_TOML + " 第 " + field.firstLine() + " 行的字段 " + malformed.key() + " 取值无法读取："
                                + malformed.problem(),
                        List.of(MODS_TOML + "#line " + field.firstLine())));
            }
        }

        private void acceptMappedField(NeoForgeModsToml.Statement.Field field) {
            Set<String> mappedOrPresentational = kind == Kind.MODS ? MODS_KEYS : MIXINS_KEYS;
            String pointer = MODS_TOML + "#line " + field.firstLine();
            switch (field.assignment()) {
                case NeoForgeModsToml.Assignment.Values values -> {
                    Field previous = fields.put(values.key(), new Field(values.value(), field.firstLine()));
                    if (previous != null) {
                        issues.add(new Issue(
                                "NEOFORGE_MOD_METADATA_INVALID",
                                header() + " 块（第 " + startLine + " 行）内重复声明字段 " + values.key()
                                        + "，TOML 不允许同表重复键",
                                List.of(pointer)));
                    }
                    if (!mappedOrPresentational.contains(values.key())) {
                        unsupportedMetadataKey(
                                header() + "." + values.key(),
                                pointer,
                                "v1 没有 " + header() + " 的键 " + values.key() + " 的映射，其行为语义会随搬运丢失");
                    }
                }
                case NeoForgeModsToml.Assignment.NonText nonText -> {
                    if (mappedOrPresentational.contains(nonText.key())) {
                        issues.add(new Issue(
                                "NEOFORGE_MOD_METADATA_INVALID",
                                header() + " 的键 " + nonText.key() + " 取值 " + nonText.literal() + " 是 TOML "
                                        + nonText.type().label() + " 字面量，而该字段要求字符串",
                                List.of(pointer)));
                    } else {
                        unsupportedMetadataKey(
                                header() + "." + nonText.key(),
                                pointer,
                                "v1 没有 " + header() + " 的键 " + nonText.key() + " 的映射（实测为 TOML "
                                        + nonText.type().label() + " 字面量），其行为语义会随搬运丢失");
                    }
                }
                case NeoForgeModsToml.Assignment.MalformedLine malformed -> issues.add(new Issue(
                        "NEOFORGE_MOD_METADATA_INVALID",
                        MODS_TOML + " 第 " + field.firstLine() + " 行（" + header() + " 块内）不是可解析的键值对："
                                + malformed.problem(),
                        List.of(pointer)));
                case NeoForgeModsToml.Assignment.MalformedValue malformed -> issues.add(new Issue(
                        "NEOFORGE_MOD_METADATA_INVALID",
                        MODS_TOML + " 第 " + field.firstLine() + " 行（" + header() + " 块内）的字段 " + malformed.key()
                                + " 取值无法读取：" + malformed.problem(),
                        List.of(pointer)));
            }
        }

        private void classifyTopLevelKey(NeoForgeModsToml.Assignment.Values values, int lineNumber) {
            String pointer = MODS_TOML + "#line " + lineNumber;
            if ("modLoader".equals(values.key())) {
                if (!DEFAULT_LOADER.equals(values.value())) {
                    unmapped.add(new UmIr.UnmappedDeclaration(
                            "modLoader=" + values.value(),
                            pointer,
                            "v1 只承接 javafml 语言加载器的模组：" + values.value()
                                    + " 的模组入口不是 @Mod 类，入口点映射不成立，不做推断"));
                }
                return;
            }
            if (TOP_LEVEL_PLATFORM_KEYS.contains(values.key())) {
                return;
            }
            if ("dependencies".equals(values.key()) || values.key().startsWith(DEPENDENCIES_PREFIX)) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        values.key(),
                        pointer,
                        "依赖以顶层 " + values.key() + " = ... 的内联/点号形式出现，v1 只承接 "
                                + "[[dependencies.<modid>]] 数组表，不做形式转换"));
                return;
            }
            unsupportedMetadataKey(
                    values.key(), pointer, "v1 没有顶层键 " + values.key() + " 的映射，其行为语义会随搬运丢失");
        }

        /** 记一条「这个键我们没映射」：键是缺口，不是未映射声明；身份在此点名，{@link GapLedger} 不再猜。 */
        private void unsupportedMetadataKey(String declaration, String pointer, String detail) {
            metadataKeys.add(declaration);
            unmapped.add(new UmIr.UnmappedDeclaration(declaration, pointer, detail));
        }

        private String header() {
            return arrayOfTables ? "[[" + name + "]]" : "[" + name + "]";
        }

        private String pointer() {
            return endLine == startLine
                    ? MODS_TOML + "#line " + startLine
                    : MODS_TOML + "#lines " + startLine + "-" + endLine;
        }

        private String unsupportedReason() {
            return arrayOfTables
                    ? "v1 只承接 [[mods]]、[[mixins]] 与 [[dependencies.<modid>]]；" + header()
                            + " 的行为语义没有等价表达，忽略等于静默丢弃声明"
                    : "v1 只承接数组表 [[mods]]/[[mixins]]/[[dependencies.<modid>]]；单表 " + header()
                            + " 不做形式推断，忽略等于静默丢弃声明";
        }

        /**
         * {@code [[accessTransformers]]} 块的三个键：{@code file}（字符串或数组）、{@code namespace}、{@code type}。
         *
         * <p>只记录，不改变判决：AT 执行器仍然没有，这一块仍然是一条能力缺口。数组形态今天不解码，
         * 原文进 {@link #accessTransformerUndecoded} 并在理由里逐条照录，绝不静默丢。
         * 与 Forge 侧 {@code ModsTomlScan} 的同名逻辑同一措辞：两侧读的是同一份上游格式。
         */
        private void acceptAccessTransformerField(NeoForgeModsToml.Statement.Field field) {
            switch (field.assignment()) {
                case NeoForgeModsToml.Assignment.Values values -> {
                    switch (values.key()) {
                        case "file" -> accessTransformerFiles.add(values.value());
                        case "namespace" -> accessTransformerNamespace = values.value();
                        case "type" -> accessTransformerType = values.value();
                        default -> accessTransformerUndecoded.add(values.key() + "=" + values.value());
                    }
                }
                case NeoForgeModsToml.Assignment.NonText nonText ->
                        accessTransformerUndecoded.add(nonText.key() + "=" + nonText.literal());
                case NeoForgeModsToml.Assignment.MalformedLine malformed ->
                        accessTransformerUndecoded.add("未成形的行：" + malformed.raw());
                case NeoForgeModsToml.Assignment.MalformedValue malformed ->
                        accessTransformerUndecoded.add(malformed.key() + " 的值读不出来：" + malformed.problem());
            }
        }

        /** 缺口行的声明名：仍以 {@code [[accessTransformers]]} 开头（上层按这个前缀分桶），后面带上三元组。 */
        private String accessTransformerDeclarationName() {
            StringBuilder name = new StringBuilder("[[accessTransformers]]");
            name.append(accessTransformerFiles.isEmpty()
                    ? " file=<未声明>"
                    : " file=" + String.join(",", accessTransformerFiles));
            if (!accessTransformerNamespace.isEmpty()) {
                name.append(" namespace=").append(accessTransformerNamespace);
            }
            if (!accessTransformerType.isEmpty()) {
                name.append(" type=").append(accessTransformerType);
            }
            return name.toString();
        }

        /** 缺口理由：固定说明 + 这一块里我们没解码的键（原文照录）。 */
        private String accessTransformerReason() {
            StringBuilder reason = new StringBuilder("Access Transformer 是字节码级访问拓宽，"
                    + "我们的宿主还没有 AT 执行器（与 Access Widener 同一类缺口），不承载它就无法忠实执行——"
                    + "这是我们的能力缺口，不是制品的缺陷");
            if (!accessTransformerUndecoded.isEmpty()) {
                reason.append("；块内这些内容我们没解码，原文照录：")
                        .append(String.join(" | ", accessTransformerUndecoded));
            }
            return reason.toString();
        }

        private static boolean isBareModId(String candidate) {
            return !candidate.isEmpty()
                    && candidate.chars().allMatch(ch -> Character.isLetterOrDigit(ch) || ch == '_' || ch == '-');
        }
    }
    /** 一个已映射区块的字段：取值与它出现的物理行号。 */
    private record Field(String value, int lineNumber) {}

    /** 一个已解析的区块：字段按键名索引，行号用于生成定位指针。 */
    private record ParsedTable(String name, int startLine, Map<String, Field> fields) {

        Field require(String key) {
            Field field = fields.get(key);
            if (field == null) {
                throw new IllegalStateException("[" + name + "] 块缺少字段 " + key + "，但结构校验已放行（内部不变量破坏）");
            }
            return field;
        }
    }

    /** 结构级问题：定责到本制品内部，带定位指针。 */
    private record Issue(String code, String detail, List<String> locations) {}

    /** 一个构造器的字节码事实：可见性 + 实测描述符。 */
    private record ConstructorFact(String visibility, String descriptor) {

        boolean isPublic() {
            return "public".equals(visibility);
        }

        String render() {
            return visibility + " <init>" + descriptor;
        }
    }

    /** 入口点映射的结果：INIT 插槽上的入口点，以及选出它的那个 {@code @Mod} 类声明的侧别。 */
    record EntrypointRead(UmIr.Entrypoint entrypoint, UmIr.Side side) {
        EntrypointRead {
            Objects.requireNonNull(entrypoint, "entrypoint");
            Objects.requireNonNull(side, "side");
        }
    }

    /** 一个带 {@code @Mod} 注解的类的字节码事实。 */
    private record ModClass(
            String className,
            String entry,
            String annotationValue,
            boolean annotated,
            List<String> distSides,
            List<ConstructorFact> constructors) {

        static ModClass read(String entry, byte[] classBytes) {
            ModClassVisitor visitor = new ModClassVisitor(entry);
            new ClassReader(classBytes).accept(visitor, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
            return visitor.finish();
        }

        /** 全部 public 构造器，按描述符排序（确定性）。 */
        List<ConstructorFact> publicConstructors() {
            return constructors.stream().filter(ConstructorFact::isPublic).toList();
        }

        /**
         * 双侧声明：没有 {@code dist} 属性，或 {@code dist} 含 {@code BOTH}。
         * 只有带 {@code CLIENT} / {@code DEDICATED_SERVER} 的类才是单侧声明。
         */
        boolean bothSides() {
            return distSides.isEmpty() || distSides.contains("BOTH");
        }

        String describe() {
            return className + " dist=" + (distSides.isEmpty() ? "BOTH(缺省)" : distSides);
        }
    }

    private static final class ModClassVisitor extends ClassVisitor {

        private final String entry;
        private final List<ConstructorFact> constructors = new ArrayList<>();
        private final List<String> distSides = new ArrayList<>();
        private String className = "";
        private String annotationValue;
        private boolean annotated;

        ModClassVisitor(String entry) {
            super(Opcodes.ASM9);
            this.entry = entry;
        }

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] interfaces) {
            className = name.replace('/', '.');
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (!MOD_ANNOTATION.equals(descriptor)) {
                return null;
            }
            annotated = true;
            return new AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public void visit(String name, Object value) {
                    if ("value".equals(name) && value instanceof String text) {
                        annotationValue = text;
                    }
                }

                @Override
                public void visitEnum(String name, String enumDescriptor, String value) {
                    if ("dist".equals(name)) {
                        distSides.add(value);
                    }
                }

                @Override
                public AnnotationVisitor visitArray(String name) {
                    if (!"dist".equals(name)) {
                        return null;
                    }
                    return new AnnotationVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitEnum(String elementName, String enumDescriptor, String value) {
                            distSides.add(value);
                        }
                    };
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            if ("<init>".equals(name)) {
                constructors.add(new ConstructorFact(visibility(access), descriptor));
            }
            return null;
        }

        ModClass finish() {
            List<ConstructorFact> sorted = new ArrayList<>(constructors);
            sorted.sort(Comparator.comparing(ConstructorFact::descriptor)
                    .thenComparing(ConstructorFact::visibility));
            List<String> sides = new ArrayList<>(new java.util.TreeSet<>(distSides));
            return new ModClass(className, entry, annotationValue, annotated, List.copyOf(sides), List.copyOf(sorted));
        }

        private static String visibility(int access) {
            if ((access & Opcodes.ACC_PUBLIC) != 0) {
                return "public";
            }
            if ((access & Opcodes.ACC_PROTECTED) != 0) {
                return "protected";
            }
            if ((access & Opcodes.ACC_PRIVATE) != 0) {
                return "private";
            }
            return "package-private";
        }
    }
}
