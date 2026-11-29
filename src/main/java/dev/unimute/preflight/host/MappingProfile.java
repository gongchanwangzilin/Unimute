package dev.unimute.preflight.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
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
 * 档案把这些写死的值收进数据，消费方只认档案。
 *
 * <p>九个槽位，每个对应一处现存写死：
 *
 * <ul>
 *   <li>{@code id} —— 档案自己的身份，进索引产物指纹（消费方读到的档案与产物携带的档案不一致要拒）。</li>
 *   <li>{@code minecraftVersion} —— 这个档案服务哪个 Minecraft 版本。</li>
 *   <li>{@code artifactNamespace} —— 制品侧：模组 jar 里字节码用的那套写法。</li>
 *   <li>{@code runtimeNamespace} —— 我们侧：宿主索引与注入落点用的那套写法。</li>
 *   <li>{@code runtimeRemap} —— 「制品名 → 运行期名」这一步要不要跑。{@code REQUIRED}／{@code DISABLED}，
 *       没有第三种：含糊的中间态会让「没换」看起来像「换完了」。</li>
 *   <li>{@code sources} —— 映射表来源，按「从哪侧到哪侧」命名（{@code official->intermediary}），不按文件名。</li>
 *   <li>{@code identityAliases} —— 可以当同一个空间对待的命名空间（靠 {@code sources} 里的表互相归位）。</li>
 *   <li>{@code loaderVersionLines} —— 本档案对应的加载器版本线（{@code forge} → {@code 47}）。它回答的是
 *       「这个 Minecraft 版本落在上游哪条线上」，用来把制品声明的版本区间落到本档案上；
 *       具体答哪一号仍由契约的版本表决定，这里不存第二份号。</li>
 *   <li>{@code formats} —— 本档案能遇到的制品格式：每种格式的描述符条目名与加载器 API 包前缀。
 *       没有这一槽，转换层只能按版本写 {@code if} 决定读哪份描述符。</li>
 * </ul>
 *
 * <p>诚实性约定：{@code REQUIRED} 的档案必须给齐 {@code sources}、{@code loaderVersionLines}、{@code formats}，
 * 缺一即构造失败——空表和「这个版本没有这条线」在类型上分不开，所以不许静默空着跑。
 * {@code DISABLED} 的占位档案反过来：不许带映射表，且必须与制品侧同名；
 * 它空着的槽位由 {@link #emptySlots()} 点名，报表可以直接印「本档案未填：…」，而不是把空当「没有」。
 *
 * <p>范围：本类只描述数据，不解析映射表、不读字节码。谁在什么时候建投影仍由装配点决定。
 */
public record MappingProfile(
        String id,
        String minecraftVersion,
        String artifactNamespace,
        String runtimeNamespace,
        RuntimeRemap runtimeRemap,
        Map<String, MappingSource> sources,
        Set<String> identityAliases,
        List<LoaderVersionLine> loaderVersionLines,
        Map<String, ArtifactFormat> formats) {

    /** 真值与占位的唯一区别：这一步跑不跑。 */
    public enum RuntimeRemap {
        /** 制品名必须换成运行期名，投影是必需的。 */
        REQUIRED,
        /** 去混淆期：制品名就是运行期名，整条重映射关掉。 */
        DISABLED;

        static RuntimeRemap parse(String text, String where) {
            for (RuntimeRemap value : values()) {
                if (value.name().toLowerCase(Locale.ROOT).equals(text)) {
                    return value;
                }
            }
            throw new IllegalArgumentException(
                    where + ": runtimeRemap 只认 required|disabled，读到的是「" + text + "」");
        }
    }

    /** 一张映射表：格式 + 路径（相对我们的映射根）。 */
    public record MappingSource(String kind, String path) {
        public MappingSource {
            kind = requireText(kind, "sources.kind");
            path = requireText(path, "sources.path");
        }
    }

    /** 本档案落在上游加载器的哪条版本线上。 */
    public record LoaderVersionLine(String loader, String versionLine) {
        public LoaderVersionLine {
            loader = requireText(loader, "loaderVersionLines.loader");
            versionLine = requireText(versionLine, "loaderVersionLines.versionLine");
        }
    }

    /** 一种制品格式：认哪份描述符、它的 API 类型在哪些包前缀下（包前缀用内部名写法，带斜杠）。 */
    public record ArtifactFormat(String name, Set<String> descriptorEntries, Set<String> apiPackages) {
        public ArtifactFormat {
            name = requireText(name, "formats.name");
            descriptorEntries = sortedSet(descriptorEntries, "formats." + name + ".descriptorEntries");
            apiPackages = sortedSet(apiPackages, "formats." + name + ".apiPackages");
            if (descriptorEntries.isEmpty()) {
                throw new IllegalArgumentException(
                        "formats." + name + ": 一件制品格式没有描述符条目名，等于这一格的判据永远查不到东西");
            }
        }
    }

    private static final Comparator<LoaderVersionLine> LINE_ORDER =
            Comparator.comparing(LoaderVersionLine::loader).thenComparing(LoaderVersionLine::versionLine);

    public MappingProfile {
        id = requireText(id, "id");
        minecraftVersion = requireText(minecraftVersion, "minecraftVersion");
        artifactNamespace = requireText(artifactNamespace, "artifactNamespace");
        runtimeNamespace = requireText(runtimeNamespace, "runtimeNamespace");
        Objects.requireNonNull(runtimeRemap, "runtimeRemap");
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(identityAliases, "identityAliases");
        Objects.requireNonNull(loaderVersionLines, "loaderVersionLines");
        Objects.requireNonNull(formats, "formats");
        Map<String, MappingSource> orderedSources = new TreeMap<>();
        for (Map.Entry<String, MappingSource> entry : sources.entrySet()) {
            String direction = requireText(entry.getKey(), "sources 的键");
            if (!direction.contains("->")) {
                throw new IllegalArgumentException(
                        "sources 的键必须是「从哪侧->到哪侧」（例：official->intermediary），读到的是「"
                                + direction + "」");
            }
            orderedSources.put(direction, Objects.requireNonNull(entry.getValue(), "sources." + direction));
        }
        sources = Collections.unmodifiableMap(orderedSources);
        identityAliases = sortedSet(identityAliases, "identityAliases");
        List<LoaderVersionLine> orderedLines = new ArrayList<>(loaderVersionLines);
        orderedLines.sort(LINE_ORDER);
        loaderVersionLines = List.copyOf(orderedLines);
        Map<String, ArtifactFormat> orderedFormats = new TreeMap<>();
        for (Map.Entry<String, ArtifactFormat> entry : formats.entrySet()) {
            String key = requireText(entry.getKey(), "formats 的键");
            ArtifactFormat format = Objects.requireNonNull(entry.getValue(), "formats." + key);
            if (!key.equals(format.name())) {
                throw new IllegalArgumentException(
                        "formats 的键「" + key + "」与条目自报的名字「" + format.name() + "」不一致");
            }
            orderedFormats.put(key, format);
        }
        formats = Collections.unmodifiableMap(orderedFormats);
        if (runtimeRemap == RuntimeRemap.REQUIRED) {
            requireFilledForRealProfile(artifactNamespace, runtimeNamespace, sources, loaderVersionLines, formats);
        } else {
            requireConsistentForDisabled(artifactNamespace, runtimeNamespace, sources);
        }
    }

    private static void requireFilledForRealProfile(
            String artifactNamespace,
            String runtimeNamespace,
            Map<String, MappingSource> sources,
            List<LoaderVersionLine> loaderVersionLines,
            Map<String, ArtifactFormat> formats) {
        if (artifactNamespace.equals(runtimeNamespace)) {
            throw new IllegalArgumentException(
                    "runtimeRemap=required 但两侧命名空间同名（" + artifactNamespace + "）：没有可换的，声明错了");
        }
        if (sources.isEmpty()) {
            throw new IllegalArgumentException(
                    "runtimeRemap=required 却没有任何映射表来源：要求重映射就必须说出用哪张表");
        }
        if (loaderVersionLines.isEmpty()) {
            throw new IllegalArgumentException(
                    "runtimeRemap=required 却没有加载器版本线：制品声明的版本区间会落不到这个档案上");
        }
        if (formats.isEmpty()) {
            throw new IllegalArgumentException(
                    "runtimeRemap=required 却没有任何制品格式：转换层只能按版本写 if 决定读哪份描述符");
        }
    }

    private static void requireConsistentForDisabled(
            String artifactNamespace, String runtimeNamespace, Map<String, MappingSource> sources) {
        if (!artifactNamespace.equals(runtimeNamespace)) {
            throw new IllegalArgumentException(
                    "runtimeRemap=disabled 却把制品侧写成 " + artifactNamespace + "、我们侧写成 " + runtimeNamespace
                            + "：关掉重映射就必须两侧同名");
        }
        if (!sources.isEmpty()) {
            throw new IllegalArgumentException(
                    "runtimeRemap=disabled 却带了 " + sources.size() + " 张映射表：占位档案不许夹带没人会用的数据");
        }
    }

    /** 1.20.1 的真实档案：制品侧 mojmap、我们侧 intermediary、两张方向明确的表。 */
    public static MappingProfile minecraft1201() {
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
                new ArtifactFormat("fabric", Set.of("fabric.mod.json"), Set.of("net/fabricmc/")));
        formats.put(
                "forge",
                new ArtifactFormat("forge", Set.of("META-INF/mods.toml"), Set.of("net/minecraftforge/")));
        formats.put(
                "neoforge",
                new ArtifactFormat(
                        "neoforge",
                        Set.of("META-INF/neoforge.mods.toml"),
                        Set.of("net/neoforged/", "net/minecraftforge/")));
        return new MappingProfile(
                "1.20.1",
                "1.20.1",
                HostMemberProjection.MOJMAP,
                HostMemberProjection.INTERMEDIARY,
                RuntimeRemap.REQUIRED,
                sources,
                Set.of("mojmap"),
                List.of(
                        new LoaderVersionLine("forge", "47"),
                        new LoaderVersionLine("neoforge", "47"),
                        new LoaderVersionLine("fabricloader", "0.15")),
                formats);
    }

    /**
     * 去混淆期的占位档案：制品名就是运行期名，重映射整条关掉。
     *
     * <p>版本线与制品格式留空是**已知未填**，不是「这个版本没有这些形态」——{@link #emptySlots()} 会点名它们。
     */
    public static MappingProfile deobfuscatedPlaceholder(String id, String minecraftVersion) {
        return new MappingProfile(
                id,
                minecraftVersion,
                HostMemberProjection.MOJMAP,
                HostMemberProjection.MOJMAP,
                RuntimeRemap.DISABLED,
                Map.of(),
                Set.of("mojmap"),
                List.of(),
                Map.of());
    }

    /** 本档案里空着的槽位，按名字排序；占位档案用它自证「还缺什么」，真实档案恒为空。 */
    public List<String> emptySlots() {
        Set<String> empty = new TreeSet<>();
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

    /** 本档案声明的加载器版本线，按加载器取。 */
    public Optional<String> versionLine(String loader) {
        for (LoaderVersionLine line : loaderVersionLines) {
            if (line.loader().equals(loader)) {
                return Optional.of(line.versionLine());
            }
        }
        return Optional.empty();
    }

    /** 本档案里这个版本线上的加载器，排序后的名字。 */
    public List<String> loaders() {
        Set<String> names = new TreeSet<>();
        for (LoaderVersionLine line : loaderVersionLines) {
            names.add(line.loader());
        }
        return List.copyOf(names);
    }

    /**
     * 建投影之前的闸：{@code DISABLED} 的档案不允许建投影。
     *
     * <p>退化成恒等看起来「能用」，实际把「没换」当成「换完了」——所以这里抛，不给静默分支。
     *
     * @throws IllegalArgumentException 档案声明 {@code disabled}
     */
    public void assertProjectionAllowed() {
        if (runtimeRemap == RuntimeRemap.DISABLED) {
            throw new IllegalArgumentException(
                    "档案 " + id + " 声明 runtimeRemap=disabled（制品侧与运行期同为 " + runtimeNamespace
                            + "），却要建投影：这个版本不需要重映射，建出来的恒等投影会把「没换」当成「换完了」");
        }
    }

    private static final Set<String> ROOT_KEYS = Set.of(
            "profile",
            "minecraftVersion",
            "artifactNamespace",
            "runtimeNamespace",
            "runtimeRemap",
            "sources",
            "identityAliases",
            "loaderVersionLines",
            "formats");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 读一份档案 JSON。
     *
     * <p>未知键一律中止并点名：档案是判据的输入，多出来一个键意味着写档案的人以为它会生效，
     * 静默忽略等于让那条意图消失。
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
        Map<String, MappingSource> sources = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : required(root, "sources", where).properties()) {
            sources.put(
                    entry.getKey(),
                    new MappingSource(
                            text(entry.getValue(), "kind", where), text(entry.getValue(), "path", where)));
        }
        List<LoaderVersionLine> lines = new ArrayList<>();
        for (JsonNode line : values(required(root, "loaderVersionLines", where).values())) {
            lines.add(new LoaderVersionLine(text(line, "loader", where), text(line, "versionLine", where)));
        }
        Map<String, ArtifactFormat> formats = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : required(root, "formats", where).properties()) {
            JsonNode format = entry.getValue();
            formats.put(
                    entry.getKey(),
                    new ArtifactFormat(
                            entry.getKey(),
                            stringSet(required(format, "descriptorEntries", where), where),
                            stringSet(required(format, "apiPackages", where), where)));
        }
        Set<String> aliases = stringSet(required(root, "identityAliases", where), where);
        return new MappingProfile(
                text(root, "profile", where),
                text(root, "minecraftVersion", where),
                text(root, "artifactNamespace", where),
                text(root, "runtimeNamespace", where),
                RuntimeRemap.parse(text(root, "runtimeRemap", where), where),
                sources,
                aliases,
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

    private static Set<String> stringSet(JsonNode node, String where) {
        if (!node.isArray()) {
            throw new IllegalArgumentException(where + ": 期望字符串数组，读到的是 " + node.getNodeType());
        }
        Set<String> collected = new LinkedHashSet<>();
        for (JsonNode element : values(node.values())) {
            if (!element.isTextual()) {
                throw new IllegalArgumentException(
                        where + ": 数组元素必须是字符串，读到的是 " + element.getNodeType());
            }
            collected.add(element.asText());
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
}
