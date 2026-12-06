package dev.unimute.preflight.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * 渲染组注入目标的解析率报表：给一张 {@code render_targets.csv}，逐行回答「类解析到了吗、成员解析到了吗、
 * 没解析到是哪种原因」，并把分母写死在同一份清单上。
 *
 * <h2>为什么要一个独立入口</h2>
 *
 * <p>解析率是 L3 的 KPI，它必须能<b>被任何人在任何机器上用同一条命令复现</b>，而不是某次会话里的口头结论。
 * 分母是清单行数（不含表头），分子是逐行判定的结果；两者都从这个入口算出来，没有手工数字。
 *
 * <h2>分母里的三栏，不许压成一栏</h2>
 *
 * <p>156 行目标不是全都「宿主应该提供」。把它们算成同一栏，会让人永远去追一个不存在的缺口：
 *
 * <ul>
 *   <li>{@link Attribution#RESOLVED_BY_HOST}：宿主索引（客户端 jar + libraries）里就有——这一栏才是 KPI。</li>
 *   <li>{@link Attribution#RESOLVED_BY_OWN_ARTIFACT}：目标类是模组<b>自己</b>的类。</li>
 *   <li>{@link Attribution#RESOLVED_BY_OTHER_ARTIFACT}：目标类由同一加载集里<b>别的制品</b>提供
 *       （iris 注 sodium、indium 注 sodium 这类跨模组注入）。这是加载集范围内可解的目标。</li>
 *   <li>{@link Attribution#PROVIDED_BY_PLATFORM}：{@code java.*} / {@code javax.*} / {@code jdk.*} /
 *       {@code sun.*}，由运行时镜像提供，不来自 MC 也不来自 libraries。这类目标多半是「模组想改的是调用点、
 *       而不是 JDK 类本身」，报表里判成 {@code TARGET_ON_PLATFORM_TYPE}——**不是我们的解析失败**，
 *       L4 按 {@code TARGET_NOT_INJECTABLE_PLATFORM} 记能力缺口即可。</li>
 *   <li>{@link Attribution#UNATTRIBUTED}：谁也不认领——这才是真的缺口，必须单独冲出来。</li>
 * </ul>
 *
 * <p>制品那一栏不是「不像宿主类所以算制品的」：每个 {@code --artifact-<modId>} 指定的 jar 都真的并进了索引
 * （{@link HostClassIndex#ofSources}），类是否存在、成员是否存在都是对着字节码查的。没有给制品时这两栏恒为 0，
 * 未解析项全部落 {@link Attribution#UNATTRIBUTED}——那是诚实的空缺，不是被藏起来。
 *
 * <h2>宿主源</h2>
 *
 * <p>索引 = 客户端索引 jar（mojmap 投影）+ 版本清单 {@code libraries[].downloads.artifact} 指向的每个 jar。
 * 只用清单里的制品，不「把 libraries 目录整个扫一遍」：那会把三个 Forge 版本的重复依赖和 srg 版客户端一起
 * 吞进来，同名不同字节码的类只能靠取舍合并，而取舍会把错误埋进索引。缺件的制品（平台专属 natives 等）
 * 单独计数并列出，不静默跳过。
 */
public final class HostIndexCoverageMain {

    /**
     * 一条目标最终由谁提供。
     *
     * <p>这里把「制品」拆成<b>自己</b>和<b>别人</b>两栏：iris 注 sodium、indium 注 sodium 这类跨模组注入，
     * 目标类是<b>另一个制品</b>提供的，那是加载集范围内可解的目标；而目标类落在自己 jar 里属于另一回事
     * （模组自己的类，永远不由宿主回答）。压成一栏会让「别人的制品没进参评集」看起来像宿主缺陷。
     */
    public enum Attribution {
        RESOLVED_BY_HOST,
        RESOLVED_BY_OWN_ARTIFACT,
        RESOLVED_BY_OTHER_ARTIFACT,
        PROVIDED_BY_PLATFORM,
        UNATTRIBUTED
    }

    private static final List<String> PLATFORM_PREFIXES =
            List.of("java.", "javax.", "jdk.", "sun.", "com.sun.", "org.w3c.", "org.xml.");
    private static final int EXPECTED_COLUMNS = 6;
    private static final String ARTIFACT_OPTION_PREFIX = "artifact-";

    private HostIndexCoverageMain() {}

    public static void main(String[] args) throws IOException {
        Map<String, List<String>> options = parseOptions(args);
        Path targets = Path.of(require(options, "targets"));
        Path clientIndex = Path.of(require(options, "client-index"));
        Path mojmapMappings = Path.of(require(options, "mojmap"));
        Path intermediaryMappings = Path.of(require(options, "intermediary"));

        List<HostClassIndex.IndexSource> sources = new ArrayList<>();
        sources.add(HostClassIndex.IndexSource.host(clientIndex));

        List<Path> libraryJars = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        if (options.containsKey("version-json")) {
            readLibraryJars(
                    Path.of(first(options, "version-json")),
                    Path.of(require(options, "meta-libraries")),
                    libraryJars,
                    missing);
        }
        for (Path library : libraryJars) {
            sources.add(HostClassIndex.IndexSource.host(library));
        }

        List<String> artifactLabels = new ArrayList<>();
        for (Map.Entry<String, List<String>> option : options.entrySet()) {
            if (!option.getKey().startsWith(ARTIFACT_OPTION_PREFIX)) {
                continue;
            }
            String modId = option.getKey().substring(ARTIFACT_OPTION_PREFIX.length());
            artifactLabels.add(modId);
            for (String jar : option.getValue()) {
                sources.add(HostClassIndex.IndexSource.artifact(modId, Path.of(jar)));
            }
        }

        List<Path> shimJars = new ArrayList<>();
        for (String shim : options.getOrDefault("shim", List.of())) {
            Path shimJar = Path.of(shim);
            shimJars.add(shimJar);
            sources.add(HostClassIndex.IndexSource.shim(shimJar));
        }

        HostClassIndex index = HostClassIndex.ofSources(sources);

        HostNameMappings mojmapSide = HostNameMappings.fromProguardText("mojmap", mojmapMappings);
        HostNameMappings intermediarySide = HostNameMappings.fromTinyV2("intermediary", intermediaryMappings);
        HostMemberProjection projection = HostMemberProjection.join(mojmapSide, intermediarySide);

        List<Row> rows = readTargets(targets);
        Report report = evaluate(index, projection, rows);

        StringBuilder out = new StringBuilder();
        out.append("targets=").append(rows.size()).append('\n');
        out.append("class.level.resolved=").append(report.classResolved).append('/').append(rows.size()).append('\n');
        out.append("member.level.resolved=").append(report.memberResolved).append('/').append(rows.size()).append('\n');
        for (Attribution attribution : Attribution.values()) {
            out.append("attribution.")
                    .append(attribution.name())
                    .append('=')
                    .append(report.byAttribution.getOrDefault(attribution, 0))
                    .append('\n');
        }
        out.append("index.classes=").append(index.classCount()).append('\n');
        out.append("index.sources=").append(sources.size()).append('\n');
        out.append("index.libraries.indexed=").append(libraryJars.size()).append('\n');
        out.append("index.libraries.missing=").append(missing.size()).append('\n');
        for (String absent : missing) {
            out.append("  missing.library=").append(absent).append('\n');
        }
        out.append("index.shim.jars=").append(shimJars.size()).append('\n');
        out.append("index.shimFace=").append(index.shimFaceLine()).append('\n');
        out.append("projection.mojmap->intermediary=").append(projection.mojmapToIntermediaryCount()).append('\n');
        out.append("projection.intermediary->mojmap=").append(projection.intermediaryToMojmapCount()).append('\n');
        out.append("projection.unjoined=").append(projection.unjoinedCount()).append('\n');
        out.append("unresolved.by.reason:\n");
        report.byReason.forEach((reason, count) -> out.append("  ").append(reason).append('=').append(count).append('\n'));
        out.append("unresolved.by.class:\n");
        report.byClass.forEach((className, count) -> out.append("  ").append(count).append('\t')
                .append(className).append('\n'));
        out.append("resolved.via.inheritance=").append(report.viaInheritance).append('\n');
        if (options.containsKey("report")) {
            writeReport(Path.of(first(options, "report")), projectorOf(artifactLabels), report);
            out.append("report=").append(first(options, "report")).append('\n');
        }
        System.out.print(out);
    }

    private static String projectorOf(List<String> artifactLabels) {
        return artifactLabels.isEmpty() ? "（未提供 --artifact-<modId>，未解析项全部落 UNATTRIBUTED）" : artifactLabels.toString();
    }

    private static final class Report {

        private int classResolved;
        private int memberResolved;
        private int viaInheritance;
        private final Map<Attribution, Integer> byAttribution = new TreeMap<>();
        private final Map<String, Integer> byReason = new TreeMap<>();
        private final Map<String, Integer> byClass = new TreeMap<>();
        private final List<String> lines = new ArrayList<>();
    }

    /** 清单的一行；{@code target_class} 是内部名写法，{@code target_member} 是制品里的原样成员声明。 */
    private record Row(String mod, String mixinClass, String kind, String targetClass, String member) {}

    private static Report evaluate(HostClassIndex index, HostMemberProjection projection, List<Row> rows) {
        Report report = new Report();
        for (Row row : rows) {
            Attribution attribution = attribute(index, projection, row.mod(), row.targetClass());
            report.byAttribution.merge(attribution, 1, Integer::sum);
            if (attribution == Attribution.RESOLVED_BY_HOST) {
                report.classResolved++;
            }

            String classNamespace = classNamespace(projection, row.targetClass());
            String memberNamespace = memberNamespace(projection, row.member(), classNamespace);
            HostMemberProjection.Resolution resolution = projection.resolve(
                    index, classNamespace, memberNamespace, row.targetClass(), row.member());

            String verdict;
            if (resolution instanceof HostMemberProjection.Resolution.Resolved resolved) {
                report.memberResolved++;
                boolean inherited = !resolved.declaredBy().equals(resolved.className());
                if (inherited) {
                    report.viaInheritance++;
                }
                verdict = String.join(
                        "\t",
                        List.of(
                                "RESOLVED",
                                attribution.name(),
                                resolved.projection().name(),
                                "declaredBy=" + resolved.declaredBy(),
                                "origin=" + resolved.origin()));
            } else if (resolution instanceof HostMemberProjection.Resolution.Multiple multiple) {
                // 裸名命中多个是合法形态：按「解析到了几条」记，判定写成 MULTIPLE，别让它落进 UNRESOLVED 桶。
                report.memberResolved += multiple.matches().size();
                List<String> texts = new ArrayList<>();
                for (HostMemberProjection.Resolution.Resolved hit : multiple.matches()) {
                    texts.add(hit.member() + " @" + hit.declaredBy());
                }
                verdict = String.join(
                        "\t", List.of("MULTIPLE", attribution.name(), "n=" + multiple.matches().size(), String.join("、", texts), ""));
            } else {
                HostMemberProjection.Resolution.Unresolved unresolved =
                        (HostMemberProjection.Resolution.Unresolved) resolution;
                report.byReason.merge(unresolved.reason().name(), 1, Integer::sum);
                report.byClass.merge(row.targetClass(), 1, Integer::sum);
                // 目标写在平台类型上（CompletableFuture / Iterable / Map 这类）：模组想改的是调用点，
                // 不是 JDK 类本身。这不是我们的解析失败，单独成一种判定，别让它看起来像索引漏了。
                String reason = attribution == Attribution.PROVIDED_BY_PLATFORM
                        ? "TARGET_ON_PLATFORM_TYPE"
                        : unresolved.reason().name();
                verdict = String.join("\t", List.of("UNRESOLVED", attribution.name(), reason, unresolved.detail(), ""));
            }
            report.lines.add(String.join(
                    "\t",
                    List.of(
                            row.mod(),
                            row.mixinClass(),
                            row.kind(),
                            row.targetClass(),
                            row.member(),
                            verdict)));
        }
        return report;
    }

    /**
     * 目标类由谁提供：宿主、本次加载集里的哪个制品、运行时镜像，还是谁也不认领。
     *
     * <p>顺序是有意的：先在索引里查（两种命名空间都试），再看平台前缀。都不成立就是
     * {@link Attribution#UNATTRIBUTED}——必须是可见的一栏，否则缺口会被藏进制品归类里。
     */
    static Attribution attribute(
            HostClassIndex index, HostMemberProjection projection, String modId, String targetClass) {
        for (String candidate : classCandidates(projection, targetClass)) {
            Optional<Attribution> attributed = attributionOf(index, candidate, modId);
            if (attributed.isPresent()) {
                return attributed.get();
            }
        }
        String dotted = targetClass.trim().replace('/', '.');
        for (String prefix : PLATFORM_PREFIXES) {
            if (dotted.startsWith(prefix)) {
                return Attribution.PROVIDED_BY_PLATFORM;
            }
        }
        return Attribution.UNATTRIBUTED;
    }

    /** 目标类可能落的两个命名空间下的候选名：制品原样（多半是 intermediary）与投影到索引命名空间后的名字。 */
    private static List<String> classCandidates(HostMemberProjection projection, String targetClass) {
        String dotted = targetClass.trim().replace('/', '.');
        String canonical = projection.projectClassTo(projection.mojmapNamespace(), targetClass).replace('/', '.');
        return canonical.equals(dotted) ? List.of(dotted) : List.of(dotted, canonical);
    }

    private static Optional<Attribution> attributionOf(HostClassIndex index, String className, String modId) {
        return index.kindOf(className)
                .map(kind -> kind == HostClassIndex.SourceKind.HOST || kind == HostClassIndex.SourceKind.LIBRARY
                        ? Attribution.RESOLVED_BY_HOST
                        : index.originOf(className).orElse("").equals(modId)
                                ? Attribution.RESOLVED_BY_OWN_ARTIFACT
                                : Attribution.RESOLVED_BY_OTHER_ARTIFACT);
    }

    /**
     * 目标类名所在的命名空间：形如 {@code net/minecraft/class_NNN}（含内部类与子包）就是 intermediary，
     * 其余按最终名处理。判定只看 Fabric 的命名纪律，不靠「这个名字像不像官方名」。
     */
    static String classNamespace(HostMemberProjection projection, String targetClass) {
        return isIntermediaryClass(targetClass)
                ? projection.intermediaryNamespace()
                : projection.mojmapNamespace();
    }

    /**
     * 成员所在的命名空间。
     *
     * <p>判据分两层，顺序不能反：**成员名**以 {@code method_} / {@code field_} 开头才是决定性的
     * （那本身就是 intermediary 的名字）；否则跟随<b>所属类</b>的命名空间。
     *
     * <p>这里曾经用「描述符里出现 {@code class_}」当判据，是错的：模组自己的类（如
     * {@code me/jellysquid/mods/sodium/...}）**不会被重映射**，可它的方法描述符里引用的 MC 类型仍是
     * intermediary 名（{@code Lnet/minecraft/class_3610;}）。按描述符判会把这个类的方法当成
     * intermediary 名字去投影，于是模组自己的方法全部判成「类里有、成员没有」——一个假缺口。
     */
    static String memberNamespace(HostMemberProjection projection, String member, String classNamespace) {
        String name = memberName(member);
        return name.startsWith("method_") || name.startsWith("field_")
                ? projection.intermediaryNamespace()
                : classNamespace;
    }

    static boolean isIntermediaryClass(String targetClass) {
        if (!targetClass.startsWith("net/minecraft/class_") && !targetClass.startsWith("net.minecraft.class_")) {
            return false;
        }
        int marker = targetClass.indexOf("class_") + "class_".length();
        int end = marker;
        while (end < targetClass.length() && Character.isDigit(targetClass.charAt(end))) {
            end++;
        }
        return end > marker;
    }

    private static String memberName(String member) {
        int separator = member.indexOf('(');
        if (separator < 0) {
            separator = member.indexOf(':');
        }
        return separator < 0 ? member : member.substring(0, separator);
    }

    private static List<Row> readTargets(Path csv) throws IOException {
        List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("目标清单为空: " + csv.getFileName());
        }
        List<Row> rows = new ArrayList<>();
        for (int index = 1; index < lines.size(); index++) {
            String line = lines.get(index);
            if (line.isBlank()) {
                continue;
            }
            String[] columns = line.split(",", -1);
            if (columns.length != EXPECTED_COLUMNS) {
                throw new IllegalArgumentException("目标清单第 " + (index + 1) + " 行有 " + columns.length + " 列，应为 "
                        + EXPECTED_COLUMNS + ": " + line);
            }
            rows.add(new Row(
                    columns[0].trim(), columns[1].trim(), columns[2].trim(), columns[3].trim(), columns[4].trim()));
        }
        return rows;
    }

    private static void writeReport(Path target, String provenance, Report report) throws IOException {
        Path parent = target.toAbsolutePath().normalize().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        List<String> text = new ArrayList<>();
        text.add("# 制品来源证据: " + provenance);
        text.add(String.join(
                "\t",
                List.of(
                        "mod",
                        "mixin_class",
                        "injection_kind",
                        "target_class",
                        "target_member",
                        "verdict",
                        "attribution",
                        "reason_or_projection",
                        "detail",
                        "")));
        text.addAll(report.lines);
        Files.write(target, text, StandardCharsets.UTF_8);
    }

    /**
     * 从版本清单取出本机平台要加载的每个 library 制品路径。
     *
     * <p>只用 {@code downloads.artifact}：natives 的 classifier 制品不在这个槽位里，天然被排除。
     * 缺件不跳过、也不猜路径，直接列进 {@code missing} 交给报表计数。
     */
    private static void readLibraryJars(
            Path versionJson, Path librariesRoot, List<Path> sink, List<String> missing) throws IOException {
        JsonNode root = new ObjectMapper().readTree(Files.readString(versionJson, StandardCharsets.UTF_8));
        JsonNode libraries = root.get("libraries");
        if (libraries == null || !libraries.isArray() || libraries.isEmpty()) {
            throw new IllegalArgumentException("版本清单里没有 libraries 数组: " + versionJson.getFileName());
        }
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode library : libraries) {
            JsonNode artifact = library.path("downloads").path("artifact").path("path");
            if (artifact.isMissingNode() || artifact.asText().isBlank()) {
                continue;
            }
            String relative = artifact.asText();
            if (!seen.add(relative)) {
                continue;
            }
            Path jar = librariesRoot.resolve(relative);
            if (Files.isRegularFile(jar)) {
                sink.add(jar);
            } else {
                missing.add(relative);
            }
        }
    }

    /**
     * 选项解析：同名的键可以出现多次（一个模组可能带好几个 jar），值按出现顺序累积。
     *
     * <p>攒成列表而不是「后一个覆盖前一个」：覆盖会把前面给的制品悄悄丢掉，而这件事在报表上看不出来。
     */
    private static Map<String, List<String>> parseOptions(String[] args) {
        Map<String, List<String>> options = new LinkedHashMap<>();
        for (int index = 0; index < args.length; index++) {
            String arg = args[index];
            if (!arg.startsWith("--")) {
                throw new IllegalArgumentException("无法识别的参数（选项必须以 -- 开头）: " + arg);
            }
            if (index + 1 >= args.length) {
                throw new IllegalArgumentException("选项缺少取值: " + arg);
            }
            options.computeIfAbsent(arg.substring(2), key -> new ArrayList<>()).add(args[++index]);
        }
        return options;
    }

    private static String require(Map<String, List<String>> options, String key) {
        String value = first(options, key);
        if (value.isBlank()) {
            throw new IllegalArgumentException("缺少必需选项 --" + key);
        }
        return value;
    }

    private static String first(Map<String, List<String>> options, String key) {
        List<String> values = options.get(key);
        if (values == null || values.isEmpty()) {
            throw new IllegalArgumentException("缺少必需选项 --" + key);
        }
        return values.get(0);
    }
}
