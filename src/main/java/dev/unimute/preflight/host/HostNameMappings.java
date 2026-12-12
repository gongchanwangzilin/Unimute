package dev.unimute.preflight.host;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.TreeMap;
import java.util.Objects;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.objectweb.asm.Type;

/**
 * 一套「客户端 jar 命名 → 目标命名空间」的对照表（类名 + 成员名）。
 *
 * <p>两种真实映射文档各自解析成同一个结构，命名空间名由调用方给定（本仓库用 {@code mojmap} 与
 * {@code intermediary}）：
 *
 * <ul>
 *   <li>Mojang 官方映射（{@code client.txt}，ProGuard 格式）：类头 {@code a.b.C -> obf:}，
 *       成员行 {@code 12:13:void method(a.b.D,int) -> x}。它是 {@code obf → mojmap} 方向，描述符里的类型是
 *       mojmap 写法，需要按类表反查成混淆描述符才能与客户端字节码对齐。</li>
 *   <li>Fabric {@code intermediary}（Tiny v2）：类行 {@code c <official> <intermediary>}，
 *       成员行 {@code m <officialDesc> <officialName> <intermediaryName>}。描述符已经是混淆写法，直接用。</li>
 * </ul>
 *
 * <p>两条诚实性约定：
 *
 * <ol>
 *   <li><b>只做逐字查表，不做任何名字猜测</b>。查不到就原样返回源名（{@link #classNameOrSame}），
 *       而不是拿近似名顶上；未映射的类在两个命名空间里本来就叫原名（客户端 jar 里 {@code net.minecraft.client.main.Main}
 *       这类未混淆入口就是这种情形）。</li>
 *   <li><b>文档格式不成立就中止</b>。非空、非注释、既不是类头也不是成员行的行一律抛异常并带行号，
 *       不静默跳过：跳过一行等于静默丢掉一个对照，索引会缺类而没人知道。</li>
 * </ol>
 *
 * <p>范围：本类只回答名字，不读字节码、不判断哪个成员该映射到哪一层继承；那是
 * {@link HostIndexJarBuilder} 与 {@link JarInjectionTargetRegistry} 的事。
 */
public final class HostNameMappings {

    private static final String PROGUARD_SUFFIX = " -> ";
    private static final String TINY_HEADER = "tiny";
    private static final String TINY_VERSION_2 = "2";

    private final String namespace;
    private final Map<String, String> targetBySource;
    private final Map<String, String> sourceByTarget;
    private final Map<String, String> methods;
    private final Map<String, String> fields;
    private final Map<String, Integer> skippedLineTypes;
    private final Map<String, String> fieldsByNameOnly;
    private final Map<String, String> methodsByNameOnly;

    private HostNameMappings(
            String namespace,
            Map<String, String> targetBySource,
            Map<String, String> methods,
            Map<String, String> fields) {
        this(namespace, targetBySource, methods, fields, Map.of(), Map.of(), Map.of());
    }

    private HostNameMappings(
            String namespace,
            Map<String, String> targetBySource,
            Map<String, String> methods,
            Map<String, String> fields,
            Map<String, Integer> skippedLineTypes,
            Map<String, String> fieldsByNameOnly,
            Map<String, String> methodsByNameOnly) {
        this.namespace = namespace;
        this.targetBySource = Map.copyOf(targetBySource);
        this.sourceByTarget = invert(targetBySource);
        this.methods = Map.copyOf(methods);
        this.fields = Map.copyOf(fields);
        this.skippedLineTypes = Map.copyOf(skippedLineTypes);
        this.fieldsByNameOnly = Map.copyOf(fieldsByNameOnly);
        this.methodsByNameOnly = Map.copyOf(methodsByNameOnly);
    }

    /**
     * 解析时跳过的行类型与条数（例如 tiny v2 的 {@code e} 转义行）。
     *
     * <p>跳过的行**必须留下计数**：宽容处理未知扩展是为了不被新版本的小改动卡住，
     * 但如果连跳过都无声，那么「这份文件里我们没读懂什么」就再也没人知道。
     *
     * @return 行类型 → 条数，空表示没有跳过任何行
     */
    public Map<String, Integer> skippedLineTypes() {
        return skippedLineTypes;
    }

    /** 反向类表：目标命名空间名 → 混淆名；同名两向是查表而不是猜，缺失即缺。 */
    private static Map<String, String> invert(Map<String, String> forward) {
        Map<String, String> inverse = new java.util.LinkedHashMap<>();
        forward.forEach((source, target) -> inverse.put(target, source));
        return inverse;
    }

    /** Mojang 官方映射（ProGuard 格式文本，{@code client.txt}）。 */
    public static HostNameMappings fromProguardText(String namespace, Path clientMappings) throws IOException {
        requireNamespace(namespace);
        List<String> lines = Files.readAllLines(requireFile(clientMappings), StandardCharsets.UTF_8);

        Map<String, String> mojmapToObf = new LinkedHashMap<>();
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            if (ignorable(line) || isMemberLine(line)) {
                continue;
            }
            String[] header = parseProguardClassHeader(line, index);
            mojmapToObf.put(internal(header[0]), internal(stripColon(header[1])));
        }
        if (mojmapToObf.isEmpty()) {
            throw new IllegalArgumentException("Mojang 映射文档里没有任何类头，格式不成立: " + clientMappings.getFileName());
        }
        Map<String, String> mojmapToObfInternal = mojmapToObf;

        Map<String, String> obfToMojmap = new LinkedHashMap<>();
        mojmapToObfInternal.forEach((target, source) -> obfToMojmap.put(source, target));

        Map<String, String> methods = new HashMap<>();
        Map<String, String> fields = new HashMap<>();
        String owner = null;
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            if (ignorable(line)) {
                continue;
            }
            if (!isMemberLine(line)) {
                owner = internal(stripColon(parseProguardClassHeader(line, index)[1]));
                continue;
            }
            ProguardMember member = parseProguardMember(line, index);
            if (owner == null) {
                throw new IllegalArgumentException("第 " + (index + 1) + " 行的成员不属于任何类: " + line);
            }
            String key = memberKey(owner, member.obfName(), member.descriptor(mojmapToObfInternal));
            if (member.isMethod()) {
                methods.put(key, member.name());
            } else {
                fields.put(key, member.name());
            }
        }
        return new HostNameMappings(namespace, obfToMojmap, methods, fields);
    }

    /** Fabric intermediary（Tiny v2，可以是 {@code .tiny} 文件或含 {@code mappings/mappings.tiny} 的 jar）。 */
    public static HostNameMappings fromTinyV2(String namespace, Path mappings) throws IOException {
        requireNamespace(namespace);
        Path file = requireFile(mappings);
        return fromTinyV2(namespace, readTiny(file), file.toString());
    }

    /**
     * 同一张表的**文本**入口：表跟着加载器发布、以 jar 条目形式存在时没有可读的文件路径，
     * 但它是同一份数据，不该因为「拿不到 Path」就少读一张。
     *
     * @param label 只用于诊断消息（表名/资源名），不参与解析
     */
    public static HostNameMappings fromTinyV2(String namespace, String text, String label) {
        requireNamespace(namespace);
        List<String> lines = text.lines().toList();
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("Tiny v2 映射为空: " + label);
        }
        String[] header = lines.get(0).split("\t");
        if (header.length < 4 || !TINY_HEADER.equals(header[0]) || !TINY_VERSION_2.equals(header[1])) {
            throw new IllegalArgumentException("不是 Tiny v2 映射头（需为 tiny\\t2\\t0\\t<命名空间>…）: " + lines.get(0));
        }
        int namespaceIndex = indexOf(header, namespace);
        if (namespaceIndex < 3) {
            throw new IllegalArgumentException("Tiny v2 映射里没有命名空间 " + namespace + ": " + label + " 首行=" + lines.get(0));
        }
        // 头是 tiny	2	<小版本>	<命名空间0>	<命名空间1>…；数据行前缀是 c（类）或 m/f + 描述符（成员），
        // 所以命名空间 k 落在类行的 1+k 列、成员行的 2+k 列。
        int namespaceOffset = namespaceIndex - 3;

        Map<String, String> targetBySource = new LinkedHashMap<>();
        Map<String, String> methods = new HashMap<>();
        Map<String, String> fields = new HashMap<>();
        Map<String, Integer> skippedLineTypes = new TreeMap<>();
        String owner = null;
        for (int index = 1; index < lines.size(); index++) {
            String line = lines.get(index);
            if (line.isBlank()) {
                continue;
            }
            // Tiny v2 的成员行以一个制表符缩进（类行不缩进），缩进本身不是字段，先剥掉再分类。
            String unindented = line.startsWith("\t") ? line.substring(1) : line;
            String[] parts = unindented.split("\t");
            switch (parts[0]) {
                case "c" -> {
                    requireColumns(parts, 2, 1 + namespaceOffset, index, line, "类行");
                    owner = parts[1];
                    targetBySource.put(parts[1], textAt(parts, 1 + namespaceOffset, index, line));
                }
                case "m" -> {
                    requireOwner(owner, index, line);
                    requireColumns(parts, 3, 2 + namespaceOffset, index, line, "方法行");
                    methods.put(memberKey(owner, parts[2], parts[1]), textAt(parts, 2 + namespaceOffset, index, line));
                }
                case "f" -> {
                    requireOwner(owner, index, line);
                    requireColumns(parts, 3, 2 + namespaceOffset, index, line, "字段行");
                    fields.put(memberKey(owner, parts[2], parts[1]), textAt(parts, 2 + namespaceOffset, index, line));
                }
                case "p" -> {
                    // 参数名不属于宿主的类结构事实（HostClassIndex 只记录类名、父类与方法 name+descriptor），
                    // 读入后无处可用；这里显式登记边界而不是假装映射过。
                }
                default -> skippedLineTypes.merge(requireExtensionLine(parts, index, line), 1, Integer::sum);
            }
        }
        if (targetBySource.isEmpty()) {
            throw new IllegalArgumentException("Tiny v2 映射里没有任何类行: " + label);
        }
        return new HostNameMappings(
                namespace, targetBySource, methods, fields, skippedLineTypes, Map.of(), Map.of());
    }


    /**
     * 一张 Tiny v2 表里**所有**命名空间以及它们两两之间的投影。
     *
     * <p>为什么需要它：`fromTinyV2("intermediary", …)` 只建 ns0→intermediary 一对，表里 mojmap 那一列
     * 直接丢掉。于是任何用 mojmap 名字写的目标（Forge 模组的常态）都查不到，拒绝原文「没有
     * mojmap↔intermediary 投影可查」是字面事实——那不是模组的问题，是我们少读了一列。
     *
     * <p>列数不写死：表头有几个命名空间就建几个有序对，3 列表建六对、2 列表建两对。表头读不懂或
     * 少于两列时**带码拒绝**，不静默少建一对。
     */
    public static final class NamespaceViews {

        private final List<String> namespaces;
        private final Map<String, Map<String, String>> classesByPair;
        private final Map<String, Map<String, String>> membersByPair;
        private final Map<String, java.util.Set<String>> descriptorRewriteFallbacks;

        private NamespaceViews(
                List<String> namespaces,
                Map<String, Map<String, String>> classesByPair,
                Map<String, Map<String, String>> membersByPair,
                Map<String, java.util.Set<String>> descriptorRewriteFallbacks) {
            this.namespaces = List.copyOf(namespaces);
            this.classesByPair = classesByPair;
            this.membersByPair = membersByPair;
            this.descriptorRewriteFallbacks = Map.copyOf(descriptorRewriteFallbacks);
        }

        /**
         * 「本该翻译、结果原样留着」的计数：按目标命名空间统计描述符里查不到的类型数。
         *
         * <p>退回本身有时是对的（那张表本来就没这一行），但**不许静默**：没有这个数，读的人分不出
         * 「表里就是没有」与「我们的重写没生效」。今天的三个误判（`package + "." + name` 查嵌套条目永远查空、
         * `hasUnrecognized()` 零调用、`SrgMapping.shared()` 为空时静默不投影）都是同一种形态。
         */
        public Map<String, java.util.Set<String>> descriptorRewriteFallbacks() {
            return descriptorRewriteFallbacks;
        }

        /**
         * 原样保留的类型（distinct，全部目标的并集，升序）。
         *
         * <p>里面**必然**混着 JDK / 库类型（{@code java/util/List}、{@code org/joml/Matrix4f}）——它们在两套
         * 命名空间里本来就同名，不该被换。所以判据不是「数=0」，而是「我们的游戏类型一个都不许出现在这里」。
         */
        public java.util.Set<String> descriptorRewriteFallbackTypes() {
            java.util.Set<String> all = new java.util.TreeSet<>();
            descriptorRewriteFallbacks.values().forEach(all::addAll);
            return java.util.Set.copyOf(all);
        }

        /** 退回的 distinct 类型数，给 {@code descriptor.rewrite.fallback=N} 那一行用。 */
        public int descriptorRewriteFallbackCount() {
            return descriptorRewriteFallbackTypes().size();
        }

        /** 一行自述；0 也要印，免得「没印」被读成「没查」。 */
        public String descriptorRewriteLine() {
            return "descriptor.rewrite.fallback=" + descriptorRewriteFallbackCount()
                    + " types=" + (descriptorRewriteFallbackTypes().isEmpty()
                            ? "none"
                            : descriptorRewriteFallbackTypes());
        }

        public List<String> namespaces() {
            return namespaces;
        }

        public boolean knowsNamespace(String namespace) {
            return namespaces.contains(namespace);
        }

        /** 该类名在 from 里查不到时返回空——「查不到」与「这一对不存在」是两种事，分别走两种结局。 */
        public Optional<String> projectClass(String from, String to, String classInternalName) {
            requirePair(from, to);
            return Optional.ofNullable(classesByPair.get(pairKey(from, to)).get(classInternalName));
        }

        /**
         * 取某一对命名空间的**表对象**（key = {@code from} 列原样字符串、value = {@code to} 列）。
         *
         * <p>为什么需要它：{@link #fromTinyV2(String, Path)} 把源列写死成第 0 列，只能给出
         * {@code ns0 → target}；而模组字节里写的是 mojmap 名，那一对必须能取成一张可遍历的表。
         */
        public Optional<HostNameMappings> pair(String from, String to) {
            return Optional.ofNullable(classesByPair.get(pairKey(from, to)))
                    .map(classes -> {
                        // 成员键形态自带区分（方法键带 `(...)`），同一张表同时给 methods 与 fields 是安全的。
                        Map<String, String> members = membersByPair.getOrDefault(pairKey(from, to), Map.of());
                        return new HostNameMappings(
                                to, classes, members, members, Map.of(), Map.of(), Map.of());
                    });
        }

        /** 成员按「源命名空间里的 owner + 名字」定位；不同重载请用 {@link #projectMethod}。 */
        public Optional<String> projectMethod(String from, String to, String owner, String name, String descriptor) {
            requirePair(from, to);
            return Optional.ofNullable(
                    membersByPair.get(pairKey(from, to)).get(memberKey(owner, name, descriptor)));
        }

        /**
         * 「这一对不存在」在良构表里只可能由「命名空间不在表头」引起——所有有序对都是按表头建的，
         * 所以这里不另立一个永远不会触发的码，而是把那句事实写进同一条拒绝里。
         */
        private void requirePair(String from, String to) {
            requireKnown(from, to);
            requireKnown(to, from);
            if (!classesByPair.containsKey(pairKey(from, to))) {
                throw new IllegalArgumentException("NAMESPACE_PAIR_ABSENT: 这张表没有 " + from + "→" + to
                        + " 这一对（表头只有 " + String.join(",", namespaces) + "）");
            }
        }

        private void requireKnown(String namespace, String other) {
            if (!knowsNamespace(namespace)) {
                throw new IllegalArgumentException("NAMESPACE_UNKNOWN: 表头里没有命名空间 " + namespace
                        + "，因此也没有 " + namespace + "→" + other + " 这一对（表头只有 "
                        + String.join(",", namespaces) + "）");
            }
        }
    }

    /** 把一张 Tiny v2 表里所有命名空间两两建起来；这是「源命名空间可选」的唯一实现。 */
    public static NamespaceViews fromTinyV2AllPairs(Path mappings) throws IOException {
        Path file = requireFile(mappings);
        return fromTinyV2AllPairs(readTiny(file), file.getFileName().toString());
    }

    /**
     * 同一张表的**文本**入口：表以 jar 条目或 classpath 资源形态存在时没有可读的文件路径，
     * 但它是同一份数据，不该因为「拿不到 Path」就少读一张。
     *
     * @param label 只用于诊断消息（表名/资源名），不参与解析
     */
    public static NamespaceViews fromTinyV2AllPairs(String text, String label) {
        List<String> lines = text.lines().toList();
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("Tiny v2 映射为空: " + label);
        }
        String[] header = lines.get(0).split("\t");
        if (header.length < 5 || !TINY_HEADER.equals(header[0]) || !TINY_VERSION_2.equals(header[1])) {
            throw new IllegalArgumentException("NAMESPACE_HEADER_THIN: 不是双命名空间的 Tiny v2 映射头（需为"
                    + " tiny\\t2\\t0\\t<命名空间0>\\t<命名空间1>…）: " + lines.get(0));
        }
        List<String> namespaces = new ArrayList<>();
        for (int index = 3; index < header.length; index++) {
            String namespace = header[index];
            if (namespace.isBlank() || namespaces.contains(namespace)) {
                throw new IllegalArgumentException("NAMESPACE_HEADER_UNREADABLE: 表头的命名空间名"
                        + (namespace.isBlank() ? "为空" : "重复") + ": " + lines.get(0));
            }
            namespaces.add(namespace);
        }

        Map<String, Map<String, String>> classesByPair = new LinkedHashMap<>();
        Map<String, Map<String, String>> membersByPair = new LinkedHashMap<>();
        for (String from : namespaces) {
            for (String to : namespaces) {
                if (!from.equals(to)) {
                    classesByPair.put(pairKey(from, to), new LinkedHashMap<>());
                    membersByPair.put(pairKey(from, to), new LinkedHashMap<>());
                }
            }
        }

        // 两趟：先把全部类行读进类对照，再读成员行。描述符换空间要用**完整的**类对照——
        // 单趟会在「描述符里引用的类排在后面」时静默退回原文，于是带参数成员在源命名空间那一侧键就错了
        // （真表里 class_310 的 clearLevel(Screen;)V 正好踩这条：Screen 的类行在别处）。
        String[] owner = new String[namespaces.size()];
        java.util.Map<String, java.util.Set<String>> rewriteFallbacks = new LinkedHashMap<>();
        int classRows = 0;
        for (int lineIndex = 1; lineIndex < lines.size(); lineIndex++) {
            String line = lines.get(lineIndex);
            if (line.isBlank()) {
                continue;
            }
            String unindented = line.startsWith("	") ? line.substring(1) : line;
            String[] parts = unindented.split("	");
            if (!"c".equals(parts[0])) {
                continue;
            }
            requireColumns(parts, 1 + namespaces.size(), namespaces.size(), lineIndex, line, "类行");
            classRows++;
            putEveryPair(classesByPair, namespaces, parts, 1);
        }
        for (int lineIndex = 1; lineIndex < lines.size(); lineIndex++) {
            String line = lines.get(lineIndex);
            if (line.isBlank()) {
                continue;
            }
            String unindented = line.startsWith("	") ? line.substring(1) : line;
            String[] parts = unindented.split("	");
            switch (parts[0]) {
                case "c" -> {
                    for (int index = 0; index < namespaces.size(); index++) {
                        owner[index] = parts[1 + index];
                    }
                }
                case "m", "f" -> {
                    requireColumns(parts, 2 + namespaces.size(), 1 + namespaces.size(), lineIndex, line, "成员行");
                    if (owner[0] == null) {
                        throw new IllegalArgumentException(
                                "Tiny v2 第 " + (lineIndex + 1) + " 行是成员行，但它前面没有类行: " + line);
                    }
                    for (int from = 0; from < namespaces.size(); from++) {
                        // 键建在**源命名空间**的写法上：名字取 from 那一列，描述符换成 from 那套类名。
                        // 实测过的错法：键里写死最后一列的名字、描述符用第 0 列原文，于是
                        // `mojmap→intermediary` 永远命中 0 条——22 条「带描述符也对不上」就是它。
                        String descriptorInFrom = descriptorIn(
                                namespaces,
                                classesByPair,
                                namespaces.get(from),
                                parts[1],
                                rewriteFallbacks);
                        for (int to = 0; to < namespaces.size(); to++) {
                            if (from == to) {
                                continue;
                            }
                            membersByPair
                                    .get(pairKey(namespaces.get(from), namespaces.get(to)))
                                    .put(memberKey(owner[from], parts[2 + from], descriptorInFrom), parts[2 + to]);
                        }
                    }
                }
                default -> {
                    // 参数行（p）与扩展行不携带类名/成员名事实；这里显式跳过，不假装映射过。
                }
            }
        }
        if (classRows == 0) {
            throw new IllegalArgumentException("Tiny v2 映射里没有任何类行: " + label);
        }
        return new NamespaceViews(namespaces, classesByPair, membersByPair, rewriteFallbacks);
    }

    /**
     * 把描述符里的类名从第 0 列（Tiny v2 的描述符一律写在源命名空间里）换成 {@code to} 那一套。
     *
     * <p>不换的话，带参数的成员在任何 from≠表头第 0 列的查询上都对不上：描述符里是另一套类名，
     * 键就永远不是同一个。查不到的类型**原样保留**（不是漏字，是那张表本来就没这一行），
     * 这样一次查询最多是「没命中」，不会变成「命中了一个错的」。
     */
    private static String descriptorIn(
            List<String> namespaces,
            Map<String, Map<String, String>> classesByPair,
            String to,
            String descriptor,
            java.util.Map<String, java.util.Set<String>> fallbacks) {
        String source = namespaces.get(0);
        if (source.equals(to)) {
            return descriptor;
        }
        Map<String, String> classes = classesByPair.get(pairKey(source, to));
        if (classes == null) {
            return descriptor;
        }
        StringBuilder out = new StringBuilder(descriptor.length());
        int index = 0;
        while (index < descriptor.length()) {
            char ch = descriptor.charAt(index);
            if (ch != 'L') {
                out.append(ch);
                index++;
                continue;
            }
            int end = descriptor.indexOf(';', index);
            if (end < 0) {
                out.append(descriptor, index, descriptor.length());
                break;
            }
            String type = descriptor.substring(index + 1, end);
            String mapped = classes.get(type);
            if (mapped == null) {
                // 本该翻译、结果原样留着：允许，但要计数。静默退回是今天三个误判的共同形态。
                fallbacks.computeIfAbsent(to, key -> new java.util.TreeSet<>()).add(type);
                mapped = type;
            }
            out.append('L').append(mapped).append(';');
            index = end + 1;
        }
        return out.toString();
    }

    private static void putEveryPair(
            Map<String, Map<String, String>> byPair, List<String> namespaces, String[] parts, int firstColumn) {
        for (int from = 0; from < namespaces.size(); from++) {
            for (int to = 0; to < namespaces.size(); to++) {
                if (from != to) {
                    byPair.get(pairKey(namespaces.get(from), namespaces.get(to)))
                            .put(parts[firstColumn + from], parts[firstColumn + to]);
                }
            }
        }
    }

    private static String pairKey(String from, String to) {
        return from + "→" + to;
    }

    /**
     * MCP 的 tsrg 映射（{@code tsrg2 left right} 头或无头的 {@code 左 右} 两列）。
     *
     * <p>为什么需要第三种命名：Fabric 侧 refmap 产出 intermediary，Forge 侧 refmap 产出 <b>SRG</b>
     * （{@code m_70739_} 这种）。只接 intermediary 的话，Forge 制品的注入目标会整片落在我们没有的命名空间里，
     * 解析率恒为 0——那不是模组的问题，是我们少接了一列。
     *
     * <p>tsrg 的字段行不带描述符（只有「左名 右名」两列），方法行带「左名 描述符 右名」。
     * 所以字段按 {@code owner|name} 另存一份，见 {@link #mappedMember}。
     */
    public static HostNameMappings fromTsrg(String namespace, Path tsrg) throws IOException {
        requireNamespace(namespace);
        List<String> lines = Files.readAllLines(requireFile(tsrg), StandardCharsets.UTF_8);

        int targetColumn = 1;
        int firstDataLine = 0;
        for (String line : lines) {
            if (line.isBlank()) {
                firstDataLine++;
                continue;
            }
            String[] header = line.trim().split("\\s+");
            if ("tsrg2".equals(header[0])) {
                // 头是 `tsrg2 <第0列名> <第1列名> …`：头里第 i 个名字对应数据行第 i-1 列（第 0 列永远是混淆名）。
                // 认得出我方命名空间就用它那一列；认不出用右列。MCP 的 joined.tsrg 头是 `tsrg2 obf srg id`，
                // 类行是 `apr net/minecraft/src/C_197_ 197`——按「头下标 = 列下标」读会把行尾那列静态 id 当名字。
                targetColumn = 1;
                for (int column = 1; column < header.length; column++) {
                    if (namespace.equals(header[column])) {
                        targetColumn = column - 1;
                        break;
                    }
                }
                firstDataLine++;
            }
            break;
        }

        Map<String, String> targetBySource = new LinkedHashMap<>();
        Map<String, String> methods = new HashMap<>();
        Map<String, String> fields = new HashMap<>();
        Map<String, String> fieldsByNameOnly = new HashMap<>();
        Map<String, String> methodsByNameOnly = new HashMap<>();
        Map<String, Integer> skippedLineTypes = new TreeMap<>();
        String owner = null;
        for (int index = firstDataLine; index < lines.size(); index++) {
            String line = lines.get(index);
            if (line.isBlank()) {
                continue;
            }
            String[] parts = line.trim().split("\\s+");
            if (line.startsWith("\t\t")) {
                // 参数行（\t\tstatic、\t\t0 <左> <右>）：宿主的类结构事实里没有参数名，读进来无处可用。
                skippedLineTypes.merge("param", 1, Integer::sum);
                continue;
            }
            if (!line.startsWith("\t")) {
                if (parts.length < targetColumn + 1) {
                    throw new IllegalArgumentException("第 " + (index + 1) + " 行的类行不成立: " + line);
                }
                owner = internal(parts[0]);
                targetBySource.put(owner, internal(parts[targetColumn]));
                continue;
            }
            if (owner == null) {
                throw new IllegalArgumentException("第 " + (index + 1) + " 行的成员不属于任何类: " + line);
            }
            // tsrg2（MCP 的 joined.tsrg）在方法/字段行尾还带一列静态 id，所以列数不是判据：
            // 判据是「第二列是不是描述符」——方法描述符一定以 '(' 开头，字段描述符永远不是。
            if (parts.length >= 2 && parts[1].startsWith("(")) {
                if (parts.length < 3) {
                    throw new IllegalArgumentException("第 " + (index + 1) + " 行的方法行缺少映射名: " + line);
                }
                methods.put(memberKey(owner, parts[0], parts[1]), parts[2]);
                methodsByNameOnly.put(owner + "|" + parts[0], parts[2]);
            } else if (parts.length >= 2) {
                fields.put(memberKey(owner, parts[0], ""), parts[1]);
                fieldsByNameOnly.put(owner + "|" + parts[0], parts[1]);
            } else {
                throw new IllegalArgumentException("第 " + (index + 1) + " 行的成员行不成立: " + line);
            }
        }
        if (targetBySource.isEmpty()) {
            throw new IllegalArgumentException("tsrg 映射里没有任何类行: " + tsrg.getFileName());
        }
        return new HostNameMappings(
                namespace, targetBySource, methods, fields, skippedLineTypes, fieldsByNameOnly, methodsByNameOnly);
    }

    public String namespace() {
        return namespace;
    }

    public int classCount() {
        return targetBySource.size();
    }

    public int methodCount() {
        return methods.size();
    }

    public int fieldCount() {
        return fields.size();
    }

    /** 该混淆类是否有对照；没有对照时它在两个命名空间里都叫原名。 */
    public boolean covers(String sourceInternalName) {
        return targetBySource.containsKey(sourceInternalName);
    }

    /** 混淆类名 → 目标命名空间类名；没有对照时原样返回（未混淆的类本来就该同名）。 */
    public String classNameOrSame(String sourceInternalName) {
        return targetBySource.getOrDefault(sourceInternalName, sourceInternalName);
    }

    /**
     * 一次类查询的三种结局。
     *
     * <p>{@link #classNameOrSame} 把后两种折成同一根字符串，消费方于是分不清「这个类本来就叫这个名」
     * 和「我们的表里根本没有这个类」——两者的后续动作完全相反（前者照常，后者说明这一格是我们的视野缺口，
     * 不许当成「不需要映射」放过去）。真实事故：{@code net.minecraft.server.MinecraftServer} 在生成器里被
     * 「同名 = 不用一行」的判据跳过，于是它的 276 条成员行整批不进表，而消费方只看到「查不到」。
     */
    public sealed interface ClassResolution
            permits ClassResolution.Mapped, ClassResolution.Identity, ClassResolution.Absent {

        /** 有对照：目标命名空间里它叫 {@code target}。 */
        record Mapped(String target) implements ClassResolution {}

        /** 表里登记过，但两个命名空间同名（上游从未混淆的入口类就是这样）。 */
        record Identity() implements ClassResolution {}

        /** 表里没有这一行，{@code reason} 说明查的是哪张表、多少行、这个名字缺的是哪一侧。 */
        record Absent(String reason) implements ClassResolution {}
    }

    /**
     * 查一个类名在<b>本表</b>里的地位：有对照 / 同名 / 表里没有。
     *
     * <p>「表里没有」必须能被说清是哪一种缺席，所以 {@link ClassResolution.Absent#reason()} 带上表的名字与行数，
     * 由消费方原样打出来——这一格出问题时，最先要知道的是「我们查了几行」。
     */
    public ClassResolution resolveClass(String sourceInternalName) {
        java.util.Objects.requireNonNull(sourceInternalName, "sourceInternalName");
        if (!targetBySource.containsKey(sourceInternalName)) {
            return new ClassResolution.Absent(
                    "映射表(namespace=" + namespace + "，登记 " + targetBySource.size() + " 个类)里没有 "
                            + sourceInternalName + "；这是「我们没生成这一行」，不是「不需要映射」");
        }
        String target = targetBySource.get(sourceInternalName);
        return target.equals(sourceInternalName)
                ? new ClassResolution.Identity()
                : new ClassResolution.Mapped(target);
    }

    /**
     * 映射表里登记过的全部混淆类名（升序）。
     *
     * <p>为什么需要它：只靠成员条目反推「有哪些类」会漏掉<b>有类级映射但没有成员条目</b>的类
     * （1.20.1 上是 1025 个：抽象的、标量的、只有一个接口空壳的类），导出重映射表时它们会被静默丢掉，
     * 消费方遇到「表里没有这个类」就分不清是「不需要改」还是「我们漏了」。
     */
    public java.util.Set<String> sourceClassNames() {
        return java.util.Collections.unmodifiableSet(new java.util.TreeSet<>(targetBySource.keySet()));
    }

    /** 目标命名空间类名 → 混淆类名；没有对照时原样返回，与 {@link #classNameOrSame} 互为逆。 */
    public String sourceClassNameOrSame(String targetInternalName) {
        return sourceByTarget.getOrDefault(targetInternalName, targetInternalName);
    }

    /** 成员种类：方法与字段的表分开，同名的 {@code foo()V} 与 {@code foo:I} 不得混成一条。 */
    public enum MemberKind {
        METHOD,
        FIELD
    }

    /** 一条已映射成员：混淆坐标（owner/name/descriptor）+ 本命名空间名字。 */
    public record MemberEntry(
            String owner, String name, String descriptor, MemberKind kind, String mappedName) {

        public MemberEntry {
            Objects.requireNonNull(owner, "owner");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(descriptor, "descriptor");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(mappedName, "mappedName");
        }
    }

    /**
     * 这张表是否把这个混淆成员映射到了本命名空间。
     *
     * <p>与 {@link #methodName} / {@link #fieldName} 的区别是<b>没有原样返回兜底</b>：调用方需要区分
     * 「映射到了某个名字」和「这张表里没有这个成员」。合成成员、lambda 体不被映射是正常事实，不是错误。
     */
    public Optional<String> mappedMember(
            String sourceOwner, String sourceName, String sourceDescriptor, MemberKind kind) {
        Objects.requireNonNull(kind, "成员种类不得为空");
        Map<String, String> table = kind == MemberKind.METHOD ? methods : fields;
        Optional<String> mapped = Optional.ofNullable(table.get(memberKey(sourceOwner, sourceName, sourceDescriptor)));
        if (mapped.isEmpty() && kind == MemberKind.FIELD) {
            // tsrg 不带字段描述符，所以字段按 owner|name 再查一次：字段不重载，owner|name 唯一即定，
            // 这不是放宽，是补上 tsrg 格式本身缺的那一列。
            return Optional.ofNullable(fieldsByNameOnly.get(sourceOwner + "|" + sourceName));
        }
        return mapped;
    }

    /**
     * 某个 source 类在表里登记了多少条成员行。
     *
     * <p>用途：<b>一条都没有</b>意味着这个类的成员名在本表两个命名空间里相同（上游没改动它，
     * 例如 {@code com/mojang/blaze3d/**} 这类从未被混淆的包）。消费方据此把「查不到」判成 identity，
     * 而不是当成「我们没对上」——两者的后续动作相反。
     */
    public int memberRowCount(String sourceOwner) {
        java.util.Objects.requireNonNull(sourceOwner, "sourceOwner");
        String prefix = sourceOwner + "|";
        int count = 0;
        for (String key : methods.keySet()) {
            if (key.startsWith(prefix)) {
                count++;
            }
        }
        for (String key : fields.keySet()) {
            if (key.startsWith(prefix)) {
                count++;
            }
        }
        return count;
    }

    /**
     * 全表按成员名查对照（不看 owner）。
     *
     * <p>用途只有一个：继承来的成员在 SRG 表里挂在**声明者**名下，而选择器给的是子类。
     * 全表同名对应多个对照时不猜，全部返回让调用方按歧义处理。
     */
    public List<String> mappedMembersGlobally(String sourceName, MemberKind kind) {
        Set<String> mapped = new TreeSet<>();
        Map<String, String> table = kind == MemberKind.METHOD ? methods : fields;
        table.forEach((key, value) -> {
            String[] parts = key.split("\\|", -1);
            if (parts.length == 3 && parts[1].equals(sourceName)) {
                mapped.add(value);
            }
        });
        if (mapped.isEmpty() && kind == MemberKind.FIELD) {
            fieldsByNameOnly.forEach((key, value) -> {
                int bar = key.indexOf('|');
                if (bar > 0 && key.substring(bar + 1).equals(sourceName)) {
                    mapped.add(value);
                }
            });
        }
        return List.copyOf(mapped);
    }

    /** 全表按「成员名 + 描述符」查对照；继承成员挂在声明者名下时用它。 */
    public Optional<String> mappedMemberGlobally(String sourceName, String descriptor, MemberKind kind) {
        Map<String, String> table = kind == MemberKind.METHOD ? methods : fields;
        String suffix = "|" + sourceName + "|" + descriptor;
        for (Map.Entry<String, String> entry : table.entrySet()) {
            if (entry.getKey().endsWith(suffix)) {
                return Optional.of(entry.getValue());
            }
        }
        return Optional.empty();
    }

    /** 同一个 SRG 名在某个类里的全部对照（升序）；空表示这张表里没有它。 */
    public List<String> mappedMembersByName(String sourceOwner, String sourceName, MemberKind kind) {
        Set<String> mapped = new TreeSet<>();
        String prefix = sourceOwner + "|" + sourceName + "|";
        Map<String, String> table = kind == MemberKind.METHOD ? methods : fields;
        table.forEach((key, value) -> {
            if (key.startsWith(prefix)) {
                mapped.add(value);
            }
        });
        if (mapped.isEmpty() && kind == MemberKind.FIELD) {
            Optional<String> byName = Optional.ofNullable(fieldsByNameOnly.get(sourceOwner + "|" + sourceName));
            byName.ifPresent(mapped::add);
        }
        return List.copyOf(mapped);
    }

    /**
     * 只按名字查成员（tsrg 里描述符不全时的通路）。
     *
     * <p>方法名在同一个类里可以重载，所以这个方法**只用来把 SRG 名翻成官方名这一件事**：
     * 同一个 SRG 名对应多个官方名时返回空，让调用方拿描述符再查——名字不该替描述符做决定。
     */
    public Optional<String> mappedMemberByName(String sourceOwner, String sourceName, MemberKind kind) {
        Map<String, String> byName = kind == MemberKind.METHOD ? methodsByNameOnly : fieldsByNameOnly;
        Optional<String> mapped = Optional.ofNullable(byName.get(sourceOwner + "|" + sourceName));
        if (kind == MemberKind.METHOD && mapped.isPresent()) {
            long sameSrgName = methods.keySet().stream()
                    .filter(key -> key.startsWith(sourceOwner + "|" + sourceName + "|"))
                    .count();
            return sameSrgName > 1 ? Optional.empty() : mapped;
        }
        return mapped;
    }

    /** 全部已映射成员，按混淆坐标升序；用于与另一命名空间的表做联结。 */
    public List<MemberEntry> memberEntries() {
        List<MemberEntry> entries = new ArrayList<>(methods.size() + fields.size());
        methods.forEach((key, mapped) -> entries.add(entry(key, mapped, MemberKind.METHOD)));
        fields.forEach((key, mapped) -> entries.add(entry(key, mapped, MemberKind.FIELD)));
        entries.sort(Comparator.comparing((MemberEntry entry) -> entry.owner())
                .thenComparing(MemberEntry::name)
                .thenComparing(MemberEntry::descriptor)
                .thenComparing(entry -> entry.kind().name()));
        return List.copyOf(entries);
    }

    private static MemberEntry entry(String key, String mappedName, MemberKind kind) {
        String[] parts = key.split("\\|", -1);
        if (parts.length != 3) {
            throw new IllegalStateException("成员键格式不成立（应为 owner|name|descriptor）: " + key);
        }
        return new MemberEntry(parts[0], parts[1], parts[2], kind, mappedName);
    }

    /** 混淆方法名 → 目标命名空间方法名；没有对照时原样返回（合成方法、lambda 体本来就不被映射）。 */
    public String methodName(String sourceOwner, String sourceName, String sourceDescriptor) {
        return methods.getOrDefault(memberKey(sourceOwner, sourceName, sourceDescriptor), sourceName);
    }

    /** 混淆字段名 → 目标命名空间字段名；没有对照时原样返回。 */
    public String fieldName(String sourceOwner, String sourceName, String sourceDescriptor) {
        return fields.getOrDefault(memberKey(sourceOwner, sourceName, sourceDescriptor), sourceName);
    }

    /**
     * 目标命名空间的类名（内部形式）→ 混淆类名。
     *
     * @return 空 Optional 表示这张表里没有反向对照：该类要么本来就不经混淆（JDK、libraries、模组自身
     *         的类），要么根本不在这次映射的口径里。两种情形都不推断。
     */
    public Optional<String> sourceClassName(String targetInternalName) {
        return Optional.ofNullable(sourceByTarget.get(targetInternalName));
    }

    /** 混淆描述符 → 目标命名空间描述符：方法描述符逐个参数与返回类型翻译，数组保留维度。 */
    public String remapDescriptor(String sourceDescriptor) {
        if (sourceDescriptor.startsWith("(")) {
            Type method = Type.getMethodType(sourceDescriptor);
            StringBuilder text = new StringBuilder("(");
            for (Type argument : method.getArgumentTypes()) {
                text.append(remapType(argument));
            }
            return text.append(')').append(remapType(method.getReturnType())).toString();
        }
        return remapType(Type.getType(sourceDescriptor));
    }

    /**
     * 单个类型（含数组）的混淆 → 目标命名空间翻译：对象类型换类名，数组按维度保留。
     *
     * <p>公开给宿主层（L5）：{@code host/IntermediaryNames.mapType} 自己实现了一份、而且剥掉了数组维度，
     * 同一个描述符翻译两处各写一份，分歧只会在运行期以 {@code VerifyError} 的形式出现（{@code [[I} 读成 {@code [I}）。
     * 手里是描述符字符串的，用 {@link #remapDescriptor(String)}（它同时接受单类型描述符与方法描述符）。
     */
    public String remapType(Type type) {
        if (type.getSort() == Type.OBJECT) {
            return "L" + classNameOrSame(type.getInternalName()) + ";";
        }
        if (type.getSort() == Type.ARRAY) {
            String prefix = "[".repeat(type.getDimensions());
            Type element = type.getElementType();
            if (element.getSort() == Type.OBJECT) {
                return prefix + "L" + classNameOrSame(element.getInternalName()) + ";";
            }
            return prefix + element.getDescriptor();
        }
        return type.getDescriptor();
    }

    /**
     * 目标命名空间的成员名 → 混淆成员名（{@link #mappedMember} 的反向）。
     *
     * <p>为什么必须有这一跳：影子/选择器里写的是 **SRG 名**（{@code f_118468_}），而宿主索引与我们的表都按
     * 混淆名/官方名组织。tsrg 的方向是 obf→srg，要回答「这个 SRG 名是哪个混淆成员」就得倒过来查。
     *
     * <p><b>同一个目标名倒回多个源名时返回空</b>（歧义），不许挑一个：挑错了就是把注入挪到另一个重载上，
     * 落点还在、{@code APPLIED} 还涨、看起来修好了，实际打在没人走的方法里。
     */
    public Optional<String> sourceMemberName(
            String sourceOwner, String targetName, String descriptor, MemberKind kind) {
        Objects.requireNonNull(kind, "kind");
        Map<String, String> table = kind == MemberKind.METHOD ? methods : fields;
        String prefix = sourceOwner + "|";
        java.util.Set<String> found = new java.util.TreeSet<>();
        for (Map.Entry<String, String> entry : table.entrySet()) {
            if (!entry.getKey().startsWith(prefix) || !entry.getValue().equals(targetName)) {
                continue;
            }
            String[] parts = entry.getKey().split("\\|", -1);
            // tsrg 的字段行不带描述符（存储时是空串），所以字段这一档按空串当通配；方法必须精确匹配。
            if (parts.length == 3 && (parts[2].isEmpty() ? descriptor == null || kind == MemberKind.FIELD : parts[2].equals(descriptor))) {
                found.add(parts[1]);
            }
        }
        return found.size() == 1 ? Optional.of(found.iterator().next()) : Optional.empty();
    }

    /** 目标名 → 全部可能的源成员名（只看 owner 与名字，不看描述符）。空集表示这张表里没有。 */
    public java.util.Set<String> sourceMemberNames(String sourceOwner, String targetName, MemberKind kind) {
        Objects.requireNonNull(kind, "kind");
        Map<String, String> table = kind == MemberKind.METHOD ? methods : fields;
        String prefix = sourceOwner + "|";
        java.util.Set<String> found = new java.util.TreeSet<>();
        for (Map.Entry<String, String> entry : table.entrySet()) {
            if (!entry.getKey().startsWith(prefix) || !entry.getValue().equals(targetName)) {
                continue;
            }
            String[] parts = entry.getKey().split("\\|", -1);
            if (parts.length == 3) {
                found.add(parts[1]);
            }
        }
        return found;
    }

    /**
     * 目标命名空间描述符 → 混淆描述符（{@link #remapDescriptor} 的反向）。
     *
     * <p>带描述符的 SRG 影子必须走这一跳：描述符若翻不回来，结局只能是「我方未证」或拒绝，
     * <b>绝不退回按名字命中</b>。
     */
    public String unmapDescriptor(String targetDescriptor) {
        if (targetDescriptor.startsWith("(")) {
            Type method = Type.getMethodType(targetDescriptor);
            StringBuilder text = new StringBuilder("(");
            for (Type argument : method.getArgumentTypes()) {
                text.append(unmapType(argument));
            }
            return text.append(')').append(unmapType(method.getReturnType())).toString();
        }
        return unmapType(Type.getType(targetDescriptor));
    }

    /** 单个类型的反向翻译：对象类型换回混淆名，数组按维度保留。 */
    public String unmapType(Type type) {
        if (type.getSort() == Type.OBJECT) {
            return "L" + sourceClassNameOrSame(type.getInternalName()) + ";";
        }
        if (type.getSort() == Type.ARRAY) {
            String prefix = "[".repeat(type.getDimensions());
            Type element = type.getElementType();
            if (element.getSort() == Type.OBJECT) {
                return prefix + "L" + sourceClassNameOrSame(element.getInternalName()) + ";";
            }
            return prefix + element.getDescriptor();
        }
        return type.getDescriptor();
    }

    private static String memberKey(String owner, String name, String descriptor) {
        return owner + "|" + name + "|" + descriptor;
    }

    private static String readTiny(Path mappings) throws IOException {
        if (!mappings.getFileName().toString().endsWith(".jar")) {
            return Files.readString(mappings, StandardCharsets.UTF_8);
        }
        try (InputStream raw = Files.newInputStream(mappings);
                ZipInputStream zip = new ZipInputStream(raw)) {
            ZipEntry entry = zip.getNextEntry();
            while (entry != null) {
                if ("mappings/mappings.tiny".equals(entry.getName())) {
                    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                    zip.transferTo(buffer);
                    return buffer.toString(StandardCharsets.UTF_8);
                }
                zip.closeEntry();
                entry = zip.getNextEntry();
            }
        }
        throw new IllegalArgumentException("映射 jar 里没有 mappings/mappings.tiny: " + mappings.getFileName());
    }

    private static boolean ignorable(String line) {
        return line.isBlank() || line.startsWith("#");
    }

    private static boolean isMemberLine(String line) {
        return line.startsWith(" ") || line.startsWith("\t");
    }

    private static String[] parseProguardClassHeader(String line, int index) {
        String trimmed = line.trim();
        int arrow = trimmed.lastIndexOf(PROGUARD_SUFFIX);
        if (arrow <= 0 || !trimmed.endsWith(":")) {
            throw new IllegalArgumentException(
                    "Mojang 映射第 " + (index + 1) + " 行既不是类头（a.b.C -> obf:）也不是成员行: " + line);
        }
        return new String[] {trimmed.substring(0, arrow), trimmed.substring(arrow + PROGUARD_SUFFIX.length())};
    }

    /** 成员行：去掉可选的 {@code 12:13:} 行号前缀后，左边是「[修饰符] 类型 名字[(参数)]」，右边是混淆名。 */
    private static ProguardMember parseProguardMember(String line, int index) {
        String body = line.trim();
        while (true) {
            int colon = body.indexOf(':');
            if (colon <= 0) {
                break;
            }
            String head = body.substring(0, colon);
            boolean lineNumber = !head.isEmpty() && head.chars().allMatch(Character::isDigit);
            if (!lineNumber) {
                break;
            }
            body = body.substring(colon + 1);
        }
        int arrow = body.lastIndexOf(PROGUARD_SUFFIX);
        if (arrow <= 0) {
            throw new IllegalArgumentException("Mojang 映射第 " + (index + 1) + " 行的成员行缺少 \" -> \": " + line);
        }
        String left = body.substring(0, arrow).trim();
        String obfName = body.substring(arrow + PROGUARD_SUFFIX.length()).trim();
        int paren = left.indexOf('(');
        if (paren >= 0) {
            int closing = left.lastIndexOf(')');
            if (closing < paren) {
                throw new IllegalArgumentException("Mojang 映射第 " + (index + 1) + " 行的参数表不闭合: " + line);
            }
            int space = left.lastIndexOf(' ', paren);
            if (space <= 0) {
                throw new IllegalArgumentException("Mojang 映射第 " + (index + 1) + " 行的成员行缺少返回类型: " + line);
            }
            String name = left.substring(space + 1, paren);
            String returnType = lastToken(left.substring(0, space));
            String parameters = left.substring(paren + 1, closing);
            return new ProguardMember(true, name, obfName, returnType, parameters);
        }
        int space = left.lastIndexOf(' ');
        if (space <= 0) {
            throw new IllegalArgumentException("Mojang 映射第 " + (index + 1) + " 行的字段行缺少类型: " + line);
        }
        return new ProguardMember(false, left.substring(space + 1), obfName, lastToken(left.substring(0, space)), "");
    }

    private static String lastToken(String text) {
        String[] tokens = text.trim().split("\\s+");
        return tokens[tokens.length - 1];
    }

    private static String stripColon(String text) {
        return text.endsWith(":") ? text.substring(0, text.length() - 1) : text;
    }

    private static String internal(String dotted) {
        return dotted.trim().replace('.', '/');
    }

    private static int indexOf(String[] header, String namespace) {
        for (int index = 0; index < header.length; index++) {
            if (namespace.equals(header[index])) {
                return index;
            }
        }
        return -1;
    }

    /**
     * 未知行类型的处置判据：「新版本的合法扩展」还是「文件损坏」。
     *
     * <p>判据只有两条，都很窄，够用又不至于把真正的损坏放过去：
     *
     * <ol>
     *   <li><b>行类型是单个字符</b>。tiny v2 的行类型就是单字母（{@code c} 类、{@code m} 方法、{@code f} 字段、
     *       {@code p} 参数、{@code e} 转义名）。多字符的行首几乎一定是拼错的类型或串了行，那是损坏。</li>
     *   <li><b>整行至少两个字段</b>。扩展行至少要有「类型 + 值」；只有一个字段的孤字行是损坏。</li>
     * </ol>
     *
     * <p>满足两条就当作未认识但结构合法的扩展行，跳过并计数（{@link #skippedLineTypes()}）；不满足就抛。
     *
     * <p>{@code e} 的语义：它给的是名字转义表（哪些名字在文件里做了转义），映射本身不依赖它——
     * 我们不做转义的逆向还原，所以跳过不影响映射结果，但**跳过要可数**。
     */
    private static String requireExtensionLine(String[] parts, int index, String line) {
        String type = parts[0];
        boolean singleCharacter = type.length() == 1 && type.charAt(0) >= 0x21 && type.charAt(0) <= 0x7E;
        if (!singleCharacter || parts.length < 2) {
            throw new IllegalArgumentException("Tiny v2 第 " + (index + 1) + " 行的行首 \"" + type
                    + "\" 既不是已知行类型，也不像合法的扩展行（扩展行要求：行类型为单个可打印字符且至少两个字段）: "
                    + line);
        }
        return type;
    }

    /**
     * tiny v2 的列数下限检查。
     *
     * <p>为什么要在读列之前检查：{@code parts[2]} 在短行上直接抛 AIOOBE，而那是**我们的**崩溃，
     * 不是「这份映射表畸形」的带码拒绝。畸形输入必须给出「第几行、期望几列、实到几列」的说明，
     * 不许让数组越界冒到上层——它在测试里是一条红，在生产里就是 EXIT=3。
     */
    private static void requireColumns(
            String[] parts, int minimum, int targetColumn, int lineIndex, String line, String kind) {
        if (parts.length < minimum) {
            throw new IllegalArgumentException("Tiny v2 第 " + (lineIndex + 1) + " 行是" + kind
                    + "，期望至少 " + minimum + " 列，实到 " + parts.length + " 列: " + line);
        }
        if (parts.length <= targetColumn) {
            throw new IllegalArgumentException("Tiny v2 第 " + (lineIndex + 1) + " 行是" + kind
                    + "，缺少目标命名空间列（需要第 " + (targetColumn + 1) + " 列，实到 "
                    + parts.length + " 列）: " + line);
        }
    }

    private static String textAt(String[] parts, int column, int lineIndex, String line) {
        if (column >= parts.length) {
            throw new IllegalArgumentException("Tiny v2 第 " + (lineIndex + 1) + " 行缺少目标命名空间列: " + line);
        }
        return parts[column];
    }

    private static void requireOwner(String owner, int lineIndex, String line) {
        if (owner == null) {
            throw new IllegalArgumentException("Tiny v2 第 " + (lineIndex + 1) + " 行的成员出现在类行之前: " + line);
        }
    }

    private static void requireNamespace(String namespace) {
        if (namespace == null || namespace.isBlank()) {
            throw new IllegalArgumentException("映射命名空间不得为空");
        }
    }

    private static Path requireFile(Path path) {
        Objects.requireNonNull(path, "映射文件路径不得为空");
        if (!Files.isRegularFile(path)) {
            throw new IllegalArgumentException("映射文件不存在或不是普通文件: " + path);
        }
        return path;
    }

    /** 一行 ProGuard 成员：类型与参数用 mojmap 写法，需要按类表反查成混淆描述符。 */
    private record ProguardMember(boolean isMethod, String name, String obfName, String type, String parameters) {

        /** 混淆描述符：类表内的类型换成混淆名，表外的（JDK 等）原样保留。 */
        String descriptor(Map<String, String> mojmapToObf) {
            if (!isMethod) {
                return descriptorOf(type, mojmapToObf);
            }
            StringBuilder text = new StringBuilder("(");
            if (!parameters.isBlank()) {
                for (String parameter : parameters.split(",")) {
                    text.append(descriptorOf(parameter.trim(), mojmapToObf));
                }
            }
            return text.append(')').append(descriptorOf(type, mojmapToObf)).toString();
        }

        private static String descriptorOf(String typeText, Map<String, String> mojmapToObf) {
            String type = typeText.trim();
            int dimensions = 0;
            while (type.endsWith("[]")) {
                dimensions++;
                type = type.substring(0, type.length() - 2);
            }
            String element = switch (type) {
                case "void" -> "V";
                case "boolean" -> "Z";
                case "byte" -> "B";
                case "char" -> "C";
                case "short" -> "S";
                case "int" -> "I";
                case "long" -> "J";
                case "float" -> "F";
                case "double" -> "D";
                default -> {
                    String internal = internal(type);
                    yield "L" + mojmapToObf.getOrDefault(internal, internal) + ";";
                }
            };
            return "[".repeat(dimensions) + element;
        }
    }
}
