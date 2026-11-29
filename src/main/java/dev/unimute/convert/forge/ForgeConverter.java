package dev.unimute.convert.forge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.convert.MixinClassReader;
import dev.unimute.convert.member.MemberAnnotations;
import dev.unimute.convert.SourceJar;
import dev.unimute.depend.DependencyMappingResult;
import dev.unimute.depend.ForgeModsToml;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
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
 *   <li>{@code [[mixins]].config} → {@link UmIr.MixinConfig}（配置文件本身按 Mixin 规范白名单解析）；</li>
 *   <li>{@code [[dependencies.<modid>]]}：{@code modId}、{@code mandatory}（true→REQUIRED，false→RECOMMENDS）、
 *       {@code versionRange}（逐字符保留）；{@code ordering="NONE"} 与 {@code side="BOTH"} 与缺省同义，不计未映射；</li>
 *   <li>顶层 {@code clientSideOnly} → {@link UmIr.Side}（true→CLIENT，false→BOTH）；</li>
 *   <li>顶层 {@code modLoader} 必须是 {@code javafml}（其它语言加载器的入口不是 {@code @Mod} 类）。</li>
 * </ul>
 *
 * <p><b>被认定为平台级/展示性、既不映射也不计未映射的键</b>：顶层 {@code loaderVersion}、{@code license}、
 * {@code issueTrackerURL}、{@code displayURL}、{@code logoFile}、{@code logoBlur}、{@code bannerFile}、
 * {@code authors}、{@code credits}、{@code displayTest}；{@code [[mods]]} 里的 {@code description}、
 * {@code authors}、{@code credits}、{@code logoFile}、{@code logoBlur}、{@code displayURL}、{@code issueTrackerURL}、
 * {@code license}、{@code displayTest}、{@code updateJSONURL}、{@code itemIcon}、{@code configBackground}。
 * 这些键的取值只进入展示界面或 Forge 自身的版本匹配，UMIR v1 没有对应字段，本宿主也不按它们准入——
 * 判定依据是它们不改变「加载哪些类、注入哪里、依赖谁」这三件事。
 *
 * <p><b>不在白名单的一切</b>（{@code [[accessTransformers]]}、{@code [modproperties.<modid>]}、
 * {@code [[mods]]} 的未知键、依赖块的 {@code ordering="AFTER"}、{@code side="CLIENT"} 等）都记入
 * {@code unmappedDeclarations}，非空即拒绝加载。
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
 * <p>下列情形一律拒绝而不是当作可加载：没有 {@code @Mod} 类、多于一个双侧 {@code @Mod} 类、
 * {@code @Mod} 取值与本制品 modId 不一致、public 构造器不是恰好一个、类文件不可读。
 *
 * <h2>多模组制品</h2>
 *
 * <p>Forge 允许一个 jar 用多个 {@code [[mods]]} 声明多个模组（例如 Embeddium 附带一个兼容用的 stub 模组）。
 * UMIR v1 的一次转换表达一个身份，无法在不猜测的前提下把它们拆开或合并，因此这类制品按<b>能力缺口</b>
 * 拒绝（{@link Refusals#capabilityGap}，码 {@code MULTI_MOD_ARTIFACT_UNSUPPORTED}）：这是我们的表达能力不足，
 * 不是模组的缺陷。该码尚未登记进 {@code CapabilityGapCodes} 的能力缺口表（登记表在别处维护），因此在
 * {@code RefusalTally} 里按 {@link FailureKind#LOADER_DEFECT} 落进加载器缺陷桶，而不是单独的能力缺口桶——
 * 归因方向是对的（不记到模组头上），分桶粒度留待登记表扩充时一起收敛。
 */
public final class ForgeConverter {

    public static final String SOURCE_LOADER = ForgeModsToml.SOURCE_LOADER;
    public static final String METADATA_SPEC = ForgeModsToml.PLATFORM_SPEC + " + [[mods]] + [[mixins]]";

    private static final String MODS_TOML = ForgeModsToml.PATH;
    private static final String MIXIN_SPEC = "Mixin 配置规范 (v1 支持子集)";
    private static final String INIT_METHOD = "<init>";

    private static final Pattern MOD_ID = Pattern.compile("^[a-z0-9_-]{2,64}$");

    /** FML 从制品 MANIFEST 的 {@code Implementation-Version} 取值的版本占位符。 */
    private static final String JAR_VERSION_PLACEHOLDER = "${file.jarVersion}";

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{[^}]*}");

    private static final String MANIFEST_ENTRY = "META-INF/MANIFEST.MF";
    private static final String IMPLEMENTATION_VERSION = "Implementation-Version";

    /** {@code [[mixins]]} 之外可映射的 Mixin 配置键；{@code client} / {@code server} 是额外的 Mixin 类清单。 */
    private static final Set<String> MIXIN_CONFIG_SUPPORTED_KEYS =
            Set.of("package", "mixins", "client", "server", "required", "injectors");

    private static final List<String> MIXIN_CLASS_LISTS = List.of("mixins", "client", "server");

    /** 对 UMIR v1 语义无影响的 Mixin 配置元数据键：不改变注入目标集合。 */
    private static final Set<String> MIXIN_CONFIG_IGNORED_KEYS = Set.of("compatibilityLevel", "minVersion", "refmap");

    private static final String DEPENDENCIES_PREFIX = "dependencies.";

    /** 转换结果。拒绝时若已产出部分 IR，会随结果返回以便审计（与 Fabric / NeoForge 同形）。 */
    public sealed interface Outcome {
        record Converted(UmIr.Mod ir) implements Outcome {}

        record Refused(LoadRefusal refusal, Optional<UmIr.Mod> auditIr) implements Outcome {}
    }

    public Outcome convert(Path jarPath) throws IOException {
        return convert(SourceJar.open(jarPath));
    }

    public Outcome convert(SourceJar jar) {
        if (!jar.has(MODS_TOML)) {
            LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                    "NOT_A_FORGE_MOD_ARTIFACT",
                    jar.fileName(),
                    "CLS-006",
                    "制品缺少 " + MODS_TOML + "：没有可判定的 Forge 模组元数据",
                    new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, List.of(MODS_TOML))));
            return new Outcome.Refused(refusal, Optional.empty());
        }
        try {
            return new Session(jar).run();
        } catch (ForgeRefusalSignal signal) {
            return refuseOutcome(signal);
        }
    }

    private Outcome.Refused refuseOutcome(ForgeRefusalSignal signal) {
        return new Outcome.Refused(signal.refusal(), signal.auditIr());
    }

    /** 一次转换的累积状态。所有列表最后统一按 UMIR 排序键排序，输出与遍历顺序无关（CLS-008）。 */
    private final class Session {

        private final SourceJar jar;
        private final ModsTomlScan.Scanned scan;
        private final List<UmIr.MixinConfig> mixins = new ArrayList<>();
        private final List<UmIr.Dependency> dependencies = new ArrayList<>();
        private final List<UmIr.UnmappedDeclaration> unmapped = new ArrayList<>();

        Session(SourceJar jar) {
            this.jar = jar;
            this.scan = ModsTomlScan.Scanned.of(new String(jar.requireEntry(MODS_TOML), StandardCharsets.UTF_8));
        }

        Outcome run() {
            if (scan.modTables().isEmpty()) {
                refuseModDefect(
                        "FORGE_MOD_METADATA_MISSING_FIELD",
                        MODS_TOML + " 缺少 [[mods]] 表：Forge 用 [[mods]] 声明 modId 与 version，"
                                + "没有它就无法确定模组身份",
                        List.of(MODS_TOML + "#[[mods]]"));
            }
            if (scan.modTables().size() > 1) {
                List<String> locations = scan.modTables().stream()
                        .map(table -> MODS_TOML + "#line " + table.startLine())
                        .toList();
                refuseCapabilityGap(
                        "MULTI_MOD_ARTIFACT_UNSUPPORTED",
                        "存在 " + scan.modTables().size() + " 个 [[mods]] 表（起始行 "
                                + scan.modTables().stream().map(ModsTomlScan.ParsedTable::startLine).toList()
                                + "）：Forge 允许一个 jar 声明多个模组，UMIR v1 的转换一次只表达一个身份，"
                                + "拆开或合并都会改变这些模组被识别的方式——这是我们的表达能力缺口，不是制品缺陷",
                        locations);
            }
            refuseOnIssues();
            UmIr.Identity identity = identityOf(scan.modTables().get(0));
            UmIr.Entrypoint entrypoint = readEntrypoint(identity);
            convertMixins();
            convertDependencies();

            unmapped.addAll(scan.unmapped());
            unmapped.sort(Comparator.comparing(UmIr.UnmappedDeclaration::declaration)
                    .thenComparing(UmIr.UnmappedDeclaration::pointer));
            UmIr.Mod ir = assemble(identity, entrypoint, sideOf(scan.clientSideOnly()));
            if (!unmapped.isEmpty()) {
                UmIr.UnmappedDeclaration first = unmapped.get(0);
                LoadRefusal refusal = Refusals.capabilityGap(
                        "forge-converter",
                        "v1 能力集之外的任何声明都必须显式拒绝，不得静默跳过",
                        "CLS-006",
                        "UNMAPPED_DECLARATIONS",
                        jar.fileName(),
                        "存在 " + unmapped.size() + " 条 v1 无法转换的声明，按 CLS-006 拒绝加载: "
                                + first.declaration() + " @ " + first.pointer() + "——" + first.reason());
                return new Outcome.Refused(refusal, Optional.of(ir));
            }
            return new Outcome.Converted(ir);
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
            return new UmIr.Identity(modId.value(), resolveVersion(version), displayName);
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
            List<String> attributes = manifestMainSection();
            for (String attribute : attributes) {
                int colon = attribute.indexOf(':');
                if (colon > 0 && IMPLEMENTATION_VERSION.equalsIgnoreCase(attribute.substring(0, colon).strip())) {
                    String value = attribute.substring(colon + 1).strip();
                    if (!value.isEmpty()) {
                        return value;
                    }
                }
            }
            refuseModDefect(
                    "FORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED",
                    "[[mods]] 的 version=\"" + declared + "\" 依赖 " + JAR_VERSION_PLACEHOLDER + "，" + MANIFEST_ENTRY
                            + " 存在但主节没有可用的 " + IMPLEMENTATION_VERSION + "（实测主节属性："
                            + (attributes.isEmpty() ? "无" : attributes) + "），拒绝把占位符当版本号",
                    List.of(MANIFEST_ENTRY, MODS_TOML + "#line " + lineNumber));
            throw new IllegalStateException("拒绝记录必须终止流程");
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
        private UmIr.Entrypoint readEntrypoint(UmIr.Identity identity) {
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
            if (annotated.isEmpty()) {
                refuseModDefect(
                        "FORGE_ENTRYPOINT_ABSENT",
                        "扫描了 " + scanned + " 个类条目（共 " + jar.entryNames().size()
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
            ForgeModClass only = annotated.get(0);
            String declaredId = only.annotationValue();
            if (declaredId != null && !declaredId.isBlank() && !declaredId.equals(identity.id())) {
                refuseModDefect(
                        "FORGE_ENTRYPOINT_MOD_ID_MISMATCH",
                        "@Mod(\"" + declaredId + "\") 声明的模组标识与 [[mods]] 的 modId=\"" + identity.id()
                                + "\" 不一致：两份身份声明互相矛盾，无法判定哪一个是该模组的真实标识",
                        List.of(only.entry() + "#@Mod", MODS_TOML + "#[[mods]]"));
            }
            if (only.publicConstructors().size() != 1) {
                refuseModDefect(
                        "FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE",
                        "@Mod 类 " + only.className() + " 有 " + only.publicConstructors().size()
                                + " 个 public 构造器（实测全部构造器："
                                + (only.constructors().isEmpty()
                                        ? "无"
                                        : only.constructors().stream()
                                                .map(ForgeModClass.ConstructorFact::render)
                                                .toList())
                                + "）；宿主 INIT 阶段要实例化该类，入口点必须唯一可判定，"
                                + "零个或多个 public 构造器都无法在不猜测的前提下确定该调用哪一个",
                        List.of(only.entry()));
            }
            return new UmIr.Entrypoint(
                    UmIr.Slot.INIT,
                    only.className(),
                    INIT_METHOD,
                    only.publicConstructors().get(0).descriptor(),
                    ForgeModClass.MOD_ANNOTATION_NAME,
                    only.entry(),
                    new UmIr.Origin(SOURCE_LOADER, only.entry(), "#@Mod"));
        }

        /**
         * 侧别：Forge 1.20.1 只有顶层 {@code clientSideOnly} 一个声明来源（FML 读到它就把模组文件标记为
         * 仅客户端）。{@code true} → {@link UmIr.Side#CLIENT}；{@code false} 或缺省 → {@link UmIr.Side#BOTH}。
         *
         * <p>Forge 没有「仅服务端」的元数据声明，因此这里不产生 {@link UmIr.Side#SERVER}。
         */
        private UmIr.Side sideOf(Optional<Boolean> clientSideOnly) {
            return clientSideOnly.filter(Boolean::booleanValue)
                    .map(ignored -> UmIr.Side.CLIENT)
                    .orElse(UmIr.Side.BOTH);
        }

        private void convertMixins() {
            Set<String> seen = new TreeSet<>();
            for (ModsTomlScan.ParsedTable table : scan.mixinTables()) {
                ModsTomlScan.Field config = table.require("config");
                if (!seen.add(config.value())) {
                    refuseModDefect(
                            "FORGE_MOD_METADATA_INVALID",
                            "[[mixins]] 重复声明 config=\"" + config.value() + "\"（第 " + config.lineNumber()
                                    + " 行）：同一份 Mixin 配置被声明两次，无法判定哪一次生效",
                            List.of(MODS_TOML + "#line " + config.lineNumber()));
                }
                convertMixinConfig(config.value(), config.lineNumber());
            }
        }

        private void convertMixinConfig(String configEntry, int declaredAtLine) {
            String declaredPointer = MODS_TOML + "#line " + declaredAtLine;
            if (!jar.has(configEntry)) {
                refuseModDefect(
                        "MIXIN_CONFIG_ABSENT",
                        "[[mixins]] 指向的 Mixin 配置 " + configEntry + " 在制品中不存在",
                        List.of(declaredPointer, configEntry));
            }
            JsonNode config = readMixinConfig(configEntry);
            rejectUnsupportedMixinKeys(config, configEntry);

            JsonNode packageNode = config.get("package");
            if (packageNode == null || !packageNode.isTextual() || packageNode.asText().isBlank()) {
                refuseModDefect(
                        "MIXIN_CONFIG_MISSING_FIELD",
                        "Mixin 配置 " + configEntry + " 缺少必填字段 package",
                        List.of(configEntry + "#/package"));
            }
            String packageName = packageNode.asText();
            boolean required = resolveRequired(config, configEntry);
            List<UmIr.MixinClass> mixinClasses = new ArrayList<>();
            Map<String, String> declaredIn = new TreeMap<>();
            for (String listKey : MIXIN_CLASS_LISTS) {
                readMixinList(configEntry, packageName, listKey, config, declaredIn, mixinClasses);
            }
            mixinClasses.sort(Comparator.comparing(UmIr.MixinClass::className)
                    .thenComparing(UmIr.MixinClass::classEntry));
            mixins.add(new UmIr.MixinConfig(
                    configEntry,
                    configEntry,
                    packageName,
                    required,
                    ignoredKeys(config),
                    List.copyOf(mixinClasses),
                    new UmIr.Origin(SOURCE_LOADER, configEntry, declaredPointer)));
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
         * required 的取值优先级：配置自身的 {@code required} &gt; {@code injectors.defaultRequire} &gt; true。
         * 没有显式声明时等价于 Mixin 的默认值（required=true、defaultRequire=1）。
         */
        private boolean resolveRequired(JsonNode config, String configEntry) {
            JsonNode declared = config.get("required");
            if (declared != null) {
                if (!declared.isBoolean()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 required 必须是布尔值",
                            List.of(configEntry + "#/required"));
                }
                return declared.asBoolean();
            }
            boolean required = true;
            JsonNode injectors = config.get("injectors");
            if (injectors != null) {
                if (!injectors.isObject()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 injectors 必须是对象",
                            List.of(configEntry + "#/injectors"));
                }
                JsonNode defaultRequire = injectors.get("defaultRequire");
                if (defaultRequire != null) {
                    if (!defaultRequire.isIntegralNumber()) {
                        refuseModDefect(
                                "MIXIN_CONFIG_INVALID",
                                "Mixin 配置 " + configEntry + " 的 injectors.defaultRequire 必须是整数",
                                List.of(configEntry + "#/injectors/defaultRequire"));
                    }
                    required = defaultRequire.asInt() != 0;
                }
                for (String key : asMap(injectors).keySet()) {
                    if (!"defaultRequire".equals(key)) {
                        unmapped.add(new UmIr.UnmappedDeclaration(
                                "mixinConfig.injectors." + key + " (" + configEntry + ")",
                                configEntry + "#/injectors/" + key,
                                "injectors 的逐注解覆盖没有 v1 等价表达；只有 defaultRequire 被承载为配置级 required"));
                    }
                }
            }
            return required;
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
                List<UmIr.MixinClass> sink) {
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
                readMixinClass(configEntry, packageName, simpleName, "/" + listKey + "/" + index)
                        .ifPresent(sink::add);
            }
        }

        private void rejectUnsupportedMixinKeys(JsonNode config, String configEntry) {
            for (Map.Entry<String, JsonNode> field : asMap(config).entrySet()) {
                if (MIXIN_CONFIG_SUPPORTED_KEYS.contains(field.getKey())
                        || MIXIN_CONFIG_IGNORED_KEYS.contains(field.getKey())) {
                    continue;
                }
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "mixinConfig." + field.getKey() + " (" + configEntry + ")",
                        configEntry + "#/" + field.getKey(),
                        "v1 未映射的 Mixin 配置键：该键不在白名单内，无法判定它对注入目标集合没有影响"));
            }
        }

        private Optional<UmIr.MixinClass> readMixinClass(
                String configEntry, String packageName, String simpleName, String pointer) {
            String className = packageName + "." + simpleName;
            String classEntry = className.replace('.', '/') + ".class";
            if (!jar.has(classEntry)) {
                refuseModDefect(
                        "MIXIN_CLASS_ABSENT",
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
            for (String targetClass : declared.targetClasses()) {
                for (MixinClassReader.Injection injection : declared.injections()) {
                    targets.add(new UmIr.InjectionTarget(
                            targetClass,
                            injection.targetMember(),
                            injection.strategy(),
                            new UmIr.Origin(SOURCE_LOADER, classEntry, injection.location())));
                }
            }
            targets.sort(Comparator.comparing(UmIr.InjectionTarget::targetClass)
                    .thenComparing(UmIr.InjectionTarget::member)
                    .thenComparing(target -> target.strategy().name()));
            return Optional.of(new UmIr.MixinClass(
                    className, classEntry, List.copyOf(targets), new UmIr.Origin(SOURCE_LOADER, classEntry, pointer)));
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

        private UmIr.Mod assemble(UmIr.Identity identity, UmIr.Entrypoint entrypoint, UmIr.Side side) {
            List<UmIr.MixinConfig> sortedMixins = new ArrayList<>(mixins);
            sortedMixins.sort(Comparator.comparing(UmIr.MixinConfig::configId));
            List<UmIr.Dependency> sortedDependencies = new ArrayList<>(dependencies);
            sortedDependencies.sort(Comparator.comparing(UmIr.Dependency::modId)
                    .thenComparing(dependency -> dependency.kind().name()));
            List<UmIr.UnmappedDeclaration> sortedUnmapped = new ArrayList<>(unmapped);
            sortedUnmapped.sort(Comparator.comparing(UmIr.UnmappedDeclaration::declaration)
                    .thenComparing(UmIr.UnmappedDeclaration::pointer));
            return new UmIr.Mod(
                    UmIr.VERSION,
                    SOURCE_LOADER,
                    side,
                    new UmIr.Artifact(jar.fileName(), jar.sha256(), jar.sizeBytes()),
                    identity,
                    List.of(entrypoint),
                    List.copyOf(sortedMixins),
                    List.copyOf(sortedDependencies),
                    List.copyOf(sortedUnmapped));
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
