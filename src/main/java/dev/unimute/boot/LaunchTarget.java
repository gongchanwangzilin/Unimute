package dev.unimute.boot;

import java.io.File;
import java.util.Locale;

/**
 * 拼命令行时要用到的、由「我们将要启动在哪台机器上」决定的那部分事实。
 *
 * <p>它被显式传入而不是在解析器里读 {@code System.getProperty}：版本 json 的 os 规则与 classpath 分隔符
 * 决定了命令行的形状，把它们做成输入，命令行的拼接结果就是与运行环境无关的纯函数（用例可以直接锁住）。
 */
public record LaunchTarget(String osName, String arch, String pathSeparator) {

    /** 当前进程所在的机器。{@code os.name} 里的 {@code Windows 11} 归一成 json 规则使用的 {@code windows}。 */
    public static LaunchTarget current() {
        String raw = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String os;
        if (raw.startsWith("windows")) {
            os = "windows";
        } else if (raw.startsWith("mac") || raw.startsWith("darwin")) {
            os = "osx";
        } else {
            os = "linux";
        }
        return new LaunchTarget(os, normalizeArch(System.getProperty("os.arch", "")), File.pathSeparator);
    }

    /**
     * json 规则的 {@code os.arch} 词表是 {@code x86} / {@code x86_64} / {@code arm64}，JVM 报的却是
     * {@code amd64} / {@code aarch64}：不归一就永远等不上，带 arch 的规则一条也不会命中——
     * 那意味着 Linux ARM 与 Apple Silicon 拿到的是 x86 的库，而日志里看不出任何异常。
     */
    private static String normalizeArch(String raw) {
        String lower = raw.toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "amd64", "x86_64", "x64", "x86-64" -> "x86_64";
            case "aarch64", "arm64", "arm-v8", "armv8" -> "arm64";
            default -> lower;
        };
    }

    /** 运行时可执行文件名：Windows 是 {@code java.exe}，其余是 {@code java}。 */
    public String javaExecutableName() {
        return "windows".equals(osName) ? "java.exe" : "java";
    }
}
