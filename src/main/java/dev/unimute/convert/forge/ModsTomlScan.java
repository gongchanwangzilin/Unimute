package dev.unimute.convert.forge;

import dev.unimute.depend.ForgeModsToml;
import dev.unimute.depend.NeoForgeModsToml;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.LinkedHashSet;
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
            "displayTest",
            "showAsResourcePack",
            "modUrl");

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
            "configBackground",
            "modUrl",
            "namespace",
            "bannerFile",
            "iconFile");

    /**
     * {@code [[mods]]} 里真正映射进 UMIR 的键（其余 {@link #MODS_KEYS} 是展示性的，只留痕不承载）。
     *
     * <p>{@code authors} 从这一批里搬进了承载面：模组屏要显示作者，而它只能读 IR——
     * 只留痕就迫使屏幕再解析一次 {@code mods.toml}，那就是第二个取作者的地方。
     *
     * <p>{@code modUrl}（Dynamic FPS 的 {@code https://dapprgames.com/mods}）、{@code namespace}
     * （Dynamic FPS 的 {@code net.lostluma}）、{@code bannerFile}/{@code iconFile} 都只被模组列表界面用到，
     * 不改变「加载哪些类、注入哪里、依赖谁」，因此与其它展示性键同列。
     */
    static final Set<String> MODS_MAPPED_KEYS = Set.of("modId", "version", "displayName", "authors");

    /**
     * {@code [[mods]]} 里取值是布尔而不是字符串的展示性键。
     *
     * <p>Forge 的 {@code logoBlur} 是布尔（真实制品 FarmersDelight、ForgeConfigAPIPort 都写
     * {@code logoBlur = false}）。它只影响展示，因此按展示性忽略，不因为「类型不是字符串」判成元数据缺陷——
     * 该字段在平台规范里本来就是布尔。
     */
    private static final Set<String> PRESENTATIONAL_BOOLEAN_KEYS = Set.of("logoBlur");

    /**
     * 已知存在、取值形态是数组、对加载判定没有影响而需要留痕的键。
     *
     * <p>{@code provides} 声明本制品同时提供别的模组标识（Forge 的依赖解析会把 provides 当成那个模组存在），
     * Oculus 就是靠 {@code provides = ["iris"]} 冒充 Iris。它是合法声明，不是「数组取值读不出来」的畸形值。
     * 我们的宿主按 {@code [[mods]].modId} 建立身份索引、不做别名解析，因此这条别名在这里不改变加载判定；
     * UMIR v1 没有身份别名字段，搬运即丢失语义，所以记留痕而不是归成制品缺陷。
     */
    private static final Map<String, String> IGNORED_ARRAY_KEYS = Map.of(
            "provides",
            "它声明本制品还提供别的模组标识（Forge 的依赖解析会把 provides 当成那个模组存在）；"
                    + "我们的宿主按 [[mods]].modId 建身份索引、不做别名解析，因此这条别名不改变本宿主的加载判定，"
                    + "UMIR v1 也没有身份别名字段可承载");

    /**
     * Access Transformer 的能力缺口理由：独立表与 {@code [[mods]]} 内联数组两种写法共用。
     *
     * <p>AT 是字节码级的访问拓宽：它把目标成员的可见性改成 public/protected 或加 final，让模组能直接读写
     * 原本被 Java 访问控制挡住的东西。我们的宿主没有 AT 执行器（与 Access Widener 同一类缺口），
     * 因此<b>这是我们的实现缺口，不是制品的缺陷</b>；拒绝时声明名固定为 {@code [[accessTransformers]]}
     * 或 {@code [[mods]].accessTransformers}，供上层分桶到能力缺口码。
     */
    static final String ACCESS_TRANSFORMERS_REASON =
            "Access Transformer 是字节码级访问拓宽：它改写目标成员的可见性，让模组能访问原本被访问控制挡住的目标；"
                    + "我们的宿主还没有 AT 执行器（与 Access Widener 同一类缺口），不承载它就无法忠实执行——"
                    + "这是我们的能力缺口，不是制品的缺陷";

    /** {@code [modproperties.<modid>]}：模组私有数据，加载器不读它做任何判定。 */
    private static final String MODPROPERTIES_REASON =
            "模组私有数据（例如 Catalogue 的 catalogueImageIcon）：Forge 与加载器都不按它做加载判定，"
                    + "UMIR v1 没有对应字段，因此按「已识别但不承载」留痕";

    /** 展示性键的留痕理由：不改变「加载哪些类、注入哪里、依赖谁」。 */
    private static final String PRESENTATIONAL_REASON =
            "展示/描述性字段：只被模组列表与更新检查界面用到，不改变「加载哪些类、注入哪里、依赖谁」，"
                    + "UMIR v1 没有对应字段，因此按「已识别但不承载」留痕";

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

    /** 已识别、不承载、也不拒绝的声明（留痕）：它是声明消失时的唯一答案，不允许静默丢弃。 */
    record Ignored(String declaration, String pointer, String reason) {}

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
            Set<String> metadataKeys,
            List<Ignored> ignored,
            Optional<Boolean> clientSideOnly,
            Map<String, Integer> dependencyOwners,
            String dependencyView,
            Map<String, String> topLevelScalars) {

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
        /** {@code [[accessTransformers]]}：能力缺口，显式拒绝并带固定声明名。 */
        ACCESS_TRANSFORMERS,
        /** {@code [modproperties.<modid>]}：模组私有数据，逐键留痕、不拒绝。 */
        MODPROPERTIES,
        UNSUPPORTED
    }

    private static final class Builder {

        private final List<String> lines;
        private final List<String> view;
        private final List<ParsedTable> modTables = new ArrayList<>();
        private final List<ParsedTable> mixinTables = new ArrayList<>();
        private final List<Issue> issues = new ArrayList<>();
        /** {@code [[accessTransformers]]} 块里读到的 {@code file} 值（可能一条都没有：块里没写这个键）。 */
        private final List<String> accessTransformerFiles = new ArrayList<>();
        /** 上面那些 {@code file} 是在哪个命名空间里写的；块里没写就是空串（不替它填 intermediary）。 */
        private String accessTransformerNamespace = "";
        /** {@code type}（{@code 1.21} 的 AT 块允许区分 {@code access_transformer} 一类语义）；没写就是空串。 */
        private String accessTransformerType = "";
        /** 块里见到但解不了的内容（数组形态、非文本、畸形行）：原文留在这里进缺口行，不许静默丢。 */
        private final List<String> accessTransformerUndecoded = new ArrayList<>();
        private final List<UmIr.UnmappedDeclaration> unmapped = new ArrayList<>();
        /** 我们没映射的元数据键的声明名：键进缺口台账，不进 CLS-006 的硬拒通道。 */
        private final Set<String> metadataKeys = new LinkedHashSet<>();
        private final List<Ignored> ignored = new ArrayList<>();
        private final Map<String, Integer> owners = new TreeMap<>();

        private Kind kind = Kind.TOP_LEVEL;
        /** 表头本身写坏了（不是「我们不支持这块」）：归因不同，到这里只为把两种形态分开。 */
        private boolean headerBroken;
        private String name = "";
        private boolean arrayOfTables;
        private int startLine = 1;
        private int endLine = 1;
        private Map<String, Field> fields = new TreeMap<>();
        private Boolean clientSideOnly;
        /** 顶层 {@code key = "value"} 原文，供目标版本闸门读 {@code loaderVersion} / {@code modLoader}。 */
        private final Map<String, String> scalars = new TreeMap<>();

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
                    Set.copyOf(metadataKeys),
                    List.copyOf(ignored),
                    Optional.ofNullable(clientSideOnly),
                    Map.copyOf(owners),
                    String.join("\n", view),
                    Map.copyOf(scalars));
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
                return isModProperties(table.name()) ? Kind.MODPROPERTIES : Kind.UNSUPPORTED;
            }
            if ("mods".equals(table.name())) {
                return Kind.MODS;
            }
            if ("mixins".equals(table.name())) {
                return Kind.MIXINS;
            }
            if ("accessTransformers".equals(table.name())) {
                return Kind.ACCESS_TRANSFORMERS;
            }
            if (table.name().startsWith(DEPENDENCIES_PREFIX)
                    && ForgeModsToml.dependencyOwner(table.name().substring(DEPENDENCIES_PREFIX.length()))
                            .isPresent()) {
                return Kind.DEPENDENCIES;
            }
            return Kind.UNSUPPORTED;
        }

        /**
         * {@code [[accessTransformers]]} 块的三个键：{@code file}（字符串或数组）、{@code namespace}、{@code type}。
         *
         * <p>只<b>记录</b>，不改变判决：AT 执行器仍然没有，这一块仍然是一条能力缺口。
         * 但缺口行必须能指着具体文件说话——1.21 的制品把 AT 拆成「文件 + 命名空间 + 类型」三元组，
         * 只说「有个 AT 块我们没接」的缺口行，读者既判断不了影响面，也没法在补上执行器之后复用。
         *
         * <p>数组形态（老写法 {@code file = ["a.cfg","b.cfg"]}）今天不解码：{@link NeoForgeModsToml.Assignment.NonText}
         * 只带原文。原文进 {@link #accessTransformerUndecoded}，缺口行里逐条列出，绝不静默丢。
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

        /**
         * 缺口行的声明名：仍以 {@code [[accessTransformers]]} 开头（上层按这个前缀分桶），后面带上读到的三元组。
         *
         * <p>没写 {@code file} 时明说「块里没有 file 键」——这与「我们没读到」是两件事，
         * 将来补执行器的人得能分清是哪一种。
         */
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

        /** 缺口理由：固定说明 + 这一块的实际内容（读不懂的键逐条列原文）。 */
        private String accessTransformerReason() {
            StringBuilder reason = new StringBuilder(ACCESS_TRANSFORMERS_REASON);
            if (!accessTransformerUndecoded.isEmpty()) {
                reason.append("；块内这些内容我们没解码，原文照录：")
                        .append(String.join(" | ", accessTransformerUndecoded));
            }
            return reason.toString();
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
            } else if (kind == Kind.MODPROPERTIES) {
                acceptModProperty(field);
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
            } else if (kind == Kind.ACCESS_TRANSFORMERS) {
                // 声明名仍以 [[accessTransformers]] 开头：上层按这个前缀分桶到 ACCESS_TRANSFORMER_UNSUPPORTED，
                // 1.20.1 的判决因此一格不变。这一轮多带的是**证据**：哪个文件、哪个命名空间、哪种类型，
                // 让缺口行能指着具体 AT 文件说话，而不是只说「有个 AT 块我们没接」。
                unmapped.add(new UmIr.UnmappedDeclaration(
                        accessTransformerDeclarationName(), pointer(), accessTransformerReason()));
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

        /** 记一条「这个键我们没映射」：键是缺口，不是未映射声明；身份在此点名，{@link GapLedger} 不再猜。 */
        private void unsupportedMetadataKey(String declaration, String pointer, String detail) {
            metadataKeys.add(declaration);
            unmapped.add(new UmIr.UnmappedDeclaration(declaration, pointer, detail));
        }

        private void classifyTopLevelKey(String key, String value, int lineNumber, boolean literal) {
            String pointer = PATH + "#line " + lineNumber;
            // 顶层键的原文一律留档：目标版本闸门要读 loaderVersion / modLoader，展示层要读 description / logoFile。
            // 条件是「键值有没有原文」，不是「值是不是裸 token」：曾经写成 if (literal) 才收，
            // 而 quoted 字符串（loaderVersion = "[47.1,48)" 这种唯一合法写法）走的正是另一条分支，
            // 于是 Forge 侧的目标版本闸门从上线起就没读到过顶层 loaderVersion，只靠依赖行猜版本线。
            scalars.put(key, value);
            if ("modLoader".equals(key)) {
                if (!DEFAULT_LOADER.equals(value)) {
                    unmapped.add(new UmIr.UnmappedDeclaration(
                            "modLoader=" + value,
                            pointer,
                            "语言加载器 " + value + "（例如 klf 是 Kotlin Forge 加载器的标识）的模组入口由该加载器"
                                    + "自己决定，不是 @Mod 类，我们的入口点映射只实现了 javafml——这是我们的能力缺口，"
                                    + "不是制品的缺陷，不做推断"));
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
                ignored.add(new Ignored(key, pointer, PRESENTATIONAL_REASON));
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
            unsupportedMetadataKey(key, pointer, "v1 没有顶层键 " + key + " 的映射，其行为语义会随搬运丢失");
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
                    if (kind == Kind.MODS
                            && MODS_KEYS.contains(values.key())
                            && !MODS_MAPPED_KEYS.contains(values.key())) {
                        ignored.add(new Ignored(header() + "." + values.key(), pointer, PRESENTATIONAL_REASON));
                    } else if (!mappedOrPresentational.contains(values.key())) {
                        unsupportedMetadataKey(
                                header() + "." + values.key(),
                                pointer,
                                "v1 没有 " + header() + " 的键 " + values.key() + " 的映射，其行为语义会随搬运丢失");
                    }
                }
                case NeoForgeModsToml.Assignment.NonText nonText -> {
                    if (IGNORED_ARRAY_KEYS.containsKey(nonText.key())) {
                        ignored.add(new Ignored(
                                header() + "." + nonText.key(), pointer, IGNORED_ARRAY_KEYS.get(nonText.key())));
                        return;
                    }
                    if (kind == Kind.MODS && "accessTransformers".equals(nonText.key())) {
                        unmapped.add(new UmIr.UnmappedDeclaration(
                                header() + "." + nonText.key(), pointer, ACCESS_TRANSFORMERS_REASON));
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
                        unsupportedMetadataKey(
                                header() + "." + nonText.key(),
                                pointer,
                                "v1 没有 " + header() + " 的键 " + nonText.key() + " 的映射（实测为 TOML "
                                        + nonText.type().label() + " 字面量），其行为语义会随搬运丢失");
                    }
                }
                case NeoForgeModsToml.Assignment.MalformedLine malformed -> issues.add(new Issue(
                        "FORGE_MOD_METADATA_INVALID",
                        PATH + " 第 " + field.firstLine() + " 行（" + header() + " 块内）不是可解析的键值对："
                                + malformed.problem(),
                        List.of(pointer)));
                case NeoForgeModsToml.Assignment.MalformedValue malformed -> {
                    if (IGNORED_ARRAY_KEYS.containsKey(malformed.key())) {
                        ignored.add(new Ignored(
                                header() + "." + malformed.key(), pointer, IGNORED_ARRAY_KEYS.get(malformed.key())));
                        return;
                    }
                    if (kind == Kind.MODS && "accessTransformers".equals(malformed.key())) {
                        unmapped.add(new UmIr.UnmappedDeclaration(
                                header() + "." + malformed.key(), pointer, ACCESS_TRANSFORMERS_REASON));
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

        private static boolean isModProperties(String tableName) {
            return "modproperties".equals(tableName) || tableName.startsWith("modproperties.");
        }

        /**
         * {@code [modproperties.<modid>]} 的键：逐键留痕。
         *
         * <p>不解释取值——它是模组交给第三方模组（Catalogue 等）的私有数据，Forge 本身只在模组列表界面
         * 借第三方读取，不参与任何加载判定，因此既不该承载也不该因为没有表达而判制品缺陷。
         */
        private void acceptModProperty(NeoForgeModsToml.Statement.Field field) {
            String key = switch (field.assignment()) {
                case NeoForgeModsToml.Assignment.Values values -> values.key();
                case NeoForgeModsToml.Assignment.NonText nonText -> nonText.key();
                case NeoForgeModsToml.Assignment.MalformedLine malformed -> malformed.raw();
                case NeoForgeModsToml.Assignment.MalformedValue malformed -> malformed.key();
            };
            ignored.add(new Ignored(
                    header() + "." + key,
                    PATH + "#line " + field.firstLine(),
                    MODPROPERTIES_REASON));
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
