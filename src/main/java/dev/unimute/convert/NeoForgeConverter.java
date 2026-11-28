package dev.unimute.convert;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.depend.DependencyMappingResult;
import dev.unimute.depend.NeoForgeModsToml;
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
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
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
 * {@link UmIr.Slot#INIT} 上的 {@code <init>::()V}——宿主 INIT 阶段实例化该类，效果与 FML 的模组构造一致。
 * 选 {@code <init>::()V} 而不是某个自定义方法名，是因为这里搬运的是 JVM 语义本身（对象构造），
 * 不引入我们臆造的方法约定。
 *
 * <p>这条映射在下列情形会失效，届时一律拒绝而不是当作可加载：
 *
 * <ul>
 *   <li>{@code @Mod} 类没有 public 无参构造器：FML 可以注入参数化构造器，我们只搬运 {@code ()V}，
 *       猜 Injector 语义就等于篡改；</li>
 *   <li>没有任何 {@code @Mod} 类，或存在多个：无法在不猜测的前提下选出唯一入口点；</li>
 *   <li>{@code @Mod} 注解的取值与本制品 {@code [[mods]]} 的 modId 不一致：两种身份声明互相矛盾。</li>
 * </ul>
 *
 * <p>另有一条同类的边界：{@code META-INF/} 下的条目（{@code module-info.class} 与多版本目录）不参与入口点扫描，
 * 因为多版本条目是同一个类的变体，计入会与主条目重复计数。
 *
 * <p>顶层 {@code modLoader} 必须是 {@code javafml}；{@code loaderVersion}、{@code license}、
 * {@code issueTrackerURL}、{@code logoFile} 属于平台级元数据，UMIR v1 没有等价字段，本宿主也不按它们做准入，
 * 因此既不映射也不产生未映射声明（显式取舍，记录在 round3 交付说明里）。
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
    private static final String INIT_DESCRIPTOR = "()V";

    private static final Pattern MOD_ID = Pattern.compile("^[a-z0-9_-]{2,64}$");

    /** 平台级元数据：不来自模组行为，UMIR v1 没有等价字段。 */
    private static final Set<String> TOP_LEVEL_PLATFORM_KEYS =
            Set.of("loaderVersion", "license", "issueTrackerURL", "logoFile");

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

    private static final Set<String> MIXIN_CONFIG_SUPPORTED_KEYS = Set.of("package", "mixins", "required");

    private static final Map<String, Set<String>> REQUIRED_KEYS =
            Map.of("mods", Set.of("modId", "version"), "mixins", Set.of("config"));

    private static final Map<String, String> REQUIRED_REASONS = Map.of(
            "modId", "模组标识是 IR 身份的一半，缺失即无法确定我们加载的是谁",
            "version", "模组版本是 IR 身份的另一半，缺失即无法审计加载了哪个版本",
            "config", "没有 config 就不知道这块 [[mixins]] 指向哪份 Mixin 配置");

    private static final String DEPENDENCIES_PREFIX = "dependencies.";

    /** 转换结果。拒绝时若已产出部分 IR，会随结果返回以便审计（与 {@link FabricConverter} 同形）。 */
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
                    "NOT_A_NEOFORGE_MOD_ARTIFACT",
                    jar.fileName(),
                    "CLS-006",
                    "制品缺少 " + MODS_TOML + "：没有可判定的 NeoForge 模组元数据",
                    new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, List.of(MODS_TOML))));
            return new Outcome.Refused(refusal, Optional.empty());
        }
        try {
            return new Session(jar).run();
        } catch (ModDefectSignal signal) {
            return refuseOutcome(signal.refusal());
        }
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
        private final List<UmIr.UnmappedDeclaration> unmapped = new ArrayList<>();

        Session(SourceJar jar) {
            this.jar = jar;
            this.scan = Scan.of(new String(jar.requireEntry(MODS_TOML), StandardCharsets.UTF_8));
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
            UmIr.Entrypoint entrypoint = readEntrypoint(identity);
            convertMixins();
            convertDependencies();

            unmapped.addAll(scan.unmapped());
            unmapped.sort(Comparator.comparing(UmIr.UnmappedDeclaration::declaration)
                    .thenComparing(UmIr.UnmappedDeclaration::pointer));
            UmIr.Mod ir = assemble(identity, entrypoint);
            if (!unmapped.isEmpty()) {
                UmIr.UnmappedDeclaration first = unmapped.get(0);
                LoadRefusal refusal = Refusals.capabilityGap(
                        "neoforge-converter",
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
            return new UmIr.Identity(modId.value(), version.value(), displayName);
        }

        /**
         * 扫描制品内全部主条目（跳过 {@code META-INF/}），找出唯一带 {@code @Mod} 的类，
         * 并把它的 public 无参构造器映射成 {@link UmIr.Slot#INIT} 上的 {@code <init>::()V}。
         */
        private UmIr.Entrypoint readEntrypoint(UmIr.Identity identity) {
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
                        "NEOFORGE_ENTRYPOINT_ABSENT",
                        "扫描了 " + scanned + " 个类条目（共 " + jar.entryNames().size()
                                + " 个条目；META-INF/ 下的模块描述符与多版本目录不参与扫描）都没有找到带 @"
                                + MOD_ANNOTATION_NAME + " 的类；NeoForge 的模组入口就是这个注解的类，缺失时没有可加载的入口点",
                        List.of(MODS_TOML),
                        METADATA_SPEC);
            }
            if (annotated.size() > 1) {
                refuseModDefect(
                        "NEOFORGE_ENTRYPOINT_AMBIGUOUS",
                        "找到 " + annotated.size() + " 个带 @" + MOD_ANNOTATION_NAME + " 的类（"
                                + annotated.stream().map(ModClass::className).toList()
                                + "）：多模组 jar 与多重入口在 v1 里没有表达，无法在不猜测的前提下选出唯一入口点",
                        annotated.stream().map(ModClass::entry).toList(),
                        METADATA_SPEC);
            }
            ModClass only = annotated.get(0);
            String declaredId = only.annotationValue();
            if (declaredId != null && !declaredId.isBlank() && !declaredId.equals(identity.id())) {
                refuseModDefect(
                        "NEOFORGE_ENTRYPOINT_MOD_ID_MISMATCH",
                        "@Mod(\"" + declaredId + "\") 声明的模组标识与 [[mods]] 的 modId=\""
                                + identity.id() + "\" 不一致：两份身份声明互相矛盾，无法判定哪一个是该模组的真实标识",
                        List.of(only.entry() + "#@Mod", MODS_TOML + "#[[mods]]"),
                        METADATA_SPEC);
            }
            if (!only.hasPublicNoArgConstructor()) {
                refuseModDefect(
                        "NEOFORGE_ENTRYPOINT_NO_DEFAULT_CONSTRUCTOR",
                        "@Mod 类 " + only.className() + " 没有 public 无参构造器（实测构造器："
                                + (only.constructors().isEmpty() ? "无" : String.join(", ", only.constructors()))
                                + "）；我们的 INIT 插槽要调用 <init>()V，无法确认即拒绝而不是当作可加载",
                        List.of(only.entry()),
                        METADATA_SPEC);
            }
            return new UmIr.Entrypoint(
                    UmIr.Slot.INIT,
                    only.className(),
                    INIT_METHOD,
                    INIT_DESCRIPTOR,
                    MOD_ANNOTATION_NAME,
                    only.entry(),
                    new UmIr.Origin(SOURCE_LOADER, only.entry(), "#@Mod"));
        }

        private void convertMixins() {
            Set<String> seen = new java.util.TreeSet<>();
            for (ParsedTable table : scan.mixinTables()) {
                Field config = table.require("config");
                if (!seen.add(config.value())) {
                    refuseModDefect(
                            "NEOFORGE_MOD_METADATA_INVALID",
                            "[[mixins]] 重复声明 config=\"" + config.value() + "\"（第 " + config.lineNumber()
                                    + " 行）：同一份 Mixin 配置被声明两次，无法判定哪一次生效",
                            List.of(MODS_TOML + "#line " + config.lineNumber()),
                            METADATA_SPEC);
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
            rejectUnsupportedMixinKeys(config, configEntry);

            JsonNode packageNode = config.get("package");
            if (packageNode == null || !packageNode.isTextual() || packageNode.asText().isBlank()) {
                refuseModDefect(
                        "MIXIN_CONFIG_MISSING_FIELD",
                        "Mixin 配置 " + configEntry + " 缺少必填字段 package",
                        List.of(configEntry + "#/package"),
                        MIXIN_SPEC);
            }
            String packageName = packageNode.asText();
            List<UmIr.MixinClass> mixinClasses = new ArrayList<>();
            JsonNode mixinList = config.get("mixins");
            if (mixinList != null) {
                if (!mixinList.isArray()) {
                    refuseModDefect(
                            "MIXIN_CONFIG_INVALID",
                            "Mixin 配置 " + configEntry + " 的 mixins 必须是数组",
                            List.of(configEntry + "#/mixins"),
                            MIXIN_SPEC);
                }
                for (int index = 0; index < mixinList.size(); index++) {
                    JsonNode mixinName = mixinList.get(index);
                    if (!mixinName.isTextual()) {
                        refuseModDefect(
                                "MIXIN_CONFIG_INVALID",
                                "Mixin 配置 " + configEntry + " 的 mixins[" + index + "] 必须是字符串",
                                List.of(configEntry + "#/mixins/" + index),
                                MIXIN_SPEC);
                    }
                    Optional<UmIr.MixinClass> declared =
                            readMixinClass(configEntry, packageName, mixinName.asText(), "/mixins/" + index);
                    declared.ifPresent(mixinClasses::add);
                }
            }
            mixinClasses.sort(Comparator.comparing(UmIr.MixinClass::className)
                    .thenComparing(UmIr.MixinClass::classEntry));
            mixins.add(new UmIr.MixinConfig(
                    configEntry,
                    configEntry,
                    packageName,
                    List.copyOf(mixinClasses),
                    new UmIr.Origin(SOURCE_LOADER, configEntry, declaredPointer)));
        }

        private void rejectUnsupportedMixinKeys(JsonNode config, String configEntry) {
            for (Map.Entry<String, JsonNode> field : asMap(config).entrySet()) {
                if (!MIXIN_CONFIG_SUPPORTED_KEYS.contains(field.getKey())) {
                    unmapped.add(new UmIr.UnmappedDeclaration(
                            "mixinConfig." + field.getKey() + " (" + configEntry + ")",
                            configEntry + "#/" + field.getKey(),
                            "v1 未映射的 Mixin 配置键"));
                }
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
                        List.of(configEntry + "#" + pointer, classEntry),
                        MIXIN_SPEC);
                return Optional.empty();
            }
            MixinClassReader.Declared declared = MixinClassReader.read(className, jar.requireEntry(classEntry));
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
         * 依赖声明由 M3（{@link NeoForgeModsToml#parse(String)}）负责：这里只做搬运与归属校验。
         *
         * <p>交给 M3 的是按行对齐的投影（非依赖块的行被替换成空行），这样 M3 的 {@code #line N} 定位仍指向
         * 制品里的真实行号；被投影掉的行已经由 {@link Scan} 逐条记录，不存在被悄悄丢弃的声明。
         */
        private void convertDependencies() {
            DependencyMappingResult mapped = new NeoForgeModsToml().parse(scan.dependencyView());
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

        private UmIr.Mod assemble(UmIr.Identity identity, UmIr.Entrypoint entrypoint) {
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
                    new UmIr.Artifact(jar.fileName(), jar.sha256(), jar.sizeBytes()),
                    identity,
                    List.of(entrypoint),
                    List.copyOf(sortedMixins),
                    List.copyOf(sortedDependencies),
                    List.copyOf(sortedUnmapped));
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
            Map<String, Integer> dependencyOwners,
            String dependencyView) {

        static Scan of(String toml) {
            List<String> lines = toml.lines().toList();
            List<String> view = new ArrayList<>(Collections.nCopies(lines.size(), ""));
            List<ParsedTable> modTables = new ArrayList<>();
            List<ParsedTable> mixinTables = new ArrayList<>();
            List<Issue> issues = new ArrayList<>();
            List<UmIr.UnmappedDeclaration> unmapped = new ArrayList<>();
            Map<String, Integer> owners = new TreeMap<>();
            for (MutableTable table : MutableTable.split(lines)) {
                if (table.name.isEmpty()) {
                    classifyTopLevel(table, issues, unmapped);
                } else if (table.arrayOfTables && "mods".equals(table.name)) {
                    modTables.add(parseTable(table, MODS_KEYS, issues, unmapped));
                } else if (table.arrayOfTables && "mixins".equals(table.name)) {
                    mixinTables.add(parseTable(table, MIXINS_KEYS, issues, unmapped));
                } else if (table.arrayOfTables && table.name.startsWith(DEPENDENCIES_PREFIX)) {
                    String owner = table.name.substring(DEPENDENCIES_PREFIX.length()).strip();
                    if (isBareModId(owner)) {
                        owners.putIfAbsent(owner, table.startLine);
                    }
                    view.set(table.startLine - 1, lines.get(table.startLine - 1));
                    for (Line line : table.lines) {
                        view.set(line.lineNumber - 1, line.raw);
                    }
                } else {
                    unmapped.add(new UmIr.UnmappedDeclaration(
                            table.header(),
                            table.pointer(),
                            table.arrayOfTables
                                    ? "v1 只承接 [[mods]]、[[mixins]] 与 [[dependencies.<modid>]]；" + table.header()
                                            + " 的行为语义没有等价表达，忽略等于静默丢弃声明"
                                    : "v1 只承接数组表 [[mods]]/[[mixins]]/[[dependencies.<modid>]]；单表 "
                                            + table.header() + " 不做形式推断，忽略等于静默丢弃声明"));
                }
            }
            return new Scan(
                    List.copyOf(modTables),
                    List.copyOf(mixinTables),
                    List.copyOf(issues),
                    List.copyOf(unmapped),
                    Map.copyOf(owners),
                    String.join("\n", view));
        }

        private static void classifyTopLevel(
                MutableTable table, List<Issue> issues, List<UmIr.UnmappedDeclaration> unmapped) {
            for (Line line : table.contentLines()) {
                switch (NeoForgeModsToml.readAssignment(line.raw)) {
                    case NeoForgeModsToml.Assignment.Invalid invalid -> issues.add(new Issue(
                            "NEOFORGE_MOD_METADATA_INVALID",
                            MODS_TOML + " 第 " + line.lineNumber + " 行不是可解析的键值对：" + invalid.problem(),
                            List.of(MODS_TOML + "#line " + line.lineNumber)));
                    case NeoForgeModsToml.Assignment.Values values ->
                        classifyTopLevelKey(values, line.lineNumber, unmapped);
                }
            }
        }

        private static void classifyTopLevelKey(
                NeoForgeModsToml.Assignment.Values values, int lineNumber, List<UmIr.UnmappedDeclaration> unmapped) {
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
            unmapped.add(new UmIr.UnmappedDeclaration(
                    values.key(), pointer, "v1 没有顶层键 " + values.key() + " 的映射，其行为语义会随搬运丢失"));
        }

        private static ParsedTable parseTable(
                MutableTable table,
                Set<String> mappedOrPresentational,
                List<Issue> issues,
                List<UmIr.UnmappedDeclaration> unmapped) {
            Map<String, Field> fields = new TreeMap<>();
            for (Line line : table.contentLines()) {
                switch (NeoForgeModsToml.readAssignment(line.raw)) {
                    case NeoForgeModsToml.Assignment.Invalid invalid -> issues.add(new Issue(
                            "NEOFORGE_MOD_METADATA_INVALID",
                            MODS_TOML + " 第 " + line.lineNumber + " 行（" + table.header() + " 块内）不是可解析的键值对："
                                    + invalid.problem(),
                            List.of(MODS_TOML + "#line " + line.lineNumber)));
                    case NeoForgeModsToml.Assignment.Values values -> {
                        Field previous = fields.put(values.key(), new Field(values.value(), line.lineNumber));
                        if (previous != null) {
                            issues.add(new Issue(
                                    "NEOFORGE_MOD_METADATA_INVALID",
                                    table.header() + " 块（第 " + table.startLine + " 行）内重复声明字段 "
                                            + values.key() + "，TOML 不允许同表重复键",
                                    List.of(MODS_TOML + "#line " + line.lineNumber)));
                        }
                        if (!mappedOrPresentational.contains(values.key())) {
                            unmapped.add(new UmIr.UnmappedDeclaration(
                                    table.header() + "." + values.key(),
                                    MODS_TOML + "#line " + line.lineNumber,
                                    "v1 没有 " + table.header() + " 的键 " + values.key() + " 的映射，其行为语义会随搬运丢失"));
                        }
                    }
                }
            }
            for (String required : REQUIRED_KEYS.getOrDefault(table.name, Set.of())) {
                if (!fields.containsKey(required)) {
                    issues.add(new Issue(
                            "NEOFORGE_MOD_METADATA_MISSING_FIELD",
                            table.header() + " 块（第 " + table.startLine + " 行）缺少必填字段 " + required + "（"
                                    + REQUIRED_REASONS.get(required) + "）",
                            List.of(MODS_TOML + "#line " + table.startLine)));
                }
            }
            return new ParsedTable(table.name, table.startLine, Map.copyOf(fields));
        }

        private static boolean isBareModId(String candidate) {
            return !candidate.isEmpty()
                    && candidate.chars().allMatch(ch -> Character.isLetterOrDigit(ch) || ch == '_' || ch == '-');
        }
    }

    /** 一个 {@code [[...]]}（或单表 {@code [...]}）区块，行号保持 1 基、与制品原文一致。 */
    private static final class MutableTable {

        private final String name;
        private final boolean arrayOfTables;
        private final int startLine;
        private final List<Line> lines = new ArrayList<>();
        private int endLine;

        private MutableTable(String name, boolean arrayOfTables, int startLine) {
            this.name = name;
            this.arrayOfTables = arrayOfTables;
            this.startLine = startLine;
            this.endLine = startLine;
        }

        static List<MutableTable> split(List<String> lines) {
            List<MutableTable> tables = new ArrayList<>();
            MutableTable current = new MutableTable("", false, 1);
            for (int index = 0; index < lines.size(); index++) {
                String probe = lines.get(index).strip();
                if (!probe.startsWith("[")) {
                    current.lines.add(new Line(index + 1, lines.get(index)));
                    current.endLine = index + 1;
                    continue;
                }
                tables.add(current);
                boolean array = probe.startsWith("[[");
                String body = probe.substring(array ? 2 : 1);
                int close = body.indexOf(array ? "]]" : "]");
                String name = close >= 0 ? body.substring(0, close).strip() : "";
                current = new MutableTable(name, array, index + 1);
            }
            tables.add(current);
            return tables;
        }

        List<Line> contentLines() {
            return lines.stream()
                    .filter(line -> !line.raw.strip().isEmpty())
                    .filter(line -> !line.raw.strip().startsWith("#"))
                    .toList();
        }

        String header() {
            return arrayOfTables ? "[[" + name + "]]" : "[" + name + "]";
        }

        String pointer() {
            return endLine == startLine
                    ? MODS_TOML + "#line " + startLine
                    : MODS_TOML + "#lines " + startLine + "-" + endLine;
        }
    }

    private record Line(int lineNumber, String raw) {}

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

    /** 一个带 {@code @Mod} 注解的类的字节码事实。 */
    private record ModClass(
            String className,
            String entry,
            String annotationValue,
            boolean annotated,
            boolean hasPublicNoArgConstructor,
            List<String> constructors) {

        static ModClass read(String entry, byte[] classBytes) {
            ModClassVisitor visitor = new ModClassVisitor(entry);
            new ClassReader(classBytes).accept(visitor, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
            return visitor.finish();
        }
    }

    private static final class ModClassVisitor extends ClassVisitor {

        private final String entry;
        private final List<String> constructors = new ArrayList<>();
        private String className = "";
        private String annotationValue;
        private boolean annotated;
        private boolean publicNoArgConstructor;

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
            };
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            if ("<init>".equals(name)) {
                constructors.add(visibilities(access) + "<init>" + descriptor);
                if (INIT_DESCRIPTOR.equals(descriptor) && (access & Opcodes.ACC_PUBLIC) != 0) {
                    publicNoArgConstructor = true;
                }
            }
            return null;
        }

        ModClass finish() {
            return new ModClass(
                    className,
                    entry,
                    annotationValue,
                    annotated,
                    publicNoArgConstructor,
                    List.copyOf(new java.util.TreeSet<>(constructors)));
        }

        private static String visibilities(int access) {
            if ((access & Opcodes.ACC_PUBLIC) != 0) {
                return "public ";
            }
            if ((access & Opcodes.ACC_PROTECTED) != 0) {
                return "protected ";
            }
            if ((access & Opcodes.ACC_PRIVATE) != 0) {
                return "private ";
            }
            return "package-private ";
        }
    }
}
