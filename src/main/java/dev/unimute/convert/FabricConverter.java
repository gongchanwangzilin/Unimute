package dev.unimute.convert;

import dev.unimute.check.ExplicitAbstain;
import dev.unimute.convert.member.MemberAnnotations;
import dev.unimute.depend.DependencyMappingResult;
import dev.unimute.depend.FabricDependencyMapper;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.preflight.host.MappingProfile;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Fabric → UMIR v1 转换器（骨架，只覆盖 docs/ir-spec-v1.md 声明的最小能力集）。
 *
 * <p>能力边界是白名单式的：{@link #SLOTS} 之外的入口点键、{@link #PRESENTATIONAL_KEYS} 之外的
 * 未知元数据键、Mixin 配置中 v1 未映射的键，全部记入 {@code unmappedDeclarations} 并导致拒绝加载。
 * 转换器不做“尽力而为”，只做“要么完整，要么拒绝”。
 */
public final class FabricConverter {

    public static final String SOURCE_LOADER = "FABRIC";
    public static final String METADATA_SPEC = "fabric.mod.json (schemaVersion=1)";

    private static final String MOD_JSON_ENTRY = "fabric.mod.json";

    /** {@code provides} 里的 id 与 modId 同一套规则：小写字母、数字、下划线、连字符，2–64 位。 */
    private static final java.util.regex.Pattern PROVIDED_ID =
            java.util.regex.Pattern.compile("^[a-z0-9_-]{2,64}$");

    /** 入口点键 → 我们在 IR 中定义的插槽契约。 */
    private static final Map<String, SlotContract> SLOTS = Map.of(
            "main", new SlotContract(UmIr.Slot.INIT, "onInitialize", "()V", "net.fabricmc.api.ModInitializer"),
            "client",
                    new SlotContract(
                            UmIr.Slot.CLIENT_INIT, "onInitializeClient", "()V", "net.fabricmc.api.ClientModInitializer"),
            "server",
                    new SlotContract(
                            UmIr.Slot.SERVER_INIT,
                            "onInitializeServer",
                            "()V",
                            "net.fabricmc.api.DedicatedServerModInitializer"),
            "preLaunch",
                    new SlotContract(
                            UmIr.Slot.PRE_LAUNCH,
                            "onPreLaunch",
                            "()V",
                            "net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint"));

    /** 纯展示性元数据：转换成“无”，不携带任何行为语义，因此不算未映射。 */
    private static final Set<String> PRESENTATIONAL_KEYS =
            Set.of("name", "description", "authors", "contributors", "contact", "license", "icon");

    /** 已知的依赖段键；具体映射由 {@link FabricDependencyMapper} 负责。 */
    private static final Set<String> DEPENDENCY_SECTION_KEYS =
            Set.of("depends", "recommends", "suggests", "breaks", "conflicts");

    /**
     * Mixin 配置里被映射或被承载的键。{@code required} 落到 {@link UmIr.MixinConfig#required()}
     * （上游缺省 false），{@code injectors.defaultRequire} 落到
     * {@link UmIr.MixinConfig#requiredCount()}（上游缺省 0），两者互不折算；{@code client}/{@code server}
     * 与 {@code mixins} 同形，都是包内类简单名数组，前两者的单侧可见性落到 {@link UmIr.MixinClass#side()}。
     */
    private static final Set<String> MIXIN_CONFIG_SUPPORTED_KEYS =
            Set.of("package", "mixins", "client", "server", "required", "injectors", "refmap", "parent",
                    "priority", "mixinPriority", "setSourceFile", "minVersion", "compatibilityLevel", "plugin");

    /** Mixin 类清单键：三者都是“包内类简单名”的数组，差别只在单侧可见性，后者落到 {@link UmIr.MixinClass#side()}。 */
    private static final List<String> MIXIN_CLASS_LISTS = List.of("mixins", "client", "server");

    /** {@code fabric.mod.json#/mixins} 对象形式（Fabric Loader 0.15+）允许的键。 */
    private static final Set<String> MIXIN_ENTRY_KEYS = Set.of("config", "environment");

    /**
     * 已识别但对 v1 语义无影响的 Mixin 配置键：{@code compatibilityLevel}（Mixin 字节码目标级别）、
     * {@code minVersion}（Mixin 运行时版本下限）、{@code verbose}（只控制 Mixin 自己的调试输出）。
     *
     * <p>{@code refmap} 曾经也在这张表里，理由写的是「v1 已把解析后的名称写死」——这句在真实制品上不成立：
     * 混合类里写的成员名是命名名，宿主索引里只有 intermediary 名，四件主流制品的解析率因此被压到 2–11%。
     * 白名单的理由必须能被验证，所以 {@code refmap} 现在是**被消费**的（见 {@link RefMap}）。
     * 它们不改变注入目标集合，因此不拒绝；但必须逐条留痕（{@link UmIr.MixinConfig#ignoredKeys()}），
     * 不允许静默丢弃。
     */
    private static final Set<String> MIXIN_CONFIG_IGNORED_KEYS =
            Set.of("verbose", "setSourceFile");

    private record SlotContract(UmIr.Slot slot, String methodName, String descriptor, String sourceInterface) {}

    /** 转换结果。拒绝时若已产出部分 IR，会随结果返回以便审计。 */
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
         * <p>为什么缺口与观察不进 {@code ir.unmappedDeclarations()}：那个字段在 schema 里是
         * {@code maxItems: 0}，含义是「不许带着它加载」，装配层见到非空就整件拒绝。缺口是债
         * （判决 REFUSED，默认仍继续加载），观察是「制品没声明」——两者都不该拦加载，
         * 所以它们随结果出行，由报表/启动摘要逐条列出。
         *
         * @param gaps         已登记能力缺口（我方债）
         * @param observations 制品没声明、我们只是记下来的观察，不计入判决
         * @param surface      读原件时数出来的逐段条数：对账的分母（不是产出侧的累加）
         */
        record Converted(
                UmIr.Mod ir,
                List<dev.unimute.failure.CapabilityGap> gaps,
                List<UmIr.UnmappedDeclaration> observations,
                String source,
                GapLedger.DeclarationSurface surface)
                implements Outcome {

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
    public FabricConverter() {
        this(MappingProfile.minecraft1201());
    }

    public FabricConverter(MappingProfile profile) {
        this(profile, TargetProjection.shared(profile));
    }

    /** 装配层传表的入口：与属性来源共用同一份判据，本层只把表往下传。 */
    public FabricConverter(MappingProfile profile, TargetProjection targetProjection) {
        this.profile = java.util.Objects.requireNonNull(profile, "profile");
        this.targetProjection = java.util.Objects.requireNonNull(targetProjection, "targetProjection");
    }

    public Outcome convert(Path jarPath) throws IOException {
        return convert(SourceJar.open(jarPath));
    }

    public Outcome convert(SourceJar jar) {
        if (!jar.has(MOD_JSON_ENTRY)) {
            return modDefect(
                    jar, Optional.empty(), "缺少 fabric.mod.json", List.of(MOD_JSON_ENTRY), "NOT_A_FABRIC_MOD_ARTIFACT");
        }
        Session session;
        try {
            session = new Session(jar, profile);
        } catch (IOException e) {
            return refuseOutcome(Refusals.refuse(new FailureClassifier.Draft(
                    Refusals.MOD_METADATA_UNREADABLE,
                    jar.fileName(),
                    "CLS-006",
                    "fabric.mod.json 无法解析为 JSON 文档: " + e.getMessage(),
                    new Attribution.SingleModArtifact(
                            jar.fileName(), METADATA_SPEC, List.of(MOD_JSON_ENTRY + " (JSON 语法)")))));
        }
        try {
            return session.run();
        } catch (ModDefectSignal signal) {
            return refuseOutcome(signal.refusal());
        }
    }

    /**
     * 一个制品可以装多个模组：外层 {@code fabric.mod.json} 是一个，{@code META-INF/jars/*.jar} 里每个
     * 带元数据的嵌套 jar 各是一个。Fabric 生态的地基 {@code fabric-api} 就是这样把实体内容放进嵌套模块的，
     * 只读外层会把它们读成「没有任何入口点与 mixin」——那是把「我们没读到」记成「模组没声明」。
     *
     * <p>没有元数据的嵌套 jar 是随包依赖（普通库），不是模组，跳过不算丢弃；外层与全部嵌套都没有元数据时
     * 才以 {@code NOT_A_FABRIC_MOD_ARTIFACT} 拒绝，且理由里写明检查过几个嵌套容器。
     *
     * <p>调用方（装配层）需要把多个模组分别登记，因此本方法返回逐个结果；顺序固定为外层在前、嵌套按路径字典序。
     */
    public List<Outcome> convertAll(SourceJar jar) {
        List<Outcome> outcomes = new ArrayList<>();
        if (jar.has(MOD_JSON_ENTRY)) {
            outcomes.add(convert(jar));
        }
        List<String> nested = jar.nestedJars();
        for (String nestedPath : nested) {
            SourceJar view = jar.sub(nestedPath).orElseThrow(() -> new IllegalStateException(
                    "嵌套 jar " + nestedPath + " 已被枚举却取不到视图：" + jar.fileName()));
            if (view.has(MOD_JSON_ENTRY)) {
                outcomes.add(convert(view));
            }
        }
        if (!outcomes.isEmpty()) {
            return List.copyOf(outcomes);
        }
        return List.of(modDefect(
                jar,
                Optional.empty(),
                "外层与 " + nested.size() + " 个嵌套 jar 都没有 fabric.mod.json",
                List.of(MOD_JSON_ENTRY),
                "NOT_A_FABRIC_MOD_ARTIFACT"));
    }

    private Outcome.Refused refuseOutcome(LoadRefusal refusal) {
        return new Outcome.Refused(refusal, Optional.empty());
    }

    private Outcome modDefect(
            SourceJar jar, Optional<UmIr.Mod> auditIr, String detail, List<String> locations, String code) {
        LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                code,
                jar.fileName(),
                "CLS-006",
                detail,
                new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, locations)));
        return new Outcome.Refused(refusal, auditIr);
    }

    /** 一次转换的累积状态；所有列表都在最后统一排序，保证输出与遍历顺序无关。 */
    private final class Session {

        private final SourceJar jar;
        private final com.fasterxml.jackson.databind.JsonNode root;
        private final List<UmIr.Entrypoint> entrypoints = new ArrayList<>();
        private final List<UmIr.MixinConfig> mixins = new ArrayList<>();
        private final List<UmIr.Dependency> dependencies = new ArrayList<>();
        private final List<UmIr.UnmappedDeclaration> unmapped = new ArrayList<>();

        /**
         * 我们没映射的<b>元数据键</b>的声明名。键不是「未映射声明」：制品照常跑，只是少一个字段，
         * 它进能力缺口台账（我方债），不进 CLS-006 的硬拒通道。身份由产出点在此点名——
         * 从声明名的长相去猜，猜不全的那一类会把正常制品判死（`mixinConfig.parent` 就这样判死过 20 个模块）。
         */
        private final Set<String> metadataKeys = new java.util.LinkedHashSet<>();
        private final List<UmIr.AccessWidener> accessWideners = new ArrayList<>();
        private final List<UmIr.Provided> provides = new ArrayList<>();
        /**
         * 逐段「原件里写了多少条」——对账的<b>分母</b>。
         *
         * <p>只在读原件的那一处数（{@code fabric.mod.json} 的 section 与数组长度、mixin 配置声明的条数），
         * 不从产出的 IR 反推：从产出侧累加出来的分母与分子必然相等，那条对账等于没做。
         */
        private final Map<GapLedger.Segment, Integer> declaredCounts =
                new java.util.EnumMap<>(GapLedger.Segment.class);
        private UmIr.Side side = UmIr.Side.BOTH;

        Session(SourceJar jar, MappingProfile profile) throws IOException {
            this.jar = jar;
            this.root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(jar.requireEntry(MOD_JSON_ENTRY));
        }

        Outcome run() {
            Outcome shapeFailure = rejectNonObjectRoot();
            if (shapeFailure != null) {
                return shapeFailure;
            }
            Outcome earlyFailure = validateIdentity();
            if (earlyFailure != null) {
                return earlyFailure;
            }
            // 版本闸门必须早于任何内容转换：1.21 的制品不该先崩在 access widener 上再谈版本。
            // 实测代价——ferritecore-7.0.3-fabric 曾在 convertAccessWidener 里抛 NPE，而版本判定排在它后面，
            // 于是外部脚本读到的结论是「加载器崩了」而不是「这个制品是 1.21 的」。
            Outcome versionFailure = enforceTargetVersion();
            if (versionFailure != null) {
                return versionFailure;
            }
            Set<String> known = new java.util.LinkedHashSet<>(PRESENTATIONAL_KEYS);
            known.addAll(DEPENDENCY_SECTION_KEYS);
            known.addAll(Set.of("schemaVersion", "id", "version", "entrypoints", "mixins", "environment"));
            // jars 是「这个制品里还装了嵌套 jar」的声明键。SourceJar 只是把内层容器摊平暴露，
            // 内层 jar 自己的 fabric.mod.json / mixin / 入口点一条都没进转换——所以这里既不拒绝也不静默：
            // 逐个内层容器记一条 NESTED_JAR_UNSUPPORTED 缺口，制品能不能过由台账说话。
            known.add("jars");
            // provides 是**生效字段**，不是未映射键：fabric-api 就是靠 provides["fabric"] 给整个生态供货的。
            // 把它记成缺口会把我们自己的债记到模组头上（假缺口），而且下游永远看不到供货关系。
            known.add("provides");
            convertProvides();
            recordNestedJars();
            // accessWidener 是生效声明：读到就解析并填 Identity.accessWideners，不是未映射键。
            known.add("accessWidener");
            side = readEnvironment();
            rejectUnknownTopLevelKeys(known);
            convertAccessWidener();
            // 每一段前后各取一次 unmapped 长度：差值就是这一段产生的声明条数。段与段之间没有交叠，
            // 所以这是「这一段写了几条」，不是「整个套件一共几条」。
            int beforeEntrypoints = unmapped.size();
            convertEntrypoints();
            int entrypointGaps = gapCountSince(beforeEntrypoints);
            // mixin 那一段的缺口是**段内明细**（配置键 / mixin 类 / 注入点各自的记账）：
            // 一份配置声明要么产出一份 `MixinConfig`，要么整件拒绝，所以段级的缺口恒为 0。
            // 段内那些条目不参与 `mixins` 段等式——它们不是 1:1（一个 @Inject(method="a;b") 合法地
            // 产出两个注入目标），硬凑进来只会把正常制品判成账不平。
            convertMixins();
            int beforeDependencies = unmapped.size();
            convertDependencies();
            int dependencyGaps = gapCountSince(beforeDependencies);

            GapLedger.Split split = GapLedger.split(unmapped, metadataKeys);
            if (!split.blocked().isEmpty()) {
                // 审核 IR 只装「导致这次拒绝的声明」（blocked），不装观察项：观测不是制品声明，
                // 塞进 unmappedDeclarations 等于替制品伪造一条它没写的东西（见 AGENTS「观测不许挤进声明通道」）。
                UmIr.Mod audit = assemble(split.blocked());
                String blockedEvidence = split.blocked().size() + " 条，首个是 \""
                        + split.blocked().get(0).declaration() + "\"";
                LoadRefusal refusal = Refusals.capabilityGap(
                        "fabric-converter",
                        "还有未登记能力缺口码的声明：不许编码，也不许静默跳过，只能拒绝",
                        "CLS-006",
                        Refusals.UNMAPPED_DECLARATIONS,
                        jar.fileName(),
                        dev.unimute.failure.RefusalDetails.summarise(
                                "存在 " + blockedEvidence + " 既没有已登记的缺口码、也无法承载的声明，按 CLS-006 拒绝加载",
                                split.blocked().stream()
                                        .map(item -> new dev.unimute.failure.RefusalDetails.Item(
                                                Refusals.UNMAPPED_DECLARATIONS, item.declaration(),
                                                item.declaration() + " @ " + item.pointer(),
                                                item.reason()))
                                        .toList()));
                return new Outcome.Refused(refusal, Optional.of(audit));
            }
            // 分母与分子出自不同来源：declared 是读 fabric.mod.json / mixin 配置时数出来的条数，
            // 分子由 GapLedger.reconcile 从 IR 现数并加上本段的缺口条数。
            GapLedger.DeclarationSurface surface = new GapLedger.DeclarationSurface(
                    declaredCounts,
                    Map.of(
                            GapLedger.Segment.ENTRYPOINTS, entrypointGaps,
                            GapLedger.Segment.DEPENDENCIES, dependencyGaps,
                            GapLedger.Segment.MIXIN_CONFIGS, 0),
                    Map.of(),
                    Map.of());
            return new Outcome.Converted(assemble(List.of()), split.gaps(), split.notes(), "FRESH", surface);
        }

        /** 从 {@code from} 到当前末尾新增的、会被 {@link GapLedger} 判成能力缺口（不是观测）的条数。 */
        private int gapCountSince(int from) {
            int count = 0;
            for (int index = from; index < unmapped.size(); index++) {
                if (GapLedger.kindOf(unmapped.get(index).declaration(), metadataKeys) == GapLedger.Kind.GAP) {
                    count++;
                }
            }
            return count;
        }

        /**
         * {@code fabric.mod.json} 的 {@code provides}：别名供货声明。
         *
         * <p>三条判据（主 2026-11-29）：① 它是生效字段，不许记成缺口；② 非法 id 不许静默丢掉，
         * 按模组元数据畸形拒绝并给出原始字符串；③ 声明自己的 id 属于自依赖，按环依赖口径拒绝，
         * 不在转换层私自吞掉。
         */
        private void convertProvides() {
            com.fasterxml.jackson.databind.JsonNode declared = root.get("provides");
            List<com.fasterxml.jackson.databind.JsonNode> items = new ArrayList<>();
            java.util.Optional.ofNullable(declared)
                    .filter(node -> !node.isNull())
                    .filter(com.fasterxml.jackson.databind.JsonNode::isArray)
                    .ifPresent(node -> node.forEach(items::add));
            java.util.Optional.ofNullable(declared)
                    .filter(node -> !node.isNull())
                    .filter(node -> !node.isArray())
                    .ifPresent(node -> {
                refuseModDefect(
                        "fabric.mod.json 的 provides 必须是字符串数组，实际是 " + node.getNodeType(),
                        List.of(MOD_JSON_ENTRY + "#/provides"),
                        "MOD_METADATA_INVALID");
                    });
            String ownId = textual("id").orElse("");
            List<String> seen = new ArrayList<>();
            for (com.fasterxml.jackson.databind.JsonNode item : items) {
                if (!item.isTextual()) {
                    refuseModDefect(
                            "fabric.mod.json 的 provides 里有一项不是字符串（" + item.getNodeType() + "）",
                            List.of(MOD_JSON_ENTRY + "#/provides"),
                            "MOD_METADATA_INVALID");
                }
                String id = item.asText();
                if (!PROVIDED_ID.matcher(id).matches()) {
                    refuseModDefect(
                            "fabric.mod.json 的 provides 声明了非法 modId \"" + id + "\"："
                                    + "Fabric 的 modId 只允许小写字母、数字、下划线与连字符，长度 2–64",
                            List.of(MOD_JSON_ENTRY + "#/provides"),
                            "MOD_METADATA_INVALID");
                }
                if (id.equals(ownId)) {
                    refuseModDefect(
                            "fabric.mod.json 的 provides 声明了自己的 id \"" + id
                                    + "\"：自供货等于自依赖，按 DEPENDENCY_CYCLE 的口径拒绝，不静默丢弃",
                            List.of(MOD_JSON_ENTRY + "#/provides"),
                            "MOD_METADATA_INVALID");
                }
                if (seen.contains(id)) {
                    continue;
                }
                seen.add(id);
                provides.add(new UmIr.Provided(id, new UmIr.Origin(SOURCE_LOADER, MOD_JSON_ENTRY, "#/provides/" + id)));
            }
        }

        /** 目标版本闸门：对不上立刻拒绝，判不了记一条缺口（缺口是债，不是通过）。 */
        private Outcome enforceTargetVersion() {
            TargetVersion verdict = TargetVersion.decide(
                    dependencyClauses("depends", "minecraft"),
                    "fabric",
                    dependencyRange("depends", "fabricloader"),
                    MOD_JSON_ENTRY);
            if (verdict instanceof TargetVersion.Mismatch mismatch) {
                return modDefect(
                        jar,
                        Optional.empty(),
                        "目标版本闸门拒绝： " + mismatch.detail(),
                        List.of(MOD_JSON_ENTRY + "#/depends/minecraft"),
                        Refusals.TARGET_VERSION_MISMATCH);
            }
            if (verdict instanceof TargetVersion.Unparseable unparseable) {
                // 声明了但语法坏：这是制品写坏了，不是「我们没实现」。原文必须贴出来。
                return modDefect(
                        jar,
                        Optional.empty(),
                        "目标版本闸门拒绝：制品声明的 minecraft 版本范围语法不合法，原文 \""
                                + unparseable.raw() + "\"，读不懂的子句 " + unparseable.clauses()
                                + "（本加载器只解析点分数字端点与 [ ] ( ) 区间符号）",
                        List.of(MOD_JSON_ENTRY + "#/depends/minecraft"),
                        dev.unimute.depend.DependencyGraph.CODE_DEPENDENCY_RANGE_UNPARSEABLE);
            }
            if (verdict instanceof TargetVersion.Undeclared undeclared) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "mc-version-undeclared",
                        MOD_JSON_ENTRY + "#/depends/minecraft",
                        undeclared.detail()));
            }
            return null;
        }

        /**
         * 根不是 JSON 对象时先报形态：以数组或标量为根的元数据没有 schemaVersion/id/version 可读，
         * 判「缺少 schemaVersion」会把「形态不对」说成「缺字段」，复查者会去补一个根本无处可补的字段。
         */
        private Outcome rejectNonObjectRoot() {
            if (root.isObject()) {
                return null;
            }
            return modDefect(
                    jar,
                    Optional.empty(),
                    "fabric.mod.json 的根必须是对象（JSON object），实际是 " + root.getNodeType()
                            + "：以数组或标量为根的元数据没有 schemaVersion/id/version 可读，是形态错误而不是缺字段",
                    List.of(MOD_JSON_ENTRY + "#"),
                    "MOD_METADATA_ROOT_NOT_OBJECT");
        }

        /** 身份与 schemaVersion 是构造 IR 的前提，失败早退。 */
        private Outcome validateIdentity() {
            com.fasterxml.jackson.databind.JsonNode schemaVersion = root.get("schemaVersion");
            if (schemaVersion == null) {
                return modDefect(
                        jar,
                        Optional.empty(),
                        "fabric.mod.json 缺少必填字段 schemaVersion",
                        List.of(MOD_JSON_ENTRY + "#/schemaVersion"),
                        "MOD_METADATA_MISSING_FIELD");
            }
            if (!schemaVersion.isInt() || schemaVersion.asInt() != 1) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "schemaVersion=" + schemaVersion,
                        MOD_JSON_ENTRY + "#/schemaVersion",
                        "v1 只支持 schemaVersion=1"));
            }
            Optional<String> id = textual("id");
            if (id.isEmpty()) {
                return modDefect(
                        jar,
                        Optional.empty(),
                        "fabric.mod.json 缺少必填字段 id（或类型不是字符串）",
                        List.of(MOD_JSON_ENTRY + "#/id"),
                        "MOD_METADATA_MISSING_FIELD");
            }
            Optional<String> version = textual("version");
            if (version.isEmpty()) {
                return modDefect(
                        jar,
                        Optional.empty(),
                        "fabric.mod.json 缺少必填字段 version（或类型不是字符串）",
                        List.of(MOD_JSON_ENTRY + "#/version"),
                        "MOD_METADATA_MISSING_FIELD");
            }
            return null;
        }

        /**
         * {@code environment} 就是 Fabric 的侧别声明，直接落成 {@link UmIr.Side}：{@code "*"}（缺省）两侧都加载，
         * {@code "client"} / {@code "server"} 单侧可见。只接受这三个取值——其余取值不是 Fabric 定义的侧别，
         * 记入未映射声明（CLS-006）并拒绝加载，不按“猜测它大概是什么”处理。
         */
        private UmIr.Side readEnvironment() {
            com.fasterxml.jackson.databind.JsonNode node = root.get("environment");
            if (node == null) {
                return UmIr.Side.BOTH;
            }
            if (node.isTextual()) {
                String declared = node.asText();
                if ("*".equals(declared)) {
                    return UmIr.Side.BOTH;
                }
                if ("client".equals(declared)) {
                    return UmIr.Side.CLIENT;
                }
                if ("server".equals(declared)) {
                    return UmIr.Side.SERVER;
                }
            }
            unmapped.add(new UmIr.UnmappedDeclaration(
                    "environment=" + node,
                    MOD_JSON_ENTRY + "#/environment",
                    "Fabric 的 environment 只有 \"*\" / \"client\" / \"server\" 三个取值，其余取值没有可判定的侧别语义"));
            return UmIr.Side.BOTH;
        }

        /**
         * 记一条「这个键我们没映射」：键不是未映射声明，走能力缺口台账而不是 CLS-006 的硬拒通道。
         *
         * <p>同时把声明名登记进 {@link #metadataKeys}——身份由产出点给出，{@link GapLedger} 不再按名字猜。
         * 猜不全的代价是实测过的：形态不在前缀表里的键（`mixinConfig.parent`）会让整件制品被拒。
         */
        private void unsupportedMetadataKey(String declaration, String pointer, String detail) {
            metadataKeys.add(declaration);
            unmapped.add(new UmIr.UnmappedDeclaration(declaration, pointer, detail));
        }

        private void rejectUnknownTopLevelKeys(Set<String> known) {
            for (String key : fieldNames()) {
                if (!known.contains(key)) {
                    unsupportedMetadataKey(key, MOD_JSON_ENTRY + "#/" + key, "v1 没有该元数据键的映射");
                }
            }
        }

        /**
         * 逐个登记内层 jar：留痕，但按容器在制品里的实际形态留痕。
         *
         * <p>只写 {@code jars: ["a.jar"]} 而不提，会让一个「本体只有内层模组」的制品看起来零声明却干净
         * （fabric-api 就是这种形态：外层没有入口点，模组全在内层），所以每条都要出现在未承载清单里。
         *
         * <p><b>但「留痕」不等于「记缺口」</b>：{@link NestedModules#collect} 会真的把带描述符的内层容器
         * 展开并逐个转换，把随包库跳过并写 OBSERVATION。此前这里对每一条 {@code jars} 声明无条件写
         * 「模组声明不进入转换、运行时不可用」——那是一句与产品行为相反的自述（债记在没人欠的账上，
         * 而真正转换过的内层模组被说成不可用）。现在三种形态分开：缺少条目 → 拒绝；带描述符 → 观测；
         * 不带描述符 → 观测；容器本身解不开 → 才是缺口。
         */
        private void recordNestedJars() {
            com.fasterxml.jackson.databind.JsonNode declared = root.path("jars");
            if (declared.isArray()) {
                recordEachNestedJar(declared);
            } else if (!declared.isMissingNode() && !declared.isNull()) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "nested-jar:<malformed>",
                        MOD_JSON_ENTRY + "#/jars",
                        "jars 必须是容器路径数组，实际是 " + declared.getNodeType() + "，内层模组无法逐个登记"));
            }
        }

        /** 逐个内层容器登记：没有容器时遍历空数组，什么都不会发生，不需要早返回。 */
        private void recordEachNestedJar(com.fasterxml.jackson.databind.JsonNode declared) {
            for (int index = 0; index < declared.size(); index++) {
                com.fasterxml.jackson.databind.JsonNode item = declared.get(index);
                String path = item.isTextual() ? item.asText() : item.path("file").asText("");
                if (path.isBlank()) {
                    unmapped.add(new UmIr.UnmappedDeclaration(
                            "nested-jar:<malformed>",
                            MOD_JSON_ENTRY + "#/jars/" + index,
                            "jars 第 " + (index + 1) + " 项既不是容器路径字符串，也没有 file 字段"));
                    continue;
                }
                recordNestedJarEntry(path, index);
            }
        }

        /**
         * 一条 {@code jars} 声明的实际结局：容器缺失是制品缺陷，解不开是能力缺口，能读就按有没有
         * 自己的描述符分成「由 {@link NestedModules} 展开后单独转换」与「随包依赖库」两条观测。
         */
        private void recordNestedJarEntry(String path, int index) {
            String pointer = MOD_JSON_ENTRY + "#/jars/" + index;
            if (!jar.has(path)) {
                refuseModDefect(
                        "fabric.mod.json 的 jars 声明了内层容器 " + path + "，制品里没有这个条目："
                                + "声明与制品不一致，无法判定内层模组是否存在",
                        List.of(pointer, path),
                        "MOD_METADATA_MISSING");
            }
            Optional<SourceJar> nested = jar.sub(path);
            if (nested.isEmpty()) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "nested-jar:" + path,
                        pointer,
                        "内层容器 " + path + " 拿不到视图：它不在我们的嵌套容器根（META-INF/jars/、META-INF/jarjar/）下，"
                                + "或者按 zip 解不开。两种情形我们都读不到里面的模组描述符，"
                                + "内层模组无法逐个登记——这是我们的能力缺口，不是制品的缺陷"));
                return;
            }
            if (hasModDescriptor(nested.get())) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "nested-jar-expanded:" + path,
                        pointer,
                        "内层容器 " + path + " 自带模组描述符，由 NestedModules 展开后作为独立模组单独转换；"
                                + "本条只是留痕，外层制品的未承载声明里没有它的部分"));
                return;
            }
            unmapped.add(new UmIr.UnmappedDeclaration(
                    "nested-library:" + path,
                    pointer,
                    "内层容器 " + path + " 没有自己的模组描述符，是随包依赖库：它没有模组声明需要转换，"
                            + "所以既不进缺口也不进对账"));
        }

        /** 该容器自己的模组描述符条目；只要有任意一种加载器的描述符就算一个模组。 */
        private static boolean hasModDescriptor(SourceJar nested) {
            return nested.has(LoaderClaims.FABRIC_DESCRIPTOR)
                    || nested.has(LoaderClaims.NEOFORGE_DESCRIPTOR)
                    || nested.has(LoaderClaims.FORGE_DESCRIPTOR);
        }

        /**
         * 读 {@code depends.<modId>} 的全部子句：字符串就是一条，字符串数组按「任一条成立」逐条返回。
         * 其它形态返回空表，交给依赖映射报缺口——判不了就不在这里猜。
         */
        private List<String> dependencyClauses(String section, String modId) {
            com.fasterxml.jackson.databind.JsonNode value = root.path(section).path(modId);
            if (value.isTextual()) {
                return List.of(value.asText());
            }
            if (!value.isArray()) {
                return List.of();
            }
            List<String> clauses = new ArrayList<>();
            for (com.fasterxml.jackson.databind.JsonNode item : value) {
                if (!item.isTextual()) {
                    return List.of();
                }
                clauses.add(item.asText());
            }
            return List.copyOf(clauses);
        }

        /** 读 {@code depends.<modId>} 的范围文本；不是字符串（数组或对象）时给 {@code null}，交给依赖映射报缺口。 */
        private String dependencyRange(String section, String modId) {
            com.fasterxml.jackson.databind.JsonNode value = root.path(section).path(modId);
            return value.isTextual() ? value.asText() : null;
        }

        /**
         * 读 {@code accessWidener}：AW 是生效声明，逐条填进 {@code Identity.accessWideners}。
         *
         * <p>本加载器不认识的修饰符行（v2 的 {@code transitive-*}）不猜语义，按 {@code accessWidener}
         * 记一条未承载声明——它挂着 {@code ACCESS_WIDENER_UNSUPPORTED}，属于可见的能力缺口而不是静默忽略。
         */
        /**
         * 没有 {@code accessWidener} 键的制品就是没有放宽需求，不需要报告——「有没有」由 {@code ifPresent}
         * 表达，不再写一个空分支；键存在但条目缺失时进入下面的拒绝分支。
         */
        private void convertAccessWidener() {
            textual("accessWidener").ifPresent(this::convertAccessWidenerEntry);
        }

        private void convertAccessWidenerEntry(String entry) {
            if (!jar.has(entry)) {
                refuseModDefect(
                        "fabric.mod.json 声明了 accessWidener \"" + entry + "\"，但制品里没有该条目：访问放宽无法生效",
                        List.of(MOD_JSON_ENTRY + "#/accessWidener", entry),
                        "ACCESS_WIDENER_INVALID");
                return;
            }
            AccessWidenerFile.Outcome parsed =
                    AccessWidenerFile.parse(entry, new String(jar.requireEntry(entry), java.nio.charset.StandardCharsets.UTF_8));
            if (parsed instanceof AccessWidenerFile.Outcome.Refused refused) {
                refuseModDefect(
                        "access widener 文件不可解析：" + refused.detail(),
                        List.of(entry + "#line " + refused.line()),
                        "ACCESS_WIDENER_INVALID");
                return;
            }
            AccessWidenerFile.Outcome.Parsed ok = (AccessWidenerFile.Outcome.Parsed) parsed;
            accessWideners.add(new UmIr.AccessWidener(
                    entry,
                    new UmIr.Origin(SOURCE_LOADER, jar.qualify(entry), entry + "#declarations"),
                    ok.declarations()));
            if (!ok.namespace().isEmpty() && !runtimeNamespace(ok.namespace())) {
                // 命名空间不是运行期那一套：宿主索引按运行期命名空间建，这份 AW 的目标名在索引里不存在。
                // 记成未承载声明（同一条也进缺口台账），而不是当成已经承载——那是把「应用不上」说成「应用了」。
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "accessWidener.namespace=" + ok.namespace(),
                        entry + "#namespace",
                        "访问放宽的命名空间是 \"" + ok.namespace() + "\"，而宿主索引是 "
                                + profile.runtimeNamespace() + "："
                                + "该文件里的目标名在本加载器的索引里不存在，访问放宽无法应用"));
            }
            for (String unsupported : ok.unsupportedLines()) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "accessWidener",
                        entry + "#" + unsupported,
                        "该 access widener 行使用了本加载器未实现的修饰符，语义不明，按能力缺口记账而不是猜"));
            }
        }

        /** 这个命名空间是不是「运行期那一套」：本档案的运行期命名空间，或档案声明过的恒等别名。 */
        private boolean runtimeNamespace(String namespace) {
            return namespace.equals(profile.runtimeNamespace()) || profile.identityAliases().contains(namespace);
        }

        private void convertEntrypoints() {
            com.fasterxml.jackson.databind.JsonNode node = root.get("entrypoints");
            if (node != null) {
                if (!node.isObject()) {
                    refuseModDefect(
                            "fabric.mod.json 的 entrypoints 必须是对象（键为入口点插槽，值为类名或类名数组）",
                            List.of(MOD_JSON_ENTRY + "#/entrypoints"),
                            "MOD_METADATA_INVALID");
                }
                for (Map.Entry<String, com.fasterxml.jackson.databind.JsonNode> section :
                        new TreeMap<>(asMap(node)).entrySet()) {
                    SlotContract contract = SLOTS.get(section.getKey());
                    if (contract == null) {
                        // 不认识的插槽整段记一条缺口：原件这一段的「条数」就是 1（一个 section 一条账）。
                        declaredCounts.merge(GapLedger.Segment.ENTRYPOINTS, 1, Integer::sum);
                        // 声明名带 `-slot`：`entrypoints.<slot>` 这个前缀还承载着「插槽认识、但值形态/适配器
                        // 不支持」那几支，按前缀分码会把它们误判成「插槽不认识」（真实回归：adapter="kotlin"）。
                        unsupportedMetadataKey(
                                "entrypoints-slot." + section.getKey(),
                                MOD_JSON_ENTRY + "#/entrypoints/" + section.getKey(),
                                "v1 未定义的入口点键，插槽由加载器定义：这个钩子不会被调用（加载器能力缺口），制品照常装载");
                        continue;
                    }
                    declaredCounts.merge(
                            GapLedger.Segment.ENTRYPOINTS, declaredEntrypointValues(section.getValue()), Integer::sum);
                    addEntrypointValues(section.getKey(), contract, section.getValue());
                }
            }
        }

        /** 一条入口点 section 在原件里写了几条：字符串是 1 条，数组按元素数，其余形态整段只算 1 条（它记一条缺口）。 */
        private static int declaredEntrypointValues(com.fasterxml.jackson.databind.JsonNode values) {
            return values.isArray() ? values.size() : 1;
        }

        private void addEntrypointValues(
                String key, SlotContract contract, com.fasterxml.jackson.databind.JsonNode values) {
            if (values.isTextual()) {
                addEntrypoint(key, 0, contract, values.asText());
                return;
            }
            if (!values.isArray()) {
                // 与「不认识的插槽」分开命名：那条是 `entrypoints.<slot>`（GapLedger 给它自己的码），
                // 这条是「插槽认识、但值写法不支持」，仍属元数据键未映射。
                unsupportedMetadataKey(
                        "entrypoints-shape." + key,
                        MOD_JSON_ENTRY + "#/entrypoints/" + key,
                        "v1 只支持字符串或字符串数组形式的入口点声明");
                return;
            }
            for (int index = 0; index < values.size(); index++) {
                com.fasterxml.jackson.databind.JsonNode value = values.get(index);
                if (value.isObject()) {
                    // Fabric Loader 0.15+ 的对象形式：{@code {"value": "类名", "adapter": "default"}}。
                    // {@code adapter} 缺省与 "default" 都等价于字符串形式（同一个默认适配器），
                    // 把它们记成缺口是**我们比上游更严**：正常制品的钩子会因此背上一条债。
                    // 只有真的换了适配器（Kotlin 等）才是我们没实现的那一类。
                    String adapter = value.path("adapter").asText("default");
                    String className = value.path("value").asText("");
                    if (!"default".equals(adapter)) {
                        unsupportedMetadataKey(
                                "entrypoints." + key + "[" + index + "]",
                                MOD_JSON_ENTRY + "#/entrypoints/" + key + "/" + index,
                                "入口点声明用了 adapter=\"" + adapter + "\"：v1 只有默认适配器，"
                                        + "这条钩子不会按该适配器被调用（加载器能力缺口）");
                        continue;
                    }
                    if (className.isBlank()) {
                        refuseModDefect(
                                "fabric.mod.json 的 entrypoints." + key + "[" + index + "] 对象形式缺少 value",
                                List.of(MOD_JSON_ENTRY + "#/entrypoints/" + key + "/" + index),
                                "MOD_METADATA_INVALID");
                    }
                    addEntrypoint(key, index, contract, className);
                    continue;
                }
                if (!value.isTextual()) {
                    unsupportedMetadataKey(
                            "entrypoints." + key + "[" + index + "]",
                            MOD_JSON_ENTRY + "#/entrypoints/" + key + "/" + index,
                            "v1 只支持字符串与 {value, adapter} 两种入口点声明形态");
                    continue;
                }
                addEntrypoint(key, index, contract, value.asText());
            }
        }

        private void addEntrypoint(String key, int index, SlotContract contract, String className) {
            String pointer = "/entrypoints/" + key + "/" + index;
            if (className.contains("::")) {
                addMethodReferenceEntrypoint(key, index, contract, className, pointer);
                return;
            }
            String classEntry = className.replace('.', '/') + ".class";
            if (!jar.has(classEntry)) {
                refuseModDefect(
                        "入口点类 " + className + " 在制品中不存在（" + classEntry + "）",
                        List.of(MOD_JSON_ENTRY + "#" + pointer, classEntry),
                        dev.unimute.failure.Refusals.ENTRYPOINT_CLASS_ABSENT);
                return;
            }
            entrypoints.add(new UmIr.Entrypoint(
                    contract.slot(),
                    className,
                    contract.methodName(),
                    contract.descriptor(),
                    contract.sourceInterface(),
                    classEntry,
                    new UmIr.Origin(SOURCE_LOADER, jar.qualify(MOD_JSON_ENTRY), pointer)));
        }

        /**
         * {@code mixins} 的两种写法都收：字符串路径，以及 Fabric Loader 0.15+ 的对象形式
         * {@code {"config": "<路径>", "environment": "*" | "client" | "server"}}。对象形式的 environment
         * 只收窄该配置下各类的 {@link UmIr.MixinClass#side()}，不改模组级 {@link UmIr.Mod#side()}；
         * 同一份配置被多条声明指向时语义是并集（客户端 + 服务端 = 两侧），按路径合并后只转换一次。
         */
        private void convertMixins() {
            com.fasterxml.jackson.databind.JsonNode node = root.get("mixins");
            if (node != null) {
                if (!node.isArray()) {
                    refuseModDefect(
                            "fabric.mod.json 的 mixins 必须是数组",
                            List.of(MOD_JSON_ENTRY + "#/mixins"),
                            "MOD_METADATA_INVALID");
                    return;
                }
                Map<String, MixinEntry> entries = new TreeMap<>();
                for (int index = 0; index < node.size(); index++) {
                    readMixinEntry(node.get(index), index).ifPresent(
                            entry -> entries.merge(entry.config(), entry, MixinEntry::mergedWith));
                }
                // 同一份配置被多条声明指向时合并成一份（上游语义），所以分母按**不同配置路径**数：
                // 数成数组长度的话，重复声明一份配置的正常制品会被判成账不平。
                declaredCounts.put(GapLedger.Segment.MIXIN_CONFIGS, entries.size());
                for (MixinEntry entry : entries.values()) {
                    convertMixinConfig(entry.config(), entry.index(), entry.environment());
                }
            }
        }

        /** 一条 {@code mixins} 声明：配置路径、它在数组里的下标（定位指针用）、以及它收窄到的侧别。 */
        private record MixinEntry(String config, int index, UmIr.Side environment) {
            MixinEntry mergedWith(MixinEntry other) {
                return new MixinEntry(
                        config,
                        Math.min(index, other.index),
                        environment == other.environment ? environment : UmIr.Side.BOTH);
            }
        }

        private Optional<MixinEntry> readMixinEntry(com.fasterxml.jackson.databind.JsonNode entry, int index) {
            String pointer = MOD_JSON_ENTRY + "#/mixins/" + index;
            if (entry.isTextual()) {
                return Optional.of(new MixinEntry(entry.asText(), index, UmIr.Side.BOTH));
            }
            if (!entry.isObject()) {
                refuseModDefect(
                        "mixins[" + index + "] 必须是配置路径字符串或 {\"config\": ..., \"environment\": ...} 对象",
                        List.of(pointer),
                        "MOD_METADATA_INVALID");
                return Optional.empty();
            }
            for (String key : new TreeMap<>(asMap(entry)).keySet()) {
                if (!MIXIN_ENTRY_KEYS.contains(key)) {
                    unsupportedMetadataKey(
                            "mixins[" + index + "]." + key,
                            pointer + "/" + key,
                            "v1 没有 mixins 对象形式对该键的映射，无法判定它是否改变注入集合");
                }
            }
            com.fasterxml.jackson.databind.JsonNode config = entry.get("config");
            if (config == null || !config.isTextual() || config.asText().isBlank()) {
                refuseModDefect(
                        "mixins[" + index + "] 的对象形式缺少非空字符串字段 config",
                        List.of(pointer + "/config"),
                        "MOD_METADATA_INVALID");
                return Optional.empty();
            }
            return Optional.of(new MixinEntry(config.asText(), index, readMixinEntryEnvironment(entry, index)));
        }

        /**
         * 对象形式的 {@code environment}：Fabric 只定义 {@code "*"} / {@code "client"} / {@code "server"}，
         * 缺省等价于 {@code "*"}。其余取值不是 Fabric 定义的侧别，记入未映射（CLS-006）并拒绝加载——
         * 这是我们没有侧别语义，不是模组写坏了。
         */
        private UmIr.Side readMixinEntryEnvironment(com.fasterxml.jackson.databind.JsonNode entry, int index) {
            com.fasterxml.jackson.databind.JsonNode declared = entry.get("environment");
            if (declared == null) {
                return UmIr.Side.BOTH;
            }
            if (declared.isTextual()) {
                String value = declared.asText();
                if ("*".equals(value)) {
                    return UmIr.Side.BOTH;
                }
                if ("client".equals(value)) {
                    return UmIr.Side.CLIENT;
                }
                if ("server".equals(value)) {
                    return UmIr.Side.SERVER;
                }
            }
            unmapped.add(new UmIr.UnmappedDeclaration(
                    "mixins[" + index + "].environment=" + declared,
                    MOD_JSON_ENTRY + "#/mixins/" + index + "/environment",
                    "mixins 对象形式的 environment 只有 \"*\" / \"client\" / \"server\" 三个取值，"
                            + "其余取值没有可判定的侧别语义"));
            return UmIr.Side.BOTH;
        }

        private void convertMixinConfig(String configEntry, int index, UmIr.Side entryEnvironment) {
            String originPointer = "/mixins/" + index;
            if (!jar.has(configEntry)) {
                refuseModDefect(
                        "Mixin 配置 " + configEntry + " 在制品中不存在",
                        List.of(MOD_JSON_ENTRY + "#" + originPointer, configEntry),
                        "MIXIN_CONFIG_ABSENT");
                return;
            }
            com.fasterxml.jackson.databind.JsonNode config;
            try {
                config = new com.fasterxml.jackson.databind.ObjectMapper().readTree(jar.requireEntry(configEntry));
            } catch (IOException e) {
                refuseModDefect(
                        "Mixin 配置 " + configEntry + " 不是合法 JSON: " + e.getMessage(),
                        List.of(configEntry),
                        "MIXIN_CONFIG_UNREADABLE");
                return;
            }
            if (!config.isObject()) {
                refuseModDefect(
                        "Mixin 配置 " + configEntry + " 的根必须是对象（JSON object），实际是 " + config.getNodeType()
                                + "：数组或标量根没有 package/mixins 可读，是形态错误而不是缺字段",
                        List.of(configEntry + "#"),
                        "MIXIN_CONFIG_ROOT_NOT_OBJECT");
            }
            config = inheritParent(config, configEntry);
            rejectUnsupportedMixinKeys(config, configEntry);
            readMixinVersionGates(config, configEntry);

            com.fasterxml.jackson.databind.JsonNode packageNode = config.get("package");
            if (packageNode == null || !packageNode.isTextual() || packageNode.asText().isBlank()) {
                refuseModDefect(
                        "Mixin 配置 " + configEntry + " 缺少必填字段 package",
                        List.of(configEntry + "#/package"),
                        "MIXIN_CONFIG_MISSING_FIELD");
                return;
            }
            String packageName = packageNode.asText();
            loadRefMap(config, configEntry);
            boolean required = resolveRequired(config, configEntry);
            RequiredCount requiredCount = resolveRequiredCount(config, configEntry);
            List<UmIr.MixinClass> mixinClasses = new ArrayList<>();
            Map<String, String> declaredIn = new TreeMap<>();
            for (String listKey : MIXIN_CLASS_LISTS) {
                readMixinList(
                        configEntry, packageName, listKey, config, declaredIn, mixinClasses, entryEnvironment,
                        requiredCount);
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
                    requiredCount.value(),
                    ignoredKeys(config),
                    List.copyOf(mixinClasses),
                    new UmIr.Origin(SOURCE_LOADER, jar.qualify(configEntry), originPointer),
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
        private boolean resolveRequired(com.fasterxml.jackson.databind.JsonNode config, String configEntry) {
            boolean required = false;
            com.fasterxml.jackson.databind.JsonNode declared = config.get("required");
            if (declared != null) {
                if (!declared.isBoolean()) {
                    refuseModDefect(
                            "Mixin 配置 " + configEntry + " 的 required 必须是布尔值",
                            List.of(configEntry + "#/required"),
                            "MIXIN_CONFIG_INVALID");
                }
                required = declared.asBoolean();
            }
            com.fasterxml.jackson.databind.JsonNode injectors = config.get("injectors");
            if (injectors != null) {
                if (!injectors.isObject()) {
                    refuseModDefect(
                            "Mixin 配置 " + configEntry + " 的 injectors 必须是对象",
                            List.of(configEntry + "#/injectors"),
                            "MIXIN_CONFIG_INVALID");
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
         *
         * <p>返回值带上「这个数是制品写的还是我们填的」：写在证据行里的一句话不能把我们的缺省冒充成制品的声明。
         * 见 {@link RequiredCount}。
         */
        private RequiredCount resolveRequiredCount(
                com.fasterxml.jackson.databind.JsonNode config, String configEntry) {
            java.util.Optional<com.fasterxml.jackson.databind.JsonNode> injectors =
                    java.util.Optional.ofNullable(config.get("injectors"))
                            .filter(com.fasterxml.jackson.databind.JsonNode::isObject);
            if (injectors.isEmpty()) {
                return new RequiredCount(0, false);
            }
            com.fasterxml.jackson.databind.JsonNode declared = injectors.get().get("defaultRequire");
            if (declared == null) {
                return new RequiredCount(0, false);
            }
            return new RequiredCount(requireCountOf(declared, configEntry), true);
        }

        /**
         * 计数要求的值与来源。两条来源在证据行里必须分开说：制品写了 {@code injectors.defaultRequire} 就引它的原文，
         * 没写就明说这个数是我们按上游缺省填的——合成一句「配置的 defaultRequire = 0」等于替制品署名一条它没写过的声明，
         * 模组作者照着复核会找不到那一行。
         *
         * @param value 落到 {@link UmIr.MixinConfig#requiredCount()} 的实际计数要求
         * @param declaredByArtifact 制品的 Mixin 配置里写了 {@code injectors.defaultRequire} 这个键
         */
        private record RequiredCount(int value, boolean declaredByArtifact) {

            /** 证据行里那半句：谁给出的这个数。 */
            String evidence(String configEntry) {
                return declaredByArtifact
                        ? "制品在 " + configEntry + " 里写了 injectors.defaultRequire = " + value
                        : "制品没有写 injectors.defaultRequire，计数要求 0 是我们按上游缺省填的"
                                + "（MixinConfig.java 的 defaultRequireValue 缺省 0），制品没有声明过";
            }
        }

        /** 读出来的计数要求：非整数是配置写坏（拒绝并点名键），负数按上游「用默认值」折成 0。 */
        private int requireCountOf(com.fasterxml.jackson.databind.JsonNode declared, String configEntry) {
            if (!declared.isIntegralNumber()) {
                    refuseModDefect(
                            "Mixin 配置 " + configEntry + " 的 injectors.defaultRequire 必须是整数",
                            List.of(configEntry + "#/injectors/defaultRequire"),
                            "MIXIN_CONFIG_INVALID");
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
        private void readMixinVersionGates(com.fasterxml.jackson.databind.JsonNode config, String configEntry) {
            com.fasterxml.jackson.databind.JsonNode minVersion = config.get("minVersion");
            if (minVersion != null) {
                if (!minVersion.isTextual()) {
                    refuseModDefect(
                            "Mixin 配置 " + configEntry + " 的 minVersion 必须是版本字符串",
                            List.of(configEntry + "#/minVersion"),
                            "MIXIN_CONFIG_INVALID");
                }
                String declared = minVersion.asText();
                java.util.Optional<Boolean> exceeds = MixinVersion.exceedsImplemented(declared);
                if (exceeds.isEmpty()) {
                    refuseModDefect(
                            "Mixin 配置 " + configEntry + " 的 minVersion \"" + declared + "\" 不是可比较的版本串（形如 0.8.5）",
                            List.of(configEntry + "#/minVersion"),
                            "MIXIN_CONFIG_INVALID");
                } else if (exceeds.get()) {
                    unsupportedMetadataKey(
                            "mixinConfig.minVersion (=" + declared + ") (" + configEntry + ")",
                            configEntry + "#/minVersion",
                            "制品要求 Mixin 至少 " + declared + "，我们自报 " + MixinVersion.IMPLEMENTED
                                    + "：上游会跳过整个配置，我们照旧应用（能力缺口）");
                }
            }
            com.fasterxml.jackson.databind.JsonNode compatibility = config.get("compatibilityLevel");
            if (compatibility != null) {
                if (!compatibility.isTextual()) {
                    refuseModDefect(
                            "Mixin 配置 " + configEntry + " 的 compatibilityLevel 必须是 JAVA_<n> 形态的字符串",
                            List.of(configEntry + "#/compatibilityLevel"),
                            "MIXIN_CONFIG_INVALID");
                }
                java.util.OptionalInt level = MixinVersion.compatibilityLevel(compatibility.asText());
                if (level.isEmpty()) {
                    refuseModDefect(
                            "Mixin 配置 " + configEntry + " 的 compatibilityLevel \"" + compatibility.asText() + "\" 不是 JAVA_<n> 形态",
                            List.of(configEntry + "#/compatibilityLevel"),
                            "MIXIN_CONFIG_INVALID");
                } else if (MixinVersion.aboveTargetLevel(level.getAsInt())) {
                    unsupportedMetadataKey(
                            "mixinConfig.compatibilityLevel (=" + compatibility.asText() + ") ("
                                    + configEntry + ")",
                            configEntry + "#/compatibilityLevel",
                            "上游按该级别约束注入字节码的目标版本，我们不施加（目标 MC 1.20.1 = Java 17）");
                }
            }
            com.fasterxml.jackson.databind.JsonNode plugin = config.get("plugin");
            if (plugin != null) {
                if (!plugin.isTextual()) {
                    refuseModDefect(
                            "Mixin 配置 " + configEntry + " 的 plugin 必须是插件类名的字符串",
                            List.of(configEntry + "#/plugin"),
                            "MIXIN_CONFIG_INVALID");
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

        private List<String> ignoredKeys(com.fasterxml.jackson.databind.JsonNode config) {
            List<String> keys = new ArrayList<>();
            for (String key : MIXIN_CONFIG_IGNORED_KEYS) {
                if (config.has(key)) {
                    keys.add(key);
                }
            }
            return List.copyOf(keys);
        }

        /**
         * 读一个 Mixin 类清单（{@code mixins} / {@code client} / {@code server}）。三者同形，差别只在单侧可见性：
         * {@code mixins} 两侧、{@code client} 仅客户端、{@code server} 仅服务端。单侧可见性与配置声明
         * （{@code mixins} 对象形式的 {@code environment}）求交后落到 {@link UmIr.MixinClass#side()}，
         * 由预检按宿主侧别逐类裁剪——服务端宿主上不再应用客户端 mixin。同一个类出现在两个清单里说明配置自相矛盾。
         */
        private void readMixinList(
                String configEntry,
                String packageName,
                String listKey,
                com.fasterxml.jackson.databind.JsonNode config,
                Map<String, String> declaredIn,
                List<UmIr.MixinClass> sink,
                UmIr.Side entryEnvironment,
                RequiredCount requiredCount) {
            com.fasterxml.jackson.databind.JsonNode list = config.path(listKey);
            if (!list.isArray()) {
                if (!list.isMissingNode()) {
                    refuseModDefect(
                            "Mixin 配置 " + configEntry + " 的 " + listKey + " 必须是数组",
                            List.of(configEntry + "#/" + listKey),
                            "MIXIN_CONFIG_INVALID");
                }
                return;
            }
            UmIr.Side listSide = "client".equals(listKey)
                    ? UmIr.Side.CLIENT
                    : "server".equals(listKey) ? UmIr.Side.SERVER : UmIr.Side.BOTH;
            UmIr.Side classSide;
            if (entryEnvironment == UmIr.Side.BOTH) {
                classSide = listSide;
            } else if (listSide == UmIr.Side.BOTH) {
                classSide = entryEnvironment;
            } else if (entryEnvironment == listSide) {
                classSide = listSide;
            } else {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "mixins-" + listKey + "-list(" + configEntry + ")",
                        configEntry + "#/" + listKey,
                        "配置 environment=" + entryEnvironment + " 与 " + listKey
                                + " 清单的单侧可见性互斥：这些类在任何宿主侧别上都不生效，v1 的 side 无法表达"));
                return;
            }
            for (int index = 0; index < list.size(); index++) {
                com.fasterxml.jackson.databind.JsonNode mixinName = list.get(index);
                if (!mixinName.isTextual()) {
                    refuseModDefect(
                            "Mixin 配置 " + configEntry + " 的 " + listKey + "[" + index + "] 必须是字符串",
                            List.of(configEntry + "#/" + listKey + "/" + index),
                            "MIXIN_CONFIG_INVALID");
                }
                String simpleName = mixinName.asText();
                String previous = declaredIn.put(simpleName, listKey + "[" + index + "]");
                if (previous != null) {
                    refuseModDefect(
                            "Mixin 类 " + simpleName + " 在 " + configEntry + " 的 " + previous + " 与 " + listKey + "["
                                    + index + "] 中重复声明：同一份注入被两条清单同时声明，无法判定该按哪一清单生效",
                            List.of(configEntry + "#/" + previous, configEntry + "#/" + listKey + "/" + index),
                            "MIXIN_CONFIG_INVALID");
                }
                Optional<UmIr.MixinClass> declared = readMixinClass(
                        configEntry, packageName, simpleName, "/" + listKey + "/" + index, classSide, requiredCount);
                declared.ifPresent(sink::add);
            }
        }

        /**
         * Fabric 的「类::静态方法」入口点（规范里的合法形态，architectury 与 fabric-api 的
         * {@code fabric-containers-v0} 都在用）。
         *
         * <p>IR 早就有这个位置（{@code Entrypoint.methodReference(MethodReferenceKind, descriptor)}），
         * 缺的一直是<b>描述符</b>：{@code Class::method} 只给类名与方法名，{@code ()V} 这类描述符必须
         * 打开目标类的字节码读一次方法签名。所以这里的判据是「读得到才算，读不到就说为什么」：
         *
         * <ul>
         *   <li>目标类必须在制品里（入口点指向模组自己的类，指向别处没有意义）；</li>
         *   <li>必须存在<b>同名静态方法</b>；同名非静态方法不算——宿主只能静态直调；</li>
         *   <li>同名静态方法多于一个时按插槽契约的描述符挑；挑不出来就拒绝并列出所有候选描述符，
         *       不许猜一个（猜错了就是注入到别的方法上）。</li>
         * </ul>
         */
        private void addMethodReferenceEntrypoint(
                String key, int index, SlotContract contract, String reference, String pointer) {
            int separator = reference.indexOf("::");
            String declaringClass = reference.substring(0, separator).trim();
            String methodName = reference.substring(separator + 2).trim();
            if (declaringClass.isEmpty()) {
                // 类这一侧是空的：连「这个入口点属于谁」都没有，模组确实写坏了。
                refuseModDefect(
                        "入口点 " + reference + " 的「类::方法」引用左边是空的：方法引用必须写成 包.类::静态方法名",
                        List.of(MOD_JSON_ENTRY + "#" + pointer),
                        dev.unimute.failure.Refusals.ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED);
                return;
            }
            String classEntry = declaringClass.replace('.', '/') + ".class";
            if (!jar.has(classEntry)) {
                // ③ 类都不存在：这是模组的错——方法引用只能指向本制品自己的类。
                refuseModDefect(
                        "入口点 " + reference + " 引用的类 " + declaringClass + " 不在制品里（" + classEntry + "）："
                                + "方法引用只能指向本制品自己的类",
                        List.of(MOD_JSON_ENTRY + "#" + pointer, classEntry),
                        dev.unimute.failure.Refusals.ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED);
                return;
            }
            if (methodName.isEmpty()) {
                // 方法侧是空的：`包.类::` 不是任何合法的方法引用写法，模组确实写坏了。
                // 这一支不能并进下面的「写法不认识」——那是我方债通道，会把模组的错记成我们的没实现。
                refuseModDefect(
                        "入口点 " + reference + " 的「类::方法」引用右边是空的：方法引用必须写成 包.类::静态方法名",
                        List.of(MOD_JSON_ENTRY + "#" + pointer),
                        dev.unimute.failure.Refusals.ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED);
                return;
            }
            if (!isPlainMethodName(methodName)) {
                // ② 类在、方法那一侧不是我们能解释的写法（::new、带参数表的 ::a(I)V、带空白的怪串）：
                // 我们没实现这种形态，记我方债、继续，不许记成模组缺陷——那会把我们的没实现算给模组。
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "entrypoint.method-reference (" + key + ")",
                        MOD_JSON_ENTRY + "#" + pointer,
                        "入口点 " + reference + " 的方法侧是 \"" + methodName + "\"：本加载器只承载"
                                + "「类::静态方法名」这一种写法（构造器引用、带参数表的引用尚未实现，加载器能力缺口），"
                                + "这一类入口点本次不落地，其余入口点照常"));
                return;
            }
            List<String> staticDescriptors = staticMethodDescriptors(classEntry, methodName);
            if (staticDescriptors.isEmpty()) {
                // 类在、名字也成形，但这个类里没有同名静态方法：模组指了一个不存在的成员，是模组缺陷。
                refuseModDefect(
                        "入口点 " + reference + " 在 " + declaringClass + " 里找不到名为 " + methodName
                                + " 的静态方法：宿主按静态方法直调，同名但非静态的方法不算",
                        List.of(MOD_JSON_ENTRY + "#" + pointer, classEntry + "#" + methodName),
                        dev.unimute.failure.Refusals.ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED);
                return;
            }
            String descriptor = staticDescriptors.contains(contract.descriptor())
                    ? contract.descriptor()
                    : staticDescriptors.get(0);
            if (staticDescriptors.size() > 1 && !staticDescriptors.contains(contract.descriptor())) {
                // 多个同名静态方法、没有一个匹配插槽契约：这是我们挑不出来，记我方债并吃掉这一条入口点。
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "entrypoint.method-reference (" + key + ")",
                        MOD_JSON_ENTRY + "#" + pointer,
                        "入口点 " + reference + " 的同名静态方法有 " + staticDescriptors.size() + " 个（"
                                + staticDescriptors + "），没有一个匹配插槽 " + key + " 要求的 "
                                + contract.descriptor() + "：多个候选时不许猜，本次不落地（我方债）"));
                return;
            }
            entrypoints.add(new UmIr.Entrypoint(
                    contract.slot(),
                    declaringClass,
                    methodName,
                    descriptor,
                    null,
                    classEntry,
                    new UmIr.Origin(SOURCE_LOADER, jar.qualify(MOD_JSON_ENTRY), pointer),
                    new UmIr.MethodReference(UmIr.MethodReferenceKind.STATIC, descriptor)));
        }

        /**
         * 方法侧是不是「一个裸方法名」：上游 {@code Class::method} 的常规写法。
         *
         * <p>其余写法（{@code ::new} 构造器引用、带参数表的 {@code ::a(I)V}）都是合法 Java 但不在我们承载的
         * 词表里——那是我们的缺口，不是模组写错，所以调用方记债而不是拒绝。
         */
        private static boolean isPlainMethodName(String methodName) {
            if (methodName.isEmpty()) {
                return false;
            }
            if (!Character.isJavaIdentifierStart(methodName.charAt(0))) {
                return false;
            }
            for (int index = 1; index < methodName.length(); index++) {
                if (!Character.isJavaIdentifierPart(methodName.charAt(index))) {
                    return false;
                }
            }
            return true;
        }

        /** 一个类里某个名字的全部静态方法描述符（按描述符排序，结果与字节码顺序无关）。 */
        private List<String> staticMethodDescriptors(String classEntry, String methodName) {
            java.util.Set<String> found = new java.util.TreeSet<>();
            new org.objectweb.asm.ClassReader(jar.requireEntry(classEntry))
                    .accept(
                            new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9) {
                                @Override
                                public org.objectweb.asm.MethodVisitor visitMethod(
                                        int access, String name, String descriptor, String signature,
                                        String[] exceptions) {
                                    if ((access & org.objectweb.asm.Opcodes.ACC_STATIC) != 0
                                            && name.equals(methodName)) {
                                        found.add(descriptor);
                                    }
                                    return null;
                                }
                            },
                            org.objectweb.asm.ClassReader.SKIP_CODE
                                    | org.objectweb.asm.ClassReader.SKIP_DEBUG
                                    | org.objectweb.asm.ClassReader.SKIP_FRAMES);
            return List.copyOf(found);
        }

        /** {@code parent} 继承的设置键：子配置没写的设置取父配置的（类清单不继承，见 {@link #inheritParent}）。 */
        private static final List<String> MIXIN_CONFIG_INHERITED_KEYS = List.of(
                "package", "refmap", "required", "injectors", "plugin", "compatibilityLevel", "minVersion", "verbose");

        /**
         * 套用 {@code parent}：子配置没写的设置从父配置链上取。
         *
         * <p><b>为什么不能只把它记进白名单</b>：{@code parent} 是一条生效声明——父配置的 {@code package}
         * 与 {@code refmap} 就是子配置的选择器解析所用的表。忽略它，子配置自己没写 {@code refmap} 的制品
         * 会退回「没有映射表可用」，把命名成员整批报成解析不到。c2me 的 14 个模块全都写
         * {@code "parent": "c2me.mixins.json"}，正是这种形态。
         *
         * <p>只继承<b>设置键</b>，不继承类清单：{@code mixins}/{@code client}/{@code server} 是各自配置
         * 自己的实例清单，合并会把父配置的类在子配置里再注册一遍。
         *
         * <p><b>跨制品的那一半做不到</b>：父配置名是整场加载全局的配置 id，可能落在另一个制品里
         * （c2me 的 14 个模块都指向外层制品的 {@code c2me.mixins.json}）。按单个制品转换看不到它，
         * 那种情况记一条缺口，按子配置自己的设置继续，不拒绝。
         */
        private com.fasterxml.jackson.databind.JsonNode inheritParent(
                com.fasterxml.jackson.databind.JsonNode config, String configEntry) {
            String parentEntry = config.path("parent").asText("");
            if (parentEntry.isEmpty()) {
                return config;
            }
            com.fasterxml.jackson.databind.node.ObjectNode merged =
                    ((com.fasterxml.jackson.databind.node.ObjectNode) config).deepCopy();
            java.util.Set<String> visited = new java.util.LinkedHashSet<>();
            visited.add(configEntry);
            String current = parentEntry;
            while (!current.isEmpty()) {
                if (!visited.add(current)) {
                    refuseModDefect(
                            "Mixin 配置 " + configEntry + " 的 parent 链成环（" + String.join(" → ", visited)
                                    + "）：继承关系无法收敛",
                            List.of(configEntry + "#/parent", current),
                            "MIXIN_CONFIG_INVALID");
                    return merged;
                }
                if (!jar.has(current)) {
                    // 父配置不在本制品里：Mixin 的配置 id 是**整场加载全局**的，c2me 的 14 个模块就都是
                    // "parent": "c2me.mixins.json" 指向外层制品的配置。按单个制品转换看不到那份父配置，
                    // 于是继承参与不了——这是我们按制品转换的边界，记缺口而不是把正常制品判成缺陷。
                    unmapped.add(new UmIr.UnmappedDeclaration(
                            "mixinConfig.parent (" + configEntry + ")",
                            configEntry + "#/parent",
                            "配置 " + jar.fileName() + " 的 " + configEntry + " 声明 parent=\"" + current + "\"，"
                                    + "父配置不属于本模块（" + jar.fileName() + " 的条目里没有 " + current + "）："
                                    + "Mixin 的配置 id 是整场加载全局的，它属于同场加载的其它制品或其它模块（含同一制品内"
                                    + "的其它嵌套模块），我们按单个模块转换看不到它的设置。本配置按自己写的那几项判定"));
                    return merged;
                }
                com.fasterxml.jackson.databind.JsonNode parent;
                try {
                    parent = new com.fasterxml.jackson.databind.ObjectMapper().readTree(jar.requireEntry(current));
                } catch (IOException unreadable) {
                    refuseModDefect(
                            "父 Mixin 配置 " + current + " 不是合法 JSON: " + unreadable.getMessage(),
                            List.of(current),
                            "MIXIN_CONFIG_UNREADABLE");
                    return merged;
                }
                for (String key : MIXIN_CONFIG_INHERITED_KEYS) {
                    if (!merged.has(key) && parent.has(key)) {
                        merged.set(key, parent.get(key));
                    }
                }
                current = parent.path("parent").asText("");
            }
            merged.remove("parent");
            return merged;
        }

        private void rejectUnsupportedMixinKeys(com.fasterxml.jackson.databind.JsonNode config, String configEntry) {
            // 排序键的取值校验与折默认值的规则只有一份（{@link MixinOrdering}）：三个转换器读同一份格式，
            // 默认值各写一份就会出现「Fabric 折 1000、Forge 折别的」这种只看注入顺序才发现的错配。
            for (String orderingKey : MixinOrdering.KEYS) {
                String problem = MixinOrdering.problem(config, orderingKey);
                if (problem != null) {
                    refuseModDefect(
                            "Mixin 配置 " + configEntry + " 的 " + orderingKey + " " + problem,
                            List.of(configEntry + "#/" + orderingKey),
                            "MIXIN_CONFIG_INVALID");
                }
            }

            for (String key : new TreeMap<>(asMap(config)).keySet()) {
                if (MIXIN_CONFIG_SUPPORTED_KEYS.contains(key) || MIXIN_CONFIG_IGNORED_KEYS.contains(key)) {
                    continue;
                }
                unsupportedMetadataKey(
                        "mixinConfig." + key + " (" + configEntry + ")",
                        configEntry + "#/" + key,
                        "v1 未映射的 Mixin 配置键：该键不在白名单内，无法判定它对注入目标集合没有影响");
            }
        }

        /** 当前这份 mixin 配置的 refmap；没有声明或声明了但解析不了时是空表。 */
        private RefMap activeRefMap = RefMap.empty();

        /**
         * 读 {@code refmap} 并装载：声明的文件必须在制品里（声明了却不带，是制品缺陷，不是我们的能力缺口）。
         * 形态不对的 refmap 直接拒绝——重映射表读不出来，等于所有命名成员都无处解析，拖着走只会把错误挪到预检。
         */
        private void loadRefMap(com.fasterxml.jackson.databind.JsonNode config, String configEntry) {
            activeRefMap = RefMap.empty();
            com.fasterxml.jackson.databind.JsonNode declared = config.get("refmap");
            if (declared != null && declared.isNull()) {
                return;
            }
            if (declared == null) {
                // 没写 refmap 键：按约定找（create.mixins.json → create.refmap.json）。
                // 约定文件也不在时静默返回——没有任何映射表可用，解析不了的成员会在预检里以能力缺口出码。
                String conventional = firstExistingRefMap(configEntry);
                if (conventional != null) {
                    loadRefMapFile(conventional, configEntry);
                }
                return;
            }
            if (!declared.isTextual() || declared.asText().isBlank()) {
                refuseModDefect(
                        "Mixin 配置 " + configEntry + " 的 refmap 必须是非空字符串",
                        List.of(configEntry + "#/refmap"),
                        "MIXIN_CONFIG_INVALID");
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

        /**
         * 装载一份 refmap。两个调用点的语义不同：配置里写明的（写明了却不带要留痕）与约定文件名找到的
         * （不带就跳过）——「是否留痕」由调用点决定，所以这里不再有第二个形态参数，也没有空值早退分支。
         */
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
                                + "选择器会落到没有映射的名字上（加载器能力缺口）"));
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
                        "Mixin 配置 " + configEntry + " 的 refmap \"" + entry + "\" 无法解析（"
                                + unreadable.getClass().getSimpleName() + ": " + unreadable.getMessage() + "）",
                        List.of(configEntry + "#/refmap", entry),
                        "MIXIN_CONFIG_INVALID");
            }
        }

        private Optional<UmIr.MixinClass> readMixinClass(
                String configEntry,
                String packageName,
                String simpleName,
                String pointer,
                UmIr.Side classSide,
                RequiredCount requiredCount) {
            String className = packageName + "." + simpleName;
            String classEntry = className.replace('.', '/') + ".class";
            if (!jar.has(classEntry)) {
                refuseModDefect(
                        "Mixin 类 " + className + " 在制品中不存在（" + classEntry + "）",
                        List.of(configEntry + "#" + pointer, classEntry),
                        dev.unimute.failure.Refusals.MIXIN_CLASS_ABSENT);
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
                unmapped.add(new UmIr.UnmappedDeclaration(item.declaration(), classEntry + "#" + item.location(), item.reason()));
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
                    if (declaredRequire != null && declaredRequire != requiredCount.value()) {
                        // 上游 @Inject(require = N) 是逐注解的计数要求，而 IR v1 每条注入没有独立槽位，
                        // 只有配置级 requiredCount：两者不一致时我们做不到「这条按 N、那条按 M」，
                        // 只能按配置值执行——差一处就是通过/失败之别，所以记我方债并点名，不静默少做。
                        unmapped.add(new UmIr.UnmappedDeclaration(
                                "mixinRequire.override (" + configEntry + ")",
                                classEntry,
                                "注入 " + injection.targetMember() + " 声明了 require = " + declaredRequire
                                        + "，" + requiredCount.evidence(configEntry)
                                        + "：这一条的计数要求已随 InjectionTarget.requiredCount 带进 IR，"
                                        + "但注入引擎当前只按配置级计数执行，这条实际按配置值 "
                                        + requiredCount.value() + " 落地（我方债；注入侧读该槽位后这条缺口退役）"));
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
                    // 官方名（mojmap）与语义自明之外的那些形态：refmap 没给映射、名字也不是 intermediary/SRG 形。
                    // 官方名**不再记债**——预检的注册表实测能把 MC 类上的官方名解析到真实声明
                    // （探针：AbstractArrow#tick()V / Entity#getBoundingBox()… 27 条全部 Resolved），
                    // 所以那里抄的「索引只有 intermediary 一侧」不成立，照它记账会把一件正常模组的落点判成我们的债。
                    // 剩下的 UNKNOWN / MOD_OWN 形（自合成名、写坏的串）依旧记账：那个形态我们确实认不出。
                    MemberNamespace space = MemberNamespace.classify(member, List.of(packageName));
                    if (mapped == null
                            && space != MemberNamespace.MOJMAP
                            && MemberNamespace.unrecognizedShape(targetClass, member, packageName)) {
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
                    // @Shadow 声明的成员名同样写在源码命名空间里：不贴映射，合入阶段会拿原名去宿主索引里找，
                    // 找不到就报 MERGE_SHADOW_MEMBER_ABSENT——看起来像「成员不存在」，其实是我们没换名。
                    activeRefMap.renameMembersExact(mixinInternal, enrichment.shadowMembers()),
                    // @Final 与 @Shadow 写在同一个成员名上：影子清单换过名、优先级查询那一栏不换，
                    // effectivePriority(config, member) 就永远拿不到这条事实（它按成员键逐字比）。
                    activeRefMap.renameMembersExact(mixinInternal, enrichment.finalMembers()),
                    declared.priority()));
        }

        /**
         * 不解释的 {@code @Slice} 端点：按「我们怎么处置」分两档，判据在 {@link MixinSliceEndpoint}。
         *
         * <p>第一档——种类词是合法形态、我们没实现（{@code @At("STORE")} 这类）：记一条缺口，
         * <b>继续转换</b>，只把这条注入整条丢下。<b>绝不按全方法注入</b>——那会把注入范围从一段放大到
         * 整个方法，是最容易造成真实误伤、又最难在测试里发现的形态。缺口是债：本件按 REFUSED（我方）计、
         * 不进通过率分子，但默认照常加载，并把「放弃了哪一条注入」打出来。
         *
         * <p>第二档——种类词根本不是一个标识符（{@code @At("HEAD TAIL")}、空串）：端点写法不成立，
         * 谁都读不懂，按 {@code MOD_DEFECT} 整件拒绝。拒绝码在契约里叫 {@code MIXIN_SLICE_MALFORMED}；
         * 它由 L1 那笔改名落地，那笔同时把旧常量名 {@link dev.unimute.failure.Refusals#MIXIN_SLICE_UNSUPPORTED}
         * 留成指向新值的别名（正是为了让这三处产出点编译不断）。所以这里引用旧名：
         * <b>本笔的树上它印出 {@code MIXIN_SLICE_UNSUPPORTED}，L1 那笔合入后同一个常量印出
         * {@code MIXIN_SLICE_MALFORMED}，产出点不用再改一次。</b>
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
                        who + " 声明了 " + where + " 的 @At(\"" + kind + "\")：这一段不是合法的注入点种类词，"
                                + "整段注入范围读不出边界，按模组缺陷拒绝",
                        List.of(configEntry, classEntry),
                        dev.unimute.failure.Refusals.MIXIN_SLICE_UNSUPPORTED);
                return;
            }
            unmapped.add(new UmIr.UnmappedDeclaration(
                    "mixinSlice.at (" + kind + ") (" + configEntry + ")",
                    classEntry,
                    who + " 声明了 " + where + " 的 @At(\"" + kind + "\")：这个注入点种类我们不解释，"
                            + "这条注入整条不落地（不按全方法注入，那会把范围放大到整个方法），"
                            + "制品其余部分照常加载"));
        }

        private void convertDependencies() {
            DependencyMappingResult mapped = new FabricDependencyMapper().map(root);
            // 分母：映射器读原件的 5 个依赖段时逐个点出来的条数（不是从产出侧累加）。
            declaredCounts.merge(GapLedger.Segment.DEPENDENCIES, mapped.declaredPoints(), Integer::sum);
            for (DependencyMappingResult.Unmapped item : mapped.unmapped()) {
                String detail = item.declaration() + " @ " + item.pointer() + ": " + item.reason();
                if (item.kind() == dev.unimute.failure.FailureKind.MOD_DEFECT) {
                    refuseModDefect(detail, List.of(item.pointer()), DependencyMappingResult.CODE_METADATA_INVALID);
                }
                unmapped.add(item.toIrUnmapped());
            }
            dependencies.addAll(mapped.dependencies());
        }

        private UmIr.Mod assemble(List<UmIr.UnmappedDeclaration> leftover) {
            List<UmIr.Entrypoint> sortedEntrypoints = new ArrayList<>(entrypoints);
            sortedEntrypoints.sort(
                    Comparator.comparing((UmIr.Entrypoint entrypoint) -> entrypoint.slot().ordinal())
                            .thenComparing(UmIr.Entrypoint::className)
                            .thenComparing(UmIr.Entrypoint::methodName)
                            .thenComparing(UmIr.Entrypoint::origin, comparingOrigin()));
            List<UmIr.MixinConfig> sortedMixins = new ArrayList<>(mixins);
            sortedMixins.sort(Comparator.comparing(UmIr.MixinConfig::configId));
            List<UmIr.Dependency> sortedDependencies = new ArrayList<>(dependencies);
            sortedDependencies.sort(Comparator.comparing(UmIr.Dependency::modId).thenComparing(dep -> dep.kind().name()));
            List<UmIr.UnmappedDeclaration> sortedUnmapped = new ArrayList<>(leftover);
            sortedUnmapped.sort(Comparator.comparing(UmIr.UnmappedDeclaration::declaration)
                    .thenComparing(UmIr.UnmappedDeclaration::pointer));

            return new UmIr.Mod(
                    UmIr.VERSION,
                    SOURCE_LOADER,
                    side,
                    new UmIr.Artifact(
                            jar.fileName(), jar.sha256(), jar.sizeBytes(), BreaksDeclaration.irBreaks(sortedDependencies)),
                    new UmIr.Identity(
                            textual("id").orElseThrow(),
                            textual("version").orElseThrow(),
                            textual("name").orElse(null),
                            authors(),
                            List.copyOf(provides),
                            List.copyOf(accessWideners),
                            List.of()),
                    List.copyOf(sortedEntrypoints),
                    List.copyOf(sortedMixins),
                    List.copyOf(sortedDependencies),
                    List.copyOf(sortedUnmapped));
        }

        private Comparator<UmIr.Origin> comparingOrigin() {
            return Comparator.comparing(UmIr.Origin::loader)
                    .thenComparing(UmIr.Origin::path)
                    .thenComparing(UmIr.Origin::pointer);
        }

        private void refuseModDefect(String detail, List<String> locations, String code) {
            LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                    code,
                    jar.fileName(),
                    "CLS-006",
                    detail,
                    new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, locations)));
            throw new ModDefectSignal(refusal);
        }

        /**
         * 作者名：形态写坏就拒绝（{@code MOD_METADATA_INVALID}），没写就是空列表。
         *
         * <p>判据只有一份，在 {@link ModAuthors}——屏幕与报告读 IR，不许再解析一次 jar。
         */
        private List<String> authors() {
            ModAuthors.Read read = ModAuthors.fabric(root.get("authors"));
            if (!read.ok()) {
                refuseModDefect(
                        "fabric.mod.json 的 " + read.problem(),
                        List.of(MOD_JSON_ENTRY + "#/authors"),
                        "MOD_METADATA_INVALID");
            }
            return read.authors();
        }

        private Optional<String> textual(String field) {
            com.fasterxml.jackson.databind.JsonNode node = root.get(field);
            if (node != null && node.isTextual()) {
                return Optional.of(node.asText());
            }
            return Optional.empty();
        }

        private Set<String> fieldNames() {
            return new TreeSet<>(asMap(root).keySet());
        }

        private Map<String, com.fasterxml.jackson.databind.JsonNode> asMap(com.fasterxml.jackson.databind.JsonNode node) {
            Map<String, com.fasterxml.jackson.databind.JsonNode> map = new java.util.LinkedHashMap<>();
            node.properties().forEach(entry -> map.put(entry.getKey(), entry.getValue()));
            return map;
        }
    }
}
