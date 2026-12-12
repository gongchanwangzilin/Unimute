package dev.unimute.boot;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 版本 json → 可直接执行的命令行。纯函数：同样的 json + 布局 + 目标平台，得到同样的实参列表。
 *
 * <p>拼接顺序与官方启动器一致：{@code <java> <arguments.jvm...> <mainClass> <arguments.game...>}。
 * {@code arguments.jvm} 里的 {@code -cp ${classpath}} 不是特例，它和其它参数一样先按 os 规则展开、再做占位符替换，
 * 所以 classpath 的内容与顺序由 {@link #classpath} 一处决定，不会出现「模板里写了一份、代码里又拼了一份」。
 *
 * <p>启动前逐个核对证据：版本 jar、每个入 classpath 的库 jar、natives 目录、资产目录、游戏目录必须真的存在。
 * 缺任何一个都抛 {@link BootRefusal} 并列出缺的全部路径——不让少了一半 classpath 的 JVM 起起来。
 */
public final class CommandPlanner {

    /** 写进 {@code -Dminecraft.launcher.brand} 的名字。 */
    public static final String LAUNCHER_NAME = "unimute";

    /**
     * 写进 {@code -Dminecraft.launcher.version} 的版本，也是主菜单左下角与窗口标题里玩家唯一能看见的版本串。
     *
     * <p><b>玩家能看见的标识必须能解释自己</b>：{@code 0.1.0-beta1} 是构建版本，{@code -beta1} 说明这是
     * 第一版公开测试。之前这里写的是 {@code 0.1.0-round13}——{@code round13} 是我们自己的迭代轮次，
     * 玩家既读不懂它、也无法据此判断拿到的是哪一版。
     *
     * <p><b>这个串不再在这里写字面量</b>：它从产物自己的 manifest 读（{@link BuildStamp#version()}），
     * 而 manifest 里的值由打包脚本从 {@code build.gradle} 的 {@code version = '…'} 渲染。
     * 一条事实一处来源——窗口标题与发行件自证必须永远是同一串，否则会出现「标题说 beta1、发行件说 0.1.0」。
     */
    public static final String LAUNCHER_VERSION = BuildStamp.version();

    /**
     * 第三方加载器的库文件名标记：这些 jar 只当数据源（读 libraries 清单、读 API 签名），绝不进运行时 classpath。
     * 文件名匹配而不是坐标匹配：json 里写的是 maven 坐标，落到磁盘上是文件名，证据以磁盘上那一份为准。
     */
    private static final List<String> LOADER_LIBRARY_MARKERS = List.of(
            "fmlloader", "forge-", "fabric-loader", "modlauncher", "securejarhandler",
            "javafmllanguage", "mclanguage", "lowcodelanguage", "forgespi", "coremods", "accesstransformers");

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([A-Za-z0-9_]+)}");

    private CommandPlanner() {}

    /**
     * 入口替换：{@code mainClass} 换成我们的类，模板与 game 参数原样保留，额外的 classpath / JVM 参数显式追加。
     *
     * <p>{@code extraClasspath} 里的条目会拼在 {@code -cp} 尾部，所以我们的入口类在同一个 JVM 里可见，
     * 而 {@code -p} 模块路径与 {@code --add-opens} 仍是 json 给出的那一份——这是「不重新发明启动器」的前提。
     */
    public record Entrypoint(
            String mainClass,
            List<String> extraJvmArguments,
            List<Path> extraClasspath,
            List<String> extraGameArguments) {

        /** 原样使用 json 的入口。 */
        public static Entrypoint fromManifest(VersionManifest manifest) {
            return new Entrypoint(manifest.mainClass(), List.of(), List.of(), List.of());
        }

        /** 用我们的入口类替换 json 的 {@code mainClass}。 */
        public static Entrypoint replaceMainClass(VersionManifest manifest, String ourMainClass) {
            return new Entrypoint(ourMainClass, List.of(), List.of(), List.of());
        }

        /** 在 {@link #replaceMainClass} 基础上追加 JVM 参数与 classpath 条目。 */
        public Entrypoint with(List<String> jvmArguments, List<Path> classpathEntries) {
            List<String> arguments = new ArrayList<>(extraJvmArguments);
            arguments.addAll(jvmArguments);
            List<Path> entries = new ArrayList<>(extraClasspath);
            entries.addAll(classpathEntries);
            return new Entrypoint(mainClass, List.copyOf(arguments), List.copyOf(entries), extraGameArguments);
        }

        /**
         * 追加 game 参数（{@code --quickPlaySingleplayer <世界>} 这类）。
         *
         * <p>必须拼在 json 的 game 参数<b>之后</b>：原版解析器对同一个开关只认最后一次出现，
         * 而 {@code --versionType}、{@code --launchTarget} 那些必须保持在原位置。
         */
        public Entrypoint withGameArguments(List<String> gameArguments) {
            List<String> arguments = new ArrayList<>(extraGameArguments);
            arguments.addAll(gameArguments);
            return new Entrypoint(mainClass, extraJvmArguments, extraClasspath, List.copyOf(arguments));
        }
    }

    /** 官方入口的启动计划。 */
    public static LaunchPlan plan(VersionManifest manifest, LaunchLayout layout, LaunchTarget target) {
        return plan(manifest, layout, target, Entrypoint.fromManifest(manifest));
    }

    /** 完整拼接；所有存在性核对都在这里，缺什么拒绝什么。 */
    public static LaunchPlan plan(
            VersionManifest manifest, LaunchLayout layout, LaunchTarget target, Entrypoint entrypoint) {
        Path versionJar = layout.versionDirectory(manifest.id()).resolve(manifest.id() + ".jar");
        requireFile(versionJar, BootCode.VERSION_JAR_MISSING);
        Path natives = layout.nativesDirectory(manifest.id());
        requireNativeLibraries(natives);
        requireDirectory(layout.assetsDirectory(), BootCode.ASSETS_DIRECTORY_MISSING);
        requireDirectory(layout.gameDirectory(), BootCode.GAME_DIRECTORY_MISSING);
        JavaRuntime.requireExecutable(layout.javaExecutable());

        List<String> classpath = classpath(manifest, layout, target, entrypoint.extraClasspath());
        Map<String, String> placeholders = new LinkedHashMap<>();
        placeholders.put("natives_directory", natives.toString());
        placeholders.put("classpath", String.join(target.pathSeparator(), classpath));
        placeholders.put("classpath_separator", target.pathSeparator());
        placeholders.put("library_directory", layout.libraries().toString());
        placeholders.put("version_name", manifest.id());
        placeholders.put("launcher_name", LAUNCHER_NAME);
        placeholders.put("launcher_version", LAUNCHER_VERSION);
        placeholders.put("game_directory", layout.gameDirectory().toString());
        placeholders.put("assets_root", layout.assetsDirectory().toString());
        placeholders.put("assets_index_name", manifest.assetIndexId());
        LaunchLayout.Auth auth = layout.auth();
        placeholders.put("auth_player_name", auth.playerName());
        placeholders.put("auth_uuid", auth.uuid());
        placeholders.put("auth_access_token", auth.accessToken());
        placeholders.put("clientid", auth.clientId());
        placeholders.put("auth_xuid", auth.xuid());
        placeholders.put("user_type", auth.userType());
        placeholders.put("version_type", auth.versionType());

        List<String> jvmArguments = substitute(
                VersionManifest.valuesOf(manifest.jvmArguments(), target, Map.of()), placeholders);
        // 客户端 jar 的路径当**数据**传下去，而不是让它躺在启动 classpath 上等谁去解析。
        // 接缝的定义是「游戏类只由宿主加载器从文件里打开」，`-cp` 上还留着它等于接缝有两半：
        // 启动路径上任何一次解析都可能顺手把 MC 的静态初始化拉起来（实测代价见 WindowTitle#run 的 javadoc）。
        jvmArguments.add("-D" + LaunchRequest.HOST_JAR_PROPERTY + "=" + versionJar);
        // 子进程的输出编码显式定成 UTF-8：父进程按 UTF-8 读流，子进程若按平台默认（Windows 上是 GBK）
        // 写，日志里每一个中文字都变成问号——读不了的诊断不算诊断，而且它会让「同一份日志里两句话
        // 互相否认」这种事故更难查。放在 json 参数之后：同一个键后写的赢。
        jvmArguments.add("-Dfile.encoding=UTF-8");
        jvmArguments.add("-Dstdout.encoding=UTF-8");
        jvmArguments.add("-Dstderr.encoding=UTF-8");
        jvmArguments.addAll(entrypoint.extraJvmArguments());
        List<String> gameArguments = substitute(
                VersionManifest.valuesOf(manifest.gameArguments(), target, Map.of()), placeholders);
        gameArguments.addAll(entrypoint.extraGameArguments());

        List<String> argv = new ArrayList<>();
        argv.add(layout.javaExecutable().toString());
        argv.addAll(jvmArguments);
        argv.add(entrypoint.mainClass());
        argv.addAll(gameArguments);
        return new LaunchPlan(List.copyOf(argv), entrypoint.mainClass(), List.copyOf(classpath), natives);
    }

    /**
     * 入 classpath 的条目：放行的库（json 顺序，installer 专用库被排除）+ 入口 jar。
     * 缺失的库一次性全部点名，而不是第一个就停——一次修完，少跑一轮。
     *
     * <p><b>客户端 jar 不在其中</b>：游戏类只由宿主加载器从文件里打开，启动侧不该看得见它们。
     * 接缝需要的那条路径由 {@link #plan} 以 {@code -D} 属性传下去。
     */
    private static List<String> classpath(
            VersionManifest manifest, LaunchLayout layout, LaunchTarget target, List<Path> extraEntries) {
        List<String> entries = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (VersionManifest.Library library : manifest.libraries()) {
            if (!library.inClasspath() || !library.hasArtifact()
                    || !VersionManifest.allows(library.rules(), target, Map.of())) {
                continue;
            }
            Path jar = layout.libraries().resolve(library.relativePath());
            if (Files.isRegularFile(jar)) {
                entries.add(jar.toString());
            } else {
                missing.add(library.relativePath());
            }
        }
        if (!missing.isEmpty()) {
            throw BootRefusal.refuse(BootCode.LIBRARY_JAR_MISSING,
                    "在 " + layout.libraries() + " 下缺 " + missing.size() + " 个库 jar: " + missing);
        }
        // 第三方普通库（nightconfig）：Forge 的补丁面直接 import 它们，缺了就是入口点整批 NoClassDefFoundError。
        // 它们不进我们的 jar，只按钉住的 sha256 从 <libraries> 取，缺件或不符都带码拒绝。
        entries.addAll(PinnedLibraries.resolve(layout.libraries(), entries));
        for (Path extra : extraEntries) {
            entries.add(extra.toString());
        }
        for (String entry : entries) {
            String fileName = Path.of(entry).getFileName().toString().toLowerCase(java.util.Locale.ROOT);
            for (String marker : LOADER_LIBRARY_MARKERS) {
                if (fileName.contains(marker)) {
                    throw BootRefusal.refuse(BootCode.BOOT_LOADER_LIBRARY_REFUSED,
                            "运行时 classpath 里出现了第三方加载器的库 " + fileName
                                    + "（匹配标记 " + marker + "）；它只能当数据源，启动入口必须是原版 profile");
                }
            }
        }
        return entries;
    }

    /** 替换 {@code ${...}}；未绑定的占位符点名拒绝，不让它原样进命令行再在游戏里变成神秘参数。 */
    private static List<String> substitute(List<String> values, Map<String, String> placeholders) {
        List<String> substituted = new ArrayList<>();
        for (String value : values) {
            Matcher matcher = PLACEHOLDER.matcher(value);
            StringBuilder replaced = new StringBuilder();
            while (matcher.find()) {
                String key = matcher.group(1);
                String binding = placeholders.get(key);
                if (binding == null) {
                    throw BootRefusal.refuse(BootCode.PLACEHOLDER_UNBOUND,
                            "占位符 ${" + key + "} 没有绑定值（出现在参数 " + value + "）");
                }
                matcher.appendReplacement(replaced, Matcher.quoteReplacement(binding));
            }
            matcher.appendTail(replaced);
            substituted.add(replaced.toString());
        }
        return substituted;
    }

    private static void requireFile(Path file, BootCode code) {
        if (!Files.isRegularFile(file)) {
            throw BootRefusal.refuse(code, "不是普通文件: " + file);
        }
    }

    private static void requireDirectory(Path directory, BootCode code) {
        if (!Files.isDirectory(directory)) {
            throw BootRefusal.refuse(code, "目录不存在: " + directory);
        }
    }

    /** natives 目录必须已经有本地库：JNA 会往里解压，空目录说明这份安装没有解开 natives。 */
    private static void requireNativeLibraries(Path natives) {
        if (!Files.isDirectory(natives)) {
            throw BootRefusal.refuse(BootCode.NATIVES_DIRECTORY_MISSING, "目录不存在: " + natives);
        }
        try (var entries = Files.list(natives)) {
            boolean any = entries.anyMatch(Files::isRegularFile);
            if (!any) {
                throw BootRefusal.refuse(BootCode.NATIVES_DIRECTORY_MISSING, "目录里没有任何本地库文件: " + natives);
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException("无法列出 natives 目录: " + natives, e);
        }
    }
}
