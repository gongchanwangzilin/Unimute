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
        return new LaunchTarget(os, System.getProperty("os.arch", ""), File.pathSeparator);
    }

    /** 运行时可执行文件名：Windows 是 {@code java.exe}，其余是 {@code java}。 */
    public String javaExecutableName() {
        return "windows".equals(osName) ? "java.exe" : "java";
    }
}
