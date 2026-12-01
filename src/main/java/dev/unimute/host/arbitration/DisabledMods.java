package dev.unimute.host.arbitration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 把被禁用的制品<b>移出</b> mods 目录，并留一份可一键恢复的清单。
 *
 * <h2>四条红线（用户 2026-11-30）</h2>
 *
 * <ol>
 *   <li><b>不许删文件</b>：只做 {@code move}，目标目录 {@code mods/unimute-disabled/<时间戳>/}；</li>
 *   <li><b>不许碰 {@code D:/Minecraft/profiles/**}</b>：那是用户的存档与 79 个真实模组的家。
 *       移动的目标必须是本沙盒的 mods 根，越界一律拒并给码；</li>
 *   <li><b>嵌套件移不动</b>：{@code outer.jar!/inner.jar} 是 JiJ 里的一个条目，不是文件。
 *       这种只在<b>本次启动</b>禁用，并在摘要里明说「文件没动」，否则玩家会以为文件移走了；</li>
 *   <li><b>移动前核对 sha256</b>：检测到的是那一份字节，移走的必须是同一份字节；不符就跳过并说清，
 *       不许把同名但内容不同的文件搬走。</li>
 * </ol>
 *
 * <p>清单 {@code manifest.json} 的每条都带原路径、目标路径、sha256、原因、时间与处置，
 * 恢复时按下标逐条搬回——「一键恢复」的判据是搬回后文件存在且 sha256 与清单一致。
 */
public final class DisabledMods {

    /** 被禁用制品的去处：{@code mods/unimute-disabled/}。 */
    public static final String DISABLED_DIR = "unimute-disabled";

    /** 清单文件名。恢复入口只认这个名字。 */
    public static final String MANIFEST = "manifest.json";

    /** 文件层的拒绝码：越界。 */
    public static final String CODE_PATH_OUTSIDE_MODS = "DISABLE_PATH_OUTSIDE_MODS";
    /** 文件层的拒绝码：落在用户的真实游戏目录里。 */
    public static final String CODE_FORBIDDEN_ROOT = "DISABLE_FORBIDDEN_ROOT";
    /** 嵌套件的处置码。 */
    public static final String CODE_NESTED_LOAD_TIME_ONLY = "DISABLE_NESTED_LOAD_TIME_ONLY";
    /** 文件不在（被玩家手动删了/改名了）。 */
    public static final String CODE_FILE_ABSENT = "DISABLE_FILE_ABSENT";
    /** 字节变了。 */
    public static final String CODE_SHA_MISMATCH = "DISABLE_SHA_MISMATCH";

    /** 一件要移出的制品。{@code artifact} 是文件名（或 JiJ 复合名）。 */
    public record Request(String artifact, String sha256, String reason) {
        public Request {
            if (artifact == null || artifact.isBlank()) {
                throw new IllegalArgumentException("request.artifact 不得为空");
            }
            if (sha256 == null || sha256.isBlank()) {
                throw new IllegalArgumentException("request.sha256 不得为空：移动前要核对字节");
            }
            if (reason == null || reason.isBlank()) {
                throw new IllegalArgumentException("request.reason 不得为空：清单里要写清为什么移它");
            }
        }
    }

    /**
     * 清单里的一条。
     *
     * @param disposition {@code MOVED} / {@code SKIPPED:<码>}
     */
    public record Entry(
            String artifact, String originalPath, String movedPath, String sha256, String reason, String disposition) {
        public Entry {
            movedPath = movedPath == null ? "" : movedPath;
        }

        public boolean moved() {
            return "MOVED".equals(disposition);
        }
    }

    /**
     * 一次移动的结果。
     *
     * @param directory 目标目录；一件都没动时为 {@code Optional.empty()}（不建空目录给玩家看）
     * @param manifest  清单路径；一件都没动时为空
     */
    public record Outcome(
            Optional<Path> directory, List<Entry> entries, List<Entry> skipped, Optional<Path> manifest) {
        public Outcome {
            entries = List.copyOf(entries);
            skipped = List.copyOf(skipped);
        }

        public int movedCount() {
            return entries.size();
        }

        /** 摘要里的一行：{@code disabled=N skipped=M reasons:…}。0 条跳过时也要自己说 0。 */
        public String summaryLine() {
            String reasons = skipped.isEmpty()
                    ? "none"
                    : String.join(",", skipped.stream().map(Entry::disposition).distinct().sorted().toList());
            return "disabled=" + movedCount() + " skipped=" + skipped.size() + " reasons:" + reasons
                    + (directory.isPresent() ? " dir=" + directory.get().getFileName() : " dir=-")
                    + " " + forbiddenRootsAttestation();
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private DisabledMods() {}

    /**
     * 把制品移出 mods 根。
     *
     * @param modsRoot  本次启动的 mods 目录（沙盒里的那个）
     * @param requests  要移出的制品
     * @param now       时间戳来源，注入是为了测试可重放
     */
    public static Outcome disable(Path modsRoot, List<Request> requests, Instant now) {
        Path root = modsRoot.toAbsolutePath().normalize();
        List<Entry> moved = new ArrayList<>();
        List<Entry> skipped = new ArrayList<>();
        Path directory = root.resolve(DISABLED_DIR).resolve(stamp(now));
        for (Request request : new ArrayList<>(requests)) {
            movedOrSkipped(root, directory, request, moved, skipped);
        }
        if (moved.isEmpty()) {
            return new Outcome(Optional.empty(), List.of(), skipped, Optional.empty());
        }
        Path manifest = directory.resolve(MANIFEST);
        writeManifest(manifest, directory, moved, now);
        return new Outcome(Optional.of(directory), moved, skipped, Optional.of(manifest));
    }

    private static void movedOrSkipped(
            Path root, Path directory, Request request, List<Entry> moved, List<Entry> skipped) {
        if (request.artifact().contains("!/")) {
            skipped.add(new Entry(
                    request.artifact(), "", "", request.sha256(), request.reason(), CODE_NESTED_LOAD_TIME_ONLY));
            return;
        }
        Path source = root.resolve(request.artifact()).normalize();
        if (!source.startsWith(root)) {
            skipped.add(new Entry(
                    request.artifact(), source.toString(), "", request.sha256(), request.reason(),
                    CODE_PATH_OUTSIDE_MODS));
            return;
        }
        if (forbiddenRoots().stream().anyMatch(source::startsWith)) {
            skipped.add(new Entry(
                    request.artifact(), source.toString(), "", request.sha256(), request.reason(), CODE_FORBIDDEN_ROOT));
            return;
        }
        if (!Files.isRegularFile(source)) {
            skipped.add(new Entry(
                    request.artifact(), source.toString(), "", request.sha256(), request.reason(), CODE_FILE_ABSENT));
            return;
        }
        String actual = sha256Of(source);
        if (!actual.equalsIgnoreCase(request.sha256())) {
            skipped.add(new Entry(
                    request.artifact(), source.toString(), "", actual, request.reason(), CODE_SHA_MISMATCH));
            return;
        }
        Path target = uniqueTarget(directory, source.getFileName().toString());
        try {
            Files.createDirectories(directory);
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException failed) {
            throw new IllegalStateException(
                    "移动 " + source + " → " + target + " 失败：" + failed.getMessage()
                            + "（选择已保存，但文件没动；下次启动会再问一次而不是假装成功）",
                    failed);
        }
        moved.add(new Entry(
                request.artifact(), source.toString(), target.toString(), actual, request.reason(), "MOVED"));
    }

    /** 同名文件已在目标目录时的兜底：加序号，绝不覆盖（覆盖就是删除的另一种写法）。 */
    private static Path uniqueTarget(Path directory, String fileName) {
        Path candidate = directory.resolve(fileName);
        int counter = 1;
        while (Files.exists(candidate)) {
            candidate = directory.resolve(counter + "-" + fileName);
            counter++;
        }
        return candidate;
    }

    private static void writeManifest(Path manifest, Path directory, List<Entry> entries, Instant now) {
        ObjectNode root = JSON.createObjectNode();
        root.put("version", 1);
        root.put("createdAt", now.toString());
        root.put("directory", directory.toString());
        root.put("restore", "move every MOVED entry back to originalPath");
        ArrayNode array = root.putArray("entries");
        for (Entry entry : entries) {
            ObjectNode node = array.addObject();
            node.put("artifact", entry.artifact());
            node.put("originalPath", entry.originalPath());
            node.put("movedPath", entry.movedPath());
            node.put("sha256", entry.sha256());
            node.put("reason", entry.reason());
            node.put("disposition", entry.disposition());
        }
        try {
            Files.writeString(
                    manifest,
                    JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root),
                    StandardCharsets.UTF_8);
        } catch (IOException failed) {
            throw new IllegalStateException(
                    "清单写不出来（" + manifest + "）：" + failed.getMessage()
                            + "——文件已经移走了，但恢复清单没有，必须让玩家知道",
                    failed);
        }
    }

    /**
     * 一键恢复：按清单把 MOVED 的条目搬回原路径。
     *
     * <p><b>跳过必须带理由</b>：这条路径此前是「条件不满足就 {@code continue}」——玩家点了恢复、
     * 文件没回来、日志里一个字都没有，那正是「静默少做」。现在每条跳过都打一行 {@code restore-skip}，
     * 并区分两种成因：搬走的文件不在了（玩家手动动过），或原路径已被占（我们不覆盖后来放进去的文件）。
     *
     * @return 实际搬回的条数
     */
    public static int restore(Path manifest) throws IOException {
        JsonNode root = JSON.readTree(Files.readString(manifest, StandardCharsets.UTF_8));
        int restored = 0;
        int skipped = 0;
        for (JsonNode entry : root.path("entries")) {
            if (!"MOVED".equals(entry.path("disposition").asText(""))) {
                continue;
            }
            Path original = Path.of(entry.path("originalPath").asText(""));
            Path moved = Path.of(entry.path("movedPath").asText(""));
            if (!Files.isRegularFile(moved)) {
                skipped++;
                System.out.println("restore-skip " + moved.getFileName() + " reason=moved-absent"
                        + " detail=清单里写着已搬走，但那一步的文件不在了（玩家手动动过？），没有可搬回的东西");
                continue;
            }
            if (Files.exists(original)) {
                skipped++;
                System.out.println("restore-skip " + moved.getFileName() + " reason=target-occupied"
                        + " detail=原路径 " + original + " 已经被占（不覆盖玩家后来放进去的文件），这条留在原处");
                continue;
            }
            Files.createDirectories(original.getParent());
            Files.move(moved, original, StandardCopyOption.ATOMIC_MOVE);
            restored++;
        }
        System.out.println("restore restored=" + restored + " skipped=" + skipped
                + " reasons:" + (skipped == 0 ? "none" : "moved-absent|target-occupied"));
        return restored;
    }

    /** 时间戳目录名：本地时间 {@code yyyyMMdd-HHmmss}，玩家看得懂「哪天移的」。 */
    public static String stamp(Instant now) {
        return DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
                .withZone(ZoneOffset.UTC)
                .format(now);
    }

    /** 系统属性名：不许可写的根目录列表。沙盒测试靠它把护栏换成临时目录，判据才有真对照。 */
    public static final String FORBIDDEN_ROOTS_PROPERTY = "unimute.forbiddenRoots";

    /**
     * 不许可写的根目录。
     *
     * <p>列表按**平台**路径分隔符（{@link java.io.File#pathSeparator}）分隔，同时接受 {@code ;}——
     * 文档与旧配置里都写过它。写死一个分隔符的后果是平台相关的：Linux 上 {@code ;} 分隔的配置会被当成
     * 一条含分号的路径，于是**一个根都匹配不上，而配置看起来完全正常**。
     *
     * <p>每一项都经 {@link Path#of} 解析再 {@code toAbsolutePath().normalize()}，因为比较发生在
     * {@code Path#startsWith} 上：字符串前缀比较会让 {@code D:/Minecraft/profiles} 与
     * {@code d:\minecraft\profiles\…} 对不上。
     *
     * <p>没有配置时按平台给**各自的标准位置**（见 {@link #defaultForbiddenRoots()}）：Windows 上是威胁模型
     * 点名的那一个，其余平台是官方启动器的默认目录。两条否定都写在这儿，因为它们各错过一次：
     * ① 把 {@code D:/Minecraft/profiles} 当所有平台的默认值——在 Linux 上它保护的是一个不存在的目录，
     * 而配置看起来完全正常；② 反过来让「非 Windows 没有默认护栏」——那等于给这条保护加了个平台门槛，
     * 而 Java 版在 Linux/macOS 上一样跑。摘要行同时印 {@code mode} 与具体路径，读者能自己核对是哪一种。
     */
    public static List<Path> forbiddenRoots() {
        return Optional.ofNullable(System.getProperty(FORBIDDEN_ROOTS_PROPERTY))
                .map(DisabledMods::splitRoots)
                .orElseGet(DisabledMods::defaultForbiddenRoots);
    }

    /** 把配置串拆成根目录：按平台的路径分隔符，另外也接受 {@code ;}（文档与旧配置写过它）。 */
    private static List<Path> splitRoots(String configured) {
        List<Path> roots = new ArrayList<>();
        String separators = java.util.regex.Pattern.quote(java.io.File.pathSeparator) + "|;";
        for (String part : configured.split(separators)) {
            if (!part.isBlank()) {
                roots.add(Path.of(part).toAbsolutePath().normalize());
            }
        }
        return List.copyOf(roots);
    }

    /**
     * 默认护栏根：按平台给各自的标准位置——三个平台都有，因为 Java 版三个平台都跑。
     *
     * <p>Windows {@code D:\Minecraft\profiles}（威胁模型点名的那一个）、macOS
     * {@code ~/Library/Application Support/minecraft}（官方启动器的实际位置）、其余 {@code ~/.minecraft}。
     * macOS 那一格不是细节：把 {@code ~/.minecraft} 当 macOS 的默认值，护栏会保护一个官方启动器根本不用的目录，
     * 而摘要行照样自称已生效——这正是「看起来配好了、实际一格没保护」的形态。
     *
     * <p>列出来不检查目录当前在不在：摘要行同时印 {@code mode} 与具体路径，读者能自己核对；
     * 静默把不存在的目录当成「已配置」是问题，静默把整条护栏关掉同样是问题。
     */
    private static List<Path> defaultForbiddenRoots() {
        String home = System.getProperty("user.home");
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        Path root;
        if (java.io.File.separatorChar == '\\') {
            root = Path.of("D:", "Minecraft", "profiles");
        } else if (os.startsWith("mac")) {
            root = Path.of(home, "Library", "Application Support", "minecraft");
        } else {
            root = Path.of(home, ".minecraft");
        }
        return List.of(root.toAbsolutePath().normalize());
    }

    /**
     * 护栏的自证：用的是哪种模式、几条、具体哪几个根。
     *
     * <p>{@code mode=configured} 与 {@code mode=default} 是两件事：前者是有人显式配了（可能配成空表），
     * 后者是我们按平台取的默认位置。摘要里两种都要能认出来，因为「配了但配错」和「用的默认值」要做的
     * 下一件事不一样。
     */
    public static String forbiddenRootsAttestation() {
        List<Path> roots = forbiddenRoots();
        boolean configured = Optional.ofNullable(System.getProperty(FORBIDDEN_ROOTS_PROPERTY)).isPresent();
        return "forbidden-roots mode=" + (configured ? "configured" : "default")
                + " count=" + roots.size() + " roots=" + roots;
    }

    /** 文件的 sha256（小写十六进制），与 UMIR 里那一栏同一种写法。 */
    public static String sha256Of(Path file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(Files.readAllBytes(file));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                hex.append(Character.forDigit((value >> 4) & 0xF, 16)).append(Character.forDigit(value & 0xF, 16));
            }
            return hex.toString();
        } catch (IOException unreadable) {
            throw new IllegalStateException("读不出字节就算不出 sha256：" + file + "（" + unreadable.getMessage() + "）", unreadable);
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("运行 JDK 里没有 SHA-256：环境坏了，不是制品的问题", absent);
        }
    }

    /** 目标目录里的清单路径，供界面的「恢复」按钮直接打开。 */
    public static Optional<Path> latestManifest(Path modsRoot) {
        Path base = modsRoot.toAbsolutePath().normalize().resolve(DISABLED_DIR);
        if (!Files.isDirectory(base)) {
            return Optional.empty();
        }
        try (var stream = Files.list(base)) {
            return stream.filter(Files::isDirectory)
                    .sorted(Comparator.comparing((Path path) -> path.getFileName().toString()).reversed())
                    .map(path -> path.resolve(MANIFEST))
                    .filter(Files::isRegularFile)
                    .findFirst();
        } catch (IOException unreadable) {
            throw new IllegalStateException("禁用目录读不出来：" + base, unreadable);
        }
    }
}
