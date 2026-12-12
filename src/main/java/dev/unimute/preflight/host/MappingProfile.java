package dev.unimute.preflight.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 一张「版本档案」：某个 Minecraft 版本用哪套命名空间、要跑哪一步重映射、映射表从哪来。
 *
 * <p>为什么要有这个类型：命名空间与版本现在是散在代码里的字面量（{@code MOJMAP}／{@code INTERMEDIARY} 常量、
 * {@code "intermediary"} 字符串、{@code mappings/mappings.tiny} 路径、版本表里的 {@code 1.20.1}／{@code 47.x}）。
 * 每加一个版本就要改一处 {@code if}，这正是「加版本要不要改转换层的形状」这条判据要否掉的东西。
 *
 * <p>十个键：
 *
 * <ul>
 *   <li>{@code id} —— 档案自己的身份，进索引产物指纹（消费方读到的档案与产物携带的档案不一致要拒）。</li>
 *   <li>{@code minecraftVersion} —— 这个档案服务哪个 Minecraft 版本。</li>
 *   <li>{@code artifactNamespaces} —— <b>格式 → 制品侧命名空间</b>。制品字节码用哪套写法取决于它是哪种格式的制品，
 *       不是版本的一个属性：1.20.1 上 Forge／NeoForge 制品是 mojmap，Fabric 制品是 intermediary。
 *       一个字符串装不下这三条，做成映射就不需要消费方各写一个 if 去挑。</li>
 *   <li>{@code runtimeNamespace} —— 我们侧：宿主索引与注入落点用的那套写法。</li>
 *   <li>{@code runtimeRemap} —— 「制品名 → 运行期名」这一步要不要跑。{@code REQUIRED}／{@code IDENTITY}，
 *       取值与契约表的 {@code remap} 是同一套词，没有第三种。</li>
 *   <li>{@code clientMappings} —— 这个版本<b>本该有没有客户端映射表</b>。{@code PRESENT}／{@code ABSENT}。
 *       去混淆版本本该没有（上游不再发布 {@code client_mappings}），**这是合法态**；
 *       把 {@code ABSENT} 当成「表丢了」会把我们的债记到环境头上。</li>
 *   <li>{@code sources} —— 映射表来源，按「从哪侧到哪侧」命名（{@code official->intermediary}），不按文件名。</li>
 *   <li>{@code identityAliases} —— 可以当同一个空间对待的命名空间（靠 {@code sources} 里的表互相归位）。</li>
 *   <li>{@code namespaceTiers} —— 定位目标命名空间的优先级：先问制品自带的 refmap（{@link #TIER_ARTIFACT_REFMAP}），
 *       没有再按格式取（{@link #TIER_FORMAT}）。这一档是声明「存在」，不是在这类里实现 refmap 解析。</li>
 *   <li>{@code loaderVersionLines} —— <b>加载器 → 契约版本表的键 + 它的「编号 → MC 版本」表</b>。
 *       这一格**不存号**：号在 {@code contracts/version-identity.json} 里，档案只说「取哪一条」。
 *       两处各存一份号必然出现「身份答 47.4.28、区间按别的号比」。</li>
 *   <li>{@code formats} —— 本档案能遇到的制品格式：认哪份描述符、它的 API 类型在哪些包前缀下。</li>
 * </ul>
 *
 * <p>构造期执行的约定（每一条都是「消费方读不到就会猜」的那一格）：
 *
 * <ul>
 *   <li>{@code artifactNamespaces} 与 {@code formats} 的键集必须完全相同——有格式没命名空间，消费方无法回答这格式用什么名字；</li>
 *   <li>{@code clientMappings=present} 的档案：{@code runtimeRemap} 必须是 {@code REQUIRED}，且 {@code sources}／
 *       {@code loaderVersionLines}／{@code formats}／{@code identityAliases} 不许为空，每个目标命名空间
 *       （制品侧的值 + 运行期）都要有一张以它为目标的表，否则投影走不到；</li>
 *   <li>{@code clientMappings=absent} 的档案：{@code runtimeRemap} 必须是 {@code IDENTITY}，不许带映射表，
 *       制品侧（凡是声明了的）必须与运行期同名——两个事实写在两格里，就不允许他们互相矛盾；</li>
 *   <li>同一个加载器只能有一条版本线，两条就是消费方得替你选。</li>
 * </ul>
 *
 * <p>范围：本类只描述数据，不解析映射表、不读字节码、不读契约文件。谁在什么时候建投影由装配点决定。
 */
public record MappingProfile(
        String id,
        String minecraftVersion,
        Map<String, String> artifactNamespaces,
        String runtimeNamespace,
        RuntimeRemap runtimeRemap,
        ClientMappings clientMappings,
        Map<String, MappingSource> sources,
        Set<String> identityAliases,
        List<String> namespaceTiers,
        List<LoaderVersionLine> loaderVersionLines,
        Map<String, ArtifactFormat> formats) {

    /** 目标命名空间取自制品的 refmap（最高优先；档案只声明有这一档）。 */
    public static final String TIER_ARTIFACT_REFMAP = "artifact-refmap";

    /** 目标命名空间取自制品格式（{@link #artifactNamespaces}）。 */
    public static final String TIER_FORMAT = "format";

    private static final Set<String> KNOWN_TIERS = Set.of(TIER_ARTIFACT_REFMAP, TIER_FORMAT);

    /** 契约版本表里「本次运行是哪个 Minecraft」的那一条，{@code REQUIRED} 的档案必须能回答它。 */
    private static final String MINECRAFT_IDENTITY = "minecraft";

    /** 重映射这一步要不要跑。取值与契约表的 {@code remap} 同一套词。 */
    public enum RuntimeRemap {
        /** 制品名必须换成运行期名，投影是必需的。 */
        REQUIRED,
        /** 去混淆版本：制品名就是运行期名，不许重映射。 */
        IDENTITY;

        static RuntimeRemap parse(String text, String where) {
            for (RuntimeRemap value : values()) {
                if (value.name().toLowerCase(Locale.ROOT).equals(text)) {
                    return value;
                }
            }
            throw new IllegalArgumentException(
                    where + ": runtimeRemap 只认 required|identity，读到的是「" + text + "」");
        }
    }

    /**
     * 这个版本本该有没有客户端映射表。
     *
     * <p>{@code ABSENT} 是<b>合法态</b>：自 26.1 起客户端 jar 不再混淆，
     * 上游不再发布 {@code client_mappings}。把它当成「表丢了」，
     * 就会把一个正常的去混淆版本报成环境缺陷——而那正是我们自己的账。
     */
    public enum ClientMappings {
        /** 本版本有映射表，且必须用它（否则是把没换当成换完了）。 */
        PRESENT,
        /** 本版本本该没有映射表：去混淆版本。 */
        ABSENT;

        static ClientMappings parse(String text, String where) {
            for (ClientMappings value : values()) {
                if (value.name().toLowerCase(Locale.ROOT).equals(text)) {
                    return value;
                }
            }
            throw new IllegalArgumentException(
                    where + ": clientMappings 只认 present|absent，读到的是「" + text + "」");
        }
    }

    /** 一张映射表：格式 + 路径（相对我们的映射根）。 */
    public record MappingSource(String kind, String path) {
        public MappingSource {
            kind = requireText(kind, "sources.kind");
            path = requireText(path, "sources.path");
        }
    }

    /**
     * 本档案里某个加载器的版本线。
     *
     * @param loader      加载器/格式 id
     * @param identityKey 契约版本表里的 id（{@code contracts/version-identity.json#identities[].id}）；这一格不存号
     * @param knownLines  该加载器的「编号 → MC 版本」对应表（{@code "47.1"} → {@code "1.20.1"}）。
     *                    空表示「这个加载器的编号不编码 MC 版本」（fabric-loader 就是这种），不是「没填」——
     *                    所以档案必须显式给出这一列，没有就写空数组。
     */
    public record LoaderVersionLine(String loader, String identityKey, List<VersionLine> knownLines) {

        public LoaderVersionLine {
            loader = requireText(loader, "loaderVersionLines.loader");
            identityKey = requireText(identityKey, "loaderVersionLines.identityKey");
            Objects.requireNonNull(knownLines, "loaderVersionLines.knownLines");
            List<VersionLine> ordered = new ArrayList<>(knownLines);
            ordered.sort(Comparator.comparing(VersionLine::line).thenComparing(VersionLine::minecraftVersion));
            Set<String> seen = new TreeSet<>();
            for (VersionLine line : ordered) {
                if (!seen.add(line.line())) {
                    throw new IllegalArgumentException(
                            "loaderVersionLines[" + loader + "] 里编号 " + line.line()
                                    + " 出现两次：同一个加载器版本不能对应两个 MC 版本");
                }
            }
            knownLines = List.copyOf(ordered);
        }
    }

    /** 一条「加载器编号 → MC 版本」对应关系。 */
    public record VersionLine(String line, String minecraftVersion) {
        public VersionLine {
            line = requireText(line, "knownLines.line");
            minecraftVersion = requireText(minecraftVersion, "knownLines.minecraftVersion");
        }
    }

    /**
     * 一种制品格式。
     *
     * @param name              格式名
     * @param descriptorEntries 认哪份描述符
     * @param apiPackages       「判这个制品属于哪种格式」用的包前缀（内部名写法，带斜杠）
     * @param apiAnnotations    这个格式的加载器注解内部名（{@code Lnet/minecraftforge/fml/common/Mod;}）。
     *                          <b>与 {@code apiPackages} 是两件事</b>：一个答「这制品是不是这种格式」，
     *                          一个答「它的加载器注解长什么样」；混成一格，将来一定出现「拿包前缀当注解名查」。
     *                          空表示这种格式没有加载器注解（Fabric 的入口点写在 {@code fabric.mod.json}），
     *                          不是没填。
     */
    public record ArtifactFormat(
            String name,
            Set<String> descriptorEntries,
            Set<String> apiPackages,
            Set<String> apiAnnotations) {
        public ArtifactFormat {
            name = requireText(name, "formats.name");
            descriptorEntries = sortedSet(descriptorEntries, "formats." + name + ".descriptorEntries");
            apiPackages = sortedSet(apiPackages, "formats." + name + ".apiPackages");
            apiAnnotations = sortedSet(apiAnnotations, "formats." + name + ".apiAnnotations");
            if (descriptorEntries.isEmpty()) {
                throw new IllegalArgumentException(
                        "formats." + name + ": 一件制品格式没有描述符条目名，等于这一格的判据永远查不到东西");
            }
        }
    }

    private static final Comparator<LoaderVersionLine> LINE_ORDER =
            Comparator.comparing(LoaderVersionLine::loader).thenComparing(LoaderVersionLine::identityKey);

    public MappingProfile {
        id = requireText(id, "id");
        minecraftVersion = requireText(minecraftVersion, "minecraftVersion");
        runtimeNamespace = requireText(runtimeNamespace, "runtimeNamespace");
        Objects.requireNonNull(runtimeRemap, "runtimeRemap");
        Objects.requireNonNull(clientMappings, "clientMappings");
        artifactNamespaces = textMap(artifactNamespaces, "artifactNamespaces");
        sources = sourceMap(sources);
        identityAliases = sortedSet(identityAliases, "identityAliases");
        namespaceTiers = tiers(namespaceTiers);
        loaderVersionLines = lines(loaderVersionLines);
        formats = formatMap(formats);
        if (!artifactNamespaces.keySet().equals(formats.keySet())) {
            Set<String> onlyNamespace = new TreeSet<>(artifactNamespaces.keySet());
            onlyNamespace.removeAll(formats.keySet());
            Set<String> onlyFormat = new TreeSet<>(formats.keySet());
            onlyFormat.removeAll(artifactNamespaces.keySet());
            throw new IllegalArgumentException(
                    "artifactNamespaces 与 formats 的键集必须一致：只有命名空间没有格式 " + onlyNamespace
                            + "，只有格式没有命名空间 " + onlyFormat + "——两种都让消费方无法回答「这格式用什么名字」");
        }
        if (clientMappings == ClientMappings.PRESENT) {
            if (runtimeRemap != RuntimeRemap.REQUIRED) {
                throw new IllegalArgumentException(
                        "clientMappings=present 却把 runtimeRemap 写成 " + runtimeRemap
                                + "：表在就必须用它，不用就是把「没换」当成「换完了」");
            }
            requireFilledForRealProfile(
                    minecraftVersion,
                    artifactNamespaces,
                    runtimeNamespace,
                    sources,
                    identityAliases,
                    loaderVersionLines,
                    formats);
        } else {
            requireAbsentMappings(minecraftVersion, artifactNamespaces, runtimeNamespace, runtimeRemap,
                    sources, loaderVersionLines);
        }
    }

    /** compact 构造器体里记录的字段还没赋值，校验一律吃参数，不许读 {@code this}。 */
    private static void requireFilledForRealProfile(
            String minecraftVersion,
            Map<String, String> artifactNamespaces,
            String runtimeNamespace,
            Map<String, MappingSource> sources,
            Set<String> identityAliases,
            List<LoaderVersionLine> loaderVersionLines,
            Map<String, ArtifactFormat> formats) {
        if (sources.isEmpty()) {
            throw new IllegalArgumentException(
                    "runtimeRemap=required 却没有任何映射表来源：要求重映射就必须说出用哪张表");
        }
        if (formats.isEmpty()) {
            throw new IllegalArgumentException(
                    "runtimeRemap=required 却没有任何制品格式：转换层只能按版本写 if 决定读哪份描述符");
        }
        if (loaderVersionLines.isEmpty()) {
            throw new IllegalArgumentException(
                    "runtimeRemap=required 却没有加载器版本线：制品声明的版本区间会落不到这个档案上");
        }
        if (identityAliases.isEmpty()) {
            throw new IllegalArgumentException(
                    "runtimeRemap=required 却没有命名空间别名：消费方拿到的非运行期写法无处归位");
        }
        Set<String> targets = new TreeSet<>(artifactNamespaces.values());
        targets.add(runtimeNamespace);
        Set<String> reachable = new TreeSet<>();
        for (String direction : sources.keySet()) {
            reachable.add(direction.substring(direction.indexOf("->") + 2));
        }
        targets.removeAll(reachable);
        if (!targets.isEmpty()) {
            throw new IllegalArgumentException(
                    "这些命名空间没有对应的映射表可走到：" + targets + "（sources 的目标侧只有 " + reachable
                            + "）——投影会走到空");
        }
        requireVersionLinesAnswer("runtimeRemap=required", minecraftVersion, loaderVersionLines);
    }

    /**
     * 版本线的两条不变量，不管这个档案要不要重映射都成立：声明了版本线，就必须能回答「本次运行是哪个 Minecraft」，
     * 且每张编号表里至少有一条落在本档案的 MC 版本上。去混淆版本也一样：编号表落到别的版本= 档案换错了，
     * 少了身份行 = 版本区间求值拿不到目标版本。两个方向都该报，不许只报有映射的那一侧。
     */
    private static void requireVersionLinesAnswer(
            String where, String minecraftVersion, List<LoaderVersionLine> loaderVersionLines) {
        for (LoaderVersionLine line : loaderVersionLines) {
            if (line.knownLines().isEmpty()) {
                continue;
            }
            boolean mapsOurs = false;
            for (VersionLine known : line.knownLines()) {
                if (known.minecraftVersion().equals(minecraftVersion)) {
                    mapsOurs = true;
                    break;
                }
            }
            if (!mapsOurs) {
                Set<String> landsOn = new TreeSet<>();
                for (VersionLine known : line.knownLines()) {
                    landsOn.add(known.minecraftVersion());
                }
                throw new IllegalArgumentException(
                        where + "＜loaderVersionLines[" + line.loader() + "] 的编号表里没有一条落在本档案的 Minecraft "
                                + minecraftVersion + "：这张表落在 " + landsOn
                                + "，要么换错了档案，要么漏了这一行");
            }
        }
        Set<String> keys = new TreeSet<>();
        for (LoaderVersionLine line : loaderVersionLines) {
            keys.add(line.identityKey());
        }
        if (!keys.contains(MINECRAFT_IDENTITY)) {
            throw new IllegalArgumentException(
                    where + "：声明了版本线却没有 " + MINECRAFT_IDENTITY
                            + " 这条契约版本，档案答不出「本次运行是哪个 Minecraft」");
        }
    }

    private static void requireAbsentMappings(
            String minecraftVersion,
            Map<String, String> artifactNamespaces,
            String runtimeNamespace,
            RuntimeRemap runtimeRemap,
            Map<String, MappingSource> sources,
            List<LoaderVersionLine> loaderVersionLines) {
        if (runtimeRemap != RuntimeRemap.IDENTITY) {
            throw new IllegalArgumentException(
                    "clientMappings=absent 却把 runtimeRemap 写成 " + runtimeRemap
                            + "：本版本本该没有映射表，就不该要求重映射");
        }
        if (!sources.isEmpty()) {
            throw new IllegalArgumentException(
                    "runtimeRemap=disabled 却带了 " + sources.size() + " 张映射表：占位档案不许夹带没人会用的数据");
        }
        for (Map.Entry<String, String> entry : artifactNamespaces.entrySet()) {
            if (!entry.getValue().equals(runtimeNamespace)) {
                throw new IllegalArgumentException(
                        "runtimeRemap=disabled 却把格式 " + entry.getKey() + " 的制品侧写成 " + entry.getValue()
                                + "、运行期写成 " + runtimeNamespace + "：关掉重映射就必须两侧同名");
            }
        }
        if (!loaderVersionLines.isEmpty()) {
            requireVersionLinesAnswer("runtimeRemap=disabled", minecraftVersion, loaderVersionLines);
        }
    }

    private static Map<String, String> textMap(Map<String, String> values, String what) {
        Objects.requireNonNull(values, what);
        Map<String, String> ordered = new TreeMap<>();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            ordered.put(requireText(entry.getKey(), what + " 的键"), requireText(entry.getValue(), what + " 的值"));
        }
        return Collections.unmodifiableMap(ordered);
    }

    private static Map<String, MappingSource> sourceMap(Map<String, MappingSource> values) {
        Objects.requireNonNull(values, "sources");
        Map<String, MappingSource> ordered = new TreeMap<>();
        for (Map.Entry<String, MappingSource> entry : values.entrySet()) {
            String direction = requireText(entry.getKey(), "sources 的键");
            if (!direction.contains("->")) {
                throw new IllegalArgumentException(
                        "sources 的键必须是「从哪侧->到哪侧」（例：official->intermediary），读到的是「"
                                + direction + "」");
            }
            if (direction.indexOf("->") == 0 || direction.endsWith("->")) {
                throw new IllegalArgumentException("sources 的方向「" + direction + "」有一侧是空的");
            }
            ordered.put(direction, Objects.requireNonNull(entry.getValue(), "sources." + direction));
        }
        return Collections.unmodifiableMap(ordered);
    }

    private static List<String> tiers(List<String> values) {
        Objects.requireNonNull(values, "namespaceTiers");
        List<String> ordered = new ArrayList<>();
        for (String tier : values) {
            String name = requireText(tier, "namespaceTiers 的元素");
            if (!KNOWN_TIERS.contains(name)) {
                throw new IllegalArgumentException(
                        "namespaceTiers 只认 " + new TreeSet<>(KNOWN_TIERS) + "，读到的是「" + name + "」");
            }
            if (ordered.contains(name)) {
                throw new IllegalArgumentException("namespaceTiers 重复声明了「" + name + "」");
            }
            ordered.add(name);
        }
        if (!ordered.contains(TIER_FORMAT)) {
            throw new IllegalArgumentException(
                    "namespaceTiers 必须含 " + TIER_FORMAT + "：制品没有 refmap 时总得有个来源，读到的是 " + ordered);
        }
        return List.copyOf(ordered);
    }

    private static List<LoaderVersionLine> lines(List<LoaderVersionLine> values) {
        Objects.requireNonNull(values, "loaderVersionLines");
        List<LoaderVersionLine> ordered = new ArrayList<>(values);
        ordered.sort(LINE_ORDER);
        String seen = null;
        for (LoaderVersionLine line : ordered) {
            if (line.loader().equals(seen)) {
                throw new IllegalArgumentException(
                        "loaderVersionLines 里加载器「" + seen + "」出现两次：消费方得替你选哪条契约版本");
            }
            seen = line.loader();
        }
        return List.copyOf(ordered);
    }

    private static Map<String, ArtifactFormat> formatMap(Map<String, ArtifactFormat> values) {
        Objects.requireNonNull(values, "formats");
        Map<String, ArtifactFormat> ordered = new TreeMap<>();
        for (Map.Entry<String, ArtifactFormat> entry : values.entrySet()) {
            String key = requireText(entry.getKey(), "formats 的键");
            ArtifactFormat format = Objects.requireNonNull(entry.getValue(), "formats." + key);
            if (!key.equals(format.name())) {
                throw new IllegalArgumentException(
                        "formats 的键「" + key + "」与条目自报的名字「" + format.name() + "」不一致");
            }
            ordered.put(key, format);
        }
        return Collections.unmodifiableMap(ordered);
    }

    private static Set<String> sortedSet(Set<String> values, String where) {
        Objects.requireNonNull(values, where);
        Set<String> ordered = new TreeSet<>();
        for (String value : values) {
            ordered.add(requireText(value, where + " 的元素"));
        }
        return Collections.unmodifiableSet(ordered);
    }

    private static String requireText(String value, String what) {
        Objects.requireNonNull(value, what);
        if (value.isBlank()) {
            throw new IllegalArgumentException(what + " 不许为空");
        }
        return value;
    }

    /**
     * 我们手上真有档案的 MC 版本。
     *
     * <p><b>加一个版本 = 在这里加一行</b>；将来这一行由 {@link #load(Path)} 从版本档案 JSON 填，
     * 「加一个版本 = 加一份 JSON」才有落点。今天只有 1.20.1——1.21.x 尚未做出档案，
     * 所以它**查不到**，这不是遗漏，是诚实的现状。
     *
     * <p>这张表与 {@code contracts/version-identity.json} 的 {@code knownVersions} 不是一回事：
     * 那边是「我们能答什么版本」的身份声明，这边是「我们真的有一份档案」的实现清单。
     * 两者的关系由用例钉住（每个 key 都必须是声明过的版本），谁也别想偷偷多出或少掉一格。
     */
    private static final Map<String, MappingProfile> BY_VERSION = Map.of("1.20.1", minecraft1201());

    /**
     * 按 MC 版本取一份档案。
     *
     * <p><b>查不到返回空，绝不兜底成 1.20.1。</b>兜底就是「猜一份」——猜错的那次，症状是
     * 一套命名空间套在另一版符号上，且从日志上看不出是猜的。
     *
     * @param minecraftVersion 制品声明的目标 MC 版本（点分，例如 {@code 1.20.1}）
     */
    public static Optional<MappingProfile> forVersion(String minecraftVersion) {
        String key = requireText(minecraftVersion, "minecraftVersion").trim();
        return Optional.ofNullable(BY_VERSION.get(key));
    }

    /** 真有档案的版本清单（升序）。消费方拿它做「不支持」的拒绝文案，不许自己另写一份。 */
    public static Set<String> supportedVersions() {
        return java.util.Collections.unmodifiableSet(new java.util.TreeSet<>(BY_VERSION.keySet()));
    }

    /**
     * 装配点的唯一取档入口：<b>没有档案就带码拒绝，绝不退回默认版本</b>。
     *
     * <p>与 {@link #forVersion(String)} 的分工是刻意的：那个返回 {@link Optional}，供「先问有没有」的调用方用；
     * 这个是装配路径用的——装配一旦缺档，唯一正确结局是不装载并把「要哪一版、现有哪几版」说出来。
     * 兜底成 1.20.1 的后果是一整套命名空间套在另一版符号上，而日志里看不出是猜的。
     *
     * @param minecraftVersion 本次运行目标 MC 版本
     * @throws MissingProfile 我们没有这一版的档案（带拒绝码 {@code MAPPING_PROFILE_ABSENT}）
     */
    public static MappingProfile requireForVersion(String minecraftVersion) {
        String key = requireText(minecraftVersion, "minecraftVersion").trim();
        return forVersion(key).orElseThrow(() -> new MissingProfile(key, supportedVersions()));
    }

    /**
     * 我们没有这一版的档案。
     *
     * <p>为什么是异常而不是返回 {@link Optional}：缺档发生在装配点，那里没有「拒绝」的返回值可用
     * （转换器还没建起来），而把空档案传下去一定演化成「静默按某一版处理」。
     * 归 {@code LOADER_DEFECT}：档案是我们的数据，缺了是我们的债，不是模组坏。
     */
    public static final class MissingProfile extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final transient LoadRefusal refusal;

        MissingProfile(String minecraftVersion, Set<String> supported) {
            super("目标 Minecraft " + minecraftVersion + " 没有版本档案，现有档案 " + supported);
            this.refusal = Refusals.refuse(new FailureClassifier.Draft(
                    Refusals.MAPPING_PROFILE_ABSENT,
                    "preflight/host/MappingProfile",
                    "CLS-028",
                    "本加载器没有 Minecraft " + minecraftVersion + " 的版本档案"
                            + "（现有档案：" + String.join("、", supported) + "）："
                            + "缺的是我们的档案，不是模组写错了；这次不装载，补上档案后同一个制品可直接再试",
                    new Attribution.LoaderInternal(
                            "preflight/host/MappingProfile",
                            "装配点必须按目标版本取到档案，缺档不许退回默认版本",
                            true)));
        }

        /** 带码的拒绝记录：装配层照原样打印，不自己另写一句理由。 */
        public LoadRefusal refusal() {
            return refusal;
        }
    }

    /** 1.20.1 的真实档案：制品侧按格式分（Forge／NeoForge 是 mojmap，Fabric 是 intermediary），我们侧 intermediary。 */
    public static MappingProfile minecraft1201() {
        Map<String, String> artifactNamespaces = new LinkedHashMap<>();
        artifactNamespaces.put("fabric", HostMemberProjection.INTERMEDIARY);
        artifactNamespaces.put("forge", HostMemberProjection.MOJMAP);
        artifactNamespaces.put("neoforge", HostMemberProjection.MOJMAP);
        Map<String, MappingSource> sources = new LinkedHashMap<>();
        sources.put(
                "official->intermediary",
                new MappingSource("tiny-v2", "maps/intermediary/mappings/mappings.tiny"));
        sources.put(
                "official->mojmap",
                new MappingSource("proguard", "maps/client-mappings-1.20.1.txt"));
        Map<String, ArtifactFormat> formats = new LinkedHashMap<>();
        formats.put(
                "fabric",
                new ArtifactFormat(
                        "fabric",
                        Set.of("fabric.mod.json"),
                        Set.of("net/fabricmc/"),
                        Set.of()));
        formats.put(
                "forge",
                new ArtifactFormat(
                        "forge",
                        Set.of("META-INF/mods.toml"),
                        Set.of("net/minecraftforge/"),
                        Set.of(
                                "Lnet/minecraftforge/fml/common/Mod;",
                                "Lnet/minecraftforge/eventbus/api/SubscribeEvent;")));
        formats.put(
                "neoforge",
                new ArtifactFormat(
                        "neoforge",
                        Set.of("META-INF/neoforge.mods.toml"),
                        Set.of("net/neoforged/", "net/minecraftforge/"),
                        Set.of(
                                "Lnet/minecraftforge/fml/common/Mod;",
                                "Lnet/minecraftforge/eventbus/api/SubscribeEvent;")));
        return new MappingProfile(
                "1.20.1",
                "1.20.1",
                artifactNamespaces,
                HostMemberProjection.INTERMEDIARY,
                RuntimeRemap.REQUIRED,
                ClientMappings.PRESENT,
                sources,
                Set.of("mojmap"),
                List.of(TIER_ARTIFACT_REFMAP, TIER_FORMAT),
                List.of(
                        new LoaderVersionLine("fabric", "fabric", List.of()),
                        new LoaderVersionLine("fabricloader", "fabricloader", List.of()),
                        new LoaderVersionLine(
                                "forge",
                                "forge",
                                List.of(
                                        new VersionLine("43.0", "1.19.2"),
                                        new VersionLine("44.0", "1.19.3"),
                                        new VersionLine("45.0", "1.19.4"),
                                        new VersionLine("46.0", "1.20"),
                                        new VersionLine("47.1", "1.20.1"))),
                        new LoaderVersionLine(
                                "minecraft",
                                MINECRAFT_IDENTITY,
                                List.of(new VersionLine("1.20.1", "1.20.1"))),
                        new LoaderVersionLine(
                                "neoforge",
                                "neoforge",
                                List.of(
                                        new VersionLine("47.1", "1.20.1"),
                                        new VersionLine("20.2", "1.20.2"),
                                        new VersionLine("20.4", "1.20.4"),
                                        new VersionLine("20.6", "1.20.6"),
                                        new VersionLine("21.0", "1.21"),
                                        new VersionLine("21.1", "1.21.1")))),
                formats);
    }

    /**
     * 去混淆期的占位档案：制品名就是运行期名，重映射整条关掉。
     *
     * <p>版本线与制品格式留空是**已知未填**，不是「这个版本没有这些形态」——{@link #emptySlots()} 会点名它们。
     * 关掉重映射的档案里制品侧只有一个答案：{@link #runtimeNamespace}。
     */
    public static MappingProfile deobfuscatedPlaceholder(String id, String minecraftVersion) {
        return new MappingProfile(
                id,
                minecraftVersion,
                Map.of(),
                HostMemberProjection.MOJMAP,
                RuntimeRemap.IDENTITY,
                ClientMappings.ABSENT,
                Map.of(),
                Set.of("mojmap"),
                List.of(TIER_ARTIFACT_REFMAP, TIER_FORMAT),
                List.of(),
                Map.of());
    }

    /** 本档案里空着的槽位，按名字排序；占位档案用它自证「还缺什么」，真实档案恒为空。 */
    public List<String> emptySlots() {
        Set<String> empty = new TreeSet<>();
        if (artifactNamespaces.isEmpty()) {
            empty.add("artifactNamespaces");
        }
        if (sources.isEmpty()) {
            empty.add("sources");
        }
        if (identityAliases.isEmpty()) {
            empty.add("identityAliases");
        }
        if (loaderVersionLines.isEmpty()) {
            empty.add("loaderVersionLines");
        }
        if (formats.isEmpty()) {
            empty.add("formats");
        }
        return List.copyOf(empty);
    }

    /** {@code official->intermediary} 这样的方向键。 */
    public static String direction(String from, String to) {
        return requireText(from, "方向起点") + "->" + requireText(to, "方向终点");
    }

    /** 本档案声明的那张表，按方向取；没声明就是空，不猜别的方向。 */
    public Optional<MappingSource> source(String from, String to) {
        return Optional.ofNullable(sources.get(direction(from, to)));
    }

    /** 这个加载器的版本取契约版本表的哪一条；没声明就是空。 */
    public Optional<String> contractKey(String loader) {
        for (LoaderVersionLine line : loaderVersionLines) {
            if (line.loader().equals(loader)) {
                return Optional.of(line.identityKey());
            }
        }
        return Optional.empty();
    }

    /** 这个加载器的「编号 → MC 版本」表；加载器不在本档案里就抛，不返回空让调用方猜。 */
    public List<VersionLine> knownLines(String loader) {
        String name = requireText(loader, "loader");
        for (LoaderVersionLine line : loaderVersionLines) {
            if (line.loader().equals(name)) {
                return line.knownLines();
            }
        }
        throw new IllegalArgumentException(
                "档案 " + id + " 没有声明加载器「" + loader + "」，它声明了 " + loaders());
    }

    /** 本档案声明过的加载器，排序后的名字。 */
    public List<String> loaders() {
        Set<String> names = new TreeSet<>();
        for (LoaderVersionLine line : loaderVersionLines) {
            names.add(line.loader());
        }
        return List.copyOf(names);
    }

    /** 本档案要用到契约版本表里的哪几条，排序后的名字。 */
    public Set<String> contractKeys() {
        Set<String> keys = new TreeSet<>();
        for (LoaderVersionLine line : loaderVersionLines) {
            keys.add(line.identityKey());
        }
        return Collections.unmodifiableSet(keys);
    }

    /**
     * 建投影之前的闸：{@code DISABLED} 的档案不允许建投影。
     *
     * <p>退化成恒等看起来「能用」，实际把「没换」当成「换完了」——所以这里抛，不给静默分支。
     *
     * <p><b>到期点</b>：本方法与 {@link #load(Path)} 现在只有用例在调，产品侧还没接。
     * **接线点在「{@code HostMemberProjection} 的构造改成收命名空间入参」那一步**（设计稿 §4 第 2 步）：
     * 到了那一步两者都必须在产品路径上被调用到；到期未接就不是债，是藏账。
     *
     * @throws IllegalArgumentException 档案声明 {@code disabled}
     */
    public void assertProjectionAllowed() {
        if (runtimeRemap == RuntimeRemap.IDENTITY || clientMappings == ClientMappings.ABSENT) {
            // 去混淆版本：制品名就是运行期名，建投影只会得到一个恒等投影，「没换」会被读成「换完了」。
            // 同一句话要同时点名两件事实：runtimeRemap=disabled（哪一档关掉了重映射）与
            // clientMappings=absent（为什么不带映射表）——读的人才能判断是档案没填完还是这一步压根不该跑。
            throw new IllegalArgumentException(
                    "档案 " + id + " 声明 runtimeRemap="
                            + (runtimeRemap == RuntimeRemap.IDENTITY ? "disabled" : runtimeRemap)
                            + "、clientMappings="
                            + (clientMappings == ClientMappings.ABSENT ? "absent" : clientMappings)
                            + "（运行期 " + runtimeNamespace + "），却要建投影：这个版本不需要重映射，"
                            + "建出来的恒等投影会把「没换」当成「换完了」；空槽位=" + emptySlots());
        }
    }

    private static final Set<String> ROOT_KEYS = Set.of(
            "profile",
            "minecraftVersion",
            "artifactNamespaces",
            "runtimeNamespace",
            "runtimeRemap",
            "clientMappings",
            "sources",
            "identityAliases",
            "namespaceTiers",
            "loaderVersionLines",
            "formats");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 读一份档案 JSON。
     *
     * <p>未知键一律中止并点名：档案是判据的输入，多出来一个键意味着写档案的人以为它会生效，
     * 静默忽略等于让那条意图消失。
     *
     * <p>到期点见 {@link #assertProjectionAllowed()}。
     */
    public static MappingProfile load(Path file) throws IOException {
        JsonNode root = MAPPER.readTree(Files.readString(file, StandardCharsets.UTF_8));
        String where = file.toString();
        if (!root.isObject()) {
            throw new IllegalArgumentException(where + ": 档案根节点必须是对象，读到的是 " + root.getNodeType());
        }
        Set<String> unknown = new TreeSet<>(names(root.fieldNames()));
        unknown.removeAll(ROOT_KEYS);
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException(where + ": 档案里有不认识的头键 " + unknown);
        }
        Map<String, String> artifactNamespaces = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry
                : required(root, "artifactNamespaces", where).properties()) {
            artifactNamespaces.put(entry.getKey(), textValue(entry.getValue(), where));
        }
        Map<String, MappingSource> sources = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : required(root, "sources", where).properties()) {
            sources.put(
                    entry.getKey(),
                    new MappingSource(
                            text(entry.getValue(), "kind", where), text(entry.getValue(), "path", where)));
        }
        List<LoaderVersionLine> lines = new ArrayList<>();
        for (JsonNode line : values(required(root, "loaderVersionLines", where).values())) {
            List<VersionLine> known = new ArrayList<>();
            for (JsonNode entry : values(required(line, "knownLines", where).values())) {
                known.add(new VersionLine(
                        text(entry, "line", where), text(entry, "minecraftVersion", where)));
            }
            lines.add(new LoaderVersionLine(
                    text(line, "loader", where), text(line, "identityKey", where), known));
        }
        Map<String, ArtifactFormat> formats = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : required(root, "formats", where).properties()) {
            JsonNode format = entry.getValue();
            formats.put(
                    entry.getKey(),
                    new ArtifactFormat(
                            entry.getKey(),
                            stringSet(required(format, "descriptorEntries", where), where),
                            stringSet(required(format, "apiPackages", where), where),
                            stringSet(required(format, "apiAnnotations", where), where)));
        }
        List<String> tiers = new ArrayList<>();
        for (JsonNode tier : values(required(root, "namespaceTiers", where).values())) {
            tiers.add(textValue(tier, where));
        }
        return new MappingProfile(
                text(root, "profile", where),
                text(root, "minecraftVersion", where),
                artifactNamespaces,
                text(root, "runtimeNamespace", where),
                RuntimeRemap.parse(text(root, "runtimeRemap", where), where),
                ClientMappings.parse(text(root, "clientMappings", where), where),
                sources,
                stringSet(required(root, "identityAliases", where), where),
                tiers,
                lines,
                formats);
    }

    private static JsonNode required(JsonNode node, String key, String where) {
        JsonNode value = node.get(key);
        if (value == null || value.isNull()) {
            throw new IllegalArgumentException(where + ": 缺少头键「" + key + "」");
        }
        return value;
    }

    private static String text(JsonNode node, String key, String where) {
        JsonNode value = required(node, key, where);
        if (!value.isTextual()) {
            throw new IllegalArgumentException(
                    where + ": 「" + key + "」必须是字符串，读到的是 " + value.getNodeType());
        }
        return value.asText();
    }

    private static String textValue(JsonNode node, String where) {
        if (!node.isTextual()) {
            throw new IllegalArgumentException(where + ": 期望字符串，读到的是 " + node.getNodeType());
        }
        return node.asText();
    }

    private static Set<String> stringSet(JsonNode node, String where) {
        if (!node.isArray()) {
            throw new IllegalArgumentException(where + ": 期望字符串数组，读到的是 " + node.getNodeType());
        }
        Set<String> collected = new LinkedHashSet<>();
        for (JsonNode element : values(node.values())) {
            collected.add(textValue(element, where));
        }
        return collected;
    }

    private static List<String> names(Iterator<String> iterator) {
        List<String> collected = new ArrayList<>();
        iterator.forEachRemaining(collected::add);
        return collected;
    }

    private static <T> List<T> values(Iterator<T> iterator) {
        List<T> collected = new ArrayList<>();
        iterator.forEachRemaining(collected::add);
        return collected;
    }
}
