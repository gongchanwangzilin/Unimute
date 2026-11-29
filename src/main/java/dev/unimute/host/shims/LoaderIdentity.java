package dev.unimute.host.shims;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 「我们答自己是什么版本」的唯一来源：{@code contracts/version-identity.json}（契约，主维护，本类只读）。
 *
 * <p><b>为什么不许在这里写常量</b>：唯一主导原则里「加载器身份查询由我们作答」——版本也是身份的一部分，
 * 而且它有后果（答低了正常模组被误杀，答高了没实现的 API 被放行、然后在运行期崩）。
 * 这个数字只能有一处：契约表。{@code convert/TargetVersion.TARGET_MINECRAFT} 与
 * {@code LoaderMain.GAME_VERSION} 这类字面量都是第二份来源，会与契约漂移。
 *
 * <p><b>读不到就抛，不猜</b>：找不到契约文件、JSON 解析不了、表里没有这个身份，一律抛
 * {@link IllegalStateException} 并点名找过哪些位置。返回一个「大概是 1.20.1」的默认值等于编造版本号——
 * 那会让模组按错误版本分支，而日志里什么都没有。
 *
 * <p><b>查找顺序</b>（第一处命中即用）：**classpath 在最前，仓库路径在后**。
 * <ol>
 *   <li>系统属性 {@code unimute.versionIdentity} 指定的路径（启动器可显式指定）；</li>
 *   <li>类路径上的 {@code contracts/version-identity.json}——**玩家机器上唯一的来源**，跟着入口 jar 走；</li>
 *   <li>{@code -Dunimute.repoRoot} 下的 {@code contracts/version-identity.json}（开发机形态）；</li>
 *   <li>当前工作目录下的同名文件。</li>
 * </ol>
 *
 * <p><b>为什么 classpath 必须排在仓库前面</b>：反过来写（先仓库、后 classpath）在开发机上**永远绿**、
 * 在玩家机上**永远红**——开发机的命令行一直带着 {@code -Dunimute.repoRoot}，于是「玩家机器上没有那个目录」
 * 这件事在开发形态下根本不会显形，而它显形的方式是启动即 {@code VERSION_IDENTITY_ABSENT}。
 * 实际发生过一次：入口 jar 从来没打 {@code build/resources}，契约文件不在 jar 里，全部启动测试却都过了。
 *
 * <p>读到的位置一律记进 {@link #source()}，日志里写成 {@code source=classpath:…} 或 {@code source=repo:<路径>}
 * ——不分来源的话，下一次没人能判断「这一发用的是哪一份契约」。
 */
public final class LoaderIdentity {

    /** 契约文件路径；同时是错误信息里的定位点。 */
    public static final String CONTRACT = "contracts/version-identity.json";

    /** 启动器可用来显式指定契约位置的系统属性。 */
    public static final String PROPERTY = "unimute.versionIdentity";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** id → 版本（插入序）；{@code null} 表示还没读。 */
    private static volatile Map<String, String> versions;

    /** id → 版本线（如 forge 的 {@code 47.x}）；缺这一栏的身份不在表里。 */
    private static volatile Map<String, String> lines;

    /** 这一次是从哪个位置读到的：错误信息与台账都要能说清「答的是哪一份」。 */
    private static volatile String source;

    private LoaderIdentity() {}

    /** 目标 Minecraft 版本（模组问「你们跑的是哪版」时我们答这个）。 */
    public static String minecraft() {
        return versionOf("minecraft");
    }

    /**
     * 某个身份的版本。
     *
     * @throws IllegalStateException 契约读不到，或表里没有这个 id
     */
    public static String versionOf(String id) {
        Map<String, String> table = table();
        String version = table.get(id);
        if (version == null) {
            throw new IllegalStateException("VERSION_IDENTITY_ABSENT: 契约 " + CONTRACT + "（读自 " + source
                    + "）里没有身份 " + id + "；已有身份 " + new java.util.TreeSet<>(table.keySet())
                    + "。不猜一个版本号——猜出来的数字会让模组按错误版本分支");
        }
        return version;
    }

    /** 版本线（如 {@code 47.x}）；没有这一栏时抛，理由同 {@link #versionOf(String)}。 */
    public static String lineOf(String id) {
        table();
        String line = lines.get(id);
        if (line == null) {
            throw new IllegalStateException("VERSION_LINE_ABSENT: 契约 " + CONTRACT + " 里身份 " + id
                    + " 没有 versionLine 一栏；区间求值需要具体版本，这一栏不能靠猜");
        }
        return line;
    }

    /** 表里全部身份（排序后）；报告与台账用。 */
    public static List<String> identities() {
        return List.copyOf(new java.util.TreeSet<>(table().keySet()));
    }

    /** 这次读的是哪一份契约（路径或类路径条目）。 */
    public static String source() {
        table();
        return source;
    }

    /** 丢掉缓存，下一次重新读（测试与「换了契约文件」的场合）。 */
    public static void reload() {
        versions = null;
        lines = null;
        source = null;
    }

    private static Map<String, String> table() {
        Map<String, String> current = versions;
        if (current != null) {
            return current;
        }
        synchronized (LoaderIdentity.class) {
            if (versions != null) {
                return versions;
            }
            JsonNode root = readContract();
            JsonNode identities = root.path("identities");
            if (!identities.isArray() || identities.isEmpty()) {
                throw new IllegalStateException("VERSION_IDENTITY_EMPTY: 契约 " + CONTRACT + "（读自 " + source
                        + "）里 identities 是空的或不是数组——空表会让每个版本查询都变成「查不到」，"
                        + "而「查不到」与「没有这个身份」必须分得开");
            }
            Map<String, String> parsedVersions = new LinkedHashMap<>();
            Map<String, String> parsedLines = new LinkedHashMap<>();
            for (JsonNode identity : identities) {
                String id = identity.path("id").asText("");
                String version = identity.path("version").asText("");
                if (id.isEmpty() || version.isEmpty()) {
                    throw new IllegalStateException("VERSION_IDENTITY_MALFORMED: 契约 " + CONTRACT
                            + " 里有一条身份缺 id 或 version（原文 " + identity + "）");
                }
                parsedVersions.put(id, version);
                String line = identity.path("versionLine").asText("");
                if (!line.isEmpty()) {
                    parsedLines.put(id, line);
                }
            }
            lines = Map.copyOf(parsedLines);
            versions = Map.copyOf(parsedVersions);
            return versions;
        }
    }

    /**
     * 这一次契约会从哪儿读（**纯查找，不解析、不抛**）。
     *
     * <p>存在的理由只有一个：启动日志要能写 {@code loader-identity source=classpath:…}。
     * 这个信息不能用 {@link #source()} 拿——那个会解析并在缺席时抛，
     * 为了打一行日志而把「读不到契约」变成「启动失败」是本末倒置。
     *
     * @return {@code classpath:contracts/version-identity.json}、{@code repo:<路径>}、{@code <工作目录路径>}
     *         或 {@code absent}
     */
    public static String where() {
        return locate().map(Located::label).orElse("absent");
    }

    /** 找到的一处契约：日志里写的标签 + 取字节的方式（不在查找阶段就读，避免查找带副作用）。 */
    private record Located(String label, java.util.function.Supplier<byte[]> bytes) {}

    /** 按 {@link #where()} 的顺序找第一处存在的契约；一处都没有时给空（抛的时机由调用方决定）。 */
    private static java.util.Optional<Located> locate() {
        String explicit = System.getProperty(PROPERTY);
        if (explicit != null && !explicit.isBlank()) {
            Path path = Path.of(explicit);
            if (Files.isRegularFile(path)) {
                return java.util.Optional.of(new Located(path.toString(), () -> readBytes(path)));
            }
        }
        // 运行期的工作目录是沙箱（--gameDir），与仓库没有关系；而这张契约表跟着仓库/入口 jar 走。
        // **类路径排在最前**：玩家机器上只有这一份（契约随入口 jar 发出去），而 -Dunimute.repoRoot 只有
        // 开发机才有——把它排在前面，等于让「玩家机上读不到」这件事在开发形态下永远不显形。
        ClassLoader loader = LoaderIdentity.class.getClassLoader();
        try (InputStream stream = loader.getResourceAsStream(CONTRACT)) {
            if (stream != null) {
                byte[] bytes = stream.readAllBytes();
                return java.util.Optional.of(new Located("classpath:" + CONTRACT, () -> bytes));
            }
        } catch (IOException unreadable) {
            throw new IllegalStateException("VERSION_IDENTITY_UNREADABLE: 类路径上的 " + CONTRACT
                    + " 读不出来（" + unreadable + "）", unreadable);
        }
        String repoRoot = System.getProperty("unimute.repoRoot", "");
        if (!repoRoot.isBlank()) {
            Path fromRepo = Path.of(repoRoot).resolve(CONTRACT);
            if (Files.isRegularFile(fromRepo)) {
                return java.util.Optional.of(
                        new Located("repo:" + fromRepo.toAbsolutePath().normalize(), () -> readBytes(fromRepo)));
            }
        }
        Path relative = Path.of(CONTRACT);
        if (Files.isRegularFile(relative)) {
            return java.util.Optional.of(
                    new Located(relative.toAbsolutePath().toString(), () -> readBytes(relative)));
        }
        return java.util.Optional.empty();
    }

    private static JsonNode readContract() {
        Located found = locate().orElseThrow(() -> new IllegalStateException(
                "VERSION_IDENTITY_ABSENT: 找不到版本声明表 " + CONTRACT + "；找过 classpath:" + CONTRACT
                        + "、" + PROPERTY + "、" + "unimute.repoRoot/…、" + Path.of(CONTRACT).toAbsolutePath()
                        + "。不返回默认版本号——编出来的版本会让模组按错误版本分支"));
        source = found.label();
        return parse(found.bytes().get());
    }

    private static byte[] readBytes(Path path) {
        try {
            return Files.readAllBytes(path);
        } catch (IOException unreadable) {
            throw new IllegalStateException(
                    "VERSION_IDENTITY_UNREADABLE: " + path + " 读不出来（" + unreadable + "）", unreadable);
        }
    }

    private static JsonNode parse(byte[] bytes) {
        try {
            return MAPPER.readTree(bytes);
        } catch (IOException malformed) {
            throw new IllegalStateException("VERSION_IDENTITY_MALFORMED: 契约 " + CONTRACT + "（读自 " + source
                    + "）不是合法 JSON（" + malformed.getMessage() + "）", malformed);
        }
    }
}
