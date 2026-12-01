package dev.unimute.boot;

import java.io.IOException;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 引导链的命令行工具：把 {@code meta} 里真实的版本 json 拼成可执行的 java 命令行，并能用它起一个短命的见证进程。
 *
 * <p>三个子命令：
 * <ul>
 *   <li>{@code plan}：打印官方入口的完整命令行（令牌打码），可直接复制执行；</li>
 *   <li>{@code swap}：打印「入口换成 {@link UnimuteEntry}」之后的命令行；</li>
 *   <li>{@code probe}：用同一份命令行（只换入口）起一个短命 JVM，验证 JVM 起得来、classpath 与模块路径解析了、
 *       版本 json 的 {@code mainClass} 可加载且带 {@code main}，然后退出——不跑游戏主循环；</li>
 *   <li>{@code entry-check}：换成 {@link UnimuteEntry} 并带自检开关，证明「换入口」的命令行确实以我们的类为入口；</li>
 *   <li>{@code run}：把命令行真的跑起来（{@code --entry} 可换入口），超时由 {@code --timeout} 兜住；</li>
 *   <li>{@code classpath}：只打印那一刻的 classpath，给「用同一套库跑别的 mainClass」的脚本用。</li>
 * </ul>
 *
 * <p>退出码（五种结局互不混淆，脚本可以只看码分流）：
 * <ul>
 *   <li>{@value #EXIT_OK} 进程正常结束（子 JVM 自己退出了，且退出码是 0）；</li>
 *   <li>{@value #EXIT_USAGE} <b>命令行用错了</b>（缺选项、值不成形、子命令不认识）。这不是拒绝，也不是崩溃：
 *       一个字都还没读到制品；</li>
 *   <li>{@value #EXIT_REFUSED} <b>我们的引导链</b>拒绝（stderr 一行 {@code 码: 证据}）；</li>
 *   <li>{@value #EXIT_CHILD_FAILED} 子 JVM 非零退出：崩了、或抛了未捕获异常。stderr 记 {@code CHILD_EXIT} 与真实码；</li>
 *   <li>{@value #EXIT_TIMEOUT} 到了 {@code --timeout} 还在跑，被强制结束。这是「没有判决」，不是失败。</li>
 * </ul>
 * 五种必须互不相同：把「参数写错」「我们拒绝了」「游戏自己炸了」混成同一个非零码，读日志的人就分不出是谁的问题。
 * 尤其是刻意不用 {@code 1} 记参数错——{@code 1} 同时是 JVM 未捕获异常的默认码，撞在一起等于没有信息。
 */
public final class BootMain {

    public static final int EXIT_OK = 0;
    public static final int EXIT_USAGE = 2;
    public static final int EXIT_REFUSED = 1;
    public static final int EXIT_CHILD_FAILED = 3;
    public static final int EXIT_TIMEOUT = 4;

    /** 默认启动原版 profile：我们的入口接管的是原版客户端，不是任何第三方加载器的 bootstrap。 */
    private static final String DEFAULT_VERSION = "1.20.1";

    /**
     * 第三方加载器的入口类：它们的 profile 只能当 libraries 清单的数据源，永远不许当启动入口。
     * 选中它们等于把加载这一步外包给 Forge / Fabric，日志里连我们的接管行都不会出现。
     *
     * <p>名单本体在 {@link LoaderBootstraps}：`UnimuteEntry` 拒的是同一个事实的另一半，
     * 两处各写一份就会只加一半（1.21 的 `ForgeBootstrap` 漏过一次）。
     */

    private static final String USAGE = """
            用法: java -cp <classpath> dev.unimute.boot.BootMain <plan|swap|probe|entry-check|run|classpath|headless-version> --meta <dir> --game-dir <dir> [选项]
              --meta <dir>         meta 根目录（含 versions/ libraries/ natives/ assets/ java_versions/）
              --game-dir <dir>     本次启动的工作目录（--gameDir），必须已存在；不会替你创建
              --version <id>       版本 id，默认 %s（原版 profile；Forge/Fabric 的 profile 会被拒绝）
              --java <exe>         显式指定 java；不给则从 meta/java_versions 里按版本要求挑
              --assets <dir>       资源目录，默认 <meta>/assets
              --entry <class>      swap / entry-check 用的入口类，默认 dev.unimute.boot.UnimuteEntry
              --entry-jar <path>   swap / entry-check 追加到 -cp 的入口 jar
              --max-heap <size>    子 JVM 堆上限，默认 %s；写错即拒绝
              --metaspace <size>   子 JVM 元空间上限，默认 %s
              --timeout <seconds>  probe / entry-check / run 等待子进程的上限，默认 120
              --game-arg <arg>     swap / run 追加一条 game 参数（可重复）
              --jvm-arg <arg>      swap / run 追加一条 JVM 参数（可重复），例如 --jvm-arg -Dunimute.splash.dump=<目录>

            headless-version：无头引导（不进 GL、不开窗口）。建一个只装原版类与库的类加载器，把 jar 里那份
            version.json 灌进原版类，再打印「读的是哪份 json、检测前闸门确实关着、检测后取到的值」。
            """.formatted(DEFAULT_VERSION, JvmMemory.DEFAULT_MAX_HEAP, JvmMemory.DEFAULT_METASPACE);

    private BootMain() {}

    /** 进程入口。 */
    public static void main(String[] args) throws IOException, InterruptedException {
        System.exit(run(args, System.out, System.err));
    }

    /** 一次调用，返回退出码而不是直接终止进程：用例可以复用同一条路径。 */
    static int run(String[] args, PrintStream out, PrintStream err) throws IOException, InterruptedException {
        try {
            return dispatch(args, out, err);
        } catch (BootRefusal refusal) {
            return refuseBootFailure(refusal, err);
        }
    }

    private static int dispatch(String[] args, PrintStream out, PrintStream err)
            throws IOException, InterruptedException {
        if (args.length == 0) {
            throw BootRefusal.refuse(BootCode.USAGE, USAGE);
        }
        List<String> gameArguments = new ArrayList<>();
        List<String> extraJvmArguments = new ArrayList<>();
        Map<String, String> options = options(args, gameArguments, extraJvmArguments);
        Path meta = requiredPath(options, "meta");
        String versionId = options.getOrDefault("version", DEFAULT_VERSION);
        Path json = meta.resolve("versions").resolve(versionId).resolve(versionId + ".json");
        if (!Files.isRegularFile(json)) {
            throw BootRefusal.refuse(BootCode.VERSION_JSON_MISSING, "版本 json 不存在: " + json);
        }
        VersionManifest manifest = VersionManifest.read(json);
        requireVanillaProfile(manifest, versionId);
        LaunchTarget target = LaunchTarget.current();
        LaunchLayout layout = new LaunchLayout(
                meta,
                javaExecutable(options, meta, manifest, target),
                requiredPath(options, "game-dir"),
                pathOption("assets", options.getOrDefault("assets", meta.resolve("assets").toString())),
                LaunchLayout.Auth.offlinePlaceholder());

        return switch (args[0]) {
            case "plan" -> printPlan(out, CommandPlanner.plan(manifest, layout, target));
            case "swap" -> printPlan(out, swapped(manifest, layout, target, options, gameArguments, extraJvmArguments));
            case "probe" -> probe(manifest, layout, target, options, err);
            case "entry-check" -> entryCheck(manifest, layout, target, options, err);
            case "classpath" -> printClasspath(out, CommandPlanner.plan(manifest, layout, target), target);
            case "headless-version" -> headlessVersion(manifest, layout, meta, versionId, target, out);
            case "run" -> execute(swapped(manifest, layout, target, options, gameArguments, extraJvmArguments).argv(),
                    layout.gameDirectory(), options, err, "RUN_COMMAND");
            default -> throw BootRefusal.refuse(BootCode.USAGE, "不认识的子命令 " + args[0] + "\n" + USAGE);
        };
    }

    /**
     * 无头引导：把版本信息灌进原版类，并证明这条路真的走通了（<b>不进 GL、不开窗口</b>）。
     *
     * <p>判据是<b>读者一侧</b>的三样东西，不是「我们调了」这句话：{@code version.json} 的实际 URL（哪个 jar 里那份）、
     * 检测之前取版本确实抛（闸门当时是关的，否则「跑完能取版本」什么都证明不了）、检测之后取出的对象里
     * 真的带着那份 json 声明的 id / world_version / protocol_version。
     *
     * <p>这条路径存在的理由：没有它，所有不带 GL 的探针一条原版 API 都调不动
     * （{@code IllegalStateException: Game version not set}），运行期能力只能靠静态复核。
     */
    private static int headlessVersion(
            VersionManifest manifest, LaunchLayout layout, Path meta, String versionId, LaunchTarget target,
            PrintStream out) throws IOException {
        Path clientJar = meta.resolve("versions").resolve(versionId).resolve(versionId + ".jar");
        List<Path> libraries = new ArrayList<>();
        for (VersionManifest.Library library : manifest.libraries()) {
            if (!library.inClasspath() || !VersionManifest.allows(library.rules(), target, Map.of())) {
                continue;
            }
            Path jar = layout.libraries().resolve(library.relativePath());
            if (Files.isRegularFile(jar)) {
                libraries.add(jar);
            }
        }
        try (HeadlessVersions opened = HeadlessVersions.open(clientJar, libraries)) {
            out.println("HEADLESS_VERSION jar=" + clientJar);
            out.println("HEADLESS_VERSION libraries=" + libraries.size());
            out.println("HEADLESS_VERSION version.json=" + opened.versionJsonUrl());
            out.println("HEADLESS_VERSION gate=before-detect: " + opened.gateBefore()
                    + (opened.gateBefore().equals("null")
                            ? "（闸门字段未赋值：这一版取版本会抛 Game version not set，正是我们要绕开的那道闸）"
                            : "（检测前就不是 null：这一版没有这道闸，或者我们定位到的不是那道闸）"));
            out.println("HEADLESS_VERSION gateClass=" + opened.gateDescription());
            out.println("HEADLESS_VERSION detected fields=" + opened.observedValues());
            out.println("HEADLESS_VERSION gateIntGetters=" + opened.gateIntGetters());
            return EXIT_OK;
        }
    }

    private static int printPlan(PrintStream out, LaunchPlan plan) {
        out.println(plan.render());
        return EXIT_OK;
    }

    private static LaunchPlan swapped(
            VersionManifest manifest, LaunchLayout layout, LaunchTarget target,
            Map<String, String> options, List<String> gameArguments, List<String> extraJvmArguments) {
        String entryClass = options.getOrDefault("entry", UnimuteEntry.class.getName());
        List<Path> entryJars = options.containsKey("entry-jar")
                ? List.of(pathOption("entry-jar", options.get("entry-jar")))
                : List.of();
        return CommandPlanner.plan(manifest, layout, target,
                CommandPlanner.Entrypoint.replaceMainClass(manifest, entryClass)
                        .with(jvmArgumentsFor(manifest, options, extraJvmArguments), entryJars)
                        .withGameArguments(gameArguments));
    }

    /**
     * 换入口时要带的两类 JVM 参数：内存上限，以及「原版 profile 的 mainClass 是谁」。
     *
     * <p>后者用系统属性传给 {@link UnimuteEntry}：原版 profile 没有 {@code -p} 模块路径，
     * 目标类就在 classpath 上，入口只能靠这个属性知道该把参数交给谁。
     */
    private static List<String> jvmArgumentsFor(
            VersionManifest manifest, Map<String, String> options, List<String> extraJvmArguments) {
        List<String> arguments = new ArrayList<>(memoryArguments(options));
        arguments.add("-D" + UnimuteEntry.BOOTSTRAP_MAIN_PROPERTY + "=" + manifest.mainClass());
        // 主菜单左下角那行版本串由引导链生成，宿主（L5 的 ClientBrandRetriever）直接读这个属性。
        arguments.add("-D" + UnimuteEntry.BRAND_PROPERTY + "="
                + UnimuteEntry.versionString(manifest.id()));
        arguments.addAll(extraJvmArguments);
        return arguments;
    }

    /** 只打印那一刻的 classpath（一条，分隔符按目标平台）：给需要「用同一套库跑别的 mainClass」的脚本用。 */
    private static int printClasspath(PrintStream out, LaunchPlan plan, LaunchTarget target) {
        out.println(String.join(target.pathSeparator(), plan.classpath()));
        return EXIT_OK;
    }

    /**
     * 见证进程：入口换成 {@link MainClassProbe}，把版本 json 的 {@code mainClass} 作为参数传进去。
     * 命令行的其它部分一个字不动，所以它验证的就是 {@code plan} 打印的那条命令。
     */
    private static int probe(
            VersionManifest manifest, LaunchLayout layout, LaunchTarget target,
            Map<String, String> options, PrintStream err) throws IOException, InterruptedException {
        LaunchPlan plan = CommandPlanner.plan(manifest, layout, target,
                CommandPlanner.Entrypoint.replaceMainClass(manifest, MainClassProbe.class.getName())
                        .with(memoryArguments(options), List.of(ownClassesEntry())));
        List<String> argv = new ArrayList<>(plan.argv());
        argv.add(MainClassProbe.TARGET_FLAG);
        argv.add(manifest.mainClass());
        return execute(argv, layout.gameDirectory(), options, err, "PROBE_COMMAND");
    }

    /**
     * 入口接管见证：把 {@code mainClass} 换成 {@link UnimuteEntry} 并带上自检开关，验证「换入口」这条命令行
     * 真的以我们的类为入口起来了、参数按原样收到。自检不进 BootstrapLauncher，因此不会拉起客户端。
     */
    private static int entryCheck(
            VersionManifest manifest, LaunchLayout layout, LaunchTarget target,
            Map<String, String> options, PrintStream err) throws IOException, InterruptedException {
        if (!options.containsKey("entry-jar")) {
            throw BootRefusal.refuse(BootCode.USAGE, "entry-check 需要 --entry-jar <入口 jar>：入口类必须真的在 -cp 上");
        }
        String entryClass = options.getOrDefault("entry", UnimuteEntry.class.getName());
        LaunchPlan plan = CommandPlanner.plan(manifest, layout, target,
                CommandPlanner.Entrypoint.replaceMainClass(manifest, entryClass)
                        .with(memoryArguments(options), List.of(pathOption("entry-jar", options.get("entry-jar")))));
        List<String> argv = new ArrayList<>(plan.argv());
        argv.add(UnimuteEntry.SELF_CHECK);
        return execute(argv, layout.gameDirectory(), options, err, "ENTRY_COMMAND");
    }

    /**
     * 起子进程，把它的结局翻成四种退出码之一。stdout/stderr 直接接到本进程，输出就是证据。
     *
     * <p>子进程非零退出<b>不是</b>引导链拒绝：那是 JVM 侧的事（未捕获异常、驱动崩溃、Forge 报错），
     * 所以走 {@value #EXIT_CHILD_FAILED} 并把真实退出码打在 stderr 上。超时同理：还在跑说明没判决，
     * 用 {@value #EXIT_TIMEOUT} 与「拒绝」区分开。
     */
    private static int execute(
            List<String> argv, Path workingDirectory, Map<String, String> options,
            PrintStream err, String label) throws IOException, InterruptedException {
        err.println(label + " " + new LaunchPlan(argv, "", List.of(), workingDirectory).render());
        Process process = new ProcessBuilder(argv)
                .directory(workingDirectory.toFile())
                .inheritIO()
                .start();
        long timeout = numberOption(options, "timeout", 120L);
        if (!process.waitFor(timeout, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            err.println("RUN_TIMEOUT: 子进程 " + timeout + " 秒内仍在运行，已强制结束（没有判决，不是失败判据；"
                    + "需要更长时间请调大 --timeout）");
            return EXIT_TIMEOUT;
        }
        int childExit = process.exitValue();
        if (childExit != 0) {
            err.println("CHILD_EXIT " + childExit + ": " + label + " 的子 JVM 非零退出（引导链没有拒绝，是子进程自己结束了）");
            return EXIT_CHILD_FAILED;
        }
        return EXIT_OK;
    }

    /**
     * 硬闸：profile 的 {@code mainClass} 是第三方加载器的 bootstrap 就拒绝。
     *
     * <p>不是「提示一下还能跑」：让 FML 当入口，等于把我们自己的接管点从命令行里删掉——实测那一次
     * 客户端起得来，但日志里只有 Forge 的 early display 与 FML，`UnimuteEntry` 从头到尾没被调用。
     */
    private static void requireVanillaProfile(VersionManifest manifest, String versionId) {
        if (LoaderBootstraps.isLoaderBootstrap(manifest.mainClass())) {
            throw BootRefusal.refuse(BootCode.BOOT_LOADER_PROFILE_REFUSED,
                    "版本 " + versionId + " 的 mainClass 是第三方加载器的 bootstrap: " + manifest.mainClass()
                            + "；它的 profile 只能当 libraries 清单的数据源，启动入口必须是原版 profile（如 1.20.1）。"
                            + "已认定的加载器入口: " + LoaderBootstraps.all());
        }
    }

    /** 子 JVM 的内存上限；{@code plan} 打印的是 json 原样命令行，所以只有真的起进程的三个子命令会带上。 */
    private static List<String> memoryArguments(Map<String, String> options) {
        return JvmMemory.arguments(
                options.getOrDefault("max-heap", JvmMemory.DEFAULT_MAX_HEAP),
                options.getOrDefault("metaspace", JvmMemory.DEFAULT_METASPACE));
    }

    private static Path javaExecutable(
            Map<String, String> options, Path meta, VersionManifest manifest, LaunchTarget target) {
        if (options.containsKey("java")) {
            return JavaRuntime.requireExecutable(pathOption("java", options.get("java")));
        }
        return JavaRuntime.locate(meta.resolve("java_versions"), manifest.javaMajorVersion(), target);
    }

    private static Path ownClassesEntry() {
        try {
            return Path.of(BootMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw BootRefusal.refuse(BootCode.USAGE, "无法定位 BootMain 自身所在的 classpath 位置: " + e.getMessage());
        }
    }

    /**
     * 解析选项。{@code --game-arg} 可重复，值进 {@code gameArguments}；其余键只能出现一次，
     * 重复出现（除了 {@code --game-arg}）是用法错误——静默「后一个覆盖前一个」会让拼出来的命令行和调用者的意图不符。
     */
    private static Map<String, String> options(
            String[] args, List<String> gameArguments, List<String> jvmArguments) {
        Map<String, String> options = new LinkedHashMap<>();
        for (int index = 1; index < args.length; index++) {
            String argument = args[index];
            if (!argument.startsWith("--") || index + 1 >= args.length) {
                throw BootRefusal.refuse(BootCode.USAGE, "选项必须写成 --名字 值 的形式，收到: " + argument);
            }
            String name = argument.substring(2);
            String value = args[++index];
            if ("jvm-arg".equals(name)) {
                jvmArguments.add(value);
            } else if ("game-arg".equals(name)) {
                gameArguments.add(value);
            } else if (options.put(name, value) != null) {
                throw BootRefusal.refuse(BootCode.USAGE, "选项 --" + name + " 出现了两次，值分别是 "
                        + options.get(name) + " 与 " + value);
            }
        }
        return options;
    }

    private static String required(Map<String, String> options, String name) {
        String value = options.get(name);
        if (value == null) {
            throw BootRefusal.refuse(BootCode.USAGE, "缺少必需选项 --" + name + "\n" + USAGE);
        }
        return value;
    }

    /** 必需选项，且它必须是一条能解析的路径。 */
    private static Path requiredPath(Map<String, String> options, String name) {
        return pathOption(name, required(options, name));
    }

    /**
     * 选项值 → 路径。值不成形（Windows 上的 {@code <>:"|?*}、嵌入的 NUL 等）在这里就地变成用法错误。
     *
     * <p>为什么必须就地转：{@code Path.of} 抛的是 {@code InvalidPathException}（RuntimeException），
     * 而本类的 {@code run} 只接 {@code BootRefusal}——它会直接穿出 {@code main}，进程只剩一段栈、
     * 没有码、也没有判决行，退出码还是 JVM 的默认 {@code 1}，与「我们的引导链拒绝了」撞在一起。
     * 实测过一次：{@code --game-dir "C:/tmp/a|b"} 打出 {@code Exception in thread "main"} 且 rc=1。
     */
    private static Path pathOption(String name, String value) {
        try {
            return Path.of(value);
        } catch (InvalidPathException malformed) {
            throw refuseMalformedOption(name, value, malformed);
        }
    }

    /** 选项值 → 整数。读不懂就是用法错误，不许回落到默认值假装没发生。 */
    private static long numberOption(Map<String, String> options, String name, long fallback) {
        String value = options.get(name);
        if (value == null) {
            return fallback;
        }
        try {
            return Long.parseLong(value.strip());
        } catch (NumberFormatException unreadable) {
            throw refuseMalformedOption(name, value, unreadable);
        }
    }

    /** 值不成形时的唯一出口：带选项名与原文的用法错误。 */
    private static BootRefusal refuseMalformedOption(String name, String value, Throwable why) {
        return BootRefusal.refuse(BootCode.USAGE,
                "--" + name + " 的值不成形: 原文=<" + value + "> · " + why);
    }

    /**
     * 拒绝汇：stderr 一行 {@code 码: 证据}。
     *
     * <p>用法错误走 {@value #EXIT_USAGE}，其余走 {@value #EXIT_REFUSED}——两者的处置完全不同：
     * 前者是调用者把命令行写错了（一个字都还没读到制品），后者是我们读完制品之后的判决。
     * 合成一个码，脚本就只能去猜。
     */
    private static int refuseBootFailure(BootRefusal refusal, PrintStream err) {
        err.println(refusal.getMessage());
        return BootCode.USAGE.text().equals(refusal.code().text()) ? EXIT_USAGE : EXIT_REFUSED;
    }
}
