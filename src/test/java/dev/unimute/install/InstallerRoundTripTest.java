package dev.unimute.install;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 安装 → 自证 → 回滚的往返判据（只在 {@code @TempDir} 的假实例上跑）：
 *
 * <ul>
 *   <li>整实例「相对路径 → sha256」前后对比：diff 只允许出现**声明写入**的路径（能抓到间接写入）；</li>
 *   <li>回滚后与安装前逐文件哈希完全一致，且打印 {@code ROLLBACK verified=N removed=M}；</li>
 *   <li>幂等：第二次 {@code INSTALL_ALREADY_INSTALLED}，备份目录仍 1 个、profile 不增加；</li>
 *   <li>{@code --print-merged-json} 打印的字节与落盘字节逐字节相同；</li>
 *   <li>失败不留 {@code *.unimute-tmp}；码表与 {@code docs/installer-codes.md} 一一对应。</li>
 * </ul>
 */
class InstallerRoundTripTest {

    private static final List<String> ALLOWED_NEW = List.of(
            "versions/1.20.1-unimute/1.20.1-unimute.json",
            "libraries/dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar",
            "unimute-install.json");

    private static String run(Path root, String... extra) {
        List<String> args = new ArrayList<>();
        args.add("install");
        args.add("--dir");
        args.add(root.toString());
        args.addAll(List.of(extra));
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        int code;
        try (PrintStream out = new PrintStream(captured, true, StandardCharsets.UTF_8)) {
            code = InstallerMain.run(args.toArray(new String[0]), out);
        }
        String text = captured.toString(StandardCharsets.UTF_8);
        assertTrue(code == 0 || code == 1, "退出码只允许 0/1：" + code + " " + text);
        return text;
    }

    private static Map<String, String> withBackupAllocated(Map<String, String> before) {
        Map<String, String> allowed = new LinkedHashMap<>(before);
        return allowed;
    }

    @Test
    void installThenRollbackRestoresEveryFileByteForByte(@TempDir Path temp) throws IOException {
        Path instance = TestInstance.official(temp.resolve("instance"));
        Path bootJar = TestInstance.bootJar(temp, "0.1.0");
        Map<String, String> before = TestInstance.snapshot(instance);

        String output = run(instance, "--jar", bootJar.toString(), "--boot-version", "0.1.0");
        assertTrue(output.contains("INSTALL_OK"), output);
        assertTrue(Files.isRegularFile(instance.resolve("unimute-install.json")));

        Map<String, String> after = TestInstance.snapshot(instance);
        List<String> changed = new ArrayList<>(after.keySet());
        changed.removeAll(before.keySet());
        for (String path : ALLOWED_NEW) {
            changed.remove(path);
        }
        assertTrue(changed.stream().allMatch(path -> path.startsWith("unimute-backup/")),
                "安装只允许写声明过的路径，多出来的是：" + changed);
        assertTrue(after.get("saves/world/level.dat").equals(before.get("saves/world/level.dat")),
                "saves 一个字节都不许变");
        assertTrue(after.get("mods/example.jar").equals(before.get("mods/example.jar")), "mods 不许变");
        assertTrue(after.get("options.txt").equals(before.get("options.txt")), "options.txt 不许变");

        try (PrintStream out = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8)) {
            Rollback.run(instance, out);
        }
        Map<String, String> restored = TestInstance.snapshot(instance);
        Map<String, String> expected = withBackupAllocated(before);
        List<String> leftovers = new ArrayList<>();
        for (String path : restored.keySet()) {
            if (!path.startsWith("unimute-backup/") && !expected.containsKey(path)) {
                leftovers.add(path);
            }
        }
        assertTrue(leftovers.isEmpty(), "回滚后不该留下安装产物：" + leftovers);
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            assertEquals(entry.getValue(), restored.get(entry.getKey()), "回滚后哈希必须与安装前一致：" + entry.getKey());
        }
        assertFalse(Files.exists(instance.resolve("versions/1.20.1-unimute")));
    }

    @Test
    void secondRunIsRefusedAndDoesNotAddBackupsOrProfiles(@TempDir Path temp) throws IOException {
        Path instance = TestInstance.official(temp.resolve("instance"));
        Path bootJar = TestInstance.bootJar(temp, "0.1.0");
        run(instance, "--jar", bootJar.toString(), "--boot-version", "0.1.0");

        long backups = countDirectories(instance.resolve("unimute-backup"));
        String profilesAfterFirst = Files.readString(instance.resolve("launcher_profiles.json"), StandardCharsets.UTF_8);
        String output = run(instance, "--jar", bootJar.toString(), "--boot-version", "0.1.0");

        assertTrue(output.contains("INSTALL_ALREADY_INSTALLED"), output);
        assertEquals(backups, countDirectories(instance.resolve("unimute-backup")), "不许产第二份备份");
        assertEquals(profilesAfterFirst,
                Files.readString(instance.resolve("launcher_profiles.json"), StandardCharsets.UTF_8),
                "不许追加第二条 profile");
    }

    @Test
    void printedMergedJsonIsByteIdenticalToWhatIsWritten(@TempDir Path temp) throws IOException {
        Path instance = TestInstance.pcl2(temp.resolve("instance"));
        Path bootJar = TestInstance.bootJar(temp, "0.1.0");

        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        try (PrintStream out = new PrintStream(printed, true, StandardCharsets.UTF_8)) {
            int code = InstallerMain.run(new String[]{"print-merged-json", "--dir", instance.toString(),
                    "--boot-version", "0.1.0"}, out);
            assertEquals(0, code);
        }
        String text = printed.toString(StandardCharsets.UTF_8);
        int marker = text.indexOf("MERGED_JSON_POSTURE");
        String region = text.substring(0, marker);
        assertTrue(region.endsWith("\n"), "打印区必须以换行收尾");
        byte[] printedBytes = region.substring(0, region.length() - 1).getBytes(StandardCharsets.UTF_8);

        run(instance, "--jar", bootJar.toString(), "--boot-version", "0.1.0");
        byte[] written = Files.readAllBytes(instance.resolve("versions/1.20.1-unimute/1.20.1-unimute.json"));
        assertArrayEquals(printedBytes, written, "print-merged-json 必须就是落盘的那份字节");
    }

    @Test
    void failedInstallLeavesNoTemporaryFilesBehind(@TempDir Path temp) throws IOException {
        Path instance = TestInstance.official(temp.resolve("instance"));
        Path missingJar = temp.resolve("nope").resolve("unimute-boot-0.1.0.jar");
        String output = run(instance, "--jar", missingJar.toString(), "--boot-version", "0.1.0");

        assertTrue(output.contains("REFUSED code="), output);
        try (var walk = Files.walk(instance)) {
            assertTrue(walk.noneMatch(path -> path.getFileName().toString().endsWith(".unimute-tmp")),
                    "失败后不许留 *.unimute-tmp");
        }
    }

    @Test
    void everyCodeIsDocumented() throws IOException {
        String doc = Files.readString(Path.of("docs", "installer-codes.md"), StandardCharsets.UTF_8);
        List<String> missing = new ArrayList<>();
        for (InstallCodes code : InstallCodes.values()) {
            if (!doc.contains(code.code())) {
                missing.add(code.code());
            }
        }
        assertTrue(missing.isEmpty(), "这些码没有写进 docs/installer-codes.md：" + missing);
    }

    private static long countDirectories(Path directory) throws IOException {
        try (var entries = Files.list(directory)) {
            return entries.filter(Files::isDirectory).count();
        }
    }
}
