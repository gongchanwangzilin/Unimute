package dev.unimute.host.shims;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
 * <p><b>查找顺序</b>（第一处命中即用）：
 * <ol>
 *   <li><b>类路径上的</b> {@code contracts/version-identity.json}——发布形态就是这一档；</li>
 *   <li>系统属性 {@code unimute.versionIdentity} 指定的路径（启动器可显式指定）；</li>
 *   <li>{@code -Dunimute.repoRoot} 指向的目录，以及当前工作目录下的 {@code contracts/version-identity.json}
 *       （开发形态：在仓库树里直接跑）；</li>
 * </ol>
 *
 * <p><b>为什么类路径必须先问</b>：反过来的顺序在开发机上永远绿、在玩家机上永远红——今天的真实形态。
 * 我们十几发启动都带着 {@code -Dunimute.repoRoot}，于是「身份表读得到」只在我们的机器上成立。
 * 一份随产物发布的表被仓库路径盖住，等于发布形态从来没有被验过。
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

    private static JsonNode readContract() {
        List<String> searched = new ArrayList<>();
        // 第一档：类路径。发布形态只有这一档；开发机上它读到的是 processResources 复制进去的那份，
        // 与仓库里的冻结文件同源，所以「先问类路径」不会让开发机验到一份陌生的表。
        searched.add("classpath:" + CONTRACT);
        try (InputStream stream = LoaderIdentity.class.getClassLoader().getResourceAsStream(CONTRACT)) {
            if (stream != null) {
                source = "classpath:" + CONTRACT;
                return parse(stream.readAllBytes());
            }
        } catch (IOException unreadable) {
            throw new IllegalStateException("VERSION_IDENTITY_UNREADABLE: 类路径上的 " + CONTRACT
                    + " 读不出来（" + unreadable + "）", unreadable);
        }
        String explicit = System.getProperty(PROPERTY);
        if (explicit != null && !explicit.isBlank()) {
            searched.add(PROPERTY + "=" + explicit);
            Path path = Path.of(explicit);
            if (Files.isRegularFile(path)) {
                source = path.toString();
                return parse(path);
            }
        }
        // 剩下的都是开发形态：运行期的工作目录是沙箱（--gameDir），与仓库没有关系，
        // 所以这两档只在「在仓库树里直接跑」时有意义。发布形态走的是上面的类路径第一档。
        String repoRoot = System.getProperty("unimute.repoRoot", "");
        if (!repoRoot.isBlank()) {
            Path fromRepo = Path.of(repoRoot).resolve(CONTRACT);
            searched.add("unimute.repoRoot=" + repoRoot + " → " + fromRepo);
            if (Files.isRegularFile(fromRepo)) {
                source = fromRepo.toAbsolutePath().normalize().toString();
                return parse(fromRepo);
            }
        }
        Path relative = Path.of(CONTRACT);
        searched.add(relative.toAbsolutePath().toString());
        if (Files.isRegularFile(relative)) {
            source = relative.toAbsolutePath().toString();
            return parse(relative);
        }
        throw new IllegalStateException("VERSION_IDENTITY_ABSENT: 找不到版本声明表 " + CONTRACT
                + "；找过 " + searched + "。不返回默认版本号——编出来的版本会让模组按错误版本分支");
    }

    private static JsonNode parse(Path path) {
        try {
            return parse(Files.readAllBytes(path));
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
