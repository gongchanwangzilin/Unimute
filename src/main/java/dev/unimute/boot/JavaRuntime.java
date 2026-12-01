package dev.unimute.boot;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 在 {@code meta/java_versions/} 下挑运行时。
 *
 * <p>本机真实布局是 {@code java_versions/<组件目录>/bin/java.exe} 加一个 {@code release} 文件
 * （{@code JAVA_VERSION="25.0.1"}）。挑选按目录名升序，取第一个「有可执行 java 且主版本不低于版本 json 要求」的
 * 运行时；一个都没有就拒绝并列出检查过的目录与它们的主版本，而不是回落到 PATH 上的任意 java
 * （那会让「我们用哪个 JVM 跑的游戏」变成运行时才知道的事）。
 */
public final class JavaRuntime {

    private JavaRuntime() {}

    /**
     * 定位运行时。
     *
     * @param javaVersionsDirectory {@code meta/java_versions}
     * @param requiredMajor         版本 json 的 {@code javaVersion.majorVersion}
     * @param target                决定可执行文件名
     * @throws BootRefusal {@link BootCode#JAVA_RUNTIME_MISSING}
     */
    public static Path locate(Path javaVersionsDirectory, int requiredMajor, LaunchTarget target) {
        requireDirectory(javaVersionsDirectory, BootCode.JAVA_RUNTIME_MISSING);
        List<Path> candidates = candidates(javaVersionsDirectory);
        List<String> examined = new ArrayList<>();
        for (Path candidate : candidates) {
            Path executable = candidate.resolve("bin").resolve(target.javaExecutableName());
            int major = majorVersion(candidate.resolve("release"));
            // 两个条件都要报出来：只写「没有主版本 >= N 的运行时」会把「版本够但缺 bin/java.exe」的目录
            // 说成版本不够，读者照着那句话去升版本，永远修不好。
            examined.add(candidate.getFileName() + "(java " + (major < 0 ? "未知" : major)
                    + (Files.isRegularFile(executable) ? "" : ", 缺 bin/" + target.javaExecutableName()) + ")");
            if (major >= requiredMajor && Files.isRegularFile(executable)) {
                return executable;
            }
        }
        throw BootRefusal.refuse(BootCode.JAVA_RUNTIME_MISSING,
                "在 " + javaVersionsDirectory + " 下挑不出运行时（要求主版本 >= " + requiredMajor
                        + " 且存在 bin/" + target.javaExecutableName() + "）；检查过: " + examined);
    }

    /** 显式指定的 java 可执行文件：存在性与可执行性在这里核对，不留给子进程去报「找不到」。 */
    public static Path requireExecutable(Path javaExecutable) {
        if (!Files.isRegularFile(javaExecutable)) {
            throw BootRefusal.refuse(BootCode.JAVA_RUNTIME_MISSING, "指定的 java 不是普通文件: " + javaExecutable);
        }
        return javaExecutable;
    }

    /** {@code release} 文件里的 {@code JAVA_VERSION="x.y.z"} 主版本；读不出来返回 -1（由调用方判够不够）。 */
    public static int majorVersion(Path release) {
        if (!Files.isRegularFile(release)) {
            return -1;
        }
        try (Stream<String> lines = Files.lines(release)) {
            return lines.filter(line -> line.startsWith("JAVA_VERSION="))
                    .findFirst()
                    .map(JavaRuntime::majorOf)
                    .orElse(-1);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException("读取 java release 文件失败: " + release, e);
        }
    }

    private static int majorOf(String releaseLine) {
        String value = releaseLine.substring("JAVA_VERSION=".length()).replace("\"", "").trim();
        String first = value.split("\\.")[0];
        String digits = first.startsWith("1.") ? value.split("\\.")[1] : first;
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("无法解析 java 版本号: " + releaseLine, e);
        }
    }

    private static List<Path> candidates(Path javaVersionsDirectory) {
        try (Stream<Path> entries = Files.list(javaVersionsDirectory)) {
            return entries.filter(Files::isDirectory)
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException("无法列出 java_versions: " + javaVersionsDirectory, e);
        }
    }

    private static void requireDirectory(Path directory, BootCode code) {
        if (!Files.isDirectory(directory)) {
            throw BootRefusal.refuse(code, "目录不存在: " + directory);
        }
    }
}
