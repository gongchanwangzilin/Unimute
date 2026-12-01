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
                    + (directory.isPresent() ? " dir=" + directory.get().getFileName() : " dir=-");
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

    /**
     * 不许可写的根目录。
     *
     * <p>默认值就是威胁模型里那一条（{@code D:/Minecraft/profiles}）；用系统属性
     * {@code unimute.forbiddenRoots}（分号分隔）可以在沙盒测试里把它换成临时目录，
     * 这样「越界被拒」这条判据也有真对照，而不是只靠读代码相信它。
     */
    public static List<Path> forbiddenRoots() {
        String configured = System.getProperty("unimute.forbiddenRoots", "D:/Minecraft/profiles");
        List<Path> roots = new ArrayList<>();
        for (String part : configured.split(";")) {
            if (!part.isBlank()) {
                roots.add(Path.of(part).toAbsolutePath().normalize());
            }
        }
        return List.copyOf(roots);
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
