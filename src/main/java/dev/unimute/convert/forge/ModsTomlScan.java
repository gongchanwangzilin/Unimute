package dev.unimute.convert.forge;

import dev.unimute.depend.ForgeModsToml;
import dev.unimute.depend.NeoForgeModsToml;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Forge 1.20.1 {@code META-INF/mods.toml} 的结构扫描：把整份声明按区块分区，并给依赖子集留一份按行对齐的投影。
 *
 * <p>这台扫描器只决定「每个区块属于谁的领域」，不解释取值：
 *
 * <ul>
 *   <li>{@code [[mods]]} / {@code [[mixins]]} → 转换器消费（身份、展示性键、Mixin 配置引用）；</li>
 *   <li>{@code [[dependencies.<modid>]]} → 投影给 {@link NeoForgeModsToml} 同族的
 *       {@link dev.unimute.depend.ForgeModsToml}，行号保持指向制品原文；</li>
 *   <li>顶层键 → 平台级/展示性键在这里消化，{@code clientSideOnly} 是唯一的侧别声明；</li>
 *   <li>其余区块（{@code [[accessTransformers]]}、{@code [modproperties.<modid>]} 等）→ 区块级未映射声明。</li>
 * </ul>
 *
 * <p>投影按物理行对齐：只有依赖块的表头与赋值行被复制回视图，其余行留空。因此依赖映射器看到的
 * {@code #line N} 仍指向制品里的真实行号，被投影掉的行已经在 {@link #unmapped()} 或转换器的分类里逐条记录，
 * 不存在被悄悄丢弃的声明。
 *
 * <p>顶层平台级键的判定依据见 {@code ForgeConverter} 的白名单说明：它们的取值只影响展示或平台自身的
 * 版本校验，UMIR v1 没有对应字段，本宿主也不按它们准入。
 */
final class ModsTomlScan {

    static final String PATH = "META-INF/mods.toml";

    private static final String DEPENDENCIES_PREFIX = "dependencies.";
    private static final String DEFAULT_LOADER = "javafml";

    /**
     * 顶层平台级/展示性键：取值只影响展示或 Forge 自身的版本匹配，不来自模组行为，UMIR v1 没有等价字段。
     *
     * <p>{@code loaderVersion} 是 FML 的版本区间；{@code license}/{@code issueTrackerURL}/{@code displayURL}/
     * {@code logoFile}/{@code logoBlur}/{@code bannerFile}/{@code authors}/{@code credits} 是展示信息；
     * {@code displayTest} 只决定模组在服务器列表上的版本匹配口径。{@code clientSideOnly} 不在此列，它是侧别声明。
     */
    private static final Set<String> PLATFORM_KEYS = Set.of(
            "loaderVersion",
            "license",
            "issueTrackerURL",
            "displayURL",
            "logoFile",
            "logoBlur",
            "bannerFile",
            "authors",
            "credits",
            "displayTest");

    /** {@code [[mods]]} 里被映射或被认定为展示性的键。 */
    static final Set<String> MODS_KEYS = Set.of(
            "modId",
            "version",
            "displayName",
            "description",
            "authors",
            "credits",
            "logoFile",
            "logoBlur",
            "displayURL",
            "issueTrackerURL",
            "license",
            "displayTest",
            "updateJSONURL",
            "itemIcon",
            "configBackground");

    /**
     * {@code [[mods]]} 里取值是布尔而不是字符串的展示性键。
     *
     * <p>Forge 的 {@code logoBlur} 是布尔（真实制品 FarmersDelight、ForgeConfigAPIPort 都写
     * {@code logoBlur = false}）。它只影响展示，因此按展示性忽略，不因为「类型不是字符串」判成元数据缺陷——
     * 该字段在平台规范里本来就是布尔。
     */
    private static final Set<String> PRESENTATIONAL_BOOLEAN_KEYS = Set.of("logoBlur");

    /**
     * 已知存在、但 v1 没有等价表达的键：它们的取值形态（这里是行内数组）不是缺陷，是能力缺口。
     *
     * <p>{@code provides} 声明本制品同时提供别的模组标识（依赖解析会把它当成那个模组存在），
     * Oculus 就是靠 {@code provides = ["iris"]} 冒充 Iris。UMIR v1 没有身份别名字段，搬运即丢失语义，
     * 因此记未映射而不是报「取值读不出来」。
     */
    private static final Map<String, String> KNOWN_UNSUPPORTED_KEYS = Map.of(
            "provides",
            "它声明本制品还提供别的模组标识（依赖解析会把 provides 当成那个模组存在），"
                    + "UMIR v1 没有 provides 字段，搬运即丢失身份别名");

    static final Set<String> MIXINS_KEYS = Set.of("config");

    private static final Map<String, Set<String>> REQUIRED_KEYS =
            Map.of("mods", Set.of("modId", "version"), "mixins", Set.of("config"));

    private static final Map<String, String> REQUIRED_REASONS = Map.of(
            "modId", "模组标识是 IR 身份的一半，缺失即无法确定我们加载的是谁",
            "version", "模组版本是 IR 身份的另一半，缺失即无法审计加载了哪个版本",
            "config", "没有 config 就不知道这块 [[mixins]] 指向哪份 Mixin 配置");

    private ModsTomlScan() {}

    /** 一个已映射区块的字段：取值与它出现的物理行号。 */
    record Field(String value, int lineNumber) {}

    /** 一个已解析的区块：字段按键名索引，行号用于生成定位指针。 */
    record ParsedTable(String name, int startLine, Map<String, Field> fields) {

        Field require(String key) {
            Field field = fields.get(key);
            if (field == null) {
                throw new IllegalStateException("[" + name + "] 块缺少字段 " + key + "，但结构校验已放行（内部不变量破坏）");
            }
            return field;
        }
    }

    /** 结构级问题：定责到本制品内部，带定位指针。 */
    record Issue(String code, String detail, List<String> locations) {}

    /**
     * 一次结构扫描的结果。
     *
     * @param clientSideOnly 顶层 {@code clientSideOnly} 的取值；没有声明时为 {@link Optional#empty()}
     * @param dependencyView 只保留依赖块行的文本投影，行号与原文一致
     */
    record Scanned(
            List<ParsedTable> modTables,
            List<ParsedTable> mixinTables,
            List<Issue> issues,
            List<UmIr.UnmappedDeclaration> unmapped,
            Optional<Boolean> clientSideOnly,
            Map<String, Integer> dependencyOwners,
            String dependencyView) {

        static Scanned of(String toml) {
            return new Builder(toml).build();
        }
    }

    /** 区块在转换器侧的去向。 */
    private enum Kind {
        TOP_LEVEL,
        MODS,
        MIXINS,
        DEPENDENCIES,
        UNSUPPORTED
    }

    private static final class Builder {

        private final List<String> lines;
        private final List<String> view;
        private final List<ParsedTable> modTables = new ArrayList<>();
        private final List<ParsedTable> mixinTables = new ArrayList<>();
        private final List<Issue> issues = new ArrayList<>();
        private final List<UmIr.UnmappedDeclaration> unmapped = new ArrayList<>();
        private final Map<String, Integer> owners = new TreeMap<>();

        private Kind kind = Kind.TOP_LEVEL;
        private String name = "";
        private boolean arrayOfTables;
        private int startLine = 1;
        private int endLine = 1;
        private Map<String, Field> fields = new TreeMap<>();
        private Boolean clientSideOnly;

        Builder(String toml) {
            this.lines = toml.lines().toList();
            this.view = new ArrayList<>(java.util.Collections.nCopies(lines.size(), ""));
        }

        Scanned build() {
            for (NeoForgeModsToml.Statement statement : NeoForgeModsToml.scan(join())) {
                switch (statement) {
                    case NeoForgeModsToml.Statement.Table table -> openTable(table);
                    case NeoForgeModsToml.Statement.BrokenHeader broken -> {
                        closeTable();
                        kind = Kind.UNSUPPORTED;
                        issues.add(new Issue(
                                "FORGE_MOD_METADATA_INVALID",
                                PATH + " 第 " + broken.lineNumber() + " 行不是合法的表头：" + broken.problem(),
                                List.of(PATH + "#line " + broken.lineNumber())));
                    }
                    case NeoForgeModsToml.Statement.Field field -> acceptField(field);
                }
            }
            closeTable();
            return new Scanned(
                    List.copyOf(modTables),
                    List.copyOf(mixinTables),
                    List.copyOf(issues),
                    List.copyOf(unmapped),
                    Optional.ofNullable(clientSideOnly),
                    Map.copyOf(owners),
                    String.join("\n", view));
        }

        private String join() {
            return String.join("\n", lines);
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
                ForgeModsToml.dependencyOwner(name.substring(DEPENDENCIES_PREFIX.length()))
                        .ifPresent(owner -> owners.putIfAbsent(owner, table.lineNumber()));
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
            if (table.name().startsWith(DEPENDENCIES_PREFIX)
                    && ForgeModsToml.dependencyOwner(table.name().substring(DEPENDENCIES_PREFIX.length()))
                            .isPresent()) {
                return Kind.DEPENDENCIES;
            }
            return Kind.UNSUPPORTED;
        }

        private void acceptField(NeoForgeModsToml.Statement.Field field) {
            endLine = Math.max(endLine, field.lastLine());
            if (kind == Kind.TOP_LEVEL) {
                acceptTopLevel(field);
            } else if (kind == Kind.MODS || kind == Kind.MIXINS) {
                acceptMappedField(field);
            } else if (kind == Kind.DEPENDENCIES) {
                for (int line = field.firstLine(); line <= field.lastLine(); line++) {
                    view.set(line - 1, lines.get(line - 1));
                }
            }
            // Kind.UNSUPPORTED：整个区块已由一条区块级未映射声明覆盖，区块内键值不再重复定责。
        }

        private void closeTable() {
            if (kind == Kind.MODS || kind == Kind.MIXINS) {
                for (String required : REQUIRED_KEYS.getOrDefault(name, Set.of())) {
                    if (!fields.containsKey(required)) {
                        issues.add(new Issue(
                                "FORGE_MOD_METADATA_MISSING_FIELD",
                                header() + " 块（第 " + startLine + " 行）缺少必填字段 " + required + "（"
                                        + REQUIRED_REASONS.get(required) + "）",
                                List.of(PATH + "#line " + startLine)));
                    }
                }
                ParsedTable parsed = new ParsedTable(name, startLine, Map.copyOf(fields));
                if (kind == Kind.MODS) {
                    modTables.add(parsed);
                } else {
                    mixinTables.add(parsed);
                }
            } else if (kind == Kind.UNSUPPORTED) {
                unmapped.add(new UmIr.UnmappedDeclaration(header(), pointer(), unsupportedReason()));
            }
            kind = Kind.TOP_LEVEL;
            fields = new TreeMap<>();
        }

        private void acceptTopLevel(NeoForgeModsToml.Statement.Field field) {
            switch (field.assignment()) {
                case NeoForgeModsToml.Assignment.Values values -> classifyTopLevelKey(values.key(), values.value(), field.firstLine(), false);
                case NeoForgeModsToml.Assignment.NonText nonText -> classifyTopLevelKey(
                        nonText.key(), nonText.literal(), field.firstLine(), true);
                case NeoForgeModsToml.Assignment.MalformedLine malformed -> issues.add(new Issue(
                        "FORGE_MOD_METADATA_INVALID",
                        PATH + " 第 " + field.firstLine() + " 行不是可解析的键值对：" + malformed.problem(),
                        List.of(PATH + "#line " + field.firstLine())));
                case NeoForgeModsToml.Assignment.MalformedValue malformed -> issues.add(new Issue(
                        "FORGE_MOD_METADATA_INVALID",
                        PATH + " 第 " + field.firstLine() + " 行的字段 " + malformed.key() + " 取值无法读取："
                                + malformed.problem(),
                        List.of(PATH + "#line " + field.firstLine())));
            }
        }

        private void classifyTopLevelKey(String key, String value, int lineNumber, boolean literal) {
            String pointer = PATH + "#line " + lineNumber;
            if ("modLoader".equals(key)) {
                if (!literal && !DEFAULT_LOADER.equals(value)) {
                    unmapped.add(new UmIr.UnmappedDeclaration(
                            "modLoader=" + value,
                            pointer,
                            "v1 只承接 javafml 语言加载器的模组：" + value
                                    + " 的模组入口不是 @Mod 类，入口点映射不成立，不做推断"));
                }
                return;
            }
            if ("clientSideOnly".equals(key)) {
                if (literal && ("true".equals(value) || "false".equals(value))) {
                    clientSideOnly = Boolean.valueOf(value);
                    return;
                }
                issues.add(new Issue(
                        "FORGE_MOD_METADATA_INVALID",
                        PATH + " 第 " + lineNumber + " 行的 clientSideOnly 取值 " + value
                                + " 不是布尔字面量，而该字段决定模组是否只存在于客户端，读不出来就无法判定侧别",
                        List.of(pointer)));
                return;
            }
            if (PLATFORM_KEYS.contains(key)) {
                return;
            }
            if ("dependencies".equals(key) || key.startsWith(DEPENDENCIES_PREFIX)) {
                unmapped.add(new UmIr.UnmappedDeclaration(
                        key,
                        pointer,
                        "依赖以顶层 " + key + " = ... 的内联/点号形式出现，v1 只承接 [[dependencies.<modid>]] 数组表，"
                                + "不做形式转换"));
                return;
            }
            unmapped.add(new UmIr.UnmappedDeclaration(
                    key, pointer, "v1 没有顶层键 " + key + " 的映射，其行为语义会随搬运丢失"));
        }

        private void acceptMappedField(NeoForgeModsToml.Statement.Field field) {
            Set<String> mappedOrPresentational = kind == Kind.MODS ? MODS_KEYS : MIXINS_KEYS;
            String pointer = PATH + "#line " + field.firstLine();
            switch (field.assignment()) {
                case NeoForgeModsToml.Assignment.Values values -> {
                    Field previous = fields.put(values.key(), new Field(values.value(), field.firstLine()));
                    if (previous != null) {
                        issues.add(new Issue(
                                "FORGE_MOD_METADATA_INVALID",
                                header() + " 块（第 " + startLine + " 行）内重复声明字段 " + values.key()
                                        + "，TOML 不允许同表重复键",
                                List.of(pointer)));
                    }
                    if (!mappedOrPresentational.contains(values.key())) {
                        unmapped.add(new UmIr.UnmappedDeclaration(
                                header() + "." + values.key(),
                                pointer,
                                "v1 没有 " + header() + " 的键 " + values.key() + " 的映射，其行为语义会随搬运丢失"));
                    }
                }
                case NeoForgeModsToml.Assignment.NonText nonText -> {
                    if (KNOWN_UNSUPPORTED_KEYS.containsKey(nonText.key())) {
                        unmapped.add(new UmIr.UnmappedDeclaration(
                                header() + "." + nonText.key(),
                                pointer,
                                KNOWN_UNSUPPORTED_KEYS.get(nonText.key())));
                        return;
                    }
                    if (mappedOrPresentational.contains(nonText.key())
                            && PRESENTATIONAL_BOOLEAN_KEYS.contains(nonText.key())
                            && nonText.type() == NeoForgeModsToml.Assignment.ScalarType.BOOLEAN) {
                        return;
                    }
                    if (mappedOrPresentational.contains(nonText.key())) {
                        issues.add(new Issue(
                                "FORGE_MOD_METADATA_INVALID",
                                header() + " 的键 " + nonText.key() + " 取值 " + nonText.literal() + " 是 TOML "
                                        + nonText.type().label() + " 字面量，而该字段要求字符串",
                                List.of(pointer)));
                    } else {
                        unmapped.add(new UmIr.UnmappedDeclaration(
                                header() + "." + nonText.key(),
                                pointer,
                                "v1 没有 " + header() + " 的键 " + nonText.key() + " 的映射（实测为 TOML "
                                        + nonText.type().label() + " 字面量），其行为语义会随搬运丢失"));
                    }
                }
                case NeoForgeModsToml.Assignment.MalformedLine malformed -> issues.add(new Issue(
                        "FORGE_MOD_METADATA_INVALID",
                        PATH + " 第 " + field.firstLine() + " 行（" + header() + " 块内）不是可解析的键值对："
                                + malformed.problem(),
                        List.of(pointer)));
                case NeoForgeModsToml.Assignment.MalformedValue malformed -> {
                    if (KNOWN_UNSUPPORTED_KEYS.containsKey(malformed.key())) {
                        unmapped.add(new UmIr.UnmappedDeclaration(
                                header() + "." + malformed.key(),
                                pointer,
                                KNOWN_UNSUPPORTED_KEYS.get(malformed.key())));
                        return;
                    }
                    issues.add(new Issue(
                            "FORGE_MOD_METADATA_INVALID",
                            PATH + " 第 " + field.firstLine() + " 行（" + header() + " 块内）的字段 " + malformed.key()
                                    + " 取值无法读取：" + malformed.problem(),
                            List.of(pointer)));
                }
            }
        }

        private String header() {
            return arrayOfTables ? "[[" + name + "]]" : "[" + name + "]";
        }

        private String pointer() {
            return endLine == startLine
                    ? PATH + "#line " + startLine
                    : PATH + "#lines " + startLine + "-" + endLine;
        }

        private String unsupportedReason() {
            return arrayOfTables
                    ? "v1 只承接 [[mods]]、[[mixins]] 与 [[dependencies.<modid>]]；" + header()
                            + " 的行为语义没有等价表达，忽略等于静默丢弃声明"
                    : "v1 只承接数组表 [[mods]]/[[mixins]]/[[dependencies.<modid>]]；单表 " + header()
                            + " 不做形式推断，忽略等于静默丢弃声明";
        }

    }
}
