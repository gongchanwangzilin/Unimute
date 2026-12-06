package dev.unimute.convert;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * SRG → 官方名（mojmap）的<b>成员级</b>投影，数据源是 Forge 的 {@code srg_to_official_1.20.1.tsrg}（TSRG2）。
 *
 * <h2>为什么需要它</h2>
 *
 * <p>Forge 制品的 refmap 把成员映射到 SRG（{@code m_8119_} / {@code f_1234_}），而宿主索引是 intermediary。
 * 在接入这份投影之前，转换层只能对这一类选择器记一条「不属于任何可解析命名空间」的缺口并跳过——
 * 一件正常 Forge 模组因此掉一整个注入目标的落点，看起来像模组写错，其实是我们的投影缺一块。
 *
 * <h2>一个投影器，一个产出方</h2>
 *
 * <p>SRG 一侧只有这一份实现：{@link RefMap} 在解析成员条目时调用 {@link #projectMember}，
 * 其余地方不许再写第二份（两份必然出现「一处折出官方名、一处保留 SRG」这种只表现为解析率不同的错配）。
 *
 * <h2>两种表，两种产出的命名空间，都要说清</h2>
 *
 * <p><b>TSRG（首选）</b>产出的名字是<b>官方名</b>（mojmap）：intermediary 那一侧的投影属于索引侧
 * （{@code preflight/host}），这里把 SRG 变成它认得的形态就停手，不跨界替它做第二段映射。
 *
 * <p><b>两表合成链（TSRG 不在时的唯一退路）</b>产出的是 <b>intermediary</b>：
 * {@code libs/maps/mojmap-srg-*.tiny} 给「mojmap 类 + SRG 名」这条对照（＝refmap 里写的形态），
 * {@code libs/maps/srg-intermediary-*.tiny} 再把它折到运行时命名空间。这条链不需要索引侧再投一次，
 * 因为它目的地就是索引的命名空间；描述符里的类名按第二张表的类行翻成 intermediary，翻不到的按
 * 「同名即 identity」原样保留。
 *
 * <p>为什么必须有这条退路：评测语料里 1626 条 {@code MIXIN_TARGET_MEMBER_UNRESOLVED} 中有 1528 条是
 * 「SRG→官方名映射表查不到」。{@code srg_to_official_1.20.1.tsrg} 要另外去 MCP 的 {@code mcp_config}
 * 取，评测环境与玩家机器上通常没有；而上面这两张 tiny 是<b>随仓带、按内容寻址</b>的，
 * 一直在 {@code libs/maps/} 里。表在仓库里而产品找不到它，结论只能有一个：位置解析写得比数据更窄。
 *
 * <h2>映射表从哪来，以及「表不在」与「表坏了」的区别</h2>
 *
 * <p>位置按序取第一个存在的：{@code -Dunimute.srgMapping=<路径>}、环境变量 {@code UNIMUTE_SRG_MAPPING}、
 * 仓库 {@code libs/srg_to_official_1.20.1.tsrg}、Forge 的 gradle 缓存。四种都没有 ⇒ 退到两表合成链：
 * 从当前工作目录起向上找 {@code libs/maps/}（随仓数据的布局）；还找不到才是 {@link Optional#empty()}，
 * 调用方保留「我们投影不了、逐条记缺口」的旧行为。
 *
 * <p>向上找是为了「工作目录不是仓库根」的那种运行方式（CI 的评测把每个制品跑在
 * {@code build/judge-reports/runs/batch} 里）：{@code libs/} 是我们自己的目录布局，只在我们的检出里存在，
 * 文件名里带内容 sha，认错一份表的可能性由这个名字本身排掉了。
 *
 * <p><b>表在但读不出来是另一回事</b>：那是我们自己的数据坏了，不许降级成「表不存在」
 * （那会把加载器缺陷算成制品缺陷）。所以这种情况显式抛 {@link UncheckedIOException}，
 * 由调用方在<b>制品缺陷判定之外</b>接住，归 {@code LOADER_DEFECT}。
 */
public final class SrgMapping {

    private static final String TSRG_HEADER = "tsrg2";

    /** 成员键：类（内部名）+ 名字 + 描述符，用空格拼成一条键，避免嵌套 Map 的分配。 */
    private final Map<String, String> methods;

    /** 字段没有描述符，键是类（内部名）+ 名字。 */
    private final Map<String, String> fields;

    /** 没有 TSRG 时用的两表合成链；有 TSRG 时是 {@code null}（一条路只走一种表，不混两种产出的命名空间）。 */
    private final TinyChain tiny;

    private SrgMapping(Map<String, String> methods, Map<String, String> fields) {
        this(methods, fields, null);
    }

    private SrgMapping(Map<String, String> methods, Map<String, String> fields, TinyChain tiny) {
        this.methods = methods;
        this.fields = fields;
        this.tiny = tiny;
    }

    /**
     * 进程内共享的那一份：第一次真正用到时才读盘。
     *
     * <p>为什么共享而不是每个制品读一遍：一份 Forge 制品的 refmap 可能几万条，每个制品重读 9 MB 映射表
     * 会在 45 件语料上放大成分钟级开销；映射表是只读常量数据，且内容随文件而不随制品变化。
     */
    private static final class Holder {
        private static final Optional<SrgMapping> SHARED = loadShared();
    }

    /** 共享实例；四种候选位置都不存在时为空（调用方据此保留「我们投影不了」的如实记账）。 */
    public static Optional<SrgMapping> shared() {
        return Holder.SHARED;
    }

    private static Optional<SrgMapping> loadShared() {
        Optional<SrgMapping> tsrg = resolveSource().map(SrgMapping::parseOrFail);
        if (tsrg.isPresent()) {
            System.out.println("srg-mapping maps-source=tsrg");
            return tsrg;
        }
        Optional<SrgMapping> chain = resolveTinyPair();
        // 「表从哪来」必须是可读的事实：classpath（发行物）还是 filesystem（显式开发开关）。
        System.out.println("srg-mapping maps-source=" + dev.unimute.preflight.host.MappingTables.source());
        return chain;
    }

    /**
     * 两表合成链的表从哪儿来：只经 {@code preflight/host/MappingTables}（classpath 优先，
     * 文件系统只在显式开发开关下）。多一个读取点，就会再出现「表在发行物里、产品一次也没读它」。
     */
    private static Optional<SrgMapping> resolveTinyPair() {
        try {
            dev.unimute.preflight.host.MappingTables.Resolution mojmapSrg =
                    dev.unimute.preflight.host.MappingTables.find("mojmap-srg-");
            dev.unimute.preflight.host.MappingTables.Resolution srgIntermediary =
                    dev.unimute.preflight.host.MappingTables.find("srg-intermediary-");
            if (mojmapSrg instanceof dev.unimute.preflight.host.MappingTables.Resolution.Hit first
                    && srgIntermediary instanceof dev.unimute.preflight.host.MappingTables.Resolution.Hit second) {
                return Optional.of(parseTinyChain(
                        first.found().text(),
                        second.found().text(),
                        first.found().label() + " + " + second.found().label()));
            }
            return Optional.empty();
        } catch (IOException unreadable) {
            throw new UncheckedIOException(new IOException("SRG 两表合成链读不出来：" + unreadable.getMessage()
                    + "；随仓表读失败是我们的数据问题，归加载器缺陷", unreadable));
        }
    }

    /**
     * 读一份 TSRG2 表；表在但读不出来时显式失败（见类注释「表不在」与「表坏了」的区别）。
     *
     * <p>显式配置的那条路上还认 tiny（首行 {@code tiny\t2}）：{@code -Dunimute.srgMapping}
     * 指到随仓的 {@code mojmap-srg-*.tiny} 时按两表合成链读它旁边的 {@code srg-intermediary-*.tiny}——
     * 「用户把表指到这里」和「我们自己在 libs/maps 里找」读到的是同一份数据，不该有两种结论。
     */
    private static SrgMapping parseOrFail(Path path) {
        try {
            if (tinyNamespaces(path).isPresent()) {
                return parseTinyChain(path, siblingSrgIntermediary(path));
            }
            return parse(path);
        } catch (IOException | RuntimeException unreadable) {
            throw new UncheckedIOException(
                    new IOException("SRG 映射表 " + path + " 读不出来（" + unreadable.getMessage()
                            + "）：表在但解析失败是我们的数据问题，归加载器缺陷；"
                            + "显式失败是唯一诚实的选择——把它当成「表不存在」会让全部 Forge 制品背假缺口", unreadable));
        }
    }

    /** 显式配置指向 {@code mojmap-srg-*.tiny} 时，配套的那张表必须是同目录下唯一的一份 {@code srg-intermediary-*}。 */
    private static Path siblingSrgIntermediary(Path mojmapSrg) throws IOException {
        Path absolute = mojmapSrg.toAbsolutePath();
        if (absolute.getParent() == null) {
            throw new IOException("显式指定的映射表 " + mojmapSrg
                    + " 没有父目录：算不出它旁边那张 srg-intermediary-*.tiny");
        }
        return firstMatching(absolute.getParent(), "srg-intermediary-", ".tiny")
                .orElseThrow(() -> new IOException("显式指定的 " + mojmapSrg
                        + " 是 mojmap→srg 表，但它旁边没有 srg-intermediary-*.tiny：两表合成链需要那一半"));
    }

    /** 映射表的位置：显式配置优先，其次是仓库与 Forge 缓存里的约定路径。 */
    private static Optional<Path> resolveSource() {
        return explicitSource().or(SrgMapping::repositorySource).or(SrgMapping::cacheSource);
    }

    private static Optional<Path> explicitSource() {
        return Optional.ofNullable(System.getProperty("unimute.srgMapping"))
                .filter(value -> !value.isBlank())
                .or(() -> Optional.ofNullable(System.getenv("UNIMUTE_SRG_MAPPING"))
                        .filter(value -> !value.isBlank()))
                .map(Path::of);
    }

    private static Optional<Path> repositorySource() {
        for (Path root : layoutRoots()) {
            Optional<Path> candidate = existing(root.resolve(Path.of("libs", "srg_to_official_1.20.1.tsrg")));
            if (candidate.isPresent()) {
                return candidate;
            }
        }
        return Optional.empty();
    }

    private static Optional<Path> cacheSource() {
        Path cache = Path.of(System.getProperty("user.home"), ".gradle", "caches", "forge_gradle",
                "minecraft_user_repo", "de", "oceanlabs", "mcp", "mcp_config");
        return existingIn(cache).stream().filter(Files::isRegularFile).findFirst();
    }

    private static Optional<Path> existing(Path candidate) {
        return Files.isRegularFile(candidate) ? Optional.of(candidate) : Optional.empty();
    }

    /** 缓存目录下各版本的 {@code srg_to_official_1.20.1.tsrg}，按路径倒序（新的优先）。 */
    private static List<Path> existingIn(Path cache) {
        if (!Files.isDirectory(cache)) {
            return List.of();
        }
        List<Path> found = new ArrayList<>();
        try (java.util.stream.Stream<Path> versions = Files.list(cache)) {
            versions.map(version -> version.resolve("srg_to_official_1.20.1.tsrg"))
                    .sorted(java.util.Comparator.comparing(Path::toString).reversed())
                    .forEach(found::add);
        } catch (IOException unreadable) {
            throw new UncheckedIOException(
                    new IOException("映射表缓存目录 " + cache + " 列不出来（" + unreadable.getMessage()
                            + "）：这是环境问题，不能当成「没有映射表」", unreadable));
        }
        return List.copyOf(found);
    }

    /** 向上找布局根的层数上限：够到 {@code build/judge-reports/runs/batch} 这种评测工作目录，又不至于满盘找。 */
    private static final int MAX_LAYOUT_DEPTH = 6;

    /**
     * 随仓映射表的位置：工作目录及其上 {@value #MAX_LAYOUT_DEPTH} 层里的 {@code libs/maps/}。
     *
     * <p>两个消费方共用这一套布局：SRG 的两表合成链（本类）与官方名→intermediary 的类级投影
     * （{@link ClassNamespaceProjection}）。各写一份「从哪找随仓数据」迟早会分叉成两种答案。
     *
     * <p>目录布局是随仓数据（{@code libs/maps/mojmap-srg-*.tiny} 与 {@code srg-intermediary-*.tiny}），
     * 而工作目录未必是仓库根；文件名带内容 sha，所以「找错一份」这件事由名字本身排掉。
     * 两张表必须成套：只找到一张等于这条链不成立，照实返回空（不拿半条链猜名字）。
     */
    static List<Path> layoutRoots() {
        List<Path> roots = new ArrayList<>();
        // 构建系统转发的仓库根优先：测试 JVM 的工作目录不一定是仓库根（Gradle 一旦改了 `workingDir`，
        // 或有人从子目录跑测试，靠「从 CWD 往上 6 层」就找不到随仓的 libs/maps）。
        // 这一路为空说明没人转，退回原来的往上找——两路都试，不猜哪一路「应该」在。
        String repoRoot = System.getProperty("unimute.repoRoot");
        if (repoRoot != null && !repoRoot.isBlank()) {
            roots.add(Path.of(repoRoot).toAbsolutePath());
        }
        Path current = Path.of("").toAbsolutePath();
        for (int depth = 0; depth <= MAX_LAYOUT_DEPTH && current != null; depth++) {
            roots.add(current);
            current = current.getParent();
        }
        return List.copyOf(roots);
    }

    /** 目录里第一份「前缀 + 后缀」的普通文件（按路径排序，结果与线程调度无关）。 */
    static Optional<Path> firstMatching(Path directory, String prefix, String suffix) {
        if (!Files.isDirectory(directory)) {
            return Optional.empty();
        }
        try (java.util.stream.Stream<Path> files = Files.list(directory)) {
            return files.filter(file -> {
                        String name = file.getFileName().toString();
                        return name.startsWith(prefix) && name.endsWith(suffix) && Files.isRegularFile(file);
                    })
                    .sorted()
                    .findFirst();
        } catch (IOException unreadable) {
            throw new UncheckedIOException(
                    new IOException("映射表目录 " + directory + " 列不出来（" + unreadable.getMessage()
                            + "）：这是环境问题，不能当成「没有映射表」", unreadable));
        }
    }

    /** tiny v2 的命名空间两列（首行 {@code tiny\t2\t0\t<源>\t<目标>}）；不是 tiny 就是空。 */
    static Optional<List<String>> tinyNamespaces(Path file) throws IOException {
        return Files.readAllLines(file, StandardCharsets.UTF_8).stream()
                .findFirst()
                .map(header -> header.split("\t", -1))
                .filter(parts -> parts.length >= 5 && "tiny".equals(parts[0]))
                .map(parts -> List.of(parts[3], parts[4]));
    }

    /**
     * 读两表合成链：{@code mojmap→srg} 定「这个 SRG 名属于哪个 mojmap 类」，{@code srg→intermediary} 给出运行时名。
     *
     * <p>两张表的成员行都带描述符，但命名空间不同（前者 mojmap、后者 srg），所以成员名先按
     * 「SRG 名唯一」认，描述符取第二张表那一侧再翻成 intermediary——SRG 名按类唯一分配，
     * 同名多条一律不猜（返回空，由调用方记缺口）。
     *
     * @throws IOException 文件读不出来或结构不成立（两张表的命名空间不是它该有的那两列）
     */
    public static SrgMapping parseTinyChain(Path mojmapSrg, Path srgIntermediary) throws IOException {
        return parseTinyChain(
                Files.readString(mojmapSrg, StandardCharsets.UTF_8),
                Files.readString(srgIntermediary, StandardCharsets.UTF_8),
                mojmapSrg + " + " + srgIntermediary);
    }

    /**
     * 同一张链的**文本**入口：表以 jar 条目/classpath 资源形态存在时没有可读的文件路径。
     *
     * @param label 只用于诊断消息（资源名），不参与解析
     */
    public static SrgMapping parseTinyChain(String mojmapSrgText, String srgIntermediaryText, String label)
            throws IOException {
        requireNamespaces(mojmapSrgText, List.of("mojmap", "srg"), label + " 的 mojmap→srg 那一半");
        requireNamespaces(srgIntermediaryText, List.of("srg", "intermediary"),
                label + " 的 srg→intermediary 那一半");
        java.util.Set<String> covered = new java.util.HashSet<>(1 << 16);
        readMojmapSrg(mojmapSrgText, covered, label);
        TinyChain chain = readSrgIntermediary(srgIntermediaryText, covered, label);
        return new SrgMapping(Map.of(), Map.of(), chain);
    }

    private static void requireNamespaces(String text, List<String> expected, String label) throws IOException {
        List<String> actual = namespacesOf(text)
                .orElseThrow(() -> new IOException("表 " + label + " 不是 tiny v2（首行不是 tiny\\t2\\t0\\t…）"));
        if (!actual.equals(expected)) {
            throw new IOException("表 " + label + " 的命名空间是 " + actual + "，这条链要的是 " + expected
                    + "：拿两张命名空间不对的表去查，成员名会整批查空而看起来完全正常");
        }
    }

    private static java.util.Optional<List<String>> namespacesOf(String text) {
        return text.lines().findFirst()
                .map(header -> header.split("\t", -1))
                .filter(parts -> parts.length >= 5 && "tiny".equals(parts[0]))
                .map(parts -> List.of(parts[3], parts[4]));
    }

    private static void readMojmapSrg(String text, java.util.Set<String> covered, String label) {
        List<String> lines = text.lines().toList();
        java.util.Optional<String> currentClass = java.util.Optional.empty();
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            if (line.isBlank() || line.startsWith("tiny")) {
                continue;
            }
            String[] parts = line.split("\t", -1);
            if ("c".equals(parts[0])) {
                currentClass = java.util.Optional.of(parts[1]);
                continue;
            }
            if (parts.length >= 5 && ("f".equals(parts[1]) || "m".equals(parts[1]))) {
                covered.add(requireOwningClass(currentClass, label, index) + ' ' + parts[4]);
            }
        }
    }

    private static TinyChain readSrgIntermediary(String text, java.util.Set<String> covered, String label) {
        Map<String, String> intermediaryClassBySrgClass = new HashMap<>(1 << 13);
        Map<String, List<TinyRow>> rowsBySrgMember = new HashMap<>(1 << 16);
        List<String> lines = text.lines().toList();
        java.util.Optional<String> currentClass = java.util.Optional.empty();
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            if (line.isBlank() || line.startsWith("tiny")) {
                continue;
            }
            String[] parts = line.split("\t", -1);
            if ("c".equals(parts[0])) {
                currentClass = java.util.Optional.of(parts[1]);
                if (!parts[1].equals(parts[2])) {
                    intermediaryClassBySrgClass.put(parts[1], parts[2]);
                }
                continue;
            }
            if (parts.length >= 5 && ("f".equals(parts[1]) || "m".equals(parts[1]))) {
                requireOwningClass(currentClass, label, index);
                rowsBySrgMember
                        .computeIfAbsent(parts[3], name -> new ArrayList<>(1))
                        .add(new TinyRow(parts[1].charAt(0), parts[2], parts[4]));
            }
        }
        return new TinyChain(intermediaryClassBySrgClass, rowsBySrgMember, covered);
    }

    /** 成员行出现在任何类行之前是**坏表**（不是空表）：与 TSRG 那条同一口径，显式失败。 */
    private static String requireOwningClass(java.util.Optional<String> currentClass, String label, int index) {
        return currentClass.orElseThrow(() -> new IllegalStateException(
                "映射表 " + label + " 第 " + (index + 1) + " 行是成员行，但它前面没有任何类行：表结构不成立，按坏表拒绝"));
    }

    /**
     * 解析一份 TSRG2 文本。
     *
     * <p>三种行必须分开：顶层 {@code <srg 类> <官方 类>}、成员行（一个制表符）{@code <srg 名> <描述符> <官方名>}
     * 或字段 {@code <srg 名> <官方名>}、参数行（两个制表符，本类不需要）。把成员行当成类行读，
     * 表里会多出一堆不存在的类名，而真实成员一条都查不到——「查得到但永远对不上号」是最难查的一种坏。
     *
     * @throws IOException 文件读不出来
     * @throws IllegalStateException 表结构不成立（成员行出现在任何类行之前）：这是坏表，不是空表
     */
    public static SrgMapping parse(Path file) throws IOException {
        Map<String, String> methods = new HashMap<>(1 << 17);
        Map<String, String> fields = new HashMap<>(1 << 16);
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        String currentClass = null;
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index).stripTrailing();
            if (line.isBlank() || line.startsWith(TSRG_HEADER)) {
                continue;
            }
            int depth = leadingTabs(line);
            if (depth == 0) {
                currentClass = line.split(" ")[0];
                continue;
            }
            if (depth == 1) {
                currentClass = requireOwningClass(currentClass, file, index);
                String[] parts = line.substring(1).split(" ");
                if (parts.length >= 3) {
                    methods.put(key(currentClass, parts[0], parts[1]), parts[2]);
                } else if (parts.length == 2) {
                    fields.put(key(currentClass, parts[0], ""), parts[1]);
                }
            }
            // depth >= 2 是参数行（{@code 0 p_1_}）：本类不投影参数名，跳过不是丢数据。
        }
        return new SrgMapping(Map.copyOf(methods), Map.copyOf(fields));
    }

    private static String requireOwningClass(String currentClass, Path file, int index) {
        if (currentClass == null) {
            throw new IllegalStateException("映射表 " + file + " 第 " + (index + 1)
                    + " 行是成员行，但它前面没有任何类行：表结构不成立，按坏表拒绝而不是当成空表");
        }
        return currentClass;
    }

    private static int leadingTabs(String line) {
        int tabs = 0;
        while (tabs < line.length() && line.charAt(tabs) == '\t') {
            tabs++;
        }
        return tabs;
    }

    /**
     * 把一个 SRG 成员投影成官方名。
     *
     * <p>三种输入形态都认（它们都真实出现在 refmap 里）：{@code m_8119_}、{@code m_8119_()V}、
     * {@code f_1234_:Lnet/minecraft/world/item/Item;}。方法按键里带描述符精确匹配：
     * 同名不同描述符是两个成员，按名字兜底会把注入挪到另一个方法上。
     *
     * <p>没有目标类（字段条目在 refmap 里不带声明类）时返回空：那不是「查不到」，
     * 是「不知道该去哪个类里查」——调用方拿 {@code @Mixin} 的目标当 owner 再问一次。
     *
     * @param owner  目标类，斜杠或点分都行
     * @param member SRG 成员原文
     * @return 运行时可用的成员（保留描述符后缀）；表里没有就是空——查不到不等于不存在，交给调用方记缺口
     */
    public Optional<String> projectMember(String owner, String member) {
        return Optional.ofNullable(owner)
                .flatMap(declaringClass -> Optional.ofNullable(member)
                        .filter(text -> !text.isEmpty())
                        .flatMap(text -> tiny == null
                                ? lookup(declaringClass.replace('.', '/'), text)
                                : tiny.project(declaringClass.replace('.', '/'), text)));
    }

    private Optional<String> lookup(String className, String member) {
        // `f_92940_F` 是 MCP 的「SRG + 类型后缀」写法（Jade 的五个 @Shadow 都是这个形态）。
        // 映射表里没有带后缀的键，所以先剥掉那一段再查；别的形态 `srgBase` 原样返回。
        String normalized = MemberNamespace.srgBase(member);
        int colon = normalized.indexOf(':');
        if (colon > 0) {
            String name = normalized.substring(0, colon);
            return Optional.ofNullable(fields.get(key(className, name, "")))
                    .map(official -> official + normalized.substring(colon));
        }
        int paren = normalized.indexOf('(');
        if (paren > 0) {
            String name = normalized.substring(0, paren);
            String descriptor = normalized.substring(paren);
            return Optional.ofNullable(methods.get(key(className, name, descriptor)))
                    .map(official -> official + descriptor);
        }
        return Optional.ofNullable(fields.get(key(className, normalized, "")));
    }

    private static String key(String className, String name, String descriptor) {
        return className + ' ' + name + ' ' + descriptor;
    }

    /** {@code srg→intermediary} 的一行：字段 {@code f}/{@code m}、该表那一侧的描述符、intermediary 名。 */
    private record TinyRow(char kind, String descriptor, String intermediaryName) {}

    /**
     * 两表合成链：{@code covered} 是「mojmap 类 + SRG 名」的存在证明，{@code rows} 是 SRG 名 → 运行时名。
     *
     * <p>唯一性靠 SRG 名的分配方式（按成员、全局唯一），但「同名多条一律不猜」这条边界仍然要写进代码：
     * 猜错落点会让注入静默挪到另一个成员上，比查不到更糟。
     */
    private static final class TinyChain {

        private final Map<String, String> intermediaryClassBySrgClass;
        private final Map<String, List<TinyRow>> rowsBySrgMember;
        private final java.util.Set<String> covered;

        private TinyChain(
                Map<String, String> intermediaryClassBySrgClass,
                Map<String, List<TinyRow>> rowsBySrgMember,
                java.util.Set<String> covered) {
            this.intermediaryClassBySrgClass = intermediaryClassBySrgClass;
            this.rowsBySrgMember = rowsBySrgMember;
            this.covered = covered;
        }

        private Optional<String> project(String mojmapClass, String member) {
            String normalized = MemberNamespace.srgBase(member);
            int colon = normalized.indexOf(':');
            int paren = normalized.indexOf('(');
            boolean field = colon > 0 && (paren < 0 || colon < paren);
            boolean method = !field && paren > 0;
            String name = field
                    ? normalized.substring(0, colon)
                    : (method ? normalized.substring(0, paren) : normalized);
            if (!covered.contains(mojmapClass + ' ' + name)) {
                return Optional.empty();
            }
            // 带描述符的按「那一种成员」查；裸名字（{@code f_92940_F} 剥掉类型后缀之后就是它）两种都看，
            // 仍然只接受唯一候选——写的是字段名还是方法名，这里不猜。
            char expectedKind = field ? 'f' : (method ? 'm' : 0);
            List<TinyRow> candidates = rowsBySrgMember.getOrDefault(name, List.of()).stream()
                    .filter(row -> expectedKind == 0 || row.kind() == expectedKind)
                    .toList();
            if (candidates.size() != 1) {
                // 0 条 = 查不到；多条 = 同名不猜。两种都没有答案，交给调用方记缺口。
                return Optional.empty();
            }
            TinyRow chosen = candidates.get(0);
            String descriptor = translateDescriptor(chosen.descriptor());
            return Optional.of(chosen.kind() == 'f'
                    ? chosen.intermediaryName() + ':' + descriptor
                    : chosen.intermediaryName() + descriptor);
        }

        /** 描述符里的类名从 srg 翻到 intermediary；没有类行的是 identity，原样保留（同名不是缺席）。 */
        private String translateDescriptor(String descriptor) {
            StringBuilder translated = new StringBuilder(descriptor.length() + 16);
            int index = 0;
            while (index < descriptor.length()) {
                char current = descriptor.charAt(index);
                if (current != 'L') {
                    translated.append(current);
                    index++;
                    continue;
                }
                int semicolon = descriptor.indexOf(';', index);
                if (semicolon < 0) {
                    translated.append(descriptor, index, descriptor.length());
                    break;
                }
                String className = descriptor.substring(index + 1, semicolon);
                translated.append('L')
                        .append(intermediaryClassBySrgClass.getOrDefault(className, className))
                        .append(';');
                index = semicolon + 1;
            }
            return translated.toString();
        }
    }
}
