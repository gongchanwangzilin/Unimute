package dev.unimute.depend;

import dev.unimute.depend.DependencyMappingResult.Ignored;
import dev.unimute.depend.DependencyMappingResult.SideDeclaration;
import dev.unimute.depend.DependencyMappingResult.Unmapped;
import dev.unimute.failure.FailureKind;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Forge 1.20.1 {@code META-INF/mods.toml} 的依赖声明子集 → 与加载器无关的依赖声明。
 *
 * <p>只映射下列形态，别的形态一律记未映射并拒绝（默认拒绝，不用正则猜嵌套结构）：
 *
 * <pre>
 * [[dependencies.examplemod]]
 * modId = "forge"
 * mandatory = true          # 布尔：true 缺了即失败，false 缺了照常加载
 * type = "required"         # 多加载器共用 toml 时出现的 NeoForge 枚举，与 mandatory 同义
 * versionRange = "[47,)"    # Maven 版本范围，逐字符保留
 * ordering = "AFTER"        # 加载顺序约束，见下文
 * side = "CLIENT"           # 这条依赖在哪一侧检查，见下文
 * </pre>
 *
 * <h2>依赖强弱：mandatory 与 type 的映射表</h2>
 *
 * <p>{@code mandatory} 的映射依据是 Forge 1.20.1 {@code ModInfo$ModVersion} 的实测语义（该字段以布尔读入，
 * {@code mandatory=false} 的依赖在版本不满足时只记日志、不阻断加载）。{@code type} 是 NeoForge 的枚举字段，
 * 但多加载器同源模组会把同一份 {@code mods.toml} 同时交给两家用（ForgeConfigAPIPort、ImmediatelyFast 等
 * 真实制品都这么写），Forge 侧读到未知键并不报错，因此这里按同一张语义表承接：
 *
 * <table border="1">
 *   <caption>依赖强弱映射</caption>
 *   <tr><th>来源字段与取值</th><th>UMIR {@link UmIr.DependencyKind}</th></tr>
 *   <tr><td>{@code mandatory=true}</td><td>{@code REQUIRED}</td></tr>
 *   <tr><td>{@code mandatory=false}</td><td>{@code RECOMMENDS}</td></tr>
 *   <tr><td>{@code type="required"}</td><td>{@code REQUIRED}</td></tr>
 *   <tr><td>{@code type="optional"}</td><td>{@code RECOMMENDS}</td></tr>
 *   <tr><td>{@code type="incompatible"}</td><td>{@code BREAKS}</td></tr>
 *   <tr><td>{@code type="discouraged"}</td><td>{@code SUGGESTS}</td></tr>
 * </table>
 *
 * <p>两个字段都在时必须互相一致（{@code mandatory=true} 配 {@code required}/{@code incompatible}，
 * {@code mandatory=false} 配 {@code optional}/{@code discouraged}）；互相矛盾说明同一份元数据给出了两个
 * 相反的结论，按 {@link FailureKind#MOD_DEFECT} 拒绝。两个都缺同样拒绝——那时没有任何依据判定依赖强弱。
 * 两个都在且一致时以 {@code mandatory} 为准（Forge 1.20.1 的加载器只读它）。
 *
 * <h2>不承载但留痕的两个字段</h2>
 *
 * <p>{@code ordering}：Forge 1.20.1 的 {@code ModSorter.addDependency} 只用它给<b>模组文件图</b>加边
 * （{@code BEFORE} 加一条边、{@code AFTER} 加反向边），决定的是 mod 文件被装上类路径的先后。
 * 我们的宿主没有这个插槽：{@code RuntimeKernel} 的顺序由「依赖先于依赖方」的装配事实与 modId 字典序决定，
 * 与声明里的 {@code ordering} 无关，因此它不改变本宿主上「加载哪些类、注入哪里」的判定。
 * 搬运即丢失语义，所以记 {@link DependencyMappingResult.Ignored} 留痕（见 {@link #ORDERING_REASON}）。
 *
 * <p>{@code side}：Forge 1.20.1 的 {@code ModSorter.verifyDependencyVersions} 用
 * {@code IModInfo$DependencySide.isCorrectSide()} 过滤依赖检查，即「这条依赖在该侧才检查」。
 * UMIR v1 的 dependency 没有 side 字段，但模组级 {@link UmIr.Mod#side()} 有：当本制品自己的依赖块里
 * 每一侧的声明都指向同一侧时，转换器把它落成模组侧别；混有 {@code BOTH} 或互相矛盾时不推定，
 * 全部记留痕。逐条声明以 {@link DependencyMappingResult.SideDeclaration} 交给转换器，转换器负责结论。
 * {@code side="BOTH"} 与没有该字段完全同义，不产生留痕。
 *
 * <p>{@code referralUrl} 只是缺依赖时的提示链接，不进入任何加载判定，按展示性忽略。
 *
 * <p>块结构本身违反平台格式（缺 modId、缺依赖强弱、{@code mandatory} 写成字符串、{@code type} 取值非法、
 * {@code ordering} 取值非法、版本范围不是字符串、行内缺 {@code =}、非法转义）记
 * {@link FailureKind#MOD_DEFECT}。
 *
 * <p>表头 {@code [[dependencies.<modid>]]} 里的 modid 是<b>声明方</b>：它可能不是本制品的模组标识
 * （真实制品 xaerominimap 就有一块 {@code [[dependencies.xaerobetterpvp]]}）。这类块按声明原样承载为依赖条目，
 * 不对「那个 modId 是否存在」做任何假设，归属由转换器留痕。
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

    private static final Set<String> MAPPED_KEYS = Set.of("modId", "mandatory", "type", "versionRange");

    /** 只影响提示信息的字段：不参与任何加载判定。 */
    private static final Set<String> PRESENTATIONAL_KEYS = Set.of("referralUrl");

    /** type 的四个取值 → 依赖种类（NeoForge 枚举语义，与 {@link NeoForgeModsToml} 同一张表）。 */
    private static final Map<String, UmIr.DependencyKind> TYPES = Map.of(
            "required", UmIr.DependencyKind.REQUIRED,
            "optional", UmIr.DependencyKind.RECOMMENDS,
            "incompatible", UmIr.DependencyKind.BREAKS,
            "discouraged", UmIr.DependencyKind.SUGGESTS);

    /** Forge 1.20.1 {@code IModInfo$Ordering} 的全部取值；表外取值是格式违规。 */
    private static final Set<String> ORDERINGS = Set.of("NONE", "BEFORE", "AFTER", "BY_DEPENDENCY_ORDERING");

    /** Forge 1.20.1 {@code IModInfo$DependencySide} 的全部取值；表外取值是格式违规。 */
    private static final Set<String> SIDES = Set.of("BOTH", "CLIENT", "SERVER");

    /**
     * 依赖块里<b>我们会读</b>的键：只有它们的取值类型错了才算块结构违规。
     *
     * <p>其余的键（拼错的 {@code mandator}、作者自定义的键）我们本来就不读，上游 Forge 的
     * {@code ModInfo$ModVersion} 读取也只取它认识的那几个字段，未知键一律忽略。对这类键的取值类型
     * 施加「必须是字符串」的要求，就是把我们的读法当成格式规定——journeymap 随包的
     * common-networking 写了一行 {@code mandator = false}（拼错的 unknown key），
     * 于是整份载荷被判 {@code DEPENDENCY_METADATA_INVALID}、它提供的 commonnetworking 消失，
     * 外层 journeymap 的必需依赖随之报缺——一条拼写错误把两件制品判死。
     */
    private static final Set<String> READ_KEYS =
            Set.of("modId", "mandatory", "versionRange", "type", "ordering", "side", "referralUrl");

    /** 已识别、不承载、也不拒绝的字段：留痕理由。 */
    private static final Map<String, String> IGNORED_FIELD_SEMANTICS = Map.of(
            "ordering",
            "它只决定 mod 文件被装上类路径的先后（Forge 的 ModSorter 用它给模组文件图加边），"
                    + "不改变「加载哪些类、注入哪里、依赖谁」；本宿主的装配顺序与声明顺序无关，"
                    + "因此这条约束在本宿主上不产生行为差别，UMIR v1 也没有顺序插槽可承载");

    private static final Map<String, String> UNMAPPED_FIELD_SEMANTICS =
            Map.of("type", "type 的取值不在 required/optional/incompatible/discouraged 之内");

    private static final String GENERIC_FIELD_SEMANTICS = "v1 没有该字段的映射，其行为语义会随搬运丢失";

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
        List<Ignored> ignored = new ArrayList<>();
        List<SideDeclaration> sideDeclarations = new ArrayList<>();
        // 分母：每个 [[dependencies.<modid>]] 块在原文里就是一个依赖点，按表头（声明方）分组。
        // 在打开块的那一处数，所以「块被打开、却没落进任何桶」会当场差出来。
        Map<String, Integer> declaredPointsByOwner = new TreeMap<>();
        Zone zone = Zone.OTHER;
        Block block = null;
        int nextIndex = 0;
        for (NeoForgeModsToml.Statement statement : NeoForgeModsToml.scan(toml)) {
            switch (statement) {
                case NeoForgeModsToml.Statement.BrokenHeader broken -> {
                    block = flushBlock(block, mapped, unmapped, ignored, sideDeclarations);
                    zone = Zone.UNSUPPORTED;
                    unmapped.add(new Unmapped(
                            broken.raw(),
                            PATH + "#line " + broken.lineNumber(),
                            broken.problem(),
                            FailureKind.MOD_DEFECT));
                }
                case NeoForgeModsToml.Statement.Table table -> {
                    block = flushBlock(block, mapped, unmapped, ignored, sideDeclarations);
                    if (table.arrayOfTables()) {
                        nextIndex++;
                        block = openBlock(table, nextIndex, unmapped);
                        zone = block == null ? Zone.UNSUPPORTED : Zone.DEPENDENCIES;
                        if (!CONVERTER_TABLES.contains(table.name())) {
                            declaredPointsByOwner.merge(
                                    block == null ? DependencyMappingResult.UNOWNED : block.header, 1, Integer::sum);
                        }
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
            flushBlock(block, mapped, unmapped, ignored, sideDeclarations);
        }
        int declaredPoints = declaredPointsByOwner.values().stream().mapToInt(Integer::intValue).sum();
        return new DependencyMappingResult(
                COMPONENT,
                PLATFORM_SPEC,
                mapped,
                unmapped,
                ignored,
                sideDeclarations,
                declaredPoints,
                declaredPointsByOwner);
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

    private Block flushBlock(
            Block block,
            List<DependencyDeclaration> mapped,
            List<Unmapped> unmapped,
            List<Ignored> ignored,
            List<SideDeclaration> sideDeclarations) {
        if (block != null) {
            flush(block, mapped, unmapped, ignored, sideDeclarations);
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
                if (!READ_KEYS.contains(nonText.key())) {
                    // 我们不读这个键（拼错的 / 作者自定义的）：上游 ModInfo$ModVersion 也只读
                    // modId / mandatory / versionRange / ordering / side，其余键一律忽略，取值类型与格式无关。
                    // 所以它既不构成块结构违规，也不该进「未承载声明」那条硬拒通道——落 ignored 栏留痕即可。
                    block.ignored.add(new Ignored(
                            declaration(block, nonText.key()),
                            pointer,
                            nonText.key() + "=" + nonText.literal() + "：上游只读 modId/mandatory/versionRange/"
                                    + "ordering/side，未知键按上游语义忽略，不改变本宿主上这条依赖的判定"));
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
        if ("side".equals(key)) {
            if (!SIDES.contains(value)) {
                String problem = "字段 side 的取值 \"" + value + "\" 不在 Forge 的 BOTH/CLIENT/SERVER 之内，"
                        + "块结构违反平台格式";
                unmapped.add(new Unmapped(declaration, pointer, problem, FailureKind.MOD_DEFECT));
                block.fieldDefects.add(problem);
                return;
            }
            block.sideDeclarations.add(new SideDeclaration(block.header, value, pointer));
            return;
        }
        if ("ordering".equals(key)) {
            if (!ORDERINGS.contains(value)) {
                String problem = "字段 ordering 的取值 \"" + value + "\" 不在 Forge 的 "
                        + "NONE/BEFORE/AFTER/BY_DEPENDENCY_ORDERING 之内，块结构违反平台格式";
                unmapped.add(new Unmapped(declaration, pointer, problem, FailureKind.MOD_DEFECT));
                block.fieldDefects.add(problem);
                return;
            }
            if ("NONE".equals(value)) {
                return;
            }
            block.ignored.add(new Ignored(
                    declaration,
                    pointer,
                    "ordering=\"" + value + "\"：" + IGNORED_FIELD_SEMANTICS.get("ordering")));
            return;
        }
        if ("type".equals(key)) {
            if (!TYPES.containsKey(value)) {
                String problem = "字段 type 的取值 \"" + value
                        + "\" 不在 required/optional/incompatible/discouraged 之内，块结构违反平台格式";
                unmapped.add(new Unmapped(declaration, pointer, problem, FailureKind.MOD_DEFECT));
                block.fieldDefects.add(problem);
                return;
            }
            block.type = value;
            return;
        }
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
        unmapped.add(new Unmapped(
                declaration,
                pointer,
                "字段 " + key + "=\"" + value + "\" 携带行为语义："
                        + UNMAPPED_FIELD_SEMANTICS.getOrDefault(key, GENERIC_FIELD_SEMANTICS)
                        + "；v1 无等价表达，搬运即丢失语义",
                FailureKind.LOADER_DEFECT));
    }

    private void flush(
            Block block,
            List<DependencyDeclaration> mapped,
            List<Unmapped> unmapped,
            List<Ignored> ignored,
            List<SideDeclaration> sideDeclarations) {
        ignored.addAll(block.ignored);
        sideDeclarations.addAll(block.sideDeclarations);
        String decl = "[[" + DEPENDENCIES_PREFIX + block.header + "]] #" + block.index;
        String pointer = PATH + "#lines " + block.startLine + "-" + block.lastContentLine;
        List<String> defects = new ArrayList<>(block.fieldDefects);
        if (block.modId == null || block.modId.isBlank()) {
            defects.add("块内缺少 modId（Forge 要求每个 [[dependencies.<modid>]] 块声明 modId），无法确定被依赖方");
        }
        UmIr.DependencyKind fromType = block.type == null ? null : TYPES.get(block.type);
        if (block.mandatory == null && block.type == null) {
            defects.add("块内缺少依赖强弱（Forge 1.20.1 的 mandatory=true/false；多加载器共用的 toml 也可以写 "
                    + "NeoForge 的 type=required/optional/incompatible/discouraged）：两者都没有就无法判定"
                    + "这条依赖是硬依赖还是软依赖");
        }
        if (block.mandatory != null && fromType != null && !agrees(block.mandatory, fromType)) {
            defects.add("mandatory=" + block.mandatory + " 与 type=\"" + block.type + "\" 互相矛盾："
                    + "同一份元数据给出了两个相反的依赖强弱结论，无法判定该按哪一个");
        }
        if (defects.isEmpty()) {
            UmIr.DependencyKind kind = block.mandatory != null
                    ? (block.mandatory ? UmIr.DependencyKind.REQUIRED : UmIr.DependencyKind.RECOMMENDS)
                    : fromType;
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

    /**
     * {@code mandatory} 与 {@code type} 是否指向同一个结论。
     *
     * <p>{@code mandatory=true}（缺了就失败）与 {@code required}/{@code incompatible}（都要求在约定范围内）/…
     * 的分组依据是「这条依赖要求对方存在」还是「这条依赖只是可选扩展」：{@code REQUIRED} 与 {@code BREAKS}
     * 都在对方存在/不存在时才成立，对应 {@code mandatory=true}；{@code RECOMMENDS} 与 {@code SUGGESTS}
     * 都允许对方缺席，对应 {@code mandatory=false}。
     */
    private static boolean agrees(boolean mandatory, UmIr.DependencyKind kind) {
        boolean requiresPresence =
                kind == UmIr.DependencyKind.REQUIRED || kind == UmIr.DependencyKind.BREAKS;
        return mandatory == requiresPresence;
    }

    /** 一个 {@code [[dependencies.<modid>]]} 块的累积状态。 */
    private static final class Block {

        private final String header;
        private final int index;
        private final int startLine;
        private final Set<String> seen = new HashSet<>();
        private final List<String> fieldDefects = new ArrayList<>();
        private final List<Ignored> ignored = new ArrayList<>();
        private final List<SideDeclaration> sideDeclarations = new ArrayList<>();
        private int lastContentLine;
        private String modId;
        private Boolean mandatory;
        private String type;
        private String versionRange;

        Block(String header, int index, int startLine) {
            this.header = header;
            this.index = index;
            this.startLine = startLine;
            this.lastContentLine = startLine;
        }
    }
}
