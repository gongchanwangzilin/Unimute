package dev.unimute.depend;

import dev.unimute.depend.DependencyMappingResult.Unmapped;
import dev.unimute.failure.FailureKind;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * {@code META-INF/neoforge.mods.toml} 的语法读取与依赖声明子集 → 与加载器无关的依赖声明。
 *
 * <p>只映射下列形态，别的形态一律记未映射并拒绝（默认拒绝，不用正则猜嵌套结构）：
 *
 * <pre>
 * modLoader="javafml"
 * loaderVersion="[1,)"
 * [[dependencies.examplemod]]
 * modId="neoforge"
 * type="required"          # required / optional / incompatible / discouraged
 * versionRange="[21.1,22)"
 * </pre>
 *
 * <p>type 的映射依据（NeoForge 的四个枚举语义）：
 * <ul>
 *   <li>{@code required} —— 缺了就加载失败 → {@link UmIr.DependencyKind#REQUIRED}</li>
 *   <li>{@code optional} —— 缺了不影响，装了会扩展 → {@link UmIr.DependencyKind#RECOMMENDS}</li>
 *   <li>{@code incompatible} —— 同时存在即失败 → {@link UmIr.DependencyKind#BREAKS}</li>
 *   <li>{@code discouraged} —— 同时存在会退化但通常不崩，属于“软性不推荐共存” → {@link UmIr.DependencyKind#SUGGESTS}</li>
 * </ul>
 *
 * <p>{@code type} 缺失时按旧的 Forge 布尔 {@code mandatory} 解释（{@code true} → {@code REQUIRED}，
 * {@code false} → {@code RECOMMENDS}）：多加载器同源模组把同一份 {@code mods.toml} 同时交给两家用，
 * 只在 {@code mandatory} 里表达强弱（Entity Model/Texture Features、ImmediatelyFast 的 NeoForge 制品都是这样）。
 * 两个字段都在时必须一致，互相矛盾按元数据缺陷拒绝；两个都缺才是缺陷——那时没有任何依据判定依赖强弱。
 *
 * <p>{@code ordering}、{@code side} 等字段携带行为语义（加载顺序、单侧限定），UMIR v1 没有等价表达，
 * 因此记 {@link FailureKind#LOADER_DEFECT} 并拒绝，而不是丢弃。块结构本身违反平台格式
 * （缺 modId、缺依赖强弱、type 取值非法、版本范围不是字符串、行内缺 {@code =}、非法转义）记
 * {@link FailureKind#MOD_DEFECT}。非依赖块（{@code [[mixins]]}、{@code [[accessTransformers]]} 等）
 * 同样拒绝：本子集没有它们的语义，忽略等于静默丢弃声明。
 *
 * <p>顶层标量键（{@code modLoader}、{@code loaderVersion}、{@code license} 这类）不是依赖声明，
 * 既不属于映射目标也不属于未映射声明；唯一例外是顶层 {@code dependencies}（内联/点号形式），它确实声明依赖，
 * 因此按未映射拒绝。
 *
 * <h2>为什么语法读取集中在本类</h2>
 *
 * <p>{@link #scan(String)} 是唯一的 TOML 读取入口：{@code [[mods]]}、{@code [[mixins]]} 与顶层标量由转换器消费，
 * {@code [[dependencies.<modid>]]} 由本类消费，两边必须对同一份文本得到同一个结论。第四轮真实制品证明了
 * 分散实现的代价——三个制品用 {@code '''多行字面量'''} 写 {@code description}、四个用行内注释，
 * 各自一套“去注释 + 读字面量”的功能迟早分叉。
 *
 * <p>支持的字面量形态：单行 basic（{@code "..."}，转义 {@code \" \\ \n \t \r}）、单行 literal（{@code '...'}）、
 * 多行 basic（{@code """..."""}）与多行 literal（{@code '''...'''}，多行 literal 内没有转义）。多行字符串按 TOML
 * 规范吞掉紧跟起始分隔符的那一个换行；收尾分隔符之后只允许空白与行尾注释。值之后的 {@code #} 注释被去掉，
 * 引号内的 {@code #} 保留。合法但不是字符串的标量（布尔/整数/浮点/数组）单独成一种读取结果
 * （{@link Assignment.NonText}）：它们是合法 TOML，不能报成“格式错误”，但 UMIR v1 只承接字符串。
 *
 * <p>读取取值不做“要么值要么空”：{@link Assignment} 的每个失败分支都把原因带出来，拒绝记录因此能写清
 * 哪一个字符、第几行出了问题，而不是笼统的“无法解码”。内联数组按结构读成非字符串字面量
 * （{@link Assignment.ScalarType#ARRAY}，保留原始文本——{@code provides}、{@code accessTransformers}
 * 就是这样写的）；内联表与日期时间不在 v1 子集内，报成明确的未支持形态而不是猜一个结构。
 */
public final class NeoForgeModsToml {

    public static final String PATH = "META-INF/neoforge.mods.toml";
    public static final String COMPONENT = "neoforge-dependency-mapper";
    public static final String PLATFORM_SPEC = "neoforge.mods.toml ([[dependencies.<modid>]] 子集)";
    public static final String SOURCE_LOADER = "NEOFORGE";

    private static final String HEADER_PREFIX = "dependencies.";

    private static final Map<String, UmIr.DependencyKind> TYPES = Map.of(
            "required", UmIr.DependencyKind.REQUIRED,
            "optional", UmIr.DependencyKind.RECOMMENDS,
            "incompatible", UmIr.DependencyKind.BREAKS,
            "discouraged", UmIr.DependencyKind.SUGGESTS);

    private static final Set<String> MAPPED_KEYS = Set.of("modId", "type", "versionRange");

    private static final Map<String, String> UNMAPPED_FIELD_SEMANTICS = Map.of(
            "ordering",
            "它决定依赖的加载顺序（NONE/BEFORE/AFTER/BY_DEPENDENCY_ORDERING），UMIR v1 没有顺序插槽",
            "side",
            "它把依赖限定到客户端或服务端单侧（BOTH/CLIENT/SERVER），UMIR v1 的 dependency 没有 side 字段");

    private static final String GENERIC_FIELD_SEMANTICS = "v1 没有该字段的映射，其行为语义会随搬运丢失";

    /**
     * 值特定的白名单：这些取值与 UMIR v1 的语义逐字等价，搬运与否不产生任何行为差别。
     *
     * <p>依据见 {@code docs/neo-forge-capabilities.md}：{@code ordering="NONE"} 在 NeoForge 里就是
     * “没有加载顺序约束”（其余取值 BEFORE/AFTER/BY_DEPENDENCY_ORDERING 仍然拒绝）；{@code side="BOTH"}
     * 在 NeoForge 里就是“两侧都要”，与没有 side 字段的 {@code REQUIRED} 完全同义
     * （{@code CLIENT} / {@code SERVER} 是真正的单侧限定，仍然拒绝）。
     */
    private static final Map<String, Set<String>> INERT_FIELD_VALUES =
            Map.of("ordering", Set.of("NONE"), "side", Set.of("BOTH"));

    /**
     * 本类真正读的依赖字段：不在这个集合里的键，NeoForge 的读取器也一律忽略（它只读
     * modId / type / mandatory / versionRange / ordering / side），拼错的键（例如 {@code mandator}）
     * 与作者自定义键都属于这一类。
     */
    /**
     * 转换器自己消费的数组表：{@code [[mods]]}（modId/version/展示键）与 {@code [[mixins]]}（config）。
     *
     * <p>与 {@link ForgeModsToml} 同一口径：这两类表的键值由 {@code convert/NeoForgeConverter} 读，
     * 本类只管依赖声明，所以在这里既不算未映射、也不重复定责。别的数组表（{@code [[accessTransformers]]}
     * 等）当前没有消费方，仍按未映射拒绝——静默丢弃声明比拒绝更糟。
     */
    private static final Set<String> CONVERTER_TABLES = Set.of("mods", "mixins");

    private static final Set<String> READ_KEYS;

    static {
        Set<String> keys = new HashSet<>(MAPPED_KEYS);
        keys.add("mandatory");
        keys.addAll(UNMAPPED_FIELD_SEMANTICS.keySet());
        keys.addAll(INERT_FIELD_VALUES.keySet());
        READ_KEYS = Set.copyOf(keys);
    }

    private static final String BASIC = "\"\"\"";
    private static final String LITERAL = "'''";

    private static final Pattern INTEGER = Pattern.compile("[+-]?\\d[\\d_]*");
    private static final Pattern FLOAT =
            Pattern.compile("[+-]?\\d[\\d_]*(\\.[\\d_]+)?([eE][+-]?\\d+)?");

    /** 一条赋值的读取结果：字符串值、合法但非字符串的标量、键值对本身不成立、或键成立而取值读不出来。 */
    public sealed interface Assignment {

        /** TOML 里合法但不是字符串的字面量种类（v1 只承接字符串，因此这些一律不映射）。 */
        enum ScalarType {
            BOOLEAN("布尔"),
            NUMBER("数字"),
            ARRAY("数组");

            private final String label;

            ScalarType(String label) {
                this.label = label;
            }

            public String label() {
                return label;
            }
        }

        /** 可解码的字符串字面量。 */
        record Values(String key, String value) implements Assignment {}

        /** 合法 TOML 标量，但不是字符串：UMIR v1 没有对应的取值类型。 */
        record NonText(String key, String literal, ScalarType type) implements Assignment {}

        /** 这一行不是键值对（缺 {@code =}、键名非法、{@code =} 落在注释里）。 */
        record MalformedLine(String raw, String problem) implements Assignment {}

        /** 键成立，但 {@code =} 右侧的字面量读不出来（引号不成对、非法转义、内联结构等）。 */
        record MalformedValue(String key, String problem) implements Assignment {}
    }

    /** 文档级语句：表头、坏表头、或一条赋值（赋值带物理行区间与原文）。行号从 1 开始。 */
    public sealed interface Statement {

        record Table(String name, boolean arrayOfTables, int lineNumber) implements Statement {}

        record BrokenHeader(String raw, String problem, int lineNumber) implements Statement {}

        /** 一条赋值；{@code lastLine} 与 {@code firstLine} 不同表示取值是多行字符串。 */
        record Field(int firstLine, int lastLine, String rawText, Assignment assignment) implements Statement {}
    }

    /**
     * 把整份 TOML 文本读成有序语句流。多行字符串在其起始行的读取过程中被整体消费，
     * 因此续行不会进入语句流，也不会被误认成表头或键值对。
     */
    public static List<Statement> scan(String toml) {
        if (toml == null) {
            throw new IllegalArgumentException("neoforge.mods.toml 文本不得为空");
        }
        List<String> lines = toml.lines().toList();
        List<Statement> statements = new ArrayList<>();
        int index = 0;
        while (index < lines.size()) {
            String bare = lines.get(index).strip();
            if (bare.isEmpty() || bare.startsWith("#")) {
                index++;
                continue;
            }
            if (bare.startsWith("[")) {
                statements.add(readHeader(bare, index + 1));
                index++;
                continue;
            }
            Read read = readField(lines, index);
            statements.add(new Statement.Field(
                    index + 1, read.lastIndex() + 1, lines.get(index).strip(), read.assignment()));
            index = read.lastIndex() + 1;
        }
        return List.copyOf(statements);
    }

    /** 解析一整份 {@code neoforge.mods.toml} 文本的依赖声明。 */
    public DependencyMappingResult parse(String toml) {
        List<DependencyDeclaration> mapped = new ArrayList<>();
        List<Unmapped> unmapped = new ArrayList<>();
        List<DependencyMappingResult.Ignored> ignored = new ArrayList<>();
        Zone zone = Zone.TOP_LEVEL;
        Block block = null;
        int nextIndex = 0;
        // 分母：每个 [[dependencies.<modid>]] 块在原文里就是一个依赖点（NeoForge 侧只承载单模组制品）。
        int declaredPoints = 0;
        for (Statement statement : scan(toml)) {
            switch (statement) {
                case dev.unimute.depend.NeoForgeModsToml.Statement.BrokenHeader broken -> {
                    block = closeBlock(block, mapped, unmapped, ignored);
                    zone = Zone.UNSUPPORTED;
                    unmapped.add(new Unmapped(
                            broken.raw(),
                            PATH + "#line " + broken.lineNumber(),
                            broken.problem(),
                            FailureKind.MOD_DEFECT));
                }
                case dev.unimute.depend.NeoForgeModsToml.Statement.Table table -> {
                    block = closeBlock(block, mapped, unmapped, ignored);
                    if (table.arrayOfTables()) {
                        nextIndex++;
                        block = openBlock(table, nextIndex, unmapped);
                        zone = block == null ? Zone.UNSUPPORTED : Zone.DEPENDENCIES;
                        declaredPoints++;
                    } else {
                        zone = Zone.UNSUPPORTED;
                        unmapped.add(new Unmapped(
                                "[" + table.name() + "]",
                                PATH + "#line " + table.lineNumber(),
                                "单表形式 [" + table.name() + "] 不在 v1 子集内（NeoForge 依赖用 [[dependencies.<modid>]] 数组表），"
                                        + "不猜测其语义，按默认拒绝处理",
                                FailureKind.LOADER_DEFECT));
                    }
                }
                case dev.unimute.depend.NeoForgeModsToml.Statement.Field field -> {
                    if (zone == Zone.DEPENDENCIES) {
                        assignField(block, field, unmapped, ignored);
                    } else if (zone == Zone.TOP_LEVEL) {
                        assignTopLevel(field, unmapped);
                    }
                    // Zone.UNSUPPORTED：整个区块已由一条区块级未映射声明覆盖，区块内的键值不再重复定责。
                }
            }
        }
        if (block != null) {
            flush(block, mapped, unmapped, ignored);
        }
        return new DependencyMappingResult(
                COMPONENT, PLATFORM_SPEC, mapped, unmapped, ignored, List.of(), declaredPoints, Map.of());
    }

    /** 当前所处的文档区域。 */
    private enum Zone {
        TOP_LEVEL,
        DEPENDENCIES,
        UNSUPPORTED
    }

    /** 打开一个 {@code [[...]]} 表；非依赖表把问题记进拒绝汇，并让后续键值脱离依赖域。 */
    private Block openBlock(Statement.Table table, int index, List<Unmapped> unmapped) {
        String name = table.name();
        if (CONVERTER_TABLES.contains(name)) {
            return null;
        }
        if (!name.startsWith(HEADER_PREFIX)) {
            unmapped.add(new Unmapped(
                    name,
                    PATH + "#line " + table.lineNumber(),
                    "v1 只解析 [[dependencies.<modid>]] 块，[[" + name + "]] 的语义没有被映射；"
                            + "忽略它等于静默丢弃声明，因此按默认拒绝处理",
                    FailureKind.LOADER_DEFECT));
            return null;
        }
        String modId = name.substring(HEADER_PREFIX.length()).strip();
        if (modId.isEmpty() || modId.indexOf('.') >= 0 || modId.indexOf('"') >= 0 || modId.indexOf('\'') >= 0) {
            unmapped.add(new Unmapped(
                    name,
                    PATH + "#line " + table.lineNumber(),
                    "表名 " + name + " 不是 v1 子集内的 [[dependencies.<modid>]] 形式（单级、无引号），不做形式推断",
                    FailureKind.LOADER_DEFECT));
            return null;
        }
        return new Block(modId, index, table.lineNumber());
    }

    private Block closeBlock(
            Block block,
            List<DependencyDeclaration> mapped,
            List<Unmapped> unmapped,
            List<DependencyMappingResult.Ignored> ignored) {
        if (block != null) {
            flush(block, mapped, unmapped, ignored);
        }
        return null;
    }

    /** 顶层键值：只有 {@code dependencies} 的内联/点号形式是依赖声明，其余顶层标量不在本子集范围内。 */
    private void assignTopLevel(Statement.Field field, List<Unmapped> unmapped) {
        switch (field.assignment()) {
            case Assignment.Values values -> {
                if (isDependencyKey(values.key())) {
                    unmapped.add(inlineDependency(values.key(), field.firstLine()));
                }
            }
            case Assignment.NonText nonText -> {
                if (isDependencyKey(nonText.key())) {
                    unmapped.add(inlineDependency(nonText.key(), field.firstLine()));
                }
            }
            case Assignment.MalformedLine malformed -> unmapped.add(new Unmapped(
                    field.rawText(),
                    PATH + "#line " + field.firstLine(),
                    malformed.problem() + "，块结构违反平台格式",
                    FailureKind.MOD_DEFECT));
            case Assignment.MalformedValue malformed -> {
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
        return "dependencies".equals(key) || key.startsWith(HEADER_PREFIX);
    }

    private static Unmapped inlineDependency(String key, int lineNumber) {
        return new Unmapped(
                key,
                PATH + "#line " + lineNumber,
                "依赖以顶层 " + key + " = ... 的内联/点号形式出现，v1 只解析 [[dependencies.<modid>]] 数组表块，不做形式转换",
                FailureKind.LOADER_DEFECT);
    }

    /** 依赖块内的一条键值。 */
    private void assignField(
            Block block, Statement.Field field, List<Unmapped> unmapped, List<DependencyMappingResult.Ignored> ignored) {
        block.lastContentLine = field.lastLine();
        String pointer = PATH + "#line " + field.firstLine();
        switch (field.assignment()) {
            case Assignment.Values values -> {
                if (!registerKey(block, values.key(), pointer, unmapped)) {
                    return;
                }
                if ("mandatory".equals(values.key())) {
                    String problem = "字段 mandatory 的取值 \"" + values.value()
                            + "\" 是字符串字面量，而该字段要求布尔字面量，块结构违反平台格式";
                    unmapped.add(new Unmapped(declaration(block, values.key()), pointer, problem, FailureKind.MOD_DEFECT));
                    return;
                }
                assignLiteral(block, declaration(block, values.key()), pointer, values.key(), values.value(),
                        unmapped, ignored);
            }
            case Assignment.NonText nonText -> {
                if (!registerKey(block, nonText.key(), pointer, unmapped)) {
                    return;
                }
                if ("mandatory".equals(nonText.key()) && nonText.type() == Assignment.ScalarType.BOOLEAN) {
                    assignMandatoryBoolean(block, nonText.literal(), pointer);
                    return;
                }
                if (!READ_KEYS.contains(nonText.key())) {
                    // 我们不读这个键（拼错的 / 作者自定义的）：上游只读 modId/type/mandatory/versionRange/
                    // ordering/side，其余键一律忽略，与取值类型无关。把它判成块结构违规的直接后果是
                    // 整件制品被拒——journeymap 夹带的 commonnetworking 就是这么消失的（mandator=false）。
                    block.ignored.add(new DependencyMappingResult.Ignored(
                            declaration(block, nonText.key()),
                            pointer,
                            nonText.key() + "=" + nonText.literal() + "：上游只读 modId/type/mandatory/versionRange/"
                                    + "ordering/side，未知键按上游语义忽略，不改变本宿主上这条依赖的判定"));
                    return;
                }
                String problem = "字段 " + nonText.key() + " 的取值 " + nonText.literal() + " 是 TOML "
                        + nonText.type().label() + " 字面量，而依赖字段要求字符串，块结构违反平台格式";
                unmapped.add(new Unmapped(declaration(block, nonText.key()), pointer, problem, FailureKind.MOD_DEFECT));
                block.fieldDefects.add(problem);
            }
            case Assignment.MalformedLine malformed -> unmapped.add(new Unmapped(
                    field.rawText(),
                    pointer,
                    malformed.problem() + "，块结构违反平台格式",
                    FailureKind.MOD_DEFECT));
            case Assignment.MalformedValue malformed -> {
                String problem = "字段 " + malformed.key() + " 的取值无法作为 TOML 字符串字面量读取：" + malformed.problem();
                unmapped.add(new Unmapped(declaration(block, malformed.key()), pointer, problem, FailureKind.MOD_DEFECT));
                block.fieldDefects.add(problem);
            }
        }
    }

    private static String declaration(Block block, String key) {
        return "[[" + HEADER_PREFIX + block.header + "]]." + key;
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
            List<Unmapped> unmapped,
            List<DependencyMappingResult.Ignored> ignored) {
        if (MAPPED_KEYS.contains(key)) {
            switch (key) {
                case "modId" -> block.modId = value;
                case "type" -> block.type = value;
                case "versionRange" -> block.versionRange = value;
                default -> throw new IllegalStateException("未覆盖的依赖字段: " + key);
            }
            return;
        }
        if (INERT_FIELD_VALUES.getOrDefault(key, Set.of()).contains(value)) {
            return;
        }
        if (!READ_KEYS.contains(key)) {
            // 同一条口径的字符串侧：拼错的键就该忽略，否则一个 typo 就是一个 MOD_DEFECT。
            ignored.add(new DependencyMappingResult.Ignored(
                    declaration,
                    pointer,
                    key + "=\"" + value + "\"：上游只读 modId/type/mandatory/versionRange/ordering/side，"
                            + "未知键按上游语义忽略，不改变本宿主上这条依赖的判定"));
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

    /**
     * 旧的 Forge 布尔写法 {@code mandatory=true/false}。
     *
     * <p>NeoForge 1.21 的元数据规范里 {@code type} 是必填，但多加载器同源模组把同一份 {@code mods.toml}
     * 同时交给两家用（Entity Model/Texture Features、ImmediatelyFast 的真实 NeoForge 制品都只写
     * {@code mandatory}），NeoForge 侧的读取器对缺失的 {@code type} 退回旧的布尔语义。我们做同一件事：
     * {@code mandatory=true} → {@link UmIr.DependencyKind#REQUIRED}，{@code false} →
     * {@link UmIr.DependencyKind#RECOMMENDS}。两个字段都在时必须一致，互相矛盾按元数据缺陷拒绝。
     */
    private void assignMandatoryBoolean(Block block, String value, String pointer) {
        block.mandatory = Boolean.valueOf(value);
    }

    /**
     * 依赖种类是否要求被依赖方存在：{@code REQUIRED} 与 {@code BREAKS} 只在对方存在时成立，
     * 对应旧的 {@code mandatory=true}；{@code RECOMMENDS} 与 {@code SUGGESTS} 允许对方缺席。
     */
    private static boolean requiresPresence(UmIr.DependencyKind kind) {
        return kind == UmIr.DependencyKind.REQUIRED || kind == UmIr.DependencyKind.BREAKS;
    }

    private void flush(
            Block block,
            List<DependencyDeclaration> mapped,
            List<Unmapped> unmapped,
            List<DependencyMappingResult.Ignored> ignored) {
        ignored.addAll(block.ignored);
        String decl = "[[" + HEADER_PREFIX + block.header + "]] #" + block.index;
        String pointer = PATH + "#lines " + block.startLine + "-" + block.lastContentLine;
        List<String> defects = new ArrayList<>(block.fieldDefects);
        if (block.modId == null || block.modId.isBlank()) {
            defects.add("块内缺少 modId（NeoForge 要求每个 [[dependencies.<modid>]] 块声明 modId），无法确定被依赖方");
        }
        UmIr.DependencyKind fromType = block.type == null ? null : TYPES.get(block.type);
        if (block.type != null && fromType == null) {
            defects.add("type=\"" + block.type + "\" 不在允许的 required/optional/incompatible/discouraged 之内");
        }
        if (block.type == null && block.mandatory == null) {
            defects.add("块内缺少依赖强弱：NeoForge 1.21 要求 type=required/optional/incompatible/discouraged，"
                    + "多加载器共用的 toml 可以写旧的 Forge 布尔 mandatory=true/false；两者都没有就无法判定"
                    + "这条依赖是硬依赖还是软依赖");
        }
        UmIr.DependencyKind kind = block.type != null
                ? fromType
                : (block.mandatory == null
                        ? null
                        : (block.mandatory ? UmIr.DependencyKind.REQUIRED : UmIr.DependencyKind.RECOMMENDS));
        if (block.mandatory != null && fromType != null && block.mandatory != requiresPresence(fromType)) {
            defects.add("mandatory=" + block.mandatory + " 与 type=\"" + block.type + "\" 互相矛盾："
                    + "同一份元数据给出了两个相反的依赖强弱结论，无法判定该按哪一个");
        }
        if (defects.isEmpty()) {
            mapped.add(new DependencyDeclaration(
                    block.modId,
                    kind,
                    block.versionRange,
                    new UmIr.Origin(
                            SOURCE_LOADER, PATH, "#[[dependencies." + block.header + "]] line " + block.startLine),
                    block.header));
        } else {
            unmapped.add(new Unmapped(decl, pointer, String.join("；", defects), FailureKind.MOD_DEFECT));
        }
    }

    // ---------------------------------------------------------------- 语法读取

    /** 一次字段读取的结果，与它消费到的最后一个物理行（0 基）。 */
    private record Read(Assignment assignment, int lastIndex) {}

    private static Statement readHeader(String bare, int lineNumber) {
        String line = stripComment(bare).strip();
        boolean array = line.startsWith("[[");
        String opening = array ? "[[" : "[";
        String closing = array ? "]]" : "]";
        if (!line.endsWith(closing)) {
            return new Statement.BrokenHeader(
                    line,
                    "表头 " + line + " 不完整（应为 " + opening + "名称" + closing + "），无法确定后续键值属于哪张表",
                    lineNumber);
        }
        String name = line.substring(opening.length(), line.length() - closing.length()).strip();
        // 真实制品会把整条点号路径整体加引号：`[["dependencies.examplemod"]]`（yacl-3.6.6 的
        // neoforge.mods.toml 就是这样）。引号在 TOML 里只是键名的书写形式，表名本身不变，
        // 所以这里剥掉一层引号再判——否则一份标准写法的制品会被判成「表名不是 v1 子集」。
        if (name.length() >= 2
                && ((name.startsWith("\"") && name.endsWith("\""))
                        || (name.startsWith("'") && name.endsWith("'")))) {
            name = name.substring(1, name.length() - 1);
        }
        if (name.isEmpty() || name.startsWith("[") || name.indexOf(']') >= 0) {
            return new Statement.BrokenHeader(
                    line,
                    "表头 " + line + " 不完整（名称缺失或含多余的 \"]\"），无法确定后续键值属于哪张表",
                    lineNumber);
        }
        return new Statement.Table(name, array, lineNumber);
    }

    private static Read readField(List<String> lines, int startIndex) {
        String raw = lines.get(startIndex);
        int separator = raw.indexOf('=');
        if (separator < 0) {
            return new Read(
                    new Assignment.MalformedLine(raw.strip(), "行内缺少 '='，无法解析为键值对：" + raw.strip()), startIndex);
        }
        String keyHead = raw.substring(0, separator);
        if (keyHead.indexOf('#') >= 0) {
            return new Read(
                    new Assignment.MalformedLine(raw.strip(), "'=' 落在注释分隔符之后，不是键值对：" + raw.strip()),
                    startIndex);
        }
        String key = keyHead.strip();
        if (key.isEmpty()) {
            return new Read(new Assignment.MalformedLine(raw.strip(), "'=' 左侧缺少键名：" + raw.strip()), startIndex);
        }
        if (key.indexOf('"') >= 0 || key.indexOf('\'') >= 0 || key.indexOf('[') >= 0 || key.indexOf(']') >= 0) {
            return new Read(
                    new Assignment.MalformedLine(
                            raw.strip(),
                            "键名 " + key + " 含引号或方括号，引号键/内联表不在 v1 子集内，不做形式推断"),
                    startIndex);
        }
        return readValue(lines, startIndex, separator + 1, key);
    }

    private static Read readValue(List<String> lines, int startIndex, int valueStart, String key) {
        String raw = lines.get(startIndex);
        int position = valueStart;
        while (position < raw.length() && (raw.charAt(position) == ' ' || raw.charAt(position) == '\t')) {
            position++;
        }
        String rest = raw.substring(position);
        if (rest.startsWith(BASIC)) {
            return readMultiline(lines, startIndex, rest, key, true);
        }
        if (rest.startsWith(LITERAL)) {
            return readMultiline(lines, startIndex, rest, key, false);
        }
        if (rest.startsWith("\"")) {
            return readSingleLineBasic(rest, key, startIndex);
        }
        if (rest.startsWith("'")) {
            return readSingleLineLiteral(rest, key, startIndex);
        }
        if (rest.startsWith("[")) {
            return readArrayLiteral(lines, startIndex, rest, key);
        }
        return readBareScalar(rest, key, startIndex);
    }

    private static Read readSingleLineBasic(String rest, String key, int startIndex) {
        int close = closingQuote(rest, '"');
        if (close < 0) {
            return new Read(
                    new Assignment.MalformedValue(key, "字符串字面量 " + rest + " 缺少收尾引号 \"（单行字符串不得跨行）"),
                    startIndex);
        }
        if (!isBlankOrComment(rest.substring(close + 1))) {
            return new Read(
                    new Assignment.MalformedValue(
                            key,
                            "字符串字面量 " + rest.strip() + " 的收尾引号之后还有内容 " + rest.substring(close + 1).strip()
                                    + "（多行字符串必须使用 " + BASIC + " 或 " + LITERAL + " 形式）"),
                    startIndex);
        }
        return new Read(decode(rest.substring(1, close), key, true), startIndex);
    }

    private static Read readSingleLineLiteral(String rest, String key, int startIndex) {
        int close = rest.indexOf('\'', 1);
        if (close < 0) {
            return new Read(
                    new Assignment.MalformedValue(key, "literal 字符串字面量 " + rest + " 缺少收尾引号 '（单行字符串不得跨行）"),
                    startIndex);
        }
        if (!isBlankOrComment(rest.substring(close + 1))) {
            return new Read(
                    new Assignment.MalformedValue(
                            key,
                            "literal 字符串字面量 " + rest.strip() + " 的收尾引号之后还有内容 "
                                    + rest.substring(close + 1).strip() + "（多行字符串必须使用 " + LITERAL + " 形式）"),
                    startIndex);
        }
        return new Read(new Assignment.Values(key, rest.substring(1, close)), startIndex);
    }

    private static Read readMultiline(List<String> lines, int startIndex, String rest, String key, boolean escapes) {
        String delimiter = escapes ? BASIC : LITERAL;
        StringBuilder body = new StringBuilder();
        String remainder = rest.substring(delimiter.length());
        int lineIndex = startIndex;
        while (lineIndex < lines.size()) {
            int close = closingDelimiter(remainder, delimiter, escapes);
            if (close >= 0) {
                body.append(remainder, 0, close);
                String tail = remainder.substring(close + delimiter.length());
                if (!isBlankOrComment(tail)) {
                    return new Read(
                            new Assignment.MalformedValue(
                                    key, "多行字符串收尾 " + delimiter + " 之后还有内容 " + tail.strip()),
                            lineIndex);
                }
                return new Read(decode(trimLeadingNewline(body.toString()), key, escapes), lineIndex);
            }
            body.append(remainder).append('\n');
            lineIndex++;
            if (lineIndex < lines.size()) {
                remainder = lines.get(lineIndex);
            }
        }
        return new Read(
                new Assignment.MalformedValue(
                        key, "多行字符串（以 " + delimiter + " 开头）直到文本末尾都没有收尾 " + delimiter),
                lines.size() - 1);
    }

    private static Assignment decode(String body, String key, boolean escapes) {
        if (!escapes) {
            return new Assignment.Values(key, body);
        }
        return switch (decodeEscapes(body)) {
            case Literal.Text text -> new Assignment.Values(key, text.value());
            case Literal.Invalid invalid ->
                new Assignment.MalformedValue(key, "取值 " + body + " 无法作为 TOML 字符串字面量读取：" + invalid.problem());
        };
    }

    private static String trimLeadingNewline(String body) {
        return body.startsWith("\n") ? body.substring(1) : body;
    }

    /**
     * TOML 内联数组字面量：{@code ["a", "b"]}，允许跨行、行内注释、元素间空白与尾逗号。
     *
     * <p>为什么要读它而不是报「取值无法读取」：{@code provides = ["indium"]}、
     * {@code accessTransformers = ["META-INF/accesstransformer.cfg"]} 都是<b>合法</b>声明，
     * 把合法声明说成「读不出来」等于把我们的能力缺口记到制品头上。这里只判定数组结构，产出
     * {@link Assignment.NonText}（{@link Assignment.ScalarType#ARRAY}，保留原始字面量），
     * 由转换器按自己的白名单决定承载还是留痕。
     *
     * <p>结构违规仍然报 {@link Assignment.MalformedValue}：缺少收尾 {@code ']'}、字符串没有收尾引号、
     * 空元素、元素之间缺逗号、元素后还有多余内容。
     */
    private static Read readArrayLiteral(List<String> lines, int startIndex, String rest, String key) {
        StringBuilder text = new StringBuilder();
        for (int index = startIndex; index < lines.size(); index++) {
            if (index > startIndex) {
                text.append('\n');
            }
            text.append(lines.get(index));
        }
        int offset = lines.get(startIndex).length() - rest.length();
        char quote = 0;
        int depth = 0;
        int position = offset;
        int end = -1;
        while (position < text.length()) {
            char current = text.charAt(position);
            if (quote != 0) {
                if (current == '\\' && quote == '"') {
                    position += 2;
                    continue;
                }
                if (current == quote) {
                    quote = 0;
                }
                position++;
                continue;
            }
            if (current == '#') {
                int newline = text.indexOf("\n", position);
                position = newline < 0 ? text.length() : newline;
                continue;
            }
            if (current == '"' || current == '\'') {
                quote = current;
                position++;
                continue;
            }
            if (current == '[' || current == '{') {
                depth++;
                position++;
                continue;
            }
            if (current == ']' || current == '}') {
                depth--;
                if (depth == 0) {
                    end = position;
                    position++;
                    break;
                }
                if (depth < 0) {
                    return new Read(
                            new Assignment.MalformedValue(key, "数组字面量 " + rest.strip() + " 的括号不配对"), startIndex);
                }
                position++;
                continue;
            }
            position++;
        }
        if (end < 0) {
            return new Read(
                    new Assignment.MalformedValue(
                            key,
                            (quote == 0
                                            ? "数组字面量 " + rest.strip() + " 缺少收尾 ']'"
                                            : "数组元素里的字符串没有收尾引号")
                                    + "（从第 " + (startIndex + 1) + " 行开始读到文件末尾仍未闭合）"),
                    startIndex);
        }
        int lastIndex = startIndex;
        for (int index = offset; index <= end; index++) {
            if (text.charAt(index) == '\n') {
                lastIndex++;
            }
        }
        String literal = text.substring(offset, end + 1);
        String tail = text.substring(end + 1);
        int newline = tail.indexOf('\n');
        String afterArray = newline < 0 ? tail : tail.substring(0, newline);
        if (!isBlankOrComment(afterArray)) {
            return new Read(
                    new Assignment.MalformedValue(
                            key, "数组字面量之后还有内容 " + afterArray.strip() + "，不是合法的 TOML 取值"),
                    lastIndex);
        }
        String problem = arrayStructureProblem(literal);
        if (problem != null) {
            return new Read(new Assignment.MalformedValue(key, problem), lastIndex);
        }
        return new Read(new Assignment.NonText(key, literal, Assignment.ScalarType.ARRAY), lastIndex);
    }

    /**
     * 数组元素结构检查：返回问题描述，{@code null} 表示结构成立。
     *
     * <p>只检查「元素的边界」——每个元素必须是一个可判定的单值（字符串、数字/布尔这类裸标量，
     * 或嵌套的数组/内联表）。元素内部的语义不由语法层解释。
     */
    private static String arrayStructureProblem(String literal) {
        String body = literal.substring(1, literal.length() - 1);
        StringBuilder current = new StringBuilder();
        char quote = 0;
        int depth = 0;
        java.util.List<String> pieces = new java.util.ArrayList<>();
        for (int index = 0; index < body.length(); index++) {
            char character = body.charAt(index);
            if (quote != 0) {
                current.append(character);
                if (character == '\\' && quote == '"' && index + 1 < body.length()) {
                    current.append(body.charAt(++index));
                    continue;
                }
                if (character == quote) {
                    quote = 0;
                }
                continue;
            }
            if (character == '#') {
                int newline = body.indexOf('\n', index);
                index = newline < 0 ? body.length() : newline;
                continue;
            }
            if (character == '"' || character == '\'') {
                quote = character;
                current.append(character);
                continue;
            }
            if (character == '[' || character == '{') {
                depth++;
                current.append(character);
                continue;
            }
            if (character == ']' || character == '}') {
                depth--;
                current.append(character);
                continue;
            }
            if (character == ',' && depth == 0) {
                pieces.add(current.toString());
                current.setLength(0);
                continue;
            }
            current.append(character);
        }
        pieces.add(current.toString());
        for (int index = 0; index < pieces.size(); index++) {
            String piece = pieces.get(index).strip();
            boolean last = index == pieces.size() - 1;
            if (piece.isEmpty()) {
                if (last) {
                    continue;
                }
                return "数组里有空元素（第 " + (index + 1) + " 个',' 之前没有取值）";
            }
            if (!isSingleElement(piece)) {
                return "数组元素 " + piece + " 不是可判定的单个取值（元素之间缺逗号，或元素后还有多余内容）";
            }
        }
        return null;
    }

    private static boolean isSingleElement(String piece) {
        char first = piece.charAt(0);
        if (first == '"' || first == '\'') {
            int close = first == '"' ? closingQuote(piece, '"') : piece.indexOf('\'', 1);
            return close >= 0 && piece.substring(close + 1).isBlank();
        }
        if (first == '[' || first == '{') {
            int depth = 0;
            char quote = 0;
            for (int index = 0; index < piece.length(); index++) {
                char character = piece.charAt(index);
                if (quote != 0) {
                    if (character == '\\' && quote == '"') {
                        index++;
                        continue;
                    }
                    if (character == quote) {
                        quote = 0;
                    }
                    continue;
                }
                if (character == '"' || character == '\'') {
                    quote = character;
                } else if (character == '[' || character == '{') {
                    depth++;
                } else if (character == ']' || character == '}') {
                    depth--;
                    if (depth == 0) {
                        return piece.substring(index + 1).isBlank();
                    }
                }
            }
            return false;
        }
        return piece.chars().noneMatch(Character::isWhitespace);
    }

    private static Read readBareScalar(String rest, String key, int startIndex) {
        int end = 0;
        while (end < rest.length() && rest.charAt(end) != ' ' && rest.charAt(end) != '\t' && rest.charAt(end) != '#') {
            end++;
        }
        String token = rest.substring(0, end);
        String tail = rest.substring(end);
        if (token.isEmpty()) {
            return new Read(new Assignment.MalformedValue(key, "取值为空：'=' 之后没有字面量"), startIndex);
        }
        if (!isBlankOrComment(tail)) {
            return new Read(
                    new Assignment.MalformedValue(key, "取值 " + rest.strip() + " 之后还有内容 " + tail.strip()),
                    startIndex);
        }
        if ("true".equals(token) || "false".equals(token)) {
            return new Read(new Assignment.NonText(key, token, Assignment.ScalarType.BOOLEAN), startIndex);
        }
        if (INTEGER.matcher(token).matches() || FLOAT.matcher(token).matches()) {
            return new Read(new Assignment.NonText(key, token, Assignment.ScalarType.NUMBER), startIndex);
        }
        return new Read(
                new Assignment.MalformedValue(
                        key, "取值 " + token + " 不是 v1 承接的字符串字面量（内联数组、内联表与 TOML 日期时间不做形式推断）"),
                startIndex);
    }

    private static int closingDelimiter(String text, String delimiter, boolean escapes) {
        int position = 0;
        while (position + delimiter.length() <= text.length()) {
            if (text.startsWith(delimiter, position) && !(escapes && isEscaped(text, position))) {
                return position;
            }
            position++;
        }
        return -1;
    }

    private static boolean isEscaped(String text, int position) {
        int backslashes = 0;
        int index = position - 1;
        while (index >= 0 && text.charAt(index) == '\\') {
            backslashes++;
            index--;
        }
        return backslashes % 2 == 1;
    }

    /** 收尾之后是否只剩空白与一条行尾注释。 */
    private static boolean isBlankOrComment(String tail) {
        String stripped = tail.strip();
        return stripped.isEmpty() || stripped.startsWith("#");
    }

    /** TOML 标量的读取结果：要么是字符串值，要么是一条含非法字符与位置的具体问题。 */
    private sealed interface Literal {

        record Text(String value) implements Literal {}

        record Invalid(String problem) implements Literal {}
    }

    private static int closingQuote(String raw, char quote) {
        int position = 1;
        while (position < raw.length()) {
            char current = raw.charAt(position);
            if (current == '\\' && quote == '"') {
                position += 2;
                continue;
            }
            if (current == quote) {
                return position;
            }
            position++;
        }
        return -1;
    }

    private static Literal decodeEscapes(String body) {
        StringBuilder decoded = new StringBuilder(body.length());
        int position = 0;
        while (position < body.length()) {
            char current = body.charAt(position);
            if (current != '\\') {
                decoded.append(current);
                position++;
                continue;
            }
            if (position + 1 >= body.length()) {
                return new Literal.Invalid(
                        "字符串字面量第 " + (position + 1) + " 个字符处出现孤立的反斜杠（后面没有被转义的字符）");
            }
            char escaped = body.charAt(position + 1);
            char replacement;
            switch (escaped) {
                case '"' -> replacement = '"';
                case '\\' -> replacement = '\\';
                case 'n' -> replacement = '\n';
                case 't' -> replacement = '\t';
                case 'r' -> replacement = '\r';
                default -> {
                    return new Literal.Invalid("字符串字面量第 " + (position + 1) + " 个字符处出现 TOML 不支持的转义 \\"
                            + escaped + "（v1 只支持 \\\" \\\\ \\n \\t \\r，无法无损解码）");
                }
            }
            decoded.append(replacement);
            position += 2;
        }
        return new Literal.Text(decoded.toString());
    }

    /** 去掉行尾注释，但保留引号内的 {@code #}。 */
    private static String stripComment(String line) {
        char quote = 0;
        for (int position = 0; position < line.length(); position++) {
            char current = line.charAt(position);
            if (quote != 0) {
                if (current == '\\' && quote == '"') {
                    position++;
                } else if (current == quote) {
                    quote = 0;
                }
                continue;
            }
            if (current == '"' || current == '\'') {
                quote = current;
            } else if (current == '#') {
                return line.substring(0, position);
            }
        }
        return line;
    }

    /** 一个 {@code [[dependencies.<modid>]]} 块的累积状态。 */
    private static final class Block {

        private final String header;
        private final int index;
        private final int startLine;
        private final Set<String> seen = new HashSet<>();
        private final List<String> fieldDefects = new ArrayList<>();
        private final List<DependencyMappingResult.Ignored> ignored = new ArrayList<>();
        private int lastContentLine;
        private String modId;
        private String type;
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
