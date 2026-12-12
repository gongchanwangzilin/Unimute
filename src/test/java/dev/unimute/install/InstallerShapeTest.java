package dev.unimute.install;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 形态判定、三条拒绝、以及「手动路径与安装程序产生同样形态」。 */
class InstallerShapeTest {

    private static String run(Path directory, String... extra) {
        java.util.List<String> args = new java.util.ArrayList<>();
        args.add("install");
        args.add("--dir");
        args.add(directory.toString());
        args.addAll(List.of(extra));
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try (PrintStream out = new PrintStream(captured, true, StandardCharsets.UTF_8)) {
            InstallerMain.run(args.toArray(new String[0]), out);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void officialPcl2AndHmclAreAllRecognised(@TempDir Path temp) throws IOException {
        for (String kind : List.of("official", "pcl2", "hmcl")) {
            Path instance = switch (kind) {
                case "official" -> TestInstance.official(temp.resolve(kind));
                case "pcl2" -> TestInstance.pcl2(temp.resolve(kind));
                default -> TestInstance.hmcl(temp.resolve(kind));
            };
            Path bootJar = TestInstance.bootJar(temp, "0.1.0");
            String output = run(instance, "--jar", bootJar.toString(), "--boot-version", "0.1.0");
            assertTrue(output.contains("INSTALL_OK"), kind + " 必须装成功：" + output);
        }
    }

    @Test
    void aDirectoryWithoutVersionsIsRefused(@TempDir Path temp) throws IOException {
        Path bare = TestInstance.bare(temp.resolve("bare"));
        String output = run(bare);
        assertTrue(output.contains("INSTALL_VERSION_ABSENT"), output);
        assertTrue(output.contains("next="), "拒绝必须带下一步：" + output);
    }

    @Test
    void unknownLauncherIsRefusedAndListsWhatWasSearched(@TempDir Path temp) throws IOException {
        Path instance = TestInstance.bare(temp.resolve("mystery"));
        Files.createDirectories(instance.resolve("versions").resolve("1.20.1"));
        Files.copy(temp.resolve("mystery").resolve("versions").resolve("1.20.1").resolve("1.20.1.json"),
                instance.resolve("versions").resolve("1.20.1").resolve("1.20.1.json"));
        String output = run(instance);
        assertTrue(output.contains("INSTALL_LAUNCHER_UNRECOGNISED"), output);
        assertTrue(output.contains("找过的键") || output.contains("launcher_profiles"), "必须列出找过的键：" + output);
    }

    @Test
    void aFileInsteadOfDirectoryIsRefused(@TempDir Path temp) throws IOException {
        Path file = temp.resolve("not-a-directory.txt");
        Files.writeString(file, "x", StandardCharsets.UTF_8);
        String output = run(file);
        assertTrue(output.contains("INSTALL_DIR_ABSENT"), output);
    }

    /**
     * 手动路径：用 {@code --print-merged-json} 的字节手写版本 json + 手拷 jar，
     * 与安装程序装出来的那棵树比较——**声明写入的文件必须逐字节一致**。
     */
    @Test
    void manualPathProducesTheSameFilesAsTheInstaller(@TempDir Path temp) throws IOException {
        Path manual = TestInstance.pcl2(temp.resolve("manual"));
        Path installed = TestInstance.pcl2(temp.resolve("installed"));
        Path bootJar = TestInstance.bootJar(temp, "0.1.0");

        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        try (PrintStream out = new PrintStream(printed, true, StandardCharsets.UTF_8)) {
            InstallerMain.run(new String[]{"print-merged-json", "--dir", manual.toString(),
                    "--boot-version", "0.1.0"}, out);
        }
        String text = printed.toString(StandardCharsets.UTF_8);
        byte[] json = text.substring(0, text.indexOf("MERGED_JSON_POSTURE")).stripTrailing()
                .getBytes(StandardCharsets.UTF_8);

        Path manualJson = manual.resolve("versions/1.20.1-unimute/1.20.1-unimute.json");
        Files.createDirectories(manualJson.getParent());
        Files.write(manualJson, json);
        Path manualJar = manual.resolve("libraries/dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar");
        Files.createDirectories(manualJar.getParent());
        Files.copy(bootJar, manualJar);

        String output = run(installed, "--jar", bootJar.toString(), "--boot-version", "0.1.0");
        assertTrue(output.contains("INSTALL_OK"), output);

        assertArrayEquals(json, Files.readAllBytes(
                installed.resolve("versions/1.20.1-unimute/1.20.1-unimute.json")), "两份版本 json 必须逐字节相同");
        assertArrayEquals(Files.readAllBytes(bootJar), Files.readAllBytes(
                installed.resolve("libraries/dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar")),
                "两份入口 jar 必须逐字节相同");
        assertEquals(List.of(
                        "libraries/dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar",
                        "versions/1.20.1-unimute/1.20.1-unimute.json"),
                installedFiles(manual), "手动路径产生的文件集合必须与安装程序一致");
    }

    private static List<String> installedFiles(Path root) throws IOException {
        try (var walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .map(path -> root.relativize(path).toString().replace('\\', '/'))
                    .filter(path -> path.startsWith("libraries/") || path.startsWith("versions/1.20.1-unimute/"))
                    .sorted()
                    .toList();
        }
    }
}
