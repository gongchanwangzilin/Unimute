package dev.unimute.boot;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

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
 *   <li>{@value #EXIT_CHILD_FAILED} 子 JVM 非零退出，<b>且它的 stdout 里有 {@code Exception in thread "main"}</b>：
 *       它崩了。stderr 记 {@code CHILD_CRASH} 与首帧；</li>
 *   <li>{@value #EXIT_NO_DECISION} 子 JVM 非零退出，<b>但一条判决行都没有</b>：既没有
 *       {@code UNIMUTE_LAUNCH_REFUSED}/{@code REFUSED}，也没有异常行。那说明它<b>没跑起来</b>
 *       （classpath 写错、类找不到、参数被别处吞掉），<b>不许记成「被拒绝」</b>；</li>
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
    public static final int EXIT_NO_DECISION = 5;

    /**
     * 判读时保留的子进程 stdout 末尾行数。
     *
     * <p>为什么是「末尾」而不是全部：判决行与首帧都出现在收尾处；而一次真实启动的 stdout 是几万行，
     * 全留会把启动器自己的内存吃光。四条判决行（ENTRYPOINT、REFUSED、CHILD_* 前缀、UNIMUTE_CRASH）都在最后几百行内。
     */
    private static final int DECISION_TAIL_LINES = 400;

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
        PrintStream out = utf8(FileDescriptor.out);
        PrintStream err = utf8(FileDescriptor.err);
        // 也换掉 System.out/err：引导链里散着几处直接打印，日志的编码不能取决于「这一行走的是哪条流」。
        System.setOut(out);
        System.setErr(err);
        System.exit(run(args, out, err));
    }

    /**
     * 父进程自己的输出固定成 UTF-8，<b>不看控制台代码页</b>。
     *
     * <p>实测那一轮：日志里中文全是乱码，而字节本身是好的——{@code System.out} 按控制台代码页
     * （这台机器是 GBK）编码，读的人按 UTF-8 打开，于是「加载器把中文写坏了」和「读者解错了」长得一样。
     * 我们自己写的日志只有一种编码才对：UTF-8。
     */
    private static PrintStream utf8(FileDescriptor descriptor) {
        return new PrintStream(new FileOutputStream(descriptor), true, StandardCharsets.UTF_8);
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
            case "probe" -> probe(manifest, layout, target, options, out, err);
            case "entry-check" -> entryCheck(manifest, layout, target, options, out, err);
            case "classpath" -> printClasspath(out, CommandPlanner.plan(manifest, layout, target), target);
            case "headless-version" -> headlessVersion(manifest, layout, meta, versionId, target, out);
            case "run" -> execute(swapped(manifest, layout, target, options, gameArguments, extraJvmArguments).argv(),
                    layout.gameDirectory(), options, out, err, "RUN_COMMAND");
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
        ChildClasspath child = childClasspath(options);
        LaunchPlan plan = CommandPlanner.plan(manifest, layout, target,
                CommandPlanner.Entrypoint.replaceMainClass(manifest, entryClass)
                        .with(jvmArgumentsFor(manifest, options, extraJvmArguments), child.entries())
                        .withGameArguments(gameArguments));
        reportChildClasspath(plan.classpath(), child.inherited());
        return plan;
    }

    /** 子 JVM 的额外 classpath 条目 + 它是从哪儿继承来的（打印证据时要一起说清楚）。 */
    private record ChildClasspath(List<Path> entries, ParentClasspath.Inherited inherited) {}

    /**
     * 子 JVM 的额外 classpath 条目：入口 jar 在前，然后是<b>照抄父进程</b>的那一份（见 {@link ParentClasspath}）。
     *
     * <p>父进程能加载 {@link BootMain}，说明它脚下这套库可用；子 JVM 必须拿到同一套，
     * 否则 {@code boot:host-loader} 会在第一个 {@code ClassReader} 调用上以 {@code NoClassDefFoundError} 倒下，
     * 而日志里那个缺失的类明明就在 dist 的 {@code lib/} 里。
     */
    private static ChildClasspath childClasspath(Map<String, String> options) {
        LinkedHashSet<Path> entries = new LinkedHashSet<>();
        if (options.containsKey("entry-jar")) {
            entries.add(pathOption("entry-jar", options.get("entry-jar")).toAbsolutePath().normalize());
        }
        ParentClasspath.Inherited inherited = ParentClasspath.inherited();
        entries.addAll(inherited.entries());
        return new ChildClasspath(List.copyOf(entries), inherited);
    }

    /**
     * 把子 JVM 真的会拿到的那条 classpath 逐项打出来。
     *
     * <p>这一行是以后所有「依赖没上」类问题的判据：{@code entries=} 与 {@code inherited=} 对不上时，
     * 人能直接从日志里看出是哪一件没进去，而不用再猜「dist 里明明有」。
     * 跳过项照样打出来（0 条也说 0），不静默少算。
     */
    private static void reportChildClasspath(List<String> classpath, ParentClasspath.Inherited inherited) {
        int skipped = inherited.skipped().size();
        System.out.println("UNIMUTE_CHILD_CP entries=" + classpath.size()
                + " first=" + (classpath.isEmpty() ? "none" : classpath.get(0))
                + " source=" + inherited.source()
                + " inherited=" + inherited.entries().size()
                + " skipped=" + skipped
                + (skipped == 0 ? " reasons:none" : " reasons:" + String.join(",", inherited.skipped())));
        for (int index = 0; index < classpath.size(); index++) {
            System.out.println("UNIMUTE_CHILD_CP entry=" + (index + 1) + "/" + classpath.size()
                    + " path=" + classpath.get(index));
        }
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
            Map<String, String> options, PrintStream out, PrintStream err) throws IOException, InterruptedException {
        LaunchPlan plan = CommandPlanner.plan(manifest, layout, target,
                CommandPlanner.Entrypoint.replaceMainClass(manifest, MainClassProbe.class.getName())
                        .with(memoryArguments(options), List.of(ownClassesEntry())));
        List<String> argv = new ArrayList<>(plan.argv());
        argv.add(MainClassProbe.TARGET_FLAG);
        argv.add(manifest.mainClass());
        return execute(argv, layout.gameDirectory(), options, out, err, "PROBE_COMMAND");
    }

    /**
     * 入口接管见证：把 {@code mainClass} 换成 {@link UnimuteEntry} 并带上自检开关，验证「换入口」这条命令行
     * 真的以我们的类为入口起来了、参数按原样收到。自检不进 BootstrapLauncher，因此不会拉起客户端。
     */
    private static int entryCheck(
            VersionManifest manifest, LaunchLayout layout, LaunchTarget target,
            Map<String, String> options, PrintStream out, PrintStream err) throws IOException, InterruptedException {
        if (!options.containsKey("entry-jar")) {
            throw BootRefusal.refuse(BootCode.USAGE, "entry-check 需要 --entry-jar <入口 jar>：入口类必须真的在 -cp 上");
        }
        String entryClass = options.getOrDefault("entry", UnimuteEntry.class.getName());
        LaunchPlan plan = CommandPlanner.plan(manifest, layout, target,
                CommandPlanner.Entrypoint.replaceMainClass(manifest, entryClass)
                        .with(memoryArguments(options), List.of(pathOption("entry-jar", options.get("entry-jar")))));
        List<String> argv = new ArrayList<>(plan.argv());
        argv.add(UnimuteEntry.SELF_CHECK);
        return execute(argv, layout.gameDirectory(), options, out, err, "ENTRY_COMMAND");
    }

    /**
     * 起子进程，把它的结局翻成<b>三种互不混淆的非零结局</b>之一：拒绝 / 崩溃 / 没跑起来。
     *
     * <p><b>为什么必须看子进程的 stdout</b>：子进程非零退出时，退出码 {@code 1} 至少有两个来源——
     * 「引导链按条款拒绝」与「JVM 未捕获异常的默认码」，两者数值相同。只看退出码，脚本会把一次崩溃
     * 记成一次拒绝（或反过来），结论完全相反。判据必须是 stdout 里的<b>判决行</b>：
     *
     * <ul>
     *   <li>有 {@code UNIMUTE_LAUNCH_REFUSED code=…} 或 {@code REFUSED} 开头的行 → 拒绝，带那个码，退出码
     *       {@value #EXIT_REFUSED}；</li>
     *   <li>stdout 或 stderr 里有 {@code Exception in thread "main"} → 崩溃，打首帧，退出码 {@value #EXIT_CHILD_FAILED}；</li>
     *   <li>两条流都没有，但游戏目录下留下了原版崩溃报告（{@code crash-reports/crash-*.txt}）→ <b>它跑起来了然后崩了</b>，
     *       按崩溃处理，退出码 {@value #EXIT_CHILD_FAILED}。崩溃报告是「跑过」的证据，不是「没跑起来」；</li>
     *   <li>三者都没有 → <b>它没跑起来</b>（classpath 错、类找不到、参数被别处吞掉），退出码
     *       {@value #EXIT_NO_DECISION}。这一档绝不记成拒绝——「没判决行」与「被拒绝」在报表上是两件事。</li>
     * </ul>
     *
     * <p><b>两条流都要看</b>：JVM 的未捕获异常打在 stderr，我们自己的崩溃行打在 stdout。只看一条，
     * 一次真崩溃会被记成「没跑起来」（实测过）。所以 stdout 与 stderr 都接管、都逐行回显（输出仍是证据），
     * 各留最后若干行供判读。
     */
    private static int execute(
            List<String> argv, Path workingDirectory, Map<String, String> options,
            PrintStream out, PrintStream err, String label) throws IOException, InterruptedException {
        err.println(label + " " + new LaunchPlan(argv, "", List.of(), workingDirectory).render());
        long timeout = numberOption(options, "timeout", 120L);
        // 本次启动的下界：崩溃报告按文件时间挑，早于这一刻的一律不算——目录里通常还躺着上几轮的。
        long launchedAtMillis = System.currentTimeMillis();
        Process process = new ProcessBuilder(argv)
                .directory(workingDirectory.toFile())
                .start();
        Deque<String> stdoutTail = new ArrayDeque<>();
        Deque<String> stderrTail = new ArrayDeque<>();
        AtomicReference<IOException> stdoutFailure = new AtomicReference<>();
        AtomicReference<IOException> stderrFailure = new AtomicReference<>();
        Thread outPump = pump(process.getInputStream(), out, stdoutTail, stdoutFailure, "unimute-child-stdout");
        Thread errPump = pump(process.getErrorStream(), err, stderrTail, stderrFailure, "unimute-child-stderr");
        if (!process.waitFor(timeout, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            err.println("RUN_TIMEOUT: 子进程 " + timeout + " 秒内仍在运行，已强制结束（没有判决，不是失败判据；"
                    + "需要更长时间请调大 --timeout）");
            return EXIT_TIMEOUT;
        }
        // 子进程退出了，但管道里可能还有没读完的字节；等两条泵排空再判，否则末尾的判决行会被漏掉。
        long drainMillis = TimeUnit.SECONDS.toMillis(5);
        outPump.join(drainMillis);
        errPump.join(drainMillis);
        int childExit = process.exitValue();
        if (childExit == 0) {
            return EXIT_OK;
        }
        String refusal = firstLineStartingWith(stdoutTail, "UNIMUTE_LAUNCH_REFUSED code=");
        if (refusal == null) {
            refusal = firstLineStartingWith(stdoutTail, "REFUSED");
        }
        if (refusal != null) {
            err.println("CHILD_REFUSED exit=" + childExit + ": " + label + " 的子 JVM 按条款拒绝（" + refusal + "）");
            return EXIT_REFUSED;
        }
        // 未捕获异常由 JVM 打在 **stderr**，我们自己的崩溃行打在 stdout——两条都要看，
        // 只看一条会把「崩了」记成「没跑起来」（实测过：子进程抛异常，stdout 一行都没有）。
        String thrown = firstLineContaining(stdoutTail, "Exception in thread \"main\"");
        if (thrown == null) {
            thrown = firstLineContaining(stderrTail, "Exception in thread \"main\"");
        }
        if (thrown != null) {
            String frame = firstLineContaining(stderrTail, "	at ");
            if (frame == null) {
                frame = firstLineContaining(stdoutTail, "	at ");
            }
            err.println("CHILD_CRASH exit=" + childExit + ": " + label + " 的子 JVM 抛了未捕获异常；首行=" + thrown
                    + " 首帧=" + frame);
            return EXIT_CHILD_FAILED;
        }
        return refuseNoDecision(label, childExit, workingDirectory, launchedAtMillis, stdoutTail, stderrTail,
                stdoutFailure.get(), stderrFailure.get(), err);
    }

    /**
     * 「子进程非零退出，但两条流里都没有判决行」的唯一出口。
     *
     * <p>读流本身失败时（{@link BootCode#CHILD_STREAM_UNREADABLE}）也必须走这里，而且要把那条失败写进
     * 这一行里：那样「我们没读到」与「它没写」在报表上才分得开——两者的处置完全不同
     * （一个是我们的观察坏了，一个是子进程根本没跑起来）。
     */
    private static int refuseNoDecision(
            String label, int childExit, Path workingDirectory, long launchedAtMillis,
            Deque<String> stdoutTail, Deque<String> stderrTail,
            IOException stdoutFailure, IOException stderrFailure, PrintStream err) {
        String unreadable = describeStreamFailures(stdoutFailure, stderrFailure);
        // 崩溃报告是「跑起来了然后崩了」的证据，不是「没跑起来」。两份流里都没有异常行时它必须被先看一眼，
        // 否则一次真崩溃会被记成「命令行写错了」——两者要查的地方完全不同。
        String crashReport = crashReportIn(workingDirectory, launchedAtMillis, err);
        if (crashReport != null) {
            err.println("CHILD_CRASH_REPORT exit=" + childExit + " stop=child-exit crash_source=game: " + label
                    + " 的子 JVM 非零退出且两份流里没有异常行，但游戏目录留下了崩溃报告 " + crashReport);
            return EXIT_CHILD_FAILED;
        }
        err.println("CHILD_NO_DECISION exit=" + childExit + " stop=child-exit crash_source=none: " + label
                + " 的子 JVM 非零退出；stdout 里没有 UNIMUTE_LAUNCH_REFUSED/REFUSED，两份流里没有"
                + " Exception in thread \"main\"，crash-reports 下也没有崩溃报告——"
                + "按「没跑起来」处理（先查命令行与 classpath，不要记成被拒绝）。"
                + (unreadable.isEmpty() ? "" : "读流失败=" + unreadable + "（判决可能就在没读到的那一段里）。")
                + " stdout 末尾=" + stdoutTail + " stderr 末尾=" + stderrTail);
        return EXIT_NO_DECISION;
    }

    /**
     * 游戏目录下第一份原版崩溃报告的文件名；一份都没有返回 {@code null}。
     *
     * <p>「没读到目录」与「目录里没有」必须分开：读不到时**当场印一行**说不出来，再返回 {@code null}——
     * 那一行是给读报表的人的：一个说明我们的观察坏了，一个说明这次真的没跑起来，两者处置完全不同。
     */
    private static String crashReportIn(Path workingDirectory, long launchedAtMillis, PrintStream err) {
        File dir = workingDirectory.resolve("crash-reports").toFile();
        File[] reports = dir.listFiles(file -> file.isFile() && file.getName().startsWith("crash-")
                && file.getName().endsWith(".txt"));
        if (reports == null) {
            err.println("CRASH_REPORTS_UNREADABLE dir=" + dir
                    + "（读不到不等于没有崩溃报告；这一档仍按未判决处理，但先修这个目录的权限/存在性）");
            return null;
        }
        // 取**本次启动之后**生成的那份里最新的一个。取目录第一只的话，第七轮就把第五轮那份报了出来
        // （`03.59.36` 对本次的 `05.17.59`）——报告引用错位会让查崩溃的人去读一次与此无关的栈。
        File newest = null;
        int stale = 0;
        for (File report : reports) {
            if (report.lastModified() < launchedAtMillis) {
                stale++;
                continue;
            }
            if (newest == null || report.lastModified() > newest.lastModified()) {
                newest = report;
            }
        }
        if (newest == null) {
            if (stale > 0) {
                err.println("CRASH_REPORT_STALE_IGNORED dir=" + dir + " 历史报告=" + stale
                        + " 份，全部早于本次启动（" + launchedAtMillis + "）——它们不证明这次崩过");
            }
            return null;
        }
        return newest.getName();
    }

    /** 两条流的失败合成一句；都没有就是空串（0 条也要说得出来，而不是留白）。 */
    private static String describeStreamFailures(IOException stdoutFailure, IOException stderrFailure) {
        StringBuilder described = new StringBuilder();
        if (stdoutFailure != null) {
            described.append("stdout: ").append(stdoutFailure);
        }
        if (stderrFailure != null) {
            if (!described.isEmpty()) {
                described.append("；");
            }
            described.append("stderr: ").append(stderrFailure);
        }
        return described.toString();
    }

    /**
     * 读流失败的唯一出口：记进 {@code failure}（判读那一步会消费它），并打一行带码的证据。
     *
     * <p>名字必须是 {@code refuse*}：静态检查认的提出路只有「抛出」或「交给以 {@code refuse} <b>前缀</b>
     * 命名 / 名字恰为 {@code reportDefect} 的汇」。上一版叫 {@code reportDefectStream}，看着沾亲带故，
     * 规则里却是**精确匹配**——于是这一处被判成「静默处理」，而它其实一直是那条带上游的出路。
     */
    private static void refuseStreamUnreadable(
            PrintStream echo, String name, IOException unreadable, AtomicReference<IOException> failure) {
        failure.compareAndSet(null, unreadable);
        echo.println("CHILD_STREAM_UNREADABLE code=" + BootCode.CHILD_STREAM_UNREADABLE.text()
                + " stream=" + name + " reason=" + unreadable);
    }

    /** 起一条泵：逐行回显某一条流，并把最后若干行留在 {@code tail} 里供判读。 */
    private static Thread pump(java.io.InputStream stream, PrintStream echo, Deque<String> tail,
            AtomicReference<IOException> failure, String name) {
        Thread thread = new Thread(() -> {
            try (BufferedInputStream bytes = new BufferedInputStream(stream)) {
                ByteArrayOutputStream line = new ByteArrayOutputStream();
                int next;
                while ((next = bytes.read()) >= 0) {
                    if (next == '\n') {
                        emitChildLine(echo, tail, line.toByteArray());
                        line.reset();
                    } else {
                        line.write(next);
                    }
                }
                if (line.size() > 0) {
                    emitChildLine(echo, tail, line.toByteArray());
                }
            } catch (IOException unreadable) {
                // 读不动这条流：不是「忽略」，是一条带码的事实——记进 failure，由判读那一步消费。
                // 判读据此把结论落进 EXIT_NO_DECISION 并在那一行里写出读流失败（见 refuseNoDecision）。
                refuseStreamUnreadable(echo, name, unreadable, failure);
            }
        }, name);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    /** 一条子进程输出行：回显并留进末尾窗口。行尾的 {@code \r}（Windows 的 {@code \r\n}）不进正文。 */
    private static void emitChildLine(PrintStream echo, Deque<String> tail, byte[] bytes) {
        int length = bytes.length;
        if (length > 0 && bytes[length - 1] == '\r') {
            length--;
        }
        String line = decodeChildLine(bytes, length);
        echo.println(line);
        synchronized (tail) {
            tail.addLast(line);
            while (tail.size() > DECISION_TAIL_LINES) {
                tail.removeFirst();
            }
        }
    }

    /**
     * 子进程输出的一行怎么解码：<b>先按 UTF-8，解不动再按本机编码</b>（{@code native.encoding}）——两个方向都必须能读。
     *
     * <p>子 JVM 的输出编码不由我们单方面决定：我们自己那几行（{@code UNIMUTE_*}）在带
     * {@code -Dstdout.encoding=UTF-8} 时是 UTF-8，而游戏里的日志框架跟着控制台代码页走，
     * 模组名里的中文往往按 GBK 落字节。上一版固定按 UTF-8 解，那几行整行变成 U+FFFD，
     * 于是「加载器把中文写坏了」与「我们解错了」在日志里分不开。
     *
     * <p>判据是严格解码会不会留下替换字符 U+FFFD：GBK 字节凑成合法 UTF-8 序列的概率极低，
     * 所以「有替换字符 ⇒ 不是 UTF-8」这个判断在真机上稳定；反过来（合法 UTF-8 被当成 GBK 解）
     * 不会发生，因为我们只在 UTF-8 失败后才退回。判决行本身是 ASCII，两种解都还原成原文，
     * 因此这条降级<b>不会影响任何判读</b>，只影响中文是否可读。
     */
    static String decodeChildLine(byte[] bytes, int length) {
        return decodeChildLine(bytes, length, nativeChildCharset());
    }

    /** 同上，退回用的字符集由调用方给：用例用它钉住「UTF-8 优先、解不动才退回」这两条分支。 */
    static String decodeChildLine(byte[] bytes, int length, Charset fallback) {
        String utf8 = new String(bytes, 0, length, StandardCharsets.UTF_8);
        return utf8.indexOf('\uFFFD') >= 0 ? new String(bytes, 0, length, fallback) : utf8;
    }

    /**
     * 退回时用的字符集：<b>本机编码（{@code native.encoding}），不是 JVM 默认字符集</b>。
     *
     * <p>这两者在 JDK 18+ 上通常<b>不是一回事</b>：JEP 400 把 {@code Charset.defaultCharset()} 固定成 UTF-8，
     * 而控制台/系统区域给出的编码仍然是 {@code native.encoding}（Windows 中文系统上是 {@code GBK}）。
     * 拿默认字符集做退回，退回的那一步解的还是 UTF-8——替换字符一个不少，等于没修，而调用点看起来「有兜底」。
     */
    static Charset nativeChildCharset() {
        return nativeChildCharset(System.getProperty("native.encoding"));
    }

    /** 取值这一步单独可测：属性缺席或名字不认识时退回 UTF-8，而不是让一条日志行把整个泵打挂。 */
    static Charset nativeChildCharset(String nativeEncoding) {
        return nativeEncoding != null && Charset.isSupported(nativeEncoding)
                ? Charset.forName(nativeEncoding) : StandardCharsets.UTF_8;
    }

    private static String firstLineStartingWith(Deque<String> tail, String prefix) {
        synchronized (tail) {
            return tail.stream().filter(line -> line.startsWith(prefix)).findFirst().orElse(null);
        }
    }

    private static String firstLineContaining(Deque<String> tail, String marker) {
        synchronized (tail) {
            return tail.stream().filter(line -> line.contains(marker)).findFirst().orElse(null);
        }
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
            // **就地转绝对路径**，按调用方那一刻的工作目录解一次。
            // 理由不是美观：子 JVM 是用 `directory(gameDirectory)` 起的，于是 `-cp` 里的相对条目
            // 由它在**游戏目录**里解，而不是在我们这里。JVM 遇到不存在的 classpath 条目是静默丢弃，
            // 症状于是变成「入口类加载不到」——离真因（一个相对路径）隔了整整一层。
            // 实测过：`--entry-jar dist/unimute-boot-0.1.0.jar` 让子进程的 -cp 指向
            // `<gameDir>/dist/…`，jar 不存在，`dev.unimute.boot.UnimuteEntry` 根本进不去。
            return Path.of(value).toAbsolutePath();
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
