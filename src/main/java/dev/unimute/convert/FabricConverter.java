package dev.unimute.convert;

import dev.unimute.depend.DependencyMappingResult;
import dev.unimute.depend.FabricDependencyMapper;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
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
    private static final String MIXIN_SPEC = "Mixin 配置规范 (v1 支持子集)";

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

    private static final Set<String> MIXIN_CONFIG_SUPPORTED_KEYS = Set.of("package", "mixins");

    private record SlotContract(UmIr.Slot slot, String methodName, String descriptor, String sourceInterface) {}

    /** 转换结果。拒绝时若已产出部分 IR，会随结果返回以便审计。 */
    public sealed interface Outcome {
        record Converted(UmIr.Mod ir) implements Outcome {}

        record Refused(LoadRefusal refusal, Optional<UmIr.Mod> auditIr) implements Outcome {}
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
            session = new Session(jar);
        } catch (IOException e) {
            return refuseOutcome(Refusals.refuse(new FailureClassifier.Draft(
                    "MOD_METADATA_UNREADABLE",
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

        Session(SourceJar jar) throws IOException {
            this.jar = jar;
            this.root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(jar.requireEntry(MOD_JSON_ENTRY));
        }

        Outcome run() {
            Outcome earlyFailure = validateIdentity();
            if (earlyFailure != null) {
                return earlyFailure;
            }
            Set<String> known = new java.util.LinkedHashSet<>(PRESENTATIONAL_KEYS);
            known.addAll(DEPENDENCY_SECTION_KEYS);
            known.addAll(Set.of("schemaVersion", "id", "version", "entrypoints", "mixins", "environment"));
            rejectNonDefaultEnvironment();
            rejectUnknownTopLevelKeys(known);
            convertEntrypoints();
            convertMixins();
            convertDependencies();

            UmIr.Mod ir = assemble();
            if (!unmapped.isEmpty()) {
                LoadRefusal refusal = Refusals.capabilityGap(
                        "fabric-converter",
                        "v1 能力集之外的任何声明都必须显式拒绝，不得静默跳过",
                        "CLS-006",
                        "UNMAPPED_DECLARATIONS",
                        jar.fileName(),
                        "存在 " + unmapped.size() + " 条 v1 无法转换的声明，按 CLS-006 拒绝加载: "
                                + unmapped.get(0).declaration() + " @ " + unmapped.get(0).pointer()
                                + " —— 原因: " + unmapped.get(0).reason());
                return new Outcome.Refused(refusal, Optional.of(ir));
            }
            return new Outcome.Converted(ir);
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
         * {@code environment} 的默认值就是 {@code "*"}（两侧都加载），丢弃它语义无损——真实语料里它出现得最多，
         * 而拒绝它是纯粹的误杀。{@code client} / {@code server} 表示单侧可见，UMIR v1 没有侧别表达，仍按未映射拒绝。
         */
        private void rejectNonDefaultEnvironment() {
            String value = textual("environment").orElse("");
            if (!value.isEmpty() && !"*".equals(value)) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "environment=" + value,
                        MOD_JSON_ENTRY + "#/environment",
                        "v1 没有侧别表达，只接受 Fabric 默认值 \"*\""));
            }
        }

        private void rejectUnknownTopLevelKeys(Set<String> known) {
            for (String key : fieldNames()) {
                if (!known.contains(key)) {
                    unmapped.add(new UmIr.UnmappedDeclaration(
                            key, MOD_JSON_ENTRY + "#/" + key, "v1 没有该元数据键的映射"));
                }
            }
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
                        unmapped.add(new UmIr.UnmappedDeclaration(
                                "entrypoints." + section.getKey(),
                                MOD_JSON_ENTRY + "#/entrypoints/" + section.getKey(),
                                "v1 未定义的入口点键，插槽由我们定义，未知键一律拒绝"));
                        continue;
                    }
                    addEntrypointValues(section.getKey(), contract, section.getValue());
                }
            }
        }

        private void addEntrypointValues(
                String key, SlotContract contract, com.fasterxml.jackson.databind.JsonNode values) {
            if (values.isTextual()) {
                addEntrypoint(key, 0, contract, values.asText());
                return;
            }
            if (!values.isArray()) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "entrypoints." + key,
                        MOD_JSON_ENTRY + "#/entrypoints/" + key,
                        "v1 只支持字符串或字符串数组形式的入口点声明"));
                return;
            }
            for (int index = 0; index < values.size(); index++) {
                com.fasterxml.jackson.databind.JsonNode value = values.get(index);
                if (!value.isTextual()) {
                    unmapped.add(new UmIr.UnmappedDeclaration(
                            "entrypoints." + key + "[" + index + "]",
                            MOD_JSON_ENTRY + "#/entrypoints/" + key + "/" + index,
                            "v1 不支持带 adapter/对象形式的入口点声明"));
                    continue;
                }
                addEntrypoint(key, index, contract, value.asText());
            }
        }

        private void addEntrypoint(String key, int index, SlotContract contract, String className) {
            String pointer = "/entrypoints/" + key + "/" + index;
            String classEntry = className.replace('.', '/') + ".class";
            if (!jar.has(classEntry)) {
                refuseModDefect(
                        "入口点类 " + className + " 在制品中不存在（" + classEntry + "）",
                        List.of(MOD_JSON_ENTRY + "#" + pointer, classEntry),
                        "ENTRYPOINT_CLASS_ABSENT");
                return;
            }
            entrypoints.add(new UmIr.Entrypoint(
                    contract.slot(),
                    className,
                    contract.methodName(),
                    contract.descriptor(),
                    contract.sourceInterface(),
                    classEntry,
                    new UmIr.Origin(SOURCE_LOADER, MOD_JSON_ENTRY, pointer)));
        }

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
                for (int index = 0; index < node.size(); index++) {
                    com.fasterxml.jackson.databind.JsonNode configPath = node.get(index);
                    if (!configPath.isTextual()) {
                        refuseModDefect(
                                "mixins[" + index + "] 必须是字符串路径",
                                List.of(MOD_JSON_ENTRY + "#/mixins/" + index),
                                "MOD_METADATA_INVALID");
                        continue;
                    }
                    convertMixinConfig(configPath.asText(), index);
                }
            }
        }

        private void convertMixinConfig(String configEntry, int index) {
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
            rejectUnsupportedMixinKeys(config, configEntry);

            com.fasterxml.jackson.databind.JsonNode packageNode = config.get("package");
            if (packageNode == null || !packageNode.isTextual() || packageNode.asText().isBlank()) {
                refuseModDefect(
                        "Mixin 配置 " + configEntry + " 缺少必填字段 package",
                        List.of(configEntry + "#/package"),
                        "MIXIN_CONFIG_MISSING_FIELD");
                return;
            }
            String packageName = packageNode.asText();
            List<UmIr.MixinClass> mixinClasses = new ArrayList<>();
            com.fasterxml.jackson.databind.JsonNode mixinList = config.get("mixins");
            if (mixinList != null) {
                if (!mixinList.isArray()) {
                    refuseModDefect(
                            "Mixin 配置 " + configEntry + " 的 mixins 必须是数组",
                            List.of(configEntry + "#/mixins"),
                            "MIXIN_CONFIG_INVALID");
                    return;
                }
                for (int mixinIndex = 0; mixinIndex < mixinList.size(); mixinIndex++) {
                    com.fasterxml.jackson.databind.JsonNode mixinName = mixinList.get(mixinIndex);
                    if (!mixinName.isTextual()) {
                        refuseModDefect(
                                "Mixin 配置 " + configEntry + " 的 mixins[" + mixinIndex + "] 必须是字符串",
                                List.of(configEntry + "#/mixins/" + mixinIndex),
                                "MIXIN_CONFIG_INVALID");
                        continue;
                    }
                    Optional<UmIr.MixinClass> declared =
                            readMixinClass(configEntry, packageName, mixinName.asText(), "/mixins/" + mixinIndex);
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
                    new UmIr.Origin(SOURCE_LOADER, configEntry, originPointer)));
        }

        private void rejectUnsupportedMixinKeys(com.fasterxml.jackson.databind.JsonNode config, String configEntry) {
            for (String key : new TreeMap<>(asMap(config)).keySet()) {
                if (!MIXIN_CONFIG_SUPPORTED_KEYS.contains(key)) {
                    unmapped.add(new UmIr.UnmappedDeclaration(
                            "mixinConfig." + key + " (" + configEntry + ")",
                            configEntry + "#/" + key,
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
                        "Mixin 类 " + className + " 在制品中不存在（" + classEntry + "）",
                        List.of(configEntry + "#" + pointer, classEntry),
                        "MIXIN_CLASS_ABSENT");
                return Optional.empty();
            }
            MixinClassReader.Declared declared = MixinClassReader.read(className, jar.requireEntry(classEntry));
            if (!declared.declaresMixinTargets()) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        "mixin-class-without-target", classEntry, "@Mixin 未声明任何目标类，注入点不可判定"));
            }
            for (MixinClassReader.Unmapped item : declared.unmappable()) {
                unmapped.add(new UmIr.UnmappedDeclaration(item.declaration(), classEntry + "#" + item.location(), item.reason()));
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
                    className,
                    classEntry,
                    List.copyOf(targets),
                    new UmIr.Origin(SOURCE_LOADER, classEntry, pointer)));
        }

        private void convertDependencies() {
            DependencyMappingResult mapped = new FabricDependencyMapper().map(root);
            for (DependencyMappingResult.Unmapped item : mapped.unmapped()) {
                String detail = item.declaration() + " @ " + item.pointer() + ": " + item.reason();
                if (item.kind() == dev.unimute.failure.FailureKind.MOD_DEFECT) {
                    refuseModDefect(detail, List.of(item.pointer()), DependencyMappingResult.CODE_METADATA_INVALID);
                }
                unmapped.add(item.toIrUnmapped());
            }
            dependencies.addAll(mapped.dependencies());
        }

        private UmIr.Mod assemble() {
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
            List<UmIr.UnmappedDeclaration> sortedUnmapped = new ArrayList<>(unmapped);
            sortedUnmapped.sort(Comparator.comparing(UmIr.UnmappedDeclaration::declaration)
                    .thenComparing(UmIr.UnmappedDeclaration::pointer));

            return new UmIr.Mod(
                    UmIr.VERSION,
                    SOURCE_LOADER,
                    new UmIr.Artifact(jar.fileName(), jar.sha256(), jar.sizeBytes()),
                    new UmIr.Identity(textual("id").orElseThrow(), textual("version").orElseThrow(), textual("name").orElse(null)),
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
