package dev.unimute.boot;

import dev.unimute.boot.ui.BootFailure;
import dev.unimute.boot.ui.BootFailureWindow;
import dev.unimute.boot.ui.BootProgress;
import dev.unimute.boot.ui.BrandPack;
import dev.unimute.boot.ui.WindowTitle;
import dev.unimute.boot.watchdog.Watchdog;
import java.io.IOException;
import java.nio.file.Path;
import dev.unimute.boot.launchchoice.LaunchChoiceWindow;
import dev.unimute.host.HostLauncher;
import dev.unimute.host.LaunchChoice;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 「把原加载器入口换成我们入口」的骨架：命令行里的 {@code mainClass} 由版本 json 的
 * {@code cpw.mods.bootstraplauncher.BootstrapLauncher} 换成这个类，其余参数一个不改地透传。
 *
 * <p><b>参数透传</b>：JVM 会把 json {@code arguments.game} 那一串（{@code --username ... --launchTarget forgeclient}）
 * 原样交给 {@code main(String[])}，这里把这些实参原封不动再交给 BootstrapLauncher.main。参数不解析、不重排、
 * 不增删——任何「顺手补一个参数」都会让两条启动路径的行为出现分叉。
 *
 * <p><b>为什么不是简单改个字符串就完事</b>：
 * <ol>
 *   <li>BootstrapLauncher 在 {@code -p} 模块路径上，是已解析的命名模块。我们的入口在 classpath 上，
 *       只能通过 {@link BootLayerClasses} 走 {@code Class.forName(Module, name)} 拿到它，而且依赖
 *       {@code --add-modules ALL-MODULE-PATH} 已经把它解析进了启动层；</li>
 *   <li>BootstrapLauncher 读不到 {@code -DlegacyClassPath} 时回落到 {@code java.class.path}，也就是 {@code -cp}
 *       的那一串。我们的 jar 一旦加进 {@code -cp}，它就会被当成 legacy 模块参与模块层构造，除非把文件名
 *       加进 {@code -DignoreList}（模板里这一项是 {@code -DignoreList=...,${version_name}.jar}）；</li>
 *   <li>因此这个类不改 classpath、不改 {@code -DignoreList}：它只做「换入口 + 透传」，classpath 与
 *       ignoreList 的调整由 {@link CommandPlanner.Entrypoint} 在拼命令行时显式追加，两件事分开看得到。</li>
 * </ol>
 *
 * <p>{@value #SELF_CHECK} 是本类的自检开关：带上它时只打印「我是入口、我收到了哪些参数」就退出，
 * 用来证明 JVM 真的以这个类为入口起来了，而不需要把客户端 GUI 跑起来。
 */
public final class UnimuteEntry {

    /** 拒绝时的退出码：与 {@code BootMain} 的 {@code EXIT_REFUSED} 同一个数。 */
    private static final int EXIT_REFUSED = 1;

    /**
     * 加载器自身崩溃时的退出码：仓库那张表里 {@code 3} 就是「加载器崩溃」，与拒绝的 {@code 1} 分开。
     *
     * <p>分开是有代价的：JVM 未捕获异常的默认码也是 {@code 1}，所以「拒绝」与「我们崩了」曾经只能是同一个数，
     * 读密码的人必须再看 stdout 有没有判决行。崩溃走 {@code 3} 之后这两件事在退出码上就分得开，
     * 但**不因此免掉「三项同看」**——{@code 3} 也可能是别的进程给的，判决行与 {@code Exception in thread} 照样要查。
     */
    private static final int EXIT_CRASHED = 3;

    /**
     * 决定好退出码之后再给关闭钩子这么多毫秒。到点还没退就 {@code halt}。
     *
     * <p>实测过不设上限的后果：{@code LoaderMain} 在 {@code OutOfMemoryError} 之后打了异常首行，
     * 进程又挂了近 15 分钟才消失——{@code System.exit} 会跑关闭钩子，而钩子里等在 AWT / 游戏线程上就再也
     * 回不来。加载屏自己还注册了一个关闭钩子（{@code BootProgress}），它也要在这里被兜住。
     * 验收判据是「异常首行到进程退出 ≤ 10 秒」，所以这个窗口必须是常数、不许按环境伸缩。
     */
    static final long EXIT_GRACE_MILLIS = 5_000L;

    /** 自检开关：只报告接管事实与收到的参数，然后正常退出。 */
    public static final String SELF_CHECK = "--unimute-selfcheck";

    /**
     * 玩家的严格模式开关：缺口逐条打印、继续加载是默认；带这个 flag 才中止。
     *
     * <p><b>它必须由这里解析并一路传下去，不能让宿主自己推。</b>严格与否是玩家的选择，
     * 而「这份配置要求至少几处匹配」是模组的声明——宿主从别的数去推就等于替玩家做了决定，
     * 结局是整件被拒，而日志里只会写「缺口」，写不出「谁开的严格模式」。
     */
    public static final String STRICT = "--strict";

    /**
     * 引导链把「原版 profile 的 mainClass 是谁」用这个系统属性传进来。
     *
     * <p>我们的入口替换掉了命令行上的 {@code mainClass}，被替换掉的那个名字就只能这样传——原版 profile 的类
     * 在 classpath 上，Forge 的 bootstrap 在 {@code -p} 模块层里，两条路都要能走。
     */
    public static final String BOOTSTRAP_MAIN_PROPERTY = "unimute.bootstrap.main";

    /**
     * 品牌串的系统属性名：{@code Unimute <launcherVersion> (<mcVersion>)}。
     *
     * <p>主菜单左下角、窗口标题、崩溃报告都该是这一串。宿主的
     * {@code ClientBrandRetriever} 直接读这个属性即可，不必自己解析命令行——
     * 两处各算一遍就会在两处各错一次。
     */
    public static final String BRAND_PROPERTY = "unimute.brand";

    private UnimuteEntry() {}

    /**
     * 进程唯一出口：先按真实结局拿到退出码，再交给 {@link #leave}。
     *
     * <p>三条边界：参数原样透传（不筛不改不补）；不给接缝套 try-with-resources（加载器要活到游戏结束）；
     * 接缝的三个码原样打到 stdout 并给非零退出码，不裹成「加载器自身崩溃」。
     *
     * <p><b>退出码在这里定，不许交给 JVM 的默认处理器</b>：默认处理器给的码是 {@code 1}，
     * 与「按条款拒绝」同一个数；而 {@code main} 正常返回、进程里还剩非守护线程时更是根本不退。
     * 两条都在 {@code boot/**} 这一侧收口——与宿主那一侧（{@code host/**} 保证不留下拖着进程的
     * 非守护线程）分工明确：那边管线程，这边管退出码与「一定退得掉」。
     *
     * <p><b>正文不再委派原版 {@code Main}</b>（见 {@link #run}）：以前那样做的后果是实测过的——
     * 游戏起来了，但注入管线一次都没执行（{@code injection applied} 0 条、零个 {@code UI_BUTTON_*} 码），
     * 起游戏的其实是原版类加载器。接缝把客户端主类放进<b>我们自己的类加载器</b>里解析与定义，
     * TCCL 覆盖整条游戏生命周期。
     */
    public static void main(String[] args) {
        int code;
        try {
            code = run(args);
        } catch (Throwable broken) {
            // 走到这里说明连 run 自己的三层 catch 都没留住（例如参数解析一半、BootProgress 都还没建起来）。
            // 仍然按崩溃处置：给出码、给首帧，然后照常走唯一出口。
            code = refuseBeforeRun(broken, args);
        }
        leave(code);
    }

    /** {@code main} 的正文：每个结局都<b>返回</b>退出码，不在这里调 {@code System.exit}——出口只有一个。 */
    private static int run(String[] rawArgs) throws IOException {
        // `--headless` 是**我们自己的**开关，先摘掉再往下传：游戏那边不认识它，留在参数里迟早有一天会撞上。
        String[] args = HeadlessMode.parse(rawArgs);
        // 只解析这一次：自证行与接缝拿到的是同一个对象，两处各解析一遍就会有两个判据。
        StrictMode strict = StrictMode.of(Arrays.asList(args));
        if (Arrays.asList(args).contains(SELF_CHECK)) {
            report(args, strict);
            return 0;
        }
        Path gameDirectory = Path.of(valueAfter(args, "--gameDir"));
        // 看门狗第一件事就起来：卡死发生在任何一步，而这一行之前我们已经没有别的线程能留证据了。
        Watchdog.start(gameDirectory);
        Watchdog.stage(Watchdog.STAGE_ARGUMENTS, "gameDir=" + gameDirectory, 0);
        LaunchRequest request;
        try {
            assertVanillaTargetDeclared();
            request = LaunchRequest.resolve(gameDirectory);
        } catch (BootRefusal refusal) {
            return refuse(gameDirectory, kindOf(refusal.code().text()), refusal.code().text(),
                    refusal.detail(), refusal, Optional.empty());
        } catch (IOException unreadable) {
            return refuse(gameDirectory, BootFailure.Kind.REFUSED,
                    BootCode.MODS_DIRECTORY_UNREADABLE.text(), String.valueOf(unreadable), unreadable,
                    Optional.empty());
        } catch (Throwable broken) {
            return refuse(gameDirectory, BootFailure.Kind.CRASHED, BootFailure.codeOf(broken),
                    BootFailure.detailOf(broken, "gameDir=" + gameDirectory), broken, Optional.empty());
        }
        // 首屏第一行就答「这是哪一版」：标题里的构建戳与这一行同源，二者对不上就是有人改了其一。
        System.out.println(BuildStamp.line());
        Watchdog.stage(Watchdog.STAGE_ARGUMENTS, request.describe(), 0);
        Watchdog.note("mods", request.modJars().size() + " 个");
        Watchdog.note("hostJar", String.valueOf(request.hostJar()));
        Watchdog.note("mappings", String.valueOf(request.mappings()));
        Watchdog.note("libraries", request.libraries().size() + " 个");
        int exit;
        try (BootProgress progress = BootProgress.open(versionString(args), gameDirectory)) {
            progress.begin(gameDirectory, request.modJars());
            System.out.println(request.describe());
            // 真启动这一行才每次都打（`report(...)` 只在 `--unimute-selfcheck` 那条路上跑），
            // 所以玩家的 `--strict` 必须在这里出现一次，否则「加了没生效」在日志上仍是空的。
            System.out.println("UNIMUTE_LAUNCH asm version=" + asmVersion()
                    + " strict=" + strict.enabled() + " source=" + strict.source());
            System.out.println("UNIMUTE_VERSION version=" + BuildStamp.version()
                    + " source=" + BuildStamp.versionSource()
                    + " jar=" + BuildStamp.origin()
                    + " property=" + System.getProperty("minecraft.launcher.version", "absent"));
            // 窗口标题由游戏自己按 `minecraft.launcher.version` 拼（我们改名那条路只在门闩开了之后覆盖它）。
            // 那一格是父进程渲染 `launcher_version` 占位符时写进来的；父进程跑 classes 目录就没有 manifest，
            // 于是传下来的是回退值 `0.0.0-unversioned`——第二十轮实测正是这样：`UNIMUTE_VERSION` 读到
            // manifest 的 `0.1.0-beta1`，标题却是回退值。这里用本进程的产物自证把它纠正过来。
            if (BuildStamp.UNVERSIONED.equals(System.getProperty("minecraft.launcher.version", BuildStamp.UNVERSIONED))) {
                System.setProperty("minecraft.launcher.version", BuildStamp.version());
            }
            brandTheClient(versionString(args), gameDirectory);
            exit = launch(request, args, progress, gameDirectory, strict);
        }
        return exit;
    }

    /**
     * 决定好退出码之后的唯一动作：给关闭钩子一个有上限的窗口，然后退出。
     *
     * <p>那条守护线程是**保险**而不是主路：正常情形下 {@code System.exit} 立刻收工；它只在关闭钩子
     * 或某个非守护线程把进程拖住时兜底，用同一个退出码 {@code halt}。同一时刻只有一条退出路径，
     * 不出现「两个出口各说一个码」。
     */
    private static void leave(int code) {
        System.out.flush();
        System.err.flush();
        Thread guard = new Thread(() -> {
            try {
                Thread.sleep(EXIT_GRACE_MILLIS);
            } catch (InterruptedException interrupted) {
                // 恢复中断位，然后**照常往下走 halt**。这条线程的职责是「到点必退」：被中断就 return，
                // 等于把「退出码已定却挂在关闭钩子上」重新变回无上限——那正是它存在的原因。
                // 也不给任何默认值：这里没有「默认继续」这种结局，只有「退」这一种。
                // 但中断是一次外部动作，只恢复中断位等于把它吞掉，所以照例记一条带码的证据再退。
                Thread.currentThread().interrupt();
                refuseExitGuardInterrupted(code, interrupted);
            }
            Runtime.getRuntime().halt(code);
        }, "unimute-exit-guard");
        guard.setDaemon(true);
        guard.start();
        System.exit(code);
    }

    /**
     * 退出兜底线被打断：记一条带码的证据，退出码一个字节都不改。
     *
     * <p>为什么不按中断退出：这条线程存在的前提是「退出码已定就必须退」，谁打断它都不改变那个事实；
     * 但「谁打断的」是一次可数的事件，只在心里恢复一下中断位，等于让「退出被谁提前了」在日志里不存在。
     *
     * <p>证据走**另一条守护线程**，不在这条线程上直接打印：兜底线存在的理由是「进程被挂住时也要退」，
     * 而挂住的地方往往正是 stdout（管道没人读、管道满）。在这里同步 {@code println} 等于让证据去堵它
     * 本来要救的那条路。写不出来就随 {@code halt} 一起消失——宁可少一条证据，不可少一次退出。
     */
    private static void refuseExitGuardInterrupted(int code, InterruptedException interrupted) {
        String line = "UNIMUTE_EXIT_GUARD_INTERRUPTED code=" + BootCode.EXIT_GUARD_INTERRUPTED.text()
                + " exit=" + code + " reason=" + interrupted;
        Thread evidence = new Thread(() -> System.out.println(line), "unimute-exit-guard-evidence");
        evidence.setDaemon(true);
        evidence.start();
    }

    /**
     * {@code run} 之外的兜底：连 gameDir 都可能还没解析出来。
     *
     * <p><b>硬约束（代码级，不是风格）：这条兜底里不许出现任何可能抛的调用。</b>
     * 具体就是 {@code Path.of} / {@code Paths.get}（坏路径就抛 {@code InvalidPathException}）、
     * {@code List.of(...)} 与 {@code Map.of(...)}（元素为 null 就抛 NPE）、{@code URL#toURI()} 与
     * {@code Path#toRealPath}（受检异常）、任何 {@code Files.*} 写操作（目录不在、没权限）。
     * 要拼证据就只用字符串。理由：兜底之所以被调用，就是因为已经有东西抛过一次；
     * <b>兜底自己抛出一次，整个退出语义就归零</b>——异常从 {@code main} 漏出去、JVM 默认处理器接管、
     * 非守护线程把进程拖住，而且是「越接近崩溃越不灵」的那种失效。
     *
     * <p>实测两次：第一次在兜底里拿 {@code Path.of} 去解析那个坏掉的 {@code --gameDir}，同一个
     * {@code InvalidPathException} 又抛了一次，进程 40 秒没退；这正是本类要消灭的形态。
     *
     * <p>所以顺序是死的：**先把退出码定下来**，证据能落就落，落不下去也只打印、不改码。
     */
    private static int refuseBeforeRun(Throwable broken, String[] args) {
        int code = EXIT_CRASHED;
        try {
            Optional<Path> fromArgs = gameDirectoryOf(args);
            Path gameDirectory = fromArgs.orElseGet(() -> Path.of("").toAbsolutePath());
            if (fromArgs.isEmpty()) {
                System.out.println("UNIMUTE_LAUNCH_REFUSED code=" + BootFailure.codeOf(broken)
                        + " detail=连 --gameDir 都没解析出来；证据落在当前目录 " + gameDirectory);
            }
            return refuse(gameDirectory, BootFailure.Kind.CRASHED, BootFailure.codeOf(broken),
                    BootFailure.detailOf(broken, "在确定 gameDir 之前抛出；args=" + Arrays.toString(args)),
                    broken, Optional.empty());
        } catch (Throwable meanwhile) {
            return refuseEmergency(broken, meanwhile);
        }
    }

    /**
     * 兜底路径自己也失败时的最后一站：码已经定了（崩溃），能打几条证据就打几条。
     *
     * <p>这里**不再尝试任何可能失败的动作**——不建目录、不写文件、不解析路径：只剩 {@code println}。
     * 打不出来也不影响退出码，因为退出码在进来之前就定了。
     */
    private static int refuseEmergency(Throwable broken, Throwable meanwhile) {
        System.out.println("UNIMUTE_CRASH source=emergency code=" + BootFailure.codeOf(broken)
                + " first-frame=" + BootFailure.deepestLine(broken, "")
                + " fallback-failed=" + meanwhile);
        System.out.flush();
        return EXIT_CRASHED;
    }

    /**
     * 命令行里的 {@code --gameDir}；没给、给空、或者根本不是一条合法路径，都是缺席。
     *
     * <p>「不合法」和「没给」在这里是同一个结局（都不给调用方一个可用的目录），但两者都**不许静默**：
     * 前者打一行带原文的拒绝，后者由调用方明说「连 gameDir 都没解析出来」。
     */
    private static Optional<Path> gameDirectoryOf(String[] args) {
        String value = valueAfter(args, "--gameDir");
        if (value.isBlank() || value.equals("<absent>")) {
            return Optional.empty();
        }
        try {
            return Optional.of(Path.of(value));
        } catch (java.nio.file.InvalidPathException unparsable) {
            return refuseUnparsableGameDirectory(value, unparsable);
        }
    }

    /** {@code --gameDir} 解析不出来时的那一行：原文照抄，不让调用方以为「没给」。 */
    private static Optional<Path> refuseUnparsableGameDirectory(String value, Throwable unparsable) {
        System.out.println("UNIMUTE_LAUNCH_REFUSED code=" + BootCode.USAGE.text()
                + " detail=--gameDir 不是一条合法路径: 原文=<" + value + "> · " + unparsable);
        System.out.flush();
        return Optional.empty();
    }

    /**
     * 门面是我们的：窗口标题 + 加载屏那张图。
     *
     * <p>两件事都必须在游戏起来<b>之前</b>挂上：标题那一件是等窗口出现（守护线程，找到就改，找不到就留一行证据），
     * 换皮包那一件是往游戏目录里落文件并在 {@code options.txt} 里启用——晚一步原版已经把那张红屏画完了。
     *
     * <p>无头环境没有 AWT 字体可用，换皮包写不出来；这时明说一行，不静默跳过。
     */
    private static void brandTheClient(String brand, Path gameDirectory) throws IOException {
        WindowTitle.watch(brand, System.out);
        if (!BrandPack.drawable()) {
            System.out.println("UNIMUTE_UI skipped reason=headless 没有图形环境，画不出加载屏纹理");
            return;
        }
        BrandPack.install(gameDirectory, brand, System.out);
    }

    /** 入口 jar 里冻结的依赖版本，见 {@link #packagedVersion}。 */
    private static final String PACKAGED_LIBS_RESOURCE = "/unimute-boot-libs.properties";

    /** 打包时就没有这个构件：写「缺失」而不是省略。 */
    private static final String COMPONENT_MISSING = "缺失";

    /**
     * 启动侧 classpath 上的 ASM 到底是哪一版。
     *
     * <p>这条必须打出来：注入引擎用它读宿主字节，读不了时的崩溃位置会落在与模组毫无关系的地方
     * （实测在 {@code FrameHierarchy.parse} 报 {@code Unsupported class file major version 69}），
     * 而真正的原因是启动侧拿了旧 ASM。有这一行，下一次谁都不用猜。
     */
    static String asmVersion() {
        java.util.Optional<java.util.Properties> packaged = packagedVersions();
        if (packaged.isPresent()) {
            java.util.Properties properties = packaged.orElseThrow();
            String core = properties.getProperty("asm.core", "");
            if (!core.isEmpty()) {
                return core
                        + component("tree", properties.getProperty("asm.tree", ""))
                        + component("analysis", properties.getProperty("asm.analysis", ""));
            }
        }
        String declared = org.objectweb.asm.ClassReader.class.getPackage().getImplementationVersion();
        if (declared != null) {
            return declared;
        }
        return jarNameOf(org.objectweb.asm.ClassReader.class)
                .map(jar -> "unknown(来源 " + jar + "，包内清单与 manifest 都没有版本)")
                .orElse("unknown(拿不到 CodeSource，连来源 jar 名都没有)");
    }

    /**
     * 子构件（tree / analysis）的版本。打包时就缺的写 {@code 缺失}，不省略——
     * 省略之后这行看起来只是「没列出来」，而真实后果是注入那一步 {@code NoClassDefFoundError}，
     * 那个错看起来像「注入坏了」，不是「少一个 jar」。
     */
    private static String component(String name, String version) {
        return " " + name + "=" + (version.isEmpty() ? COMPONENT_MISSING : version);
    }

    /**
     * 入口 jar 打包时写下的依赖版本。
     *
     * <p>启动器只给一个 jar 的形态下，asm 的字节合进了我们的 jar，它的 manifest 随之消失，
     * {@code getImplementationVersion()} 对它就永远是 null——日志里只剩 unknown。所以版本在打包时
     * 落成 {@value #PACKAGED_LIBS_RESOURCE}。没有这份资源说明这次不是入口 jar（Gradle 直跑），
     * 那种形态下 manifest 还在，走上一条路。
     */
    private static java.util.Optional<java.util.Properties> packagedVersions() {
        return java.util.Optional.ofNullable(UnimuteEntry.class.getResourceAsStream(PACKAGED_LIBS_RESOURCE))
                .map(UnimuteEntry::readProperties);
    }

    private static java.util.Properties readProperties(java.io.InputStream in) {
        try (java.io.InputStream closing = in) {
            java.util.Properties properties = new java.util.Properties();
            properties.load(closing);
            return properties;
        } catch (java.io.IOException unreadable) {
            throw new java.io.UncheckedIOException("入口 jar 的依赖清单读不出来: " + PACKAGED_LIBS_RESOURCE, unreadable);
        }
    }

    /**
     * 这个类是从哪个 jar 加载的，只要文件名。
     *
     * <p>走 URL 的 path 字符串取最后一段，不经 {@code toURI()}/{@code Path.of}：Windows 上
     * {@code file:/C:/...} 转成路径要处理盘符与非法字符，那两处都是受检异常或运行期异常，
     * 而这里要的东西（jar 文件名）在字符串上就够，不引入失败形态。
     */
    private static java.util.Optional<String> jarNameOf(Class<?> type) {
        return java.util.Optional.ofNullable(type.getProtectionDomain())
                .map(java.security.ProtectionDomain::getCodeSource)
                .map(java.security.CodeSource::getLocation)
                .map(java.net.URL::getPath)
                .map(path -> {
                    int lastSeparator = path.lastIndexOf('/');
                    return lastSeparator >= 0 ? path.substring(lastSeparator + 1) : path;
                })
                .filter(name -> !name.isEmpty());
    }

    /**
     * 把选择窗装进宿主那一侧的接缝（{@link LaunchChoice#install}）。
     *
     * <p>装的是<b>能力</b>，不是「弹一次窗」：宿主真的要裁决时才问，不需要就一次都不问。
     * 无头环境**不装**——宿主那边 `installed()` 为空会带码拒绝装载、理由写「没有可用的选择界面」；
     * 装一个只会抛的实现，拒绝理由会变成「玩家没选」，归因正好错一格。
     *
     * <p>窗建不出来（有显示器但 AWT 建不了）**不在这里兜**：那种情形原样抛到 {@link #launch} 的
     * `catch (Throwable)`，由崩溃页带码说明「是加载器自身的问题」。折成「玩家没选」等于把我们的缺陷
     * 记到玩家头上——那正是这套三分法要防的事。
     */
    private static void installChoiceWindow() {
        if (!LaunchChoiceWindow.showable()) {
            System.out.println("UNIMUTE_LAUNCH_CHOICE installed=false reason=headless");
            return;
        }
        LaunchChoice.install((title, lines, optionCount) -> LaunchChoiceWindow.ask(title, lines, optionCount));
        System.out.println("UNIMUTE_LAUNCH_CHOICE installed=true window=boot/launchchoice");
    }

    /**
     * 接缝的唯一调用点：把三个码原样打到 stdout，交给进程退出码。
     *
     * <p>每条终局都同时告诉界面怎么收场（成功交棒 / 带码拒绝 / 崩溃）——窗口留在桌面上不消失是缺陷，
     * 报一个不存在的成功状态更是缺陷。
     */
    private static int launch(LaunchRequest request, String[] args, BootProgress progress, Path gameDirectory,
            StrictMode strict) {
        try {
            // 接缝之后的阶段由宿主自己推进（建加载器 / 打开客户端 jar / 装载模组 / AT / 注入 / 入口点），
            // 它们各自调用 Watchdog.stage(...)；这里只标「已交给接缝」这一格。
            // 选择界面在交给宿主之前装好：宿主仲裁时问它，问不到就按「不挑边」拒绝装载。
            installChoiceWindow();
            Watchdog.stage(Watchdog.STAGE_HOST_LOADER, "HostLauncher.launch hostJar=" + request.hostJar(), 0);
            HostLauncher.launch(LaunchRequest.passThrough(args), request.hostJar(), request.mappings(),
                    request.libraries(), request.modJars(), strict.enabled());
            progress.succeeded();
            return 0;
        } catch (HostLauncher.LaunchRefused refused) {
            return refuse(gameDirectory, kindOf(refused.code()), refused.code(), String.valueOf(refused.getMessage()),
                    Optional.ofNullable(refused.getCause()).orElse(refused), Optional.of(progress));
        } catch (IOException unreadable) {
            return refuse(gameDirectory, BootFailure.Kind.REFUSED, BootCode.LIBRARY_JAR_UNUSABLE.text(),
                    String.valueOf(unreadable), unreadable, Optional.of(progress));
        } catch (Throwable broken) {
            return refuse(gameDirectory, BootFailure.Kind.CRASHED, BootFailure.codeOf(broken),
                    BootFailure.detailOf(broken, request.describe()), broken, Optional.of(progress));
        }
    }

    /**
     * 「加载器层面无法继续」的那一档码：界面说「崩了」，退出码按致命走，**不折成「按条款拒绝」**。
     *
     * <p>写成集合而不是一串 {@code ||}：这一档会随宿主拆分而增长（{@code HOST_LOADER_UNRESOLVED} 刚被拆成
     * 七种事实），再加一个码只改这一行。**只有「加载器层面不可继续」能进来**——能力缺口（我们没实现的
     * 注解/声明）与制品缺陷永远不进：那两类折进来，玩家会把「模组被拒」看成「加载器崩了」，两种剧情
     * 的处置完全相反。
     *
     * <p>**全部引用常量，一条裸串都没有**：裸串在报表里会被算成「未登记码」，于是「加载器崩了」与
     * 「按条款拒绝」在按码聚合时被并进同一个桶——而这两种剧情的处置完全相反。这四条曾经是字符串
     * （当时常量还没进本层的可见面），现在 {@link HostLauncher} 已经把它们登记成 public 常量，这里直接引用。
     */
    private static final java.util.Set<String> FATAL_CODES = java.util.Set.of(
            HostLauncher.GAME_MAIN_THREW,
            HostLauncher.HOST_LOADER_UNRESOLVED,
            HostLauncher.SHIM_INSTALL_UNRESOLVED,
            HostLauncher.MOD_LOADER_UNRESOLVED,
            HostLauncher.GAME_BINDING_UNRESOLVED,
            HostLauncher.GAME_MAIN_NOT_INVOCABLE,
            dev.unimute.failure.CrashDiagnostic.CODE);

    /** 这一码是不是「加载器层面无法继续」：是则按崩溃处置，否则按条款拒绝。 */
    private static boolean isFatal(String code) {
        return FATAL_CODES.contains(code);
    }

    private static BootFailure.Kind kindOf(String code) {
        return isFatal(code) ? BootFailure.Kind.CRASHED : BootFailure.Kind.REFUSED;
    }

    /**
     * 启动前失败的唯一收尾（XKX-18）：<b>先落盘，再把结论摆到用户面前，最后交回原来的退出码</b>。
     *
     * <p>顺序就是这条的全部内容。实测那一轮 {@code GAME_MAIN_THREW}：退出码 1、{@code latest.log} 0 字节、
     * 界面上什么都没有——用户只知道点了启动没用。所以这里先写崩溃记录与最小报告，再开窗；
     * 窗口上给一行结论、首帧、两个路径和一个关闭按钮。无头模式没有屏幕可看，退回启动窗口那一行提示。
     *
     * <p>退出码与 stdout 上的 {@code UNIMUTE_LAUNCH_REFUSED} 一行<b>一个字都不改</b>：界面是给人看的，
     * 脚本读的那两条是给机器看的，两件事不许互相迁就。
     */
    private static int refuse(Path gameDirectory, BootFailure.Kind kind, String code, String detail,
                            Throwable original, Optional<BootProgress> progress) {
        System.out.println("UNIMUTE_LAUNCH_REFUSED code=" + code + " detail=" + detail);
        // 结论已定：先把看门狗收了，再去做「等人读完」这件事。
        // 收了之后剩下的等待是给人看的（失败页上屏、玩家点关闭），不是启动卡住——两者在日志里长得一样，
        // 所以必须在这里把那条线划出来，而不是让它自己 20 秒后再落一行 stage-timeout。
        Watchdog.decided(kind.name() + " code=" + code);
        BootFailure.Page page = BootFailure.page(kind, code, detail, original, gameDirectory);
        if (kind == BootFailure.Kind.CRASHED) {
            original.printStackTrace(System.out);
            // 崩溃也要有一条机器可读的行。验收脚本 grep 的是 `Exception in thread "main"`，
            // 而走我们自己的失败页时异常打在 stdout、没有那一行——Sodium 那次就会被读成「没崩」。
            // 这条行与失败页无关，验「崩没崩」的人有它就不用去解析界面文案。
            // first-frame 取**最内层**那一层：外层的「某某初始化失败」两种失败共用，拿它归因等于没归因。
            System.out.println("UNIMUTE_CRASH source=" + crashSource(code) + " code=" + code
                    + " first-frame=" + BootFailure.deepestLine(original, detail));
        }
        System.out.flush();
        System.out.println(page.statusLine());
        System.out.flush();
        if (BootFailureWindow.showable() && !HeadlessMode.requested()) {
            // 有窗口就**等玩家读完再退**：这是设计，不是挂死——退出码已经定了，等着不影响它。
            // 判据是「窗口建得出来**且**没人要无头」两件事：只看窗口会让「有桌面的机器上跑自动化」
            // 也走『等人』那条路（实测：本机取证时 BOOT_EXIT=4 就是 120 秒硬上限等出来的）。
            System.out.println("UNIMUTE_FAILURE page=shown wait=user code=" + code);
            System.out.flush();
            progress.ifPresent(screen -> screen.handOver(code));
            BootFailureWindow.show(page);
        } else {
            // 无头：**同一份数据**逐行打到 stdout，然后立刻按原退出码收工。
            // 这里不画、不等，也不调 holdOnSplash（那一支会留下启动窗口，等它的正是 120 秒硬上限）。
            printHeadlessRecord(page);
        }
        // 退出码按「崩了」与「按条款拒绝」分开（3 / 1）：两者曾经共用 1，读密码的人只能再去翻 stdout。
        return kind == BootFailure.Kind.CRASHED ? EXIT_CRASHED : EXIT_REFUSED;
    }

    /**
     * 无头路径上的失败记录：与失败页<b>同一份数据</b>的逐行呈现。
     *
     * <p>页面上有、这里也必须有：码、完整结论（含整条理由，不截）、首帧、三份证据落在哪。
     * 少一样，无头那条路就变成了「另一套逻辑」——而验收脚本读的正是这几行。
     */
    private static void printHeadlessRecord(BootFailure.Page page) {
        System.out.println("UNIMUTE_FAILURE page=skipped reason=headless source=" + HeadlessMode.source()
                + " code=" + page.code());
        System.out.println("UNIMUTE_FAILURE conclusion=" + page.conclusion());
        System.out.println("UNIMUTE_FAILURE first-frame=" + page.firstFrame());
        System.out.flush();
    }

    /**
     * {@code UNIMUTE_CRASH} 那行的来源标签：崩在谁的代码里。
     *
     * <p>三档的排查入口完全不同：{@code game-main} 看模组/注入；{@code host-loader} 看宿主的装配
     * （类加载器、垫片安装、绑定）；{@code boot} 看我们自己的引导链（入口、参数、退出路径）。
     * 所以行里必须写清是哪一档，不许只写「崩了」。
     *
     * <p>此前只有两档，{@code INTERNAL_DEFECT} 被记成 {@code host-loader}——实测过一次误标：
     * 首帧落在 {@code UnimuteEntry.gameDirectoryOf}，那是引导链里的代码，标签却说宿主装配。
     * 归因错一格，看的人就会去翻错的那一层。
     */
    private static String crashSource(String code) {
        if (code.equals(HostLauncher.GAME_MAIN_THREW)) {
            return "game-main";
        }
        if (code.equals(dev.unimute.failure.CrashDiagnostic.CODE)) {
            return "boot";
        }
        return "host-loader";
    }

    /** 无头模式下的等价动作：启动窗口上停一行「码 + 理由」，与失败页说的是同一句话。 */
    private static void holdOnSplash(BootProgress screen, BootFailure.Kind kind, String code, String detail) {
        if (kind == BootFailure.Kind.CRASHED) {
            screen.crashed(code, detail);
        } else {
            screen.refused(code, detail);
        }
    }

    /**
     * 命令行的 {@code mainClass} 换成我们之后，被换掉的那个名字由系统属性带进来。
     *
     * <p>它现在只当<b>闸门</b>用：名字是第三方加载器的 bootstrap 就拒绝——那种 profile 会把加载这一步交给别人，
     * 我们的接缝也就没有意义。
     */
    private static void assertVanillaTargetDeclared() {
        String declared = System.getProperty(BOOTSTRAP_MAIN_PROPERTY, "net.minecraft.client.main.Main");
        if (LoaderBootstraps.isLoaderBootstrap(declared)) {
            throw BootRefusal.refuse(BootCode.BOOT_LOADER_PROFILE_REFUSED,
                    "被换掉的 mainClass 是第三方加载器启动器: " + declared);
        }
    }

    /** 主菜单左下角要显示的版本串：前缀是我们自己的名字，括注原版版本。 */
    static String versionString(String[] args) {
        return versionString(valueAfter(args, "--version"));
    }

    /**
     * 只要原版版本号的形态：{@code Unimute <launcherVersion> (<mcVersion>) · <短 sha>}。
     *
     * <p>末尾那段构建戳（{@link BuildStamp}）是这一串里唯一回答「你看到的是哪一版」的东西。
     * 没有它，两个相隔几十个提交的 jar 在屏幕上一模一样——用户说「东西根本没变」时，
     * 我们既不能证实也不能证伪。窗口标题、主菜单左下角读的都是这一串，所以一处拼好就全都带上了。
     */
    static String versionString(String mcVersion) {
        // 先看**本进程这份产物自己的** manifest：发行件里它一定有（两个打包器都写并从成品 jar 回读核对）。
        // 系统属性 `minecraft.launcher.version` 是启动计划在**父进程**里渲染好传下来的，
        // 而父进程可能跑的是 classes 目录（没有 manifest），那一格会是 `0.0.0-unversioned`——
        // 第十六轮实测就是这么印出来的：jar manifest 写着 0.1.0-beta1，标题却是 0.0.0-unversioned。
        // 所以「本进程的产物自证」优先，属性只在没有戳时兜底。
        String launcherVersion = BuildStamp.version();
        if (BuildStamp.UNVERSIONED.equals(launcherVersion)) {
            launcherVersion = System.getProperty("minecraft.launcher.version", launcherVersion);
        }
        return "Unimute " + launcherVersion + " (" + mcVersion + ")" + BuildStamp.titleSuffix();
    }

    /**
     * 玩家 {@code --strict} 的取值，以及它是从命令行来的还是缺省值。
     *
     * <p>两格一起印：只印 {@code strict=false} 时，「玩家没加」与「玩家加了但没传下去」在日志上长得一模一样——
     * 后者正是这次要修的形态。
     */
    record StrictMode(boolean enabled, String source) {

        static StrictMode of(List<String> arguments) {
            return arguments.contains(STRICT)
                    ? new StrictMode(true, "command-line")
                    : new StrictMode(false, "default");
        }
    }

    private static void report(String[] args, StrictMode strict) {
        List<String> passThrough = Arrays.asList(args);
        System.out.println("UNIMUTE_ENTRY class=" + UnimuteEntry.class.getName());
        System.out.println("UNIMUTE_ENTRY java=" + System.getProperty("java.version")
                + " vm=" + System.getProperty("java.vm.name"));
        System.out.println("UNIMUTE_ENTRY classpathEntries="
                + System.getProperty("java.class.path").split(java.io.File.pathSeparator, -1).length);
        System.out.println("UNIMUTE_ENTRY natives=" + System.getProperty("java.library.path"));
        System.out.println("UNIMUTE_ENTRY bootModules=" + ModuleLayer.boot().modules().size());
        System.out.println("UNIMUTE_ENTRY passThroughArguments=" + passThrough.size());
        System.out.println("UNIMUTE_ENTRY launchTarget=" + valueAfter(passThrough, "--launchTarget")
                + " version=" + valueAfter(passThrough, "--version")
                + " gameDir=" + valueAfter(passThrough, "--gameDir")
                + " username=" + valueAfter(passThrough, "--username")
                + " strict=" + strict.enabled() + " source=" + strict.source());
    }

    /** 实参数组版本：入口拿到的是 {@code String[]}，这一层只是把它转成列表视图。 */
    static String valueAfter(String[] arguments, String flag) {
        return valueAfter(Arrays.asList(arguments), flag);
    }

    private static String valueAfter(List<String> arguments, String flag) {
        int index = arguments.indexOf(flag);
        return index >= 0 && index + 1 < arguments.size() ? arguments.get(index + 1) : "<absent>";
    }
}
