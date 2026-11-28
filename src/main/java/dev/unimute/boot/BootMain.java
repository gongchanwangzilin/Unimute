package dev.unimute.boot;

import java.io.IOException;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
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
 *   <li>{@code run}：把命令行真的跑起来（{@code --entry} 可换入口），超时由 {@code --timeout} 兜住。</li>
 * </ul>
 *
 * <p>退出码：{@value #EXIT_OK} 成功；{@value #EXIT_REFUSED} 引导链拒绝（stderr 一行 {@code 码: 证据}）；
 * {@code probe} 子命令另外把见证进程自己的退出码透传出来。
 */
public final class BootMain {

    public static final int EXIT_OK = 0;
    public static final int EXIT_REFUSED = 1;

    private static final String DEFAULT_VERSION = "1.20.1-47.4.28";

    private static final String USAGE = """
            用法: java -cp <classpath> dev.unimute.boot.BootMain <plan|swap|probe|entry-check|run> --meta <dir> --game-dir <dir> [选项]
              --meta <dir>         meta 根目录（含 versions/ libraries/ natives/ assets/ java_versions/）
              --game-dir <dir>     本次启动的工作目录（--gameDir），必须已存在；不会替你创建
              --version <id>       版本 id，默认 %s
              --java <exe>         显式指定 java；不给则从 meta/java_versions 里按版本要求挑
              --assets <dir>       资源目录，默认 <meta>/assets
              --entry <class>      swap / entry-check 用的入口类，默认 dev.unimute.boot.UnimuteEntry
              --entry-jar <path>   swap / entry-check 追加到 -cp 的入口 jar
              --timeout <seconds>  probe / entry-check 等待子进程的上限，默认 120
            """.formatted(DEFAULT_VERSION);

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
        Map<String, String> options = options(args);
        Path meta = Path.of(required(options, "meta"));
        String versionId = options.getOrDefault("version", DEFAULT_VERSION);
        Path json = meta.resolve("versions").resolve(versionId).resolve(versionId + ".json");
        if (!Files.isRegularFile(json)) {
            throw BootRefusal.refuse(BootCode.VERSION_JSON_MISSING, "版本 json 不存在: " + json);
        }
        VersionManifest manifest = VersionManifest.read(json);
        LaunchTarget target = LaunchTarget.current();
        LaunchLayout layout = new LaunchLayout(
                meta,
                javaExecutable(options, meta, manifest, target),
                Path.of(required(options, "game-dir")),
                Path.of(options.getOrDefault("assets", meta.resolve("assets").toString())),
                LaunchLayout.Auth.offlinePlaceholder());

        return switch (args[0]) {
            case "plan" -> printPlan(out, CommandPlanner.plan(manifest, layout, target));
            case "swap" -> printPlan(out, swapped(manifest, layout, target, options));
            case "probe" -> probe(manifest, layout, target, options, err);
            case "entry-check" -> entryCheck(manifest, layout, target, options, err);
            case "run" -> execute(swapped(manifest, layout, target, options).argv(),
                    layout.gameDirectory(), options, err, "RUN_COMMAND");
            default -> throw BootRefusal.refuse(BootCode.USAGE, "不认识的子命令 " + args[0] + "\n" + USAGE);
        };
    }

    private static int printPlan(PrintStream out, LaunchPlan plan) {
        out.println(plan.render());
        return EXIT_OK;
    }

    private static LaunchPlan swapped(
            VersionManifest manifest, LaunchLayout layout, LaunchTarget target, Map<String, String> options) {
        String entryClass = options.getOrDefault("entry", UnimuteEntry.class.getName());
        List<Path> entryJars = options.containsKey("entry-jar") ? List.of(Path.of(options.get("entry-jar"))) : List.of();
        return CommandPlanner.plan(manifest, layout, target,
                CommandPlanner.Entrypoint.replaceMainClass(manifest, entryClass).with(List.of(), entryJars));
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
                        .with(List.of(), List.of(ownClassesEntry())));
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
                        .with(List.of(), List.of(Path.of(options.get("entry-jar")))));
        List<String> argv = new ArrayList<>(plan.argv());
        argv.add(UnimuteEntry.SELF_CHECK);
        return execute(argv, layout.gameDirectory(), options, err, "ENTRY_COMMAND");
    }

    /** 起子进程并透传它的退出码；超时则强制结束并拒绝。stdout/stderr 直接接到本进程，输出就是证据。 */
    private static int execute(
            List<String> argv, Path workingDirectory, Map<String, String> options,
            PrintStream err, String label) throws IOException, InterruptedException {
        err.println(label + " " + new LaunchPlan(argv, "", List.of(), workingDirectory).render());
        Process process = new ProcessBuilder(argv)
                .directory(workingDirectory.toFile())
                .inheritIO()
                .start();
        long timeout = Long.parseLong(options.getOrDefault("timeout", "120"));
        if (!process.waitFor(timeout, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw BootRefusal.refuse(BootCode.ENTRYPOINT_UNREACHABLE,
                    "子进程 " + timeout + " 秒内没有退出，已强制结束（超时是上限，不是失败判据；需要更长时间请调大 --timeout）");
        }
        return process.exitValue();
    }

    private static Path javaExecutable(
            Map<String, String> options, Path meta, VersionManifest manifest, LaunchTarget target) {
        if (options.containsKey("java")) {
            return JavaRuntime.requireExecutable(Path.of(options.get("java")));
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

    private static Map<String, String> options(String[] args) {
        Map<String, String> options = new LinkedHashMap<>();
        for (int index = 1; index < args.length; index++) {
            String argument = args[index];
            if (!argument.startsWith("--") || index + 1 >= args.length) {
                throw BootRefusal.refuse(BootCode.USAGE, "选项必须写成 --名字 值 的形式，收到: " + argument);
            }
            options.put(argument.substring(2), args[++index]);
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

    /** 拒绝汇：stderr 一行 {@code 码: 证据}，退出码 {@value #EXIT_REFUSED}。 */
    private static int refuseBootFailure(BootRefusal refusal, PrintStream err) {
        err.println(refusal.getMessage());
        return EXIT_REFUSED;
    }
}
