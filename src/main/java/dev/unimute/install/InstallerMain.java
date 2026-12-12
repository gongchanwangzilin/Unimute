package dev.unimute.install;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 安装程序入口：{@code install} / {@code rollback} / {@code --print-merged-json}。
 *
 * <p>判决行在 stdout：成功打 {@code INSTALL_OK …} / {@code ROLLBACK …} / {@code MERGED_JSON_POSTURE …}，
 * 失败打一行 {@code REFUSED code=… evidence=… next=…} 并以 {@code 1} 退出；用法错 {@code 2}。
 */
public final class InstallerMain {

    private static final String USAGE = """
            用法: java -jar unimute-installer.jar <install|rollback|print-merged-json> --dir <实例目录> [选项]
              --dir <目录>            启动器实例（游戏）目录：应含 versions/ 与 mods/
              --launcher <名字>       official|pcl2|hmcl；认不出启动器时必须显式给
              --version-id <id>       多个 1.20.1 系列版本时指定要继承的那一个
              --profiles <路径>       官方启动器：写哪个 launcher_profiles 文件
              --jar <路径>            入口 jar（默认取安装程序旁边的 unimute-boot-<版本>.jar）
              --boot-version <ver>    入口 jar 版本号（默认从 jar 文件名推）
              --reinstall             已安装时重装（旧文件进备份）
              --print-merged-json     只打印将落盘的版本 json 字节，不写任何文件
            """;

    private InstallerMain() {}

    public static void main(String[] args) {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        System.exit(run(args, out));
    }

    /** 一次调用，返回退出码（用例可复用）。 */
    static int run(String[] args, PrintStream out) {
        if (args.length == 0 || args[0].startsWith("--")) {
            out.println("USAGE");
            out.println(USAGE);
            return 2;
        }
        try {
            String command = args[0];
            Map<String, String> options = options(args);
            Path root = Path.of(required(options, "dir"));
            switch (command) {
                case "install" -> {
                    InstanceShape.Detection detection = InstanceShape.detect(
                            root, options.get("launcher"), options.get("version-id"));
                    detection.evidence().forEach(line -> out.println("SHAPE " + line));
                    Path bootJar = bootJar(options);
                    String bootVersion = options.getOrDefault("boot-version", bootVersionOf(bootJar));
                    Path profiles = options.containsKey("profiles")
                            ? Path.of(options.get("profiles"))
                            : profileTarget(root, detection.shape());
                    InstallTransaction.install(detection.shape(), bootJar, bootVersion,
                            options.containsKey("reinstall"), profiles, out);
                    return 0;
                }
                case "rollback" -> {
                    Rollback.run(root, out);
                    return 0;
                }
                case "print-merged-json" -> {
                    InstanceShape.Detection detection = InstanceShape.detect(
                            root, options.get("launcher"), options.get("version-id"));
                    String bootVersion = options.getOrDefault("boot-version", "0.1.0");
                    byte[] merged = InstallTransaction.versionJsonBytes(detection.shape(), bootVersion);
                    out.write(merged, 0, merged.length);
                    out.println();
                    out.println("MERGED_JSON_POSTURE dir=" + root + " version=" + InstallTransaction.VERSION_ID);
                    return 0;
                }
                default -> {
                    out.println("USAGE");
                    out.println(USAGE);
                    return 2;
                }
            }
        } catch (InstallRefusal refusal) {
            reportDefect(out, refusal.line());
            return 1;
        }
    }

    /** 唯一的失败汇：一行带码判决（码 + 证据 + 下一步）。 */
    private static void reportDefect(PrintStream out, String line) {
        out.println(line);
    }

    private static Path profileTarget(Path root, InstanceShape shape) {
        if (shape.launcher() != InstanceShape.Launcher.OFFICIAL) {
            return null;
        }
        for (String name : new String[]{"launcher_profiles.json", "launcher_profiles_microsoft_store.json"}) {
            Path candidate = root.resolve(name);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static Path bootJar(Map<String, String> options) {
        if (options.containsKey("jar")) {
            return Path.of(options.get("jar"));
        }
        Path here = Path.of(System.getProperty("user.dir"));
        try (java.util.stream.Stream<Path> entries = Files.list(here)) {
            return entries.filter(path -> path.getFileName().toString().startsWith("unimute-boot-")
                            && path.getFileName().toString().endsWith(".jar"))
                    .sorted()
                    .findFirst()
                    .orElseThrow(() -> new InstallRefusal(InstallCodes.INSTALL_DIR_ABSENT,
                            "没有 --jar，且当前目录没有 unimute-boot-*.jar（" + here + "）"));
        } catch (IOException unreadable) {
            throw new InstallRefusal(InstallCodes.INSTALL_DIR_ABSENT,
                    "当前目录列不出来（" + here + "）：" + unreadable);
        }
    }

    /** 从 {@code unimute-boot-<ver>.jar} 推版本号；推不出来就拒绝，不猜。 */
    static String bootVersionOf(Path bootJar) {
        String name = bootJar.getFileName().toString();
        if (!name.startsWith("unimute-boot-") || !name.endsWith(".jar")) {
            throw new InstallRefusal(InstallCodes.INSTALL_DIR_ABSENT,
                    "入口 jar 名字不是 unimute-boot-<ver>.jar：" + name);
        }
        return name.substring("unimute-boot-".length(), name.length() - ".jar".length());
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> options = new LinkedHashMap<>();
        for (int index = 1; index < args.length; index++) {
            String argument = args[index];
            if (!argument.startsWith("--")) {
                throw new InstallRefusal(InstallCodes.INSTALL_DIR_ABSENT, "无法识别的参数位置：" + argument);
            }
            String key = argument.substring(2);
            if (key.equals("reinstall") || key.equals("print-merged-json")) {
                options.put(key, "true");
            } else if (index + 1 < args.length) {
                options.put(key, args[++index]);
            } else {
                throw new InstallRefusal(InstallCodes.INSTALL_DIR_ABSENT, "选项缺值：" + argument);
            }
        }
        return options;
    }

    private static String required(Map<String, String> options, String key) {
        String value = options.get(key);
        if (value == null || value.isBlank()) {
            throw new InstallRefusal(InstallCodes.INSTALL_DIR_ABSENT, "缺少 --" + key + " <目录>");
        }
        return value;
    }
}
