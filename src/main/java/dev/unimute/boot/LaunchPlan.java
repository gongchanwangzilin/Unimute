package dev.unimute.boot;

import java.nio.file.Path;
import java.util.List;

/**
 * 拼好的启动计划：可直接交给 {@link ProcessBuilder} 的实参列表，加上拼它时用到的中间事实。
 *
 * <p>{@link #argv()} 是唯一权威形式：参数之间没有 shell 参与，含空格的路径不需要引号。{@link #render()}
 * 只为人眼与文档服务，把实参拼成一行 Windows 命令行；它会把 {@code --accessToken} 后面的值写成
 * {@code ***}，避免把身份令牌粘进日志。
 */
public record LaunchPlan(List<String> argv, String mainClass, List<String> classpath, Path nativesDirectory) {

    /** 渲染成一行的 Windows 命令行（含空格的实参加双引号，令牌打码）。 */
    public String render() {
        StringBuilder text = new StringBuilder();
        boolean maskNext = false;
        for (String argument : argv) {
            if (!text.isEmpty()) {
                text.append(' ');
            }
            if (maskNext) {
                text.append("***");
                maskNext = false;
                continue;
            }
            text.append(argument.contains(" ") ? '"' + argument + '"' : argument);
            maskNext = "--accessToken".equals(argument);
        }
        return text.toString();
    }
}
