package dev.unimute.depend;

import dev.unimute.depend.DependencyMappingResult.Unmapped;
import dev.unimute.failure.FailureKind;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Forge 1.20.1 {@code META-INF/mods.toml} 的依赖声明子集 → 与加载器无关的依赖声明。
 *
 * <p>只映射下列形态，别的形态一律记未映射并拒绝（默认拒绝，不用正则猜嵌套结构）：
 *
 * <pre>
 * [[dependencies.examplemod]]
 * modId = "forge"
 * mandatory = true          # 布尔：true 缺了即失败，false 缺了照常加载
 * versionRange = "[47,)"    # Maven 版本范围，逐字符保留
 * </pre>
 *
 * <p>{@code mandatory} 的映射依据（Forge 1.20.1 {@code ModInfo$ModVersion} 的实测语义，
 * 该字段以布尔读入，{@code mandatory=false} 的依赖在版本不满足时只记日志、不阻断加载）：
 * <ul>
 *   <li>{@code mandatory=true} —— 缺了就加载失败 → {@link UmIr.DependencyKind#REQUIRED}</li>
 *   <li>{@code mandatory=false} —— 缺了不影响，装了会扩展 → {@link UmIr.DependencyKind#RECOMMENDS}</li>
 * </ul>
 *
 * <p>NeoForge 的 {@code type="required|optional|incompatible|discouraged"} 枚举**不是** Forge 1.20.1 的字段：
 * 在 Forge 的依赖块里出现 {@code type} 是加载器之间的串味，v1 不做形式推断，按未映射拒绝。
 *
 * <p>{@code ordering}、{@code side} 携带行为语义（加载顺序、单侧限定），UMIR v1 的 dependency 没有等价字段。
 * 值特定的白名单仍然成立：{@code ordering="NONE"} 在 Forge 里就是「没有加载顺序约束」，{@code side="BOTH"}
 * 就是「两侧都要」，两者与没有该字段完全同义，因此不产生未映射；其余取值（BEFORE / AFTER /
 * BY_DEPENDENCY_ORDERING、CLIENT / SERVER）记 {@link FailureKind#LOADER_DEFECT} 并拒绝。
 * {@code referralUrl} 只是缺依赖时的提示链接，不进入任何加载判定，按展示性忽略。
 *
 * <p>块结构本身违反平台格式（缺 modId、缺 mandatory、mandatory 写成字符串、版本范围不是字符串、
 * 行内缺 {@code =}、非法转义）记 {@link FailureKind#MOD_DEFECT}。
 *
 * <h2>为什么语法读取复用 {@link NeoForgeModsToml#scan(String)}</h2>
 *
 * <p>{@code scan} 是与加载器无关的 TOML **语句流**读取器：输入文本，输出表头与键值语句（多行字面量整体消费、
 * 行内注释去掉、引号内的 {@code #} 保留），不含任何 NeoForge 语义。Forge 与 NeoForge 的元数据是同一门语言
 * （TOML）的两种方言，各自再实现一套「去注释 + 读字面量」迟早分叉——第四轮三个真实制品的多行字面量已经
 * 证明过一次。因此本类只复用语法的读取，方言的判断（哪些表、哪些键、什么取值合法）全在本类。
 *
 * <p>{@code [[mods]]}、{@code [[mixins]]} 块属于转换器的领域（身份、入口点、Mixin 配置），本类看到它们时
 * 不产生任何结论；不属于任何一方的表（{@code [[accessTransformers]]}、{@code [modproperties.<modid>]}）记未映射。
 */
public final class ForgeModsToml {

    public static final String PATH = "META-INF/mods.toml";
    public static final String COMPONENT = "forge-dependency-mapper";
    public static final String PLATFORM_SPEC = "mods.toml (Forge 1.20.1, [[dependencies.<modid>]] 子集)";
    public static final String SOURCE_LOADER = "FORGE";

    private static final String DEPENDENCIES_PREFIX = "dependencies.";

    /** 转换器的领域：这两类数组表的键值不由本类解释。 */
    private static final Set<String> CONVERTER_TABLES = Set.of("mods", "mixins");

    private static final Set<String> MAPPED_KEYS = Set.of("modId", "mandatory", "versionRange");

    /** 只影响提示信息的字段：不参与任何加载判定。 */
    private static final Set<String> PRESENTATIONAL_KEYS = Set.of("referralUrl");

    private static final Map<String, String> UNMAPPED_FIELD_SEMANTICS = Map.of(
            "ordering",
            "它决定依赖的加载顺序（NONE/BEFORE/AFTER/BY_DEPENDENCY_ORDERING），UMIR v1 没有顺序插槽",
            "side",
            "它把依赖限定到客户端或服务端单侧（BOTH/CLIENT/SERVER），UMIR v1 的 dependency 没有 side 字段",
            "type",
            "type 是 NeoForge 的枚举字段，Forge 1.20.1 用 mandatory 布尔表达依赖强弱；"
                    + "两种方言的取值不能互相翻译，v1 不做形式推断");

    private static final String GENERIC_FIELD_SEMANTICS = "v1 没有该字段的映射，其行为语义会随搬运丢失";

    /** 值特定的白名单：这些取值与「没有该字段」逐字同义，搬运与否不产生行为差别。 */
    private static final Map<String, Set<String>> INERT_FIELD_VALUES =
            Map.of("ordering", Set.of("NONE"), "side", Set.of("BOTH"));

    /**
     * 依赖块表头的归属方：裸 modid 与带引号的等价写法都接受。
     *
     * <p>TOML 的引号键与裸键是同一个键：{@code [[dependencies."solmaid"]]} 与 {@code [[dependencies.solmaid]]}
     * 在 Forge 眼里完全相同（真实制品 solmaid 就是这么写的）。按「合法写法不许判死」的口径，这里把单层引号
     * 剥掉；带点号的、引号内还有引号的、空的都返回空，交给调用方按「不是 v1 承接的形式」拒绝。
     */
    public static Optional<String> dependencyOwner(String raw) {
        String candidate = raw.strip();
        if (candidate.length() >= 2
                && ((candidate.startsWith("\"") && candidate.endsWith("\""))
                        || (candidate.startsWith("'") && candidate.endsWith("'")))) {
            candidate = candidate.substring(1, candidate.length() - 1);
        }
        if (candidate.isEmpty()
                || candidate.indexOf('.') >= 0
                || candidate.indexOf('"') >= 0
                || candidate.indexOf('\'') >= 0) {
            return Optional.empty();
        }
        return Optional.of(candidate);
    }

    /** 解析一整份 {@code mods.toml} 文本的依赖声明。 */
    public DependencyMappingResult parse(String toml) {
        List<DependencyDeclaration> mapped = new ArrayList<>();
        List<Unmapped> unmapped = new ArrayList<>();
        Zone zone = Zone.OTHER;
        Block block = null;
        int nextIndex = 0;
        for (NeoForgeModsToml.Statement statement : NeoForgeModsToml.scan(toml)) {
            switch (statement) {
                case NeoForgeModsToml.Statement.BrokenHeader broken -> {
                    block = flushBlock(block, mapped, unmapped);
                    zone = Zone.UNSUPPORTED;
                    unmapped.add(new Unmapped(
                            broken.raw(),
                            PATH + "#line " + broken.lineNumber(),
                            broken.problem(),
                            FailureKind.MOD_DEFECT));
                }
                case NeoForgeModsToml.Statement.Table table -> {
                    block = flushBlock(block, mapped, unmapped);
                    if (table.arrayOfTables()) {
                        nextIndex++;
                        block = openBlock(table, nextIndex, unmapped);
                        zone = block == null ? Zone.UNSUPPORTED : Zone.DEPENDENCIES;
                    } else {
                        zone = Zone.UNSUPPORTED;
                        unmapped.add(new Unmapped(
                                "[" + table.name() + "]",
                                PATH + "#line " + table.lineNumber(),
                                "单表形式 [" + table.name() + "] 不在 v1 子集内：Forge 用 [[dependencies.<modid>]] 数组表声"
                                        + "明依赖，[modproperties.*] 这类任意键值表是模组自己的配置，没有等价表达",
                                FailureKind.LOADER_DEFECT));
                    }
                }
                case NeoForgeModsToml.Statement.Field field -> {
                    if (zone == Zone.DEPENDENCIES) {
                        assignField(block, field, unmapped);
                    } else if (zone == Zone.OTHER) {
                        assignTopLevel(field, unmapped);
                    }
                    // Zone.UNSUPPORTED：整个区块已由一条区块级未映射声明覆盖，区块内的键值不再重复定责。
                }
            }
        }
        if (block != null) {
            flushBlock(block, mapped, unmapped);
        }
        return new DependencyMappingResult(COMPONENT, PLATFORM_SPEC, mapped, unmapped);
    }

    /** 当前所处的文档区域。 */
    private enum Zone {
        /** 顶层键值：属于转换器的领域，只有内联/点号形式的 dependencies 是本类的失败。 */
        OTHER,
        DEPENDENCIES,
        UNSUPPORTED
    }

    /** 打开一个 {@code [[...]]} 表；非依赖表把原因记进拒绝汇，或交给转换器处理。 */
    private Block openBlock(NeoForgeModsToml.Statement.Table table, int index, List<Unmapped> unmapped) {
        String name = table.name();
        if (CONVERTER_TABLES.contains(name)) {
            return null;
        }
        if (!name.startsWith(DEPENDENCIES_PREFIX)) {
            unmapped.add(new Unmapped(
                    name,
                    PATH + "#line " + table.lineNumber(),
                    "v1 只解析 [[dependencies.<modid>]] 块，[[" + name + "]] 没有转换路径；"
                            + "忽略它等于静默丢弃声明，因此按默认拒绝处理",
                    FailureKind.LOADER_DEFECT));
            return null;
        }
        Optional<String> owner = dependencyOwner(name.substring(DEPENDENCIES_PREFIX.length()));
        if (owner.isEmpty()) {
            unmapped.add(new Unmapped(
                    name,
                    PATH + "#line " + table.lineNumber(),
                    "表名 " + name + " 不是 v1 子集内的 [[dependencies.<modid>]] 形式（单级 modid），不做形式推断",
                    FailureKind.LOADER_DEFECT));
            return null;
        }
        return new Block(owner.get(), index, table.lineNumber());
    }

    private Block flushBlock(Block block, List<DependencyDeclaration> mapped, List<Unmapped> unmapped) {
        if (block != null) {
            flush(block, mapped, unmapped);
        }
        return null;
    }

    /** 顶层键值：只有 {@code dependencies} 的内联/点号形式是依赖声明，其余顶层键属于转换器。 */
    private void assignTopLevel(NeoForgeModsToml.Statement.Field field, List<Unmapped> unmapped) {
        switch (field.assignment()) {
            case NeoForgeModsToml.Assignment.Values values -> {
                if (isDependencyKey(values.key())) {
                    unmapped.add(inlineDependency(values.key(), field.firstLine()));
                }
            }
            case NeoForgeModsToml.Assignment.NonText nonText -> {
                if (isDependencyKey(nonText.key())) {
                    unmapped.add(inlineDependency(nonText.key(), field.firstLine()));
                }
            }
            case NeoForgeModsToml.Assignment.MalformedLine malformed -> unmapped.add(new Unmapped(
                    field.rawText(),
                    PATH + "#line " + field.firstLine(),
                    malformed.problem() + "，块结构违反平台格式",
                    FailureKind.MOD_DEFECT));
            case NeoForgeModsToml.Assignment.MalformedValue malformed -> {
                if (isDependencyKey(malformed.key())) {
                    unmapped.add(inlineDependency(malformed.key(), field.firstLine()));
                } else {
                    unmapped.add(new Unmapped(
                            field.rawText(),
                            PATH + "#line " + field.firstLine(),
                            "字段 " + malformed.key() + " 的取值无法读取：" + malformed.problem(),
                            FailureKind.MOD_DEFECT));
                }
            }
        }
    }

    private static boolean isDependencyKey(String key) {
        return "dependencies".equals(key) || key.startsWith(DEPENDENCIES_PREFIX);
    }

    private static Unmapped inlineDependency(String key, int lineNumber) {
        return new Unmapped(
                key,
                PATH + "#line " + lineNumber,
                "依赖以顶层 " + key + " = ... 的内联/点号形式出现，v1 只解析 [[dependencies.<modid>]] 数组表块，不做形式转换",
                FailureKind.LOADER_DEFECT);
    }

    /** 依赖块内的一条键值。 */
    private void assignField(Block block, NeoForgeModsToml.Statement.Field field, List<Unmapped> unmapped) {
        block.lastContentLine = field.lastLine();
        String pointer = PATH + "#line " + field.firstLine();
        switch (field.assignment()) {
            case NeoForgeModsToml.Assignment.Values values -> {
                if (!registerKey(block, values.key(), pointer, unmapped)) {
                    return;
                }
                if ("mandatory".equals(values.key())) {
                    String problem = "字段 mandatory 的取值 \"" + values.value()
                            + "\" 是字符串字面量，而 Forge 1.20.1 要求布尔字面量，块结构违反平台格式";
                    unmapped.add(new Unmapped(declaration(block, values.key()), pointer, problem, FailureKind.MOD_DEFECT));
                    block.fieldDefects.add(problem);
                    return;
                }
                assignLiteral(block, declaration(block, values.key()), pointer, values.key(), values.value(), unmapped);
            }
            case NeoForgeModsToml.Assignment.NonText nonText -> {
                if (!registerKey(block, nonText.key(), pointer, unmapped)) {
                    return;
                }
                if ("mandatory".equals(nonText.key()) && nonText.type() == NeoForgeModsToml.Assignment.ScalarType.BOOLEAN) {
                    block.mandatory = Boolean.valueOf(nonText.literal());
                    return;
                }
                String problem = "字段 " + nonText.key() + " 的取值 " + nonText.literal() + " 是 TOML "
                        + nonText.type().label() + " 字面量，而依赖字段要求字符串"
                        + ("mandatory".equals(nonText.key()) ? "（mandatory 要求布尔）" : "");
                unmapped.add(new Unmapped(declaration(block, nonText.key()), pointer, problem, FailureKind.MOD_DEFECT));
                block.fieldDefects.add(problem);
            }
            case NeoForgeModsToml.Assignment.MalformedLine malformed -> unmapped.add(new Unmapped(
                    field.rawText(),
                    pointer,
                    malformed.problem() + "，块结构违反平台格式",
                    FailureKind.MOD_DEFECT));
            case NeoForgeModsToml.Assignment.MalformedValue malformed -> {
                String problem = "字段 " + malformed.key() + " 的取值无法作为 TOML 字符串字面量读取：" + malformed.problem();
                unmapped.add(new Unmapped(declaration(block, malformed.key()), pointer, problem, FailureKind.MOD_DEFECT));
                block.fieldDefects.add(problem);
            }
        }
    }

    private static String declaration(Block block, String key) {
        return "[[" + DEPENDENCIES_PREFIX + block.header + "]]." + key;
    }

    /** 同一块内重复键：TOML 不允许，无法确定生效取值，返回 {@code false} 表示该键不再参与映射。 */
    private boolean registerKey(Block block, String key, String pointer, List<Unmapped> unmapped) {
        if (!block.seen.add(key)) {
            unmapped.add(new Unmapped(
                    declaration(block, key),
                    pointer,
                    "同一块内重复声明字段 " + key + "，TOML 不允许同表重复键，无法确定生效取值",
                    FailureKind.MOD_DEFECT));
            return false;
        }
        return true;
    }

    private void assignLiteral(
            Block block,
            String declaration,
            String pointer,
            String key,
            String value,
            List<Unmapped> unmapped) {
        if (MAPPED_KEYS.contains(key)) {
            if ("modId".equals(key)) {
                block.modId = value;
            } else {
                block.versionRange = value;
            }
            return;
        }
        if (PRESENTATIONAL_KEYS.contains(key)) {
            return;
        }
        if (INERT_FIELD_VALUES.getOrDefault(key, Set.of()).contains(value)) {
            return;
        }
        unmapped.add(new Unmapped(
                declaration,
                pointer,
                "字段 " + key + "=\"" + value + "\" 携带行为语义："
                        + UNMAPPED_FIELD_SEMANTICS.getOrDefault(key, GENERIC_FIELD_SEMANTICS)
                        + "；v1 无等价表达，搬运即丢失语义",
                FailureKind.LOADER_DEFECT));
    }

    private void flush(Block block, List<DependencyDeclaration> mapped, List<Unmapped> unmapped) {
        String decl = "[[" + DEPENDENCIES_PREFIX + block.header + "]] #" + block.index;
        String pointer = PATH + "#lines " + block.startLine + "-" + block.lastContentLine;
        List<String> defects = new ArrayList<>(block.fieldDefects);
        if (block.modId == null || block.modId.isBlank()) {
            defects.add("块内缺少 modId（Forge 要求每个 [[dependencies.<modid>]] 块声明 modId），无法确定被依赖方");
        }
        if (block.mandatory == null) {
            defects.add("块内缺少 mandatory（Forge 1.20.1 要求每个依赖块声明 mandatory=true/false），"
                    + "没有它就无法判定这条依赖是硬依赖还是软依赖");
        }
        if (defects.isEmpty()) {
            mapped.add(new DependencyDeclaration(
                    block.modId,
                    block.mandatory ? UmIr.DependencyKind.REQUIRED : UmIr.DependencyKind.RECOMMENDS,
                    block.versionRange,
                    new UmIr.Origin(
                            SOURCE_LOADER, PATH, "#[[dependencies." + block.header + "]] line " + block.startLine)));
        } else {
            unmapped.add(new Unmapped(decl, pointer, String.join("；", defects), FailureKind.MOD_DEFECT));
        }
    }

    /** 一个 {@code [[dependencies.<modid>]]} 块的累积状态。 */
    private static final class Block {

        private final String header;
        private final int index;
        private final int startLine;
        private final Set<String> seen = new HashSet<>();
        private final List<String> fieldDefects = new ArrayList<>();
        private int lastContentLine;
        private String modId;
        private Boolean mandatory;
        private String versionRange;

        Block(String header, int index, int startLine) {
            this.header = header;
            this.index = index;
            this.startLine = startLine;
            this.lastContentLine = startLine;
        }
    }
}
