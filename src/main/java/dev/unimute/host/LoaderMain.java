package dev.unimute.host;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import dev.unimute.convert.GapLedger;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.CrashDiagnostic;
import dev.unimute.failure.HostCodes;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.RefusalTally;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import dev.unimute.preflight.MixinPreflight;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * 生产入口的可运行入口：把 {@link LoaderPipeline#loadAgainstHostJar} 的结论变成进程退出码与文本。
 *
 * <p>用法：{@code java -cp <classpath> dev.unimute.host.LoaderMain <hostJar> <modJar>...}。
 * 结论写 stdout，用法与参数错误写 stderr。
 *
 * <p>退出码固定四档：
 * <ul>
 *   <li>{@value #EXIT_PLANNED}：全部转换与预检通过，stdout 打印 mod id 列表与静态计划的插槽；</li>
 *   <li>{@value #EXIT_REFUSED}：拒绝加载，stdout 逐条打印 {@code kind/code/clause/subject/detail}，
 *       最后一行是 {@link RefusalTally} 的四个桶与 {@code total}；制品级拒绝（压缩炸弹、路径逃逸、
 *       超尺寸条目）也走这一档，见 {@link #execute}；</li>
 *   <li>{@value #EXIT_USAGE}：参数错误（缺 host jar、缺模组 jar、路径不存在或不指向普通文件），
 *       打印用法并以 2 退出，绝不把参数错误当成「通过」；</li>
 *   <li>{@value #EXIT_ERROR}：未捕获的异常（文件系统故障、装配层自检失败）。环境故障不是「通过」也不是
 *       「拒绝」，因此单独成档：JVM 的默认异常退出码是 1，与 {@value #EXIT_REFUSED} 撞车，脚本会把「加载器
 *       崩了」读成「模组被拒绝」。{@link #main} 接住异常，向 stderr 写诊断，再以 3 退出。</li>
 * </ul>
 *
 * <p><b>IO 错误不折算成拒绝</b>：文件系统故障（路径不可读、ZIP 中央目录损坏）是环境问题，
 * {@link #run} 照常抛出 {@link IOException} 供测试断言；进程入口 {@link #execute} 把它折成
 * {@value #EXIT_ERROR}，所以既不会被误读成 {@value #EXIT_REFUSED}，也不会被静默吞掉。
 *
 * <p>反过来，<b>内容不是 zip</b> 的制品不是 IO 错误：它被读成零个条目的制品，由 {@link LoaderPipeline} 以
 * 具体码（{@code MOD_METADATA_MISSING}）拒绝，也就是判为「制品有问题」而不是「环境有问题」。
 *
 * <p><b>运行期命名空间</b>：注入产物与模组字节码引用的是 intermediary 名，而 {@code D:/Minecraft/meta} 的原版
 * jar 存的是混淆名。给出 {@code --mappings} 时，宿主把原版 jar 当作运行期来源，按对照表改写成 intermediary
 * 再定义（{@link HostClassLoader#openRemapped}），顺序固定为「改写 → 注入 → 定义」。
 *
 * <p>本类不含判定逻辑：判决只来自 {@link LoaderPipeline}，这里只做参数校验、排序与打印。
 * 插槽按插槽键升序、同键内按 (mod id, 声明位置) 升序打印，与 {@link Map#copyOf} 的迭代顺序无关。
 */
public final class LoaderMain {

    /**
     * 装载单元明细行的行首键。<b>这一行是给 A3（计划期唯一性）、A5（五档装载顺序）、A6（Mods 屏多值归属）
     * 读的稳定接口</b>：键名与键序固定，改一次就是一次破坏性变更。当前形态：
     *
     * <pre>unit artifact=&lt;制品文件名&gt; loader=&lt;FABRIC|FORGE|NEOFORGE&gt; id=&lt;modId&gt; version=&lt;声明原文&gt;
     * side=&lt;CLIENT|SERVER|BOTH&gt; descriptor=&lt;制品内条目名&gt; pointer=&lt;节指针&gt;
     * stub=&lt;true|false&gt; sharing=&lt;EXCLUSIVE|SHARED&gt;</pre>
     *
     * <p>{@code version} 是声明原文：Forge 的 {@code ${file.jarVersion}} 由转换器在 Mod 级代入，这里不替它解析。
     * {@code stub=true} 表示这份描述符是作者放的桩（占位描述符、或装错加载器时那个只有 {@code preLaunch}
     * 的报错入口），单元照样列出、但下游不应把它当成可装载的一份。
     */
    static final String UNITS_LINE_PREFIX = "unit";

    public static final int EXIT_PLANNED = 0;
    public static final int EXIT_REFUSED = 1;
    public static final int EXIT_USAGE = 2;
    public static final int EXIT_ERROR = 3;

    /**
     * 装载 1.20.1 客户端索引 + 转换一件模组所需的最小堆（MiB）。
     *
     * <p><b>实测得出的数字，不是拍的</b>：本机（16 GB、JDK 21）用真实 host jar
     * {@code 1.20.1-47.4.28.jar} + {@code meta/libraries} 下 98 个库 + Jade 做二分：
     * {@code -Xmx320m/384m/448m} 全部 {@code OutOfMemoryError: Java heap space}，
     * {@code -Xmx512m} 起 PASS。它是「我们自己的容量需求」，所以在人话里给出，玩家照着调就行。
     */
    private static final long MINIMUM_HEAP_MIB = 512;

    /**
     * OOM 之后还要打印一行可读的理由，而那时堆是真的满了：预留一小块，进 {@link #refuseOutOfMemory}
     * 第一件事就是把它放掉。
     */
    private static byte[] heapReserve = new byte[1 << 20];

    private static final String USAGE = """
            用法: java -cp <classpath> dev.unimute.host.LoaderMain [--run] [--mappings <tiny>] [--dump-unmapped [<path>]]
                   <hostJar> [<modJar>...]
              --run      放行后继续真的执行：装载模组类、跑入口点、落注册表、派发事件与 tick 钩子，
                         并打印每条执行记录与「降级 N 个模组 / M 条声明未承载」的缺口行
              --mappings official→intermediary 的 Tiny v2 映射（Fabric 的 mappings.tiny）。
                         给了它，<hostJar> 就按「原版 jar（混淆名）」使用：装载时改写成 intermediary 再定义，
                         并且宿主索引也建在改写后的名字上（选择器因此按 intermediary 作答）。
                         它自己不说模组的目标名写在哪个空间：那由 --target-namespace 指定（默认 intermediary）。
                         指定成表头里的另一列时，成员级投影与类名归位就从同一份表的两列建起，不再需要 --mojmap
              --target-namespace <ns> 模组把目标名写在哪个命名空间，默认 intermediary（宿主自己的空间）。
                         表头里没有这一列时按参数错（2）停，并且带码 NAMESPACE_UNKNOWN —— 不许退回原名，
                         退回原名会让「这个类不存在」算在模组头上，而加载器其实没在读它写的那一列
              --mojmap <client.txt> 官方（mojmap）映射文本：与 --mappings 同时给，宿主索引换成 mojmap 命名。
                         它内含的目标空间固定是 mojmap，因此与 --target-namespace 只能二选一
              --dump-unmapped [<path>] 把未承载声明逐条写出（code/declaration/location/reason，制表符分隔，
                         按 code+location 排序）；省略路径写 stdout。不改变判决与退出码
              --diff-trace <path> 跑完把现场 trace 与这份对照，打一行 trace-diff：相同，或第一处分叉在哪一节
                         第几条；对照可以是 trace 本体，也可以是带 trace 字段的判决文件。读不出来按参数错（2）停
              <hostJar>  宿主 jar：注入目标类结构的来源
              --libraries <dir>|<jar> 库来源（目录含子目录，逐层取 .jar）。给了 --version-json 时，
                         它只当「备用查找根」，库清单以版本 json 为准
              --injection-surface <dir> 注入面目录：给了就由注入规划写到这里，冲突仲裁读它判 GLOBAL_IMPACT；
                         不给则按默认路径查找并打一行 reason（「没给」与「没有这一层」在日志里必须分开）
              --restore-disabled 从启停清单把上次被移到 .disabled 的模组恢复回 mods，打印恢复条数后退出
              --version-json <path> 1.20.1 版本 json：库清单从它的 libraries 解析，完全不去读共享清单文件
                         libraries-1.20.1.txt（那份文件被多方并发重写过，读它等于拿过期索引当基准）
              <modJar>   零个或多个待加载的模组 jar（按文件名排序后依次转换）。只给宿主 jar 是合法调用：
                         内置注入源与模组无关，日志会写「本次没有任何模组」
            退出码: 0=通过（打印 mod id 与插槽，--run 时再打印执行记录）, 1=拒绝（逐条打印拒绝记录与分桶计数）,
                    2=参数错误, 3=未捕获异常（环境故障，不是判决）
            """;

    private LoaderMain() {}

    /**
     * 进程入口：判决交给 {@link #execute}，只负责把返回值交给 {@link System#exit(int)}。
     *
     * <p><b>出口必须写死在这里，而且不许被异常绕过</b>：真实事故是一次 `-Xmx800m` 的
     * {@code OutOfMemoryError} 打出 {@code Exception in thread "main"} 之后，进程又挂了近 15 分钟——
     * 因为异常越过 {@code main} 之后没有任何一处调 {@link System#exit}，而进程里只要有**一个非守护线程**
     * 活着，JVM 就不会退出。那一次把机器页面文件吃到边缘，间接让三条线程的编译一起 OOM。
     *
     * <p>所以这里用 {@code finally}：正常判决、带码拒绝、抛到 {@code main} 之外，三条路都落到同一个出口，
     * 退出码只在能算出来的时候改（算不出来就是 {@code EXIT_ERROR}）。这不是「兜住异常」——异常照旧打印、
     * 退出码照旧是 3，只是不再让进程挂在原地。
     */
    public static void main(String[] args) {
        int code = EXIT_ERROR;
        try {
            code = execute(args, System.out, System.err);
        } catch (RuntimeException | Error crash) {
            // 走到这里说明连 execute 的折算都没接住（OOM 时常见）：走与 execute 同一条崩溃出口——
            // 一行里同时有「崩在我们哪几帧」与「是哪件制品」，退出码保持 EXIT_ERROR。
            // 不用 printStackTrace：裸栈没有制品名，也没有可被脚本识别的形式，等于「没跑起来」没有证据。
            code = refuseUncaught(crash, artifactNamesOf(args), System.err);
        } finally {
            System.out.flush();
            System.err.flush();
            System.exit(code);
        }
    }

    /**
     * 进程级判决：{@link #run(String[], PrintStream, PrintStream)} 的异常折成 {@value #EXIT_ERROR}。
     *
     * <p>制品级拒绝不在这里：{@code SourceJar.Outcome.Refused} 由装配层转成拒绝记录，
     * 与预检拒绝同一条 {@value #EXIT_REFUSED} 出路。这里接住的只有「连判决都做不出来」的故障
     * （文件系统不可读、ZIP 容器损坏、装配层遇到未登记的结果类型）。
     */
    static int execute(String[] args, PrintStream out, PrintStream err) {
        try {
            return run(args, out, err);
        } catch (BadArgument bad) {
            // 命令行里的路径值不成形（Windows 上的 <>:"|?*、控制台把 emoji 解成 ? 等）：这是调用方把参数
            // 写错了，一个字都还没读到制品。折成参数错（2）并带回原文，不许走进下面那条崩溃出口。
            return refuseUsage(err, bad.getMessage());
        } catch (HostClassLoader.UnusableJarException unusable) {
            return refuseUnusableJar(unusable, out);
        } catch (dev.unimute.preflight.host.HostClassIndex.ConflictingClassException conflict) {
            // 宿主↔库、或两份不同代字节的库撞同一个类：不许就近取舍，带码拒绝并写出两个来源。
            return refuseClassConflict(conflict, out);
        } catch (WrittenBytecodeVerification.WrittenBytecodeInvalid invalid) {
            // 写回校验拒绝：坏字节是我们自己写出来的，这是判定，不是崩溃——走拒绝档并带码。
            return refuseWrittenBytecode(invalid, out);
        } catch (dev.unimute.preflight.host.MappingProfile.MissingProfile missing) {
            // 目标版本没有档案：装配点不会退回默认版本（那等于「猜一份」），在这里落成带码拒绝。
            return refuseMappingProfile(missing, out);
        } catch (OutOfMemoryError exhausted) {
            return refuseOutOfMemory(exhausted, out);
        } catch (IOException | RuntimeException failure) {
            return refuseUncaught(failure, artifactNamesOf(args), err);
        } catch (LinkageError failure) {
            // 定义类失败（缺 Code 属性、版本过高、名字重复）是装配层的崩溃，不是判决：
            // 让它带着 JVM 默认的 1 退出会被脚本读成「模组被拒绝」，因此折成本档。
            return refuseUncaught(failure, artifactNamesOf(args), err);
        }
    }

    /**
     * 命令行里的一个路径值 → {@link Path}。值不成形就地变成用法错误，不许让
     * {@code InvalidPathException} 穿到 {@link #execute} 那条崩溃出口。
     *
     * <p>实测（健壮性场景 {@code path-illegal-char}）：{@code bad?name.jar} 让整个进程以 exit 3 +
     * {@code [INTERNAL_DEFECT]} 收场，而它一个字节的制品都还没读到——那行「加载器自身崩溃」把排障者
     * 指向了完全错误的方向。控制台按 ANSI 码页解码 argv（emoji 变成 {@code ?}）是同一形态，
     * 所以 {@link #artifactNamesOf} 那种「先看是不是 .jar」的旁路也不该由它承担。
     */
    private static Path pathArgument(String argument) {
        try {
            return Path.of(argument);
        } catch (InvalidPathException malformed) {
            throw new BadArgument("路径非法: 原文=<" + argument + "> · " + malformed.getReason());
        }
    }

    /**
     * 命令行参数不可用（路径值不成形，或调用方给的路径写不进去）：带原文走到 {@link #execute} 的
     * 参数错出口。它不是判决——我们的判定面一个字节都还没读到。
     */
    private static final class BadArgument extends RuntimeException {

        private static final long serialVersionUID = 1L;

        BadArgument(String problem) {
            super(problem);
        }
    }

    /**
     * 装载期间堆不够：<b>容量不足有自己的码与人话</b>，不许贴成「加载器自身崩溃」。
     *
     * <p>低配机 + 启动器默认小堆是真实玩家形态（健壮性场景 {@code env-heap-64m} / {@code env-heap-16m}）：
     * 此前抛到 {@link #refuseUncaught} 的打法把责任揽到加载器身上，玩家看到「[INTERNAL_DEFECT] 加载器自身崩溃」，
     * 而他实际要做的是把 {@code -Xmx} 调大。这里给两个数字：本机实测需要约多少（{@link #MINIMUM_HEAP_MIB}），
     * 以及当前堆上限是多少（{@code Runtime.maxMemory()}，是 JVM 真给的值，不是我们以为的值）。
     *
     * <p>退出码用 {@value #EXIT_REFUSED} 而不是 {@value #EXIT_ERROR}：这是一条**带码的判决**（我方债，
     * 完全没有任何可造的计划），不是一个没有身份的内部故障。码归 {@code LOADER_DEFECT}——同一件模组
     * 在足够大的堆下能过，说明缺的是我们的容量，不是制品坏了。
     */
    private static int refuseOutOfMemory(OutOfMemoryError exhausted, PrintStream out) {
        heapReserve = null;
        long limitMib = Runtime.getRuntime().maxMemory() / (1024L * 1024L);
        LoadRefusal refusal = Refusals.refuse(new dev.unimute.failure.FailureClassifier.Draft(
                Refusals.LOADER_OUT_OF_MEMORY,
                "java-heap",
                "CLS-006",
                "内存不足：本次装载需要约 " + MINIMUM_HEAP_MIB + " MiB（本机实测：1.20.1 客户端索引 + 库 + 一件模组在 "
                        + "-Xmx448m 仍 OutOfMemoryError、-Xmx512m 通过），当前堆上限 " + limitMib
                        + " MiB；请把 -Xmx 调到 ≥ " + MINIMUM_HEAP_MIB + "m"
                        + "（原始异常: " + exhausted.getMessage() + "）",
                new Attribution.LoaderInternal(
                        "loader-heap", "装载 1.20.1 客户端索引与转换所需的最小堆", true)));
        out.println("REFUSED");
        out.println("refusal " + refusal);
        RefusalTally tally = RefusalTally.of(List.of(refusal));
        out.println("tally LOADER_DEFECT=" + tally.byBucket().get(RefusalTally.Bucket.LOADER_DEFECT)
                + " total=" + tally.total());
        return EXIT_REFUSED;
    }

    /**
     * 未捕获异常的唯一出口：stderr 写诊断，返回 {@value #EXIT_ERROR}。类名在这里出现是对的——这是崩溃诊断，
     * 不是拒绝理由（拒绝理由不含异常类名，见 {@code dev.unimute.failure.LoadRefusal}）。
     */
    private static int refuseUncaught(Throwable failure, List<String> artifacts, PrintStream err) {
        // 一行里必须同时有：哪件制品、崩在我们哪几帧、归谁。只给异常类名等于没给诊断——
        // 上一次真实 Forge 制品就是这么只剩一个 EXIT=3 的。
        CrashDiagnostic diagnostic = CrashDiagnostic.of(failure, artifacts);
        err.println(diagnostic.stack().replace(System.lineSeparator(), " <- ")
                + " （退出码 " + EXIT_ERROR + "，不是三档判决之一）");
        return EXIT_ERROR;
    }

    /**
     * 从命令行里挑出制品名（跳过选项与选项的取值）：崩溃诊断要说清是哪一件触发的。
     *
     * <p>不解析成路径也不要求存在——崩溃时连参数都可能没读完，这里只做「能说是谁」。
     */
    private static List<String> artifactNamesOf(String[] args) {
        List<String> names = new java.util.ArrayList<>();
        boolean skipNext = false;
        for (String arg : args) {
            if (skipNext) {
                skipNext = false;
                continue;
            }
            if (arg.startsWith("--")) {
                skipNext = arg.equals("--dump-unmapped") || arg.equals("--trace") || arg.equals("--dump-tally");
                continue;
            }
            if (arg.endsWith(".jar")) {
                names.add(new java.io.File(arg).getName());
            }
        }
        return names;
    }

    /**
     * 一次完整的入口调用，返回退出码而不是终止进程——测试直接调它，测试 JVM 不会被 {@link System#exit} 杀掉。
     *
     * @throws IOException 制品不可读；见类注释，IO 错误不是拒绝
     */
    public static int run(String[] args) throws IOException {
        return run(args, System.out, System.err);
    }

    /** mods 根：零个模组时按工作目录下的 {@code mods}，否则取第一件的父目录——与恢复那条路同一判据。 */
    private static Path modsRootOf(List<Path> modJars) {
        return modJars.isEmpty()
                ? Path.of("mods").toAbsolutePath()
                : modJars.get(0).toAbsolutePath().getParent();
    }

    static int run(String[] args, PrintStream out, PrintStream err) throws IOException {
        // 新的一次启动从这里开始：同一进程里跑第二件制品、或启动器重开时，上一次的报表与禁用清单
        // 都是别人的事实。清在解析参数之前，任何一条拒绝路径拿到的都是本次的状态。
        dev.unimute.host.LoadReportHandle.startNewSession();
        // IDE 侧的四个「先别启动、先告诉我」开关在这里分流：它们与启动路径没有一步共用，
        // 混进下面那串 parse 会让读者无法确认「这四个不会偷偷启动游戏」。
        java.util.Optional<Integer> cliOnly = dev.unimute.host.cli.CliSurface.dispatch(args, out, err);
        if (cliOnly.isPresent()) {
            return cliOnly.get();
        }
        boolean execute = false;
        Path mappings = null;
        Path mojmap = null;
        List<Path> paths = new ArrayList<>();
        List<Path> libraryPaths = new ArrayList<>();
        Path versionJson = null;
        Path dumpUnmapped = null;
        boolean dumpPending = false;
        boolean strict = false;
        boolean mappingsPending = false;
        boolean mojmapPending = false;
        String targetNamespace = null;
        boolean targetNamespacePending = false;
        boolean librariesPending = false;
        boolean versionPending = false;
        boolean restoreDisabled = false;
        Path diffTracePath = null;
        boolean diffTracePending = false;
        Path injectionSurface = null;
        boolean injectionSurfacePending = false;
        Path forgeInterfaces = null;
        boolean forgeInterfacesPending = false;
        for (String argument : args) {
            if (mappingsPending) {
                mappings = pathArgument(argument);
                mappingsPending = false;
                continue;
            }
            if (mojmapPending) {
                mojmap = pathArgument(argument);
                mojmapPending = false;
                continue;
            }
            if (targetNamespacePending) {
                targetNamespace = argument;
                targetNamespacePending = false;
                continue;
            }
            if (librariesPending) {
                libraryPaths.add(pathArgument(argument));
                librariesPending = false;
                continue;
            }
            if (versionPending) {
                versionJson = pathArgument(argument);
                versionPending = false;
                continue;
            }
            if (forgeInterfacesPending) {
                forgeInterfaces = pathArgument(argument);
                forgeInterfacesPending = false;
                continue;
            }
            if (injectionSurfacePending) {
                injectionSurface = pathArgument(argument);
                injectionSurfacePending = false;
                continue;
            }
            if (RESTORE_DISABLED_FLAG.equals(argument)) {
                if (restoreDisabled) {
                    return usage(err, "重复指定了 " + RESTORE_DISABLED_FLAG + "：它只需要出现一次");
                }
                restoreDisabled = true;
                continue;
            }
            if (INJECTION_SURFACE_FLAG.equals(argument)) {
                if (injectionSurface != null || injectionSurfacePending) {
                    return usage(err, "重复指定了 " + INJECTION_SURFACE_FLAG + "：它只需要出现一次");
                }
                injectionSurfacePending = true;
                continue;
            }
            if (injectionSurfacePending) {
            return usage(err, INJECTION_SURFACE_FLAG + " 缺少目录路径");
        }
        if (dumpPending) {
                dumpUnmapped = pathArgument(argument);
                dumpPending = false;
                continue;
            }
            if (diffTracePending) {
                diffTracePath = pathArgument(argument);
                diffTracePending = false;
                continue;
            }
            if (DIFF_TRACE_FLAG.equals(argument)) {
                if (diffTracePath != null || diffTracePending) {
                    return usage(err, "重复指定了 " + DIFF_TRACE_FLAG + "：它只需要出现一次");
                }
                diffTracePending = true;
                continue;
            }
            if (STRICT_FLAG.equals(argument)) {
                strict = true;
                continue;
            }
            if (DUMP_UNMAPPED_FLAG.equals(argument)) {
                if (dumpUnmapped != null || dumpPending) {
                    return usage(err, "重复指定了 " + DUMP_UNMAPPED_FLAG + "：它只需要出现一次");
                }
                dumpPending = true;
                continue;
            }
            if (LIBRARIES_FLAG.equals(argument)) {
                librariesPending = true;
                continue;
            }
            if (FORGE_INTERFACES_FLAG.equals(argument)) {
                if (forgeInterfaces != null || forgeInterfacesPending) {
                    return usage(err, "重复指定了 " + FORGE_INTERFACES_FLAG + "：它只需要出现一次");
                }
                forgeInterfacesPending = true;
                continue;
            }
            if (VERSION_FLAG.equals(argument)) {
                versionPending = true;
                continue;
            }
            if (MAPPINGS_FLAG.equals(argument)) {
                if (mappings != null || mappingsPending) {
                    return usage(err, "重复指定了 " + MAPPINGS_FLAG + "：它只需要出现一次");
                }
                mappingsPending = true;
                continue;
            }
            if (MOJMAP_FLAG.equals(argument)) {
                if (mojmap != null || mojmapPending) {
                    return usage(err, "重复指定了 " + MOJMAP_FLAG + "：它只需要出现一次");
                }
                mojmapPending = true;
                continue;
            }
            if (TARGET_NAMESPACE_FLAG.equals(argument)) {
                if (targetNamespace != null || targetNamespacePending) {
                    return usage(err, "重复指定了 " + TARGET_NAMESPACE_FLAG + "：它只需要出现一次");
                }
                targetNamespacePending = true;
                continue;
            }
            if (EXECUTE_FLAG.equals(argument)) {
                if (execute) {
                    return usage(err, "重复指定了 " + EXECUTE_FLAG + "：它只需要出现一次");
                }
                execute = true;
                continue;
            }
            // 近似拼错必须响一声：`--stric` 一路静默透传的话，玩家以为自己在严格模式里，
            // 实际用宽松口径跑完了整个加载——「以为开了」比「没开」更贵，而且没有任何行能让人看出来。
            // 只警告、不改道：未知参数一律照旧透传（`--username`、`--width` 这些是 MC 自己的开关，
            // 拒绝它们就等于把游戏参数吃掉）。
            if (argument.startsWith("--")) {
                for (String known : NEAR_MISS_FLAGS) {
                    if (nearMiss(argument, known)) {
                        out.println("未知开关 " + argument + "，已按普通参数透传；你可能是想用 " + known);
                        break;
                    }
                }
            }
            paths.add(pathArgument(argument));
        }
        if (mappingsPending) {
            return usage(err, MAPPINGS_FLAG + " 缺少映射文件路径");
        }
        if (mojmapPending) {
            return usage(err, MOJMAP_FLAG + " 缺少官方（mojmap）映射文件路径");
        }
        if (targetNamespacePending) {
            return usage(err, TARGET_NAMESPACE_FLAG + " 缺少命名空间名（例：intermediary、mojmap、named）");
        }
        if (targetNamespace == null) {
            // 默认值跟着 --mojmap 走：那个入口的语义本来就是「模组写的是官方名」。
            targetNamespace = mojmap == null
                    ? dev.unimute.preflight.host.HostMemberProjection.INTERMEDIARY
                    : dev.unimute.preflight.host.HostMemberProjection.MOJMAP;
        }
        if (mojmap != null
                && !dev.unimute.preflight.host.HostMemberProjection.MOJMAP.equals(targetNamespace)) {
            return usage(err, MOJMAP_FLAG + " 的内含目标空间是 "
                    + dev.unimute.preflight.host.HostMemberProjection.MOJMAP + "（它那条路把官方名当模组目标名），"
                    + "与显式指定的 " + TARGET_NAMESPACE_FLAG + "=" + targetNamespace
                    + " 冲突：两个入口只能留一个");
        }
        if (!dev.unimute.preflight.host.HostMemberProjection.INTERMEDIARY.equals(targetNamespace) && mappings == null) {
            return usage(err, TARGET_NAMESPACE_FLAG + "=" + targetNamespace + " 必须与 " + MAPPINGS_FLAG
                    + " 同时给：目标空间与宿主空间的那两列都在这份 Tiny v2 里，没有它这条投影无从建起");
        }
        // 索引要换成 mojmap 命名、成员级投影要 intermediary 表：缺任何一份都不许退回「只换类名」，
        // 那种半套映射给出的是一份看起来正常、实际答不上成员名的索引。
        if (mojmap != null && mappings == null) {
            return usage(err, MOJMAP_FLAG + " 必须与 " + MAPPINGS_FLAG
                    + " 同时给：mojmap 换类名、intermediary 供成员级投影，缺一份就只剩半套映射");
        }
        if (librariesPending) {
            return usage(err, LIBRARIES_FLAG + " 缺少库文件或目录路径");
        }
        if (forgeInterfacesPending) {
            return usage(err, FORGE_INTERFACES_FLAG + " 缺少接口注入表路径");
        }
        if (versionPending) {
            return usage(err, VERSION_FLAG + " 缺少版本 json 路径");
        }
        if (dumpPending) {
            // 省略路径是合法用法：清单写 stdout。
            dumpPending = false;
            dumpUnmapped = Path.of("-");
        }
        if (diffTracePending) {
            return usage(err, DIFF_TRACE_FLAG + " 缺少对照 trace 的文件路径");
        }
        // 对照的那份**在跑之前读**：文件坏了要立刻以参数错停下，而不是跑完一次加载才说「对照读不出来」——
        // 那时玩家已经等了一整轮，而且会以为是我们加载失败。
        LoadTrace reference = null;
        if (diffTracePath != null) {
            try {
                reference = readTraceReference(diffTracePath);
            } catch (UnusableTraceReference unusable) {
                return refuseUnusableTraceReference(unusable, err);
            }
        }
        if (versionJson != null && !Files.isRegularFile(versionJson)) {
            return usage(err, "版本 json 不存在或不是普通文件: " + versionJson);
        }
        // 映射表是什么来历：由库按**内容寻址**判（我们声明的那份 / 外部表 / 名字对得上但字节被换过 / 不在）。
        // 这里不再自己判「文件在不在、是不是普通文件」——那一格已经收进 MappingLibrary.classify，
        // 两处各判一次迟早分叉（一处认名字、一处认字节）。
        //
        // 判定分两段：**错误**（不在 / 被换过）当场给结局；**来历**（声明 / 外部 / 没有）留到参数全部验过
        // 之后再印——参数错那一路不许产生判决输出（那一条由既有用例钉着）。
        // `--mojmap` 走库的 ProGuard 后端（与 tiny 同一套查询接口、各自实现）：它收的是 Mojang 版本清单里的
        // 文本，永远不在我们随仓的清单里，所以归「外部表」那一档——按原样用、判定继续，但来历必须打出来。
        dev.unimute.preflight.host.ProguardMappings mojmapMappings = null;
        if (mojmap != null) {
            try {
                mojmapMappings = dev.unimute.preflight.host.ProguardMappings.open(mojmap, "mojmap");
            } catch (dev.unimute.preflight.host.MappingQueries.Unreadable unreadable) {
                // 读不懂是参数错（2），不是回落成「没有映射」：那条会把我们的缺口写成模组的缺陷。
                return refuseUsage(err, unreadable.getMessage());
            }
        }
        dev.unimute.preflight.host.MappingLibrary.Supplied supplied = null;
        if (mappings != null) {
            try {
                supplied = dev.unimute.preflight.host.MappingLibrary.classify(mappings);
            } catch (IOException unreadable) {
                return refuseUsage(err, "映射文件读不出来: " + mappings + "（" + unreadable + "）");
            }
            if (supplied instanceof dev.unimute.preflight.host.MappingLibrary.Supplied.Missing) {
                return usage(err, "映射文件不存在或不是普通文件: " + mappings);
            }
            if (supplied instanceof dev.unimute.preflight.host.MappingLibrary.Supplied.Replaced replaced) {
                return refuseReplacedTable(replaced, mappings, out);
            }
        }
        if (mojmap != null && !Files.isRegularFile(mojmap)) {
            return usage(err, "mojmap 映射文件不存在或不是普通文件: " + mojmap);
        }
        if (paths.isEmpty()) {
            return usage(err, "缺少宿主 jar：本入口需要 <hostJar> [<modJar>...]，模组可以为零个");
        }
        Path hostJar = paths.get(0);
        if (!Files.isRegularFile(hostJar)) {
            return usage(err, "宿主 jar 不存在或不是普通文件: " + hostJar);
        }
        // 先验一次可读性：不给 --run 时我们只建索引、不读字节，坏 jar 会让索引为空而判决还是 PASS。
        HostClassLoader.verifyReadable(hostJar);
        List<Path> modJars = new ArrayList<>();
        for (Path modJar : paths.subList(1, paths.size())) {
            if (!Files.isRegularFile(modJar)) {
                return usage(err, "模组 jar 不存在或不是普通文件: " + modJar);
            }
            modJars.add(modJar);
        }
        // 零模组是合法调用，不是参数错误：内置注入源（标题界面身份、Mods 按钮）与模组无关，
        // 「只给宿主 jar」正是我们自己的加载器拉起原版的最小形态。判据只要求宿主 jar 在场。
        if (modJars.isEmpty()) {
            out.println("mods 0 本次没有任何模组：只加载宿主类与内置注入源");
        }
        // 禁用清单路径在这里登记一次（模组屏自己不解析游戏目录）：启动侧知道 mods 根，
        // 界面只读。没有禁用过就登记空——「没有清单」与「清单读不出来」在界面上是两句话。
        dev.unimute.host.LoadReportHandle.publishDisabledManifest(
                dev.unimute.host.arbitration.DisabledMods.latestManifest(modsRootOf(modJars)));
        // 索引必须按「注入层真正收到的宿主类」建：给了 --mappings 时那是改写后的 intermediary 字节，
        // 没给时才是原版原名。两边命名空间错位会让选择器查不到类，而报出来的却是「这个类不存在」——
        // 那是一条会把结论说反的假缺口。
        if (restoreDisabled) {
            Path modsRoot = modJars.isEmpty()
                    ? Path.of("mods").toAbsolutePath()
                    : modJars.get(0).toAbsolutePath().getParent();
            int restored = dev.unimute.host.arbitration.LaunchArbitration.restore(modsRoot);
            out.println("restore-disabled restored=" + restored
                    + (restored == 0 ? " reason=清单里没有待恢复的模组（或清单不存在）" : "")
                    + " root=" + modsRoot);
            return EXIT_PLANNED;
        }
        // 映射表能回答「哪几个命名空间两两之间投影得动」——这件事由表自己说，不由我们解析表头去猜。
        // 两种入口共用这一次读：先问它认不认目标空间，再决定要不要建成员投影。
        dev.unimute.preflight.host.HostNameMappings.NamespaceViews namespaceViews = null;
        if (mappings != null) {
            try {
                namespaceViews = dev.unimute.preflight.host.HostNameMappings.fromTinyV2AllPairs(mappings);
            } catch (IllegalArgumentException unusableTable) {
                // 读不懂的表是参数错（2），不是加载失败、更不是崩溃：表头少于两列时一条投影都建不起来。
                // 拒绝原文带码（NAMESPACE_HEADER_THIN 那一族），不在这里重拼一句。
                return refuseUsage(err, String.valueOf(unusableTable.getMessage()));
            }
            if (!namespaceViews.knowsNamespace(targetNamespace)) {
                // 带码拒绝而不是退回原名：退回原名会让「这个类不存在」落到模组头上，
                // 而我们其实连它写的那一列都没在读。
                return refuseUnknownNamespace(namespaceViews, targetNamespace, err);
            }
            out.println("host-index target-namespace " + targetNamespace
                    + " namespaces=" + String.join(",", namespaceViews.namespaces())
                    + " pairs=" + (namespaceViews.namespaces().size() * (namespaceViews.namespaces().size() - 1)));
            printMappingsSource(supplied, mappings, out);
            if (mojmapMappings != null) {
                out.println(mojmapMappings.originLine(mojmap));
            }
        } else {
            printMappingsSource(null, null, out);
        }
        JarInjectionTargetRegistry index;
        // 宿主投影表只建一次：注入索引与转换器用的是同一份（两处各建一份就会出现
        // 「索引说这个类叫 A、转换器说它叫 B」这种谁都想不到的错配）。
        dev.unimute.preflight.host.HostMemberProjection hostProjection = null;
        if (mojmap != null) {
            // 真客户端 jar + mojmap 命名索引 + intermediary 成员投影：这是投影接线的那条路。
            // 它替代「把宿主类改写成 intermediary 再索引」——后者只有一个命名空间，成员级判定答不上来。
            hostProjection = dev.unimute.preflight.host.HostMemberProjection.join(
                    mojmapMappings.asNameMappings(),
                    dev.unimute.preflight.host.HostNameMappings.fromTinyV2("intermediary", mappings));
            ResolvedLibraries resolved = resolveLibraries(versionJson, libraryPaths, out, false);
            index = mojmapIndex(hostJar, mappings, mojmap,
                    resolved.jars(), resolved.manifest(), out, hostProjection);
        } else if (mappings == null) {
            // 索引 jar 这一路的 coverage：产物自报「生成时并了几个库」，版本 json 自报「这个版本声明了几个库」，
            // 两个证人都齐才敢说 COMPLETE。清单只来自 --version-json 的 libraries 段；--libraries 目录只用来
            // resolve 路径（本机那份 libraries 目录是 forge/fabric 混装，拿它当清单会先撞 HOST_CLASS_CONFLICT）。
            ResolvedLibraries resolved = resolveLibraries(versionJson, libraryPaths, out, false);
            index = JarInjectionTargetRegistry.fromHostJar(hostJar, resolved.manifest().map(
                    known -> new JarInjectionTargetRegistry.LibraryInventory(known.declared(), known.resolved())));
        } else {
            // 目标空间由命令行指定：两侧都取同一份 Tiny v2 的列，不经 ProGuard 文本。
            // 默认值（intermediary）也建表：Forge 线制品的混入类写的是官方名，没有这张表就换不掉类名，
            // 只能把「我们没把名字投过去」记在制品账上（见方法注释里的真实制品证据）。
            hostProjection = projectionFromTiny(mappings, targetNamespace, namespaceViews).orElse(null);
            ResolvedLibraries resolved = resolveLibraries(versionJson, libraryPaths, out, false);
            index = intermediaryIndex(hostJar, mappings,
                    resolved.jars(), resolved.manifest(), out::println, hostProjection);
        }
        // 名字表自证：alias 表装没装、回答了多少个名字。它与上面那行 provenance 回答的是同一个问题——
        // 「我们凭什么说某个名字不存在」。没装时打 none 而不是 0：0 是「表在但空」。
        out.println("host-index alias " + index.aliasAudit().orElse("none"));
        // 索引自己攒的两件事必须由我们印出来，否则「我们选了第一条」与「这一整列视野我们判不了」
        // 在日志里一个字都没有——玩家少了功能却以为是模组坏了。判据在被索引侧，这里只是照原样印。
        printIndexSelfReport(index, out);
        // 宿主命名空间自证：一行写清本次用的宿主是哪个空间、两类条目各多少。
        // 起因是一次真实启动：Forge 模组引用 mojmap 名 net/minecraft/network/chat/TextColor，
        // 而宿主是 intermediary 那份（只有 class_5251），链接期只能看到一句 NoClassDefFoundError。
        printNamespaceFingerprint(hostJar, out);
        // 本批制品的类表：iris 注 sodium、indium 注 sodium 这类目标永远不在宿主 jar 里，
        // 不并进来就一律答成「不知道」——那是把我们的视野缺口记到模组头上。并进来之后 coverage 才敢说 COMPLETE：
        // 它同时要求「客户端 jar + 全部库在索引里」与「制品表在手上」，少一样都退回 INCOMPLETE。
        if (!modJars.isEmpty()) {
            dev.unimute.preflight.host.HostClassIndex.ArtifactIndex artifacts = artifactIndex(modJars);
            // 一件读不动的制品是**那一件**的事（MOD_ARCHIVE_UNREADABLE 那族），不许把整次启动打死；
            // 但它必须响亮：没有这一行，「这件没进表」与「这件没这个类」在报表上分不出来。
            // 一行一件，带制品名与码——跳过必须能对回具体是哪一个 jar，不然「少了一份类表」无从查起。
            for (dev.unimute.preflight.host.HostClassIndex.FailedSource unreadable : artifacts.failed()) {
                out.println("host-index artifact-unreadable " + unreadable.source().path().getFileName()
                        + " code=" + unreadable.refusal().code()
                        + " reason=" + unreadable.refusal().detail()
                        + "；本份整份不进索引，它会在制品读取那一步按该码显式拒绝");
            }
            if (artifacts.complete()) {
                index = index.withArtifactClasses(artifacts.index());
                out.println("host-index " + index.attributionEvidence("net.minecraft.client.main.Main")
                        + " indexed=" + index.size());
            } else if (artifacts.failed().size() == modJars.size()) {
                // 一个制品类表都没有时不许冒充「并进来了」：这行要说清退回到了哪一档，
                // 否则读者会把「索引里没有制品类」读成「这批制品的类都在宿主里」。
                out.println("host-index artifact-classes=none reason=本批制品一个都打不开，索引不含制品类表；"
                        + "依赖制品自有类的目标一律答 UNKNOWN（加载器未证实），不归模组");
            } else {
                // 半张制品表不许拿去声称 COMPLETE：少看一件就等于少看一批，而 COMPLETE 是「归因给模组」的举证门槛。
                out.println("host-index coverage=INCOMPLETE reasons:artifact-unreadable="
                        + artifacts.failed().size() + " skipped-artifact-table=yes（未读的制品一个类都没进表）");
            }
        }
        LoaderPipeline pipeline = new LoaderPipeline();
        // P5 的改名裁定落盘在 <游戏目录>/config/unimute/member-namespace.json：
        // 与 A4 的 conflict-choices.json 同目录、不同文件（那个文件的不变式是「每条都是玩家选过的」）。
        if (!modJars.isEmpty()) {
            Path modsParent = modJars.get(0).toAbsolutePath().getParent();
            if (modsParent != null && modsParent.getParent() != null) {
                pipeline.useConfigRoot(modsParent.getParent());
            }
        }
        // 转换器的目标类名归位表来自同一次宿主投影：Jade 这类制品的 refmap 只有成员键、没有类级映射，
        // renameClass 无从下手，只能由装配层把这张表递进去（{@code TargetProjection.shared()} 在没有属性时恒空）。
        if (hostProjection != null) {
            // 档案取自装配点解析出的那一份：这里再取一次就会出现「转换器按 A 版、投影按 B 版」。
            pipeline.useTargetProjection(dev.unimute.convert.TargetProjection.of(
                    hostProjection, pipeline.profile()));
        }
        out.println("target-projection present=" + pipeline.hasTargetProjection()
                + (hostProjection == null
                        ? " source=absent（目标空间就是宿主自己的 " + targetNamespace + "：目标类名不做命名空间归位）"
                        : " source=host-index target-namespace=" + targetNamespace));
        LoaderPipeline.Verdict verdict = pipeline.load(modJars, index);
        // 依赖求值的视野：每条依赖落在哪一档、素材覆盖到第几档。判决行只说「谁缺依赖」，
        // 这一行说「我们是带着第几档的视野说这句话的」——两者缺一个，读者分不出误杀与真缺口。
        for (String note : pipeline.dependencyNotes()) {
            out.println("dependencies " + note);
        }
        // 条款登记表取不到时的缺口：拒绝记录照旧构造，但「引用条款」那一栏无法核对。
        // 正常时这一行是 0——0 也要打，「没有缺口」与「这条路没接上」在别的日志里长得一模一样。
        List<String> clauseGaps = dev.unimute.contract.ClauseRegistry.unavailableGaps();
        out.println("clause-registry unavailable-gaps=" + clauseGaps.size());
        for (String gap : clauseGaps) {
            out.println("clause-registry gap " + gap);
        }
        // 逐件判决先行：组模式下每件制品都要有一行，被拒的那件只记它自己。
        // 此前聚合处遇到第一件拒绝就整批结束，45 件语料那次只有 1 件有判决行、44 件连转换都没做——
        // 没有逐件判决就没有通过率。
        for (LoaderPipeline.ArtifactOutcome outcome : pipeline.artifactOutcomes()) {
            if (outcome.refused()) {
                for (LoadRefusal refusal : outcome.refusals()) {
                    out.println("REFUSED " + outcome.artifact() + " " + dev.unimute.failure.RefusalLine.fields()
                            .code(refusal.code()).detail(refusal.detail()).render());
                }
            } else {
                out.println("PASS " + outcome.artifact() + " mods=" + String.join(",", outcome.modIds())
                        + " units=" + outcome.units().size());
                for (UmIr.LoadUnit unit : outcome.units()) {
                    out.println(UNITS_LINE_PREFIX + " artifact=" + outcome.artifact()
                            + " loader=" + unit.loader()
                            + " id=" + unit.modId()
                            + " version=" + unit.version()
                            + " side=" + unit.side()
                            + " descriptor=" + unit.descriptor()
                            + " pointer=" + unit.pointer()
                            + " stub=" + unit.stub()
                            + " sharing=" + unit.sharing());
                }
            }
        }
        for (String debt : pipeline.unmappedDebts()) {
            out.println("DEBT " + debt);
        }
        // 「本次加载放弃的注入」独立一节：这一节回答的是「哪个注入目标没落下」，与上面按码聚合的 DEBT 行
        // 是两种可见性。数据来自预检的真实拒绝记录（不是预测表）；没有放弃时印一行「无」。
        for (String line : LoaderPipeline.abandonedInjectionLines(pipeline.abandonedInjections())) {
            out.println(line);
        }
        // 逐件一行：缺口必须能分到件上，否则「缺口件不进分子」这条口径在整组的 stdout 上执行不了
        // （此前只有 tally 里的总数 11，谁带着那 11 条要再猜一次）。
        for (LoaderPipeline.ArtifactOutcome outcome : pipeline.artifactOutcomes()) {
            out.println("artifact mod=" + (outcome.modIds().isEmpty() ? "-" : String.join(",", outcome.modIds()))
                    + " gaps=" + outcome.debts().size()
                    + " refused=" + outcome.refusals().size()
                    + " surface=" + (pipeline.injectionSurfaceEvaluated() ? "evaluated" : "skipped")
                    + " file=" + outcome.artifact());
        }
        // 欠账的账要能对得上：总数、已归到件上的、没归到任何一件的。这是**观测行**，不是判据——
        // 判 PASS 只读上面那行 `artifact … gaps=`（同一份记录按 modId 求并，脚本不再自己数 DEBT）。
        int attributed = pipeline.attributedDebts();
        out.println("debts total=" + pipeline.unmappedDebts().size()
                + " attributed=" + attributed
                + " unattributed=" + (pipeline.unmappedDebts().size() - attributed));
        if (strict && !pipeline.unmappedDebts().isEmpty()) {
            // 严格模式是我们自己验收时「有债就停」的开关，不是默认行为：默认带着缺口继续加载、逐条打印，
            // 玩家自己决定要不要冒险，但知情权不能省。
            out.println("REFUSED strict: " + pipeline.unmappedDebts().size() + " 条能力缺口（--strict）");
            // 开了 strict 的人要的是「到底缺什么」：拒绝之后逐条点名，而不是只给一个总数。
            // 码取自缺口记录本身（不在这里重拼、也不换成别的码），与宿主那一侧的 refusal 行同一种写法。
            for (String line : strictRefusalLines(pipeline.conversionGaps())) {
                out.println(line);
            }
            if (pipeline.conversionGaps().isEmpty()) {
                // 这批欠账只有字符串形态（注入面的整组降级走的是那条）：逐条原文照印，
                // 宁可多印也不许只给一个数——「说了几条」与「说是哪几条」是两件事。
                for (String debt : pipeline.unmappedDebts()) {
                    out.println("refusal STRICT/UNMAPPED_DEBT detail=" + debt);
                }
            }
            return EXIT_REFUSED;
        }
        int dumpResult = dumpUnmapped(verdict, dumpUnmapped, out, err);
        if (dumpResult != EXIT_PLANNED) {
            return dumpResult;
        }
        return switch (verdict) {
            case LoaderPipeline.Verdict.Planned planned -> {
                // 冲突仲裁的位置是钉死的：转换与依赖求值之后（verdict 已经算出来）、装载之前
                // （RuntimeKernel 还没起）。拦下就到此为止，绝不「先跑起来再说」。
                Integer arbitrationExit = arbitrate(planned, modJars, injectionSurface, out);
                if (arbitrationExit != null) {
                    yield arbitrationExit;
                }
                // 内核必须复用这份索引（按注入层真正收到的宿主类建），不许自己再建一份——
                // 两份索引分叉过一次，方向是把正常模组判死。判决同理：这一次运行只认上面那一次判决，
                // 内核不再拿一份没有目标类名归位的 pipeline 重判一遍。
                RuntimeKernel.Outcome kernel =
                        RuntimeKernel.run(planned, pipeline.unmappedDebts(), modJars, TRACE_TICKS);
                if (kernel instanceof RuntimeKernel.Outcome.Refused refusedByKernel) {
                    // 内核自己已经判了拒绝时，trace 的 inputs 当然为空——那是拒绝的结果，不是原因。
                    // 在这里拿空 inputs 去套「放行前 trace 必须自洽」的闸门，会把内核的真码换成 TRACE_INVALID，
                    // 玩家看到一个说不出所以然的码，而真正的理由被盖掉了。
                    out.println("REFUSED");
                    for (LoadRefusal refusal : refusedByKernel.refusals()) {
                        out.println("refusal " + refusal);
                    }
                    RefusalTally tally = RefusalTally.of(refusedByKernel.refusals());
                    Map<RefusalTally.Bucket, Integer> byBucket = tally.byBucket();
                    out.println("tally CAPABILITY_GAP=" + byBucket.get(RefusalTally.Bucket.CAPABILITY_GAP)
                            + " LOADER_SELF_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_SELF_DEFECT)
                            + " LOADER_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_DEFECT)
                            + " MOD_DEFECT=" + byBucket.get(RefusalTally.Bucket.MOD_DEFECT)
                            + " MOD_CONFLICT=" + byBucket.get(RefusalTally.Bucket.MOD_CONFLICT)
                            + " total=" + tally.total());
                    printTallyByCode(tally, out);
                    yield EXIT_REFUSED;
                }
                LoadTrace trace = traceOf(kernel);
                // 零模组启动也是放行：那时「inputs 不能为空」是空判据（空 inputs 正是事实），其余判据照旧。
                // 放行前的 trace 自检不过，说明**我们装配出来的 trace 自己不成立**——那是我们的 bug，
                // 不是模组的事。此前它经 capabilityGap 出去、动作是拒绝放行，于是正常制品（appleskin）
                // 被一个「我们自己记错了」的结论判死，玩家看到一条指着模组的拒绝。
                // 改走 EXIT_ERROR(3) + INTERNAL_DEFECT：退出码与判决行两个维度都把它与「模组被拒」分开。
                requireSelfConsistentTrace(
                        TraceValidator.problems(trace, !planned.modIds().isEmpty()));
                printPlanned(planned, modJars, out);
                // 第二层嵌套载荷的缺口：convert 侧已经产出到 pipeline.nestedNotes()，而 CLI 判决路径此前零引用，
                // 于是三层嵌套的制品判 PASS、内层 jar 静默消失、stdout 一行都没有。这里逐条印出来。
                for (String line : nestedNoteLines(pipeline.nestedNotes())) {
                    out.println(line);
                }
                // 事件面与客户端面的能力缺口：此前只在装载期（HostRunner → EventBinder / ClientBinder）产出，
                // 计划面一行都没有——于是「32 件里 12 件的首条码」在判分那一面是隐形的。这里用**同一个扫描器、
                // 同一枚码**把它在计划面也印出来：不新造码、不改判决（制品在运行期不因此被拒，计划面也不拒）。
                // declarations 只算一次：两个面读的是同一份，算两遍就会有两份「同一事实」。
                Map<String, Path> planJarsByFileName = new LinkedHashMap<>();
                for (Path jar : modJars) {
                    planJarsByFileName.put(jar.getFileName().toString(), jar);
                }
                Map<String, HostRunner.ModDeclarations> planDeclarations =
                        HostRunner.declarationsOf(planned.mods(), planJarsByFileName);
                for (String line : eventGapLines(planDeclarations)) {
                    out.println(line);
                }
                for (String line : clientGapLines(planDeclarations)) {
                    out.println(line);
                }
                for (String note : pipeline.formatNotes()) {
                    out.println("format " + note);
                }
                RefusalTally tally = RefusalTally.of(List.of(), planned.plan().skipped());
                // 跳过数分两级印，键名带作用域：`skipped.plan=` 是**静态计划**跳过的声明数（required=false
                // 且目标类不在，整条配置缺席）。注入点级那个数此刻还算不出来——注入还没跑，
                // 它在注入台账落地之后印（`skipped.injectionPoint=`，见 apply 之后那一行）。
                // 合成一个裸 `skipped=` 时，读的人无法分辨这两件事，而它们对玩家说的话完全不同：
                // 前者是「模组标了可选、目标缺失」，后者是「目标在、注入点一处都没匹配」。
                out.println("skipped.plan=" + tally.planSkipped());
                printTallyByCode(tally, out);
                out.println("traceFingerprint: " + trace.fingerprint());
                if (reference != null) {
                    // 判决由 TraceDiffer 做，这里只把结果说成一行：相同，或第一处分叉在哪一节第几条、两边各是什么。
                    // 两份 trace 来自哪两个 sha 也一起印——「同输入」这句话要有凭据，否则比的是两件说不清的东西。
                    out.println(diffLine(diffTracePath, reference, trace));
                }
                if (execute) {
                    // Forge 的 interface injection：给原版类补 implements IForge*（接口上是 default，方法体不写）。
                    // 表随加载器发布在 classpath 上（带产物指纹），必须在加载器建起来之前装好：
                    // 类一旦 defineClass，字节就定死了。`--forge-interfaces` 只用于试验外部表。
                    // 与产品路径同一个装配点（`HostLauncher.assemble` 也调它）：两条路各写一份，
                    // 迟早只有一条被维护——产品那条就是这样丢掉整个装配步骤的。
                    InterfaceInjection.installForStartup(java.util.Optional.ofNullable(forgeInterfaces));
                    yield runHost(planned.mods(), modJars, hostJar, mappings, libraryPaths, versionJson, strict,
                            planned.classSet(), index, out);
                }
                yield EXIT_PLANNED;
            }
            case LoaderPipeline.Verdict.Refused refused -> {
                printRefused(refused, out);
                if (reference != null) {
                    out.println(DIFF_TRACE_FLAG + " skipped: 本次运行是拒绝，没有可比的 trace（拒绝记录见上）");
                }
                yield EXIT_REFUSED;
            }
            case LoaderPipeline.Verdict.PartiallyRefused partial -> {
                // 首行判决仍只有两个值：有任意制品被拒 → REFUSED。逐件明细行已经在本方法前面逐条打过，
                // 真相在那里；组级的「部分放行」不进通过率，通过率永远按制品算。
                printRefused(partial.refusals(), partial.modIds(), out);
                if (reference != null) {
                    out.println(DIFF_TRACE_FLAG + " skipped: 本次运行是拒绝，没有可比的 trace（拒绝记录见上）");
                }
                yield EXIT_REFUSED;
            }
        };
    }

    /**
     * 放行前的 trace 自检：不自洽就抛，走 {@code EXIT_ERROR}(3) + {@code INTERNAL_DEFECT}。
     *
     * <p>为什么是崩溃而不是拒绝：这道检查问的是**我们自己生成的 trace 是否成立**（inputs 是否为空、
     * 记账有没有记重），它与任何模组的声明无关。用一个拒绝码把它送进制品判决，等于用我们的 bug
     * 把正常模组判死——而「带码拒绝」与「加载器崩了」在退出码上必须分得开，正是三项同看那条判据的理由。
     *
     * <p>包内可见是为了让用例能直接喂一份自相矛盾的 trace，断言这里抛而不返回拒绝记录。
     */
    static void requireSelfConsistentTrace(List<String> problems) {
        if (problems.isEmpty()) {
            return;
        }
        throw new IllegalStateException(CrashDiagnostic.CODE
                + " [" + dev.unimute.failure.EventCodes.TRACE_INVALID + "]"
                + " 放行前 trace 不自洽（这是加载器自身的装配缺陷，不是模组被拒）："
                + String.join(" | ", problems));
    }

    /**
     * 「本次加载我们放弃了什么」：逐行、不聚合、不省略，哪怕几十行。
     *
     * <p>玩家看的是「我少了什么功能」，不是「我们统计到了什么」，所以每条都写成「哪个模组的什么没生效 + 为什么」，
     * 码放括号里。三类分开写：我们没做到（我方债）、别的制品或运行时提供（不适用）、不是缺口（无需处理）。
     *
     * <p>这一节的存在本身就是口径：**「静默少做」不合法**。做了、带码拒绝、做了一部分并说明，只有这三种结局。
     */
    private static void printGaveUp(
            HostRunner.Report report,
            InjectionWiring.Applied injection,
            List<UmIr.Mod> mods,
            PrintStream out) {
        List<String> debt = new ArrayList<>();
        List<String> notApplicable = new ArrayList<>();
        for (HostRunner.Gap gap : report.gaps()) {
            debt.add("模组 " + gap.modId() + " 的 " + gap.declaration() + " 没有生效（" + gap.code() + "）");
        }
        for (HostRunner.Gap gap : injection.gaps()) {
            notApplicable.add("模组 " + gap.modId() + " 的注入目标 " + gap.declaration()
                    + " 不在宿主里，跳过（" + gap.code() + "）");
        }
        // 宿主门面那一栏（AT 成员定位不到、界面/启动画面建不起来、事件永不派发）：不属于任何一件制品，
        // 所以不按模组分行。文本取 {@link HostBridge.FacadeGap#line()}，与接缝摘要印的是同一份。
        for (HostBridge.FacadeGap gap : HostBridge.gaps()) {
            debt.add("宿主门面 " + gap.line());
        }
        // 这句话的判据是**派发台账**，不是「订阅非空」：订阅登记了、也真的派发过了，就不许说「收不到回调」。
        // 反过来说，「有回读但无决策」在这里正好是该死的形态——读数必须决定这句话说不说。
        if (!report.subscribed().isEmpty()) {
            int delivered = EventDispatch.deliveredCount();
            if (delivered == 0) {
                debt.add("本次加载的 " + report.subscribed().size() + " 条事件订阅一条也收不到回调："
                        + "宿主还没有事件派发点，订阅只是被记下来了（"
                        + dev.unimute.failure.CapabilityGapCodes.Code.EVENT_UNMAPPED.code() + "）");
            } else {
                debt.add("本次加载的 " + report.subscribed().size() + " 条事件订阅里，已真的派发 " + delivered
                        + " 次；未被派发的那部分才是缺口（"
                        + dev.unimute.failure.CapabilityGapCodes.Code.EVENT_UNMAPPED.code() + "）");
            }
        }
        out.println("=== 本次加载放弃了什么（共 " + (debt.size() + notApplicable.size()) + " 条）===");
        for (String line : debt) {
            out.println("DEBT " + line);
        }
        for (String line : notApplicable) {
            out.println("N/A " + line);
        }
        if (debt.isEmpty() && notApplicable.isEmpty()) {
            out.println("没有放弃任何东西：所有声明的注入、注册与订阅都落到了实处");
        }
        out.println("=== 摘要结束 ===");
    }

    /**
     * 未承载声明的完整清单：拒绝行里「完整清单见 --dump-unmapped 输出」那句话的落点。
     *
     * <p>四列口径（与拒绝行同一坐标系，逐字符一致才有审计价值）：
     * <ul>
     *   <li>{@code code}：拒绝码（条款已在 contracts 里唯一映射到码，因此不再重复写条款号）；</li>
     *   <li>{@code declaration}：声明原文（未映射声明取 {@code declaration()}，拒绝记录取主体）；</li>
     *   <li>{@code location}：<b>声明位置指针</b>（{@code a.json#/x}、制品内条目名那种），
     *       没有指针时留空串——空=没有，占位符=假装有；</li>
     *   <li>{@code reason}：理由全文。</li>
     * </ul>
     * 排序键固定为 (code, location)，与制品输入顺序无关。不改变判决与退出码。
     *
     * @return 写出成功返回 {@value #EXIT_PLANNED}；写不出来返回 {@value #EXIT_ERROR}（IO 故障不是判决）
     */
    /**
     * 启动前冲突仲裁。
     *
     * <p>数据位置：规则在仓库根的 {@code rules/}（{@code compat-families.json}、{@code overlap-scope.json}），
     * 玩家的选择写在 {@code <mods 根的上一级>/config/unimute/conflict-choices.json}；{@code domain-ledgers.json}
     * 与注入面目录缺席是正常形态（{@code LaunchArbitration} 自己会记 {@code note}）。
     *
     * <p>三种结局都合法且必须区分：没结论放行（返回空）、有结论且玩家选了（应用后放行）、
     * 有结论但问不到玩家（拒绝装载，{@link LaunchChoice#UNAVAILABLE}）。**不许替玩家挑边**。
     *
     * @return 需要中止时的退出码；放行时为空
     */
    private static Integer arbitrate(
            LoaderPipeline.Verdict.Planned planned, List<Path> modJars, Path injectionSurface, PrintStream out)
            throws IOException {
        Map<String, Path> byFileName = new TreeMap<>();
        for (Path jar : modJars) {
            byFileName.put(jar.getFileName().toString(), jar);
        }
        Path modsRoot = modJars.isEmpty()
                ? Path.of("mods").toAbsolutePath()
                : modJars.get(0).toAbsolutePath().getParent();
        dev.unimute.host.arbitration.LaunchArbitration.Inputs inputs =
                new dev.unimute.host.arbitration.LaunchArbitration.Inputs(
                        modsRoot,
                        Path.of("rules/compat-families.json"),
                        Path.of("rules/overlap-scope.json"),
                        injectionSurface == null ? Path.of("preflight/injection-surface") : injectionSurface,
                        Path.of("contracts/domain-ledgers.json"),
                        modsRoot.resolve("..").normalize().resolve("config/unimute")
                                .resolve(dev.unimute.host.arbitration.LaunchArbitration.CHOICES_FILE));
        List<dev.unimute.host.arbitration.ArbitrationArtifact> artifacts =
                dev.unimute.host.arbitration.ArbitrationArtifact.fromIr(planned.mods(), byFileName);
        if (injectionSurface == null) {
            // 「没给这个开关」必须自己说一句：默认路径没人生产时，GLOBAL_IMPACT 恒 unchecked 这条事实
            // 才会在日志里有一个出处，而不是被读成「没有全局影响」。
            out.println("arbitration note injection-surface: 未提供 " + INJECTION_SURFACE_FLAG
                    + "，按默认路径 " + inputs.injectionSurface() + " 查找");
        }
        java.time.Instant now = java.time.Instant.now();
        dev.unimute.host.arbitration.LaunchArbitration.Prepared prepared =
                dev.unimute.host.arbitration.LaunchArbitration.prepare(inputs, artifacts, List.of(), now);
        // 观测行照印，且「印了就不折成 0」：这批行是玩家与开发者判断「到底有没有冲突」的唯一依据。
        for (String line : dev.unimute.host.arbitration.LaunchArbitration.reportLines(prepared)) {
            out.println("arbitration " + line);
        }
        if (!prepared.blocked()) {
            return null;
        }
        // 无法选择的结论（全局影响这一类）不能问「选哪边」，只能拒绝并把理由印全。
        for (dev.unimute.host.arbitration.ArbitrationFinding finding : prepared.result().blockingFindings()) {
            if (finding.options() == dev.unimute.host.arbitration.ArbitrationFinding.Options.BLOCKED) {
                // 领域双权威有它自己的码：`LAUNCH_CHOICE_UNAVAILABLE` 说的是「问不到玩家」，
                // 而这里的事实是「两个模组抢同一个领域」。两句话对读者完全不同。
                java.util.Optional<dev.unimute.failure.LoadRefusal> conflict =
                        dev.unimute.host.arbitration.ArbitrationRefusals.criticalDependencyConflict(finding);
                if (conflict.isPresent()) {
                    out.println("REFUSED");
                    out.println("refusal " + conflict.get());
                    return EXIT_REFUSED;
                }
                out.println("REFUSED " + dev.unimute.failure.RefusalLine.fields().code(LaunchChoice.UNAVAILABLE)
                        .subject(finding.subject())
                        .reason("这条结论没有可选项（不是玩家能选的冲突）")
                        .detail(finding.logLine()).render());
                return EXIT_REFUSED;
            }
        }
        // 规则指纹与 prepare 用的是同一份文件：缺文件时 fingerprint 为空串、problems 记下原因，
        // 这里照打不留白——「没有规则」与「规则读坏了」在玩家那里长得一样，在日志里必须分开。
        dev.unimute.host.arbitration.CompatFamilies.Rules rules =
                dev.unimute.host.arbitration.CompatFamilies.load(inputs.rules());
        rules.problems().forEach(problem -> out.println("arbitration note rules: " + problem));
        String rulesFingerprint = rules.fingerprint();
        // 先落盘再问人：无发现时也写（内容是 clean 行），这样「没写」与「没发现」在文件层面就分得开。
        Path gameDir = modsRoot.resolve("..").normalize();
        Path arbitrationFile = gameDir.resolve("unimute-arbitration.txt");
        String arbitrationBody = String.join(System.lineSeparator(),
                dev.unimute.host.arbitration.ArbitrationSummary.playerLines(
                        prepared.result(), dev.unimute.host.arbitration.ArbitrationSummary.Text.EN));
        Files.writeString(arbitrationFile, arbitrationBody);
        out.println("arbitration file=" + arbitrationFile + " findings=" + prepared.result().findings().size());
        for (dev.unimute.host.arbitration.ArbitrationFinding finding : prepared.toAsk()) {
            java.util.Optional<LaunchChoice> ui = LaunchChoice.installed();
            // 「两个模组抢同一个领域」有它自己的码；`LAUNCH_CHOICE_UNAVAILABLE` 只该说「问不到玩家」。
            java.util.Optional<dev.unimute.failure.LoadRefusal> conflict =
                    dev.unimute.host.arbitration.ArbitrationRefusals.criticalDependencyConflict(finding);
            if (ui.isEmpty()) {
                if (conflict.isPresent()) {
                    out.println("REFUSED");
                    out.println("refusal " + conflict.get());
                    out.println("arbitration note 没有可用的选择界面（无头启动或界面未装上）："
                            + "这一条本来要玩家挑边，现在只能停在这里");
                    return EXIT_REFUSED;
                }
                out.println("REFUSED " + dev.unimute.failure.RefusalLine.fields().code(LaunchChoice.UNAVAILABLE)
                        .subject(finding.subject())
                        .reason("有冲突需要玩家裁决，但当前没有可用的选择界面（无头启动或界面未装上）；"
                                + "加载器不替玩家挑边")
                        .detail(finding.logLine()).render());
                return EXIT_REFUSED;
            }
            dev.unimute.host.arbitration.LaunchChoiceModel model =
                    new dev.unimute.host.arbitration.LaunchChoiceModel(finding);
            int picked = ui.get().ask(model.title(), model.lines(), model.optionCount());
            if (picked < 0) {
                if (conflict.isPresent()) {
                    out.println("REFUSED");
                    out.println("refusal " + conflict.get());
                    out.println("arbitration note 玩家关窗或没有选择：加载器不替玩家挑边，冲突停在原地");
                    return EXIT_REFUSED;
                }
                out.println("REFUSED " + dev.unimute.failure.RefusalLine.fields().code(LaunchChoice.UNAVAILABLE)
                        .subject(finding.subject())
                        .reason("玩家关窗或没有选择；加载器不替玩家挑边")
                        .detail(finding.logLine()).render());
                return EXIT_REFUSED;
            }
            model.selectOption(picked);
            dev.unimute.host.arbitration.LaunchArbitration.Applied applied =
                    dev.unimute.host.arbitration.LaunchArbitration.decide(
                            inputs, finding, model.confirm(), rulesFingerprint, artifacts,
                            java.time.Instant.now());
            out.println("arbitration applied subject=" + applied.finding().subject()
                    + " chose=" + applied.choice().chose() + " " + applied.outcome().summaryLine());
        }
        return null;
    }

    private static int dumpUnmapped(
            LoaderPipeline.Verdict verdict, Path target, PrintStream out, PrintStream err) throws IOException {
        if (target == null) {
            return EXIT_PLANNED;
        }
        List<String[]> rows = new ArrayList<>();
        String artifact = "-";
        java.util.TreeSet<String> clauses = new java.util.TreeSet<>();
        if (verdict instanceof LoaderPipeline.Verdict.Refused refused) {
            for (LoadRefusal refusal : refused.refusals()) {
                clauses.add(refusal.clause());
                if (artifact.equals("-")) {
                    artifact = refusal.subject();
                }
                List<String> locations = refusal.attribution() instanceof Attribution.SingleModArtifact single
                        ? single.locationsInModArtifact()
                        : List.of();
                String reason = refusal.detail().replace('\n', ' ');
                if (locations.isEmpty()) {
                    rows.add(new String[] {refusal.code(), refusal.subject(), "", reason});
                    continue;
                }
                for (String location : locations) {
                    // 与主体同名的不算「制品内位置」：它是制品名，不是指针。指针缺失就是空串。
                    String pointer = location.equals(refusal.subject()) ? "" : location;
                    rows.add(new String[] {refusal.code(), refusal.subject(), pointer, reason});
                }
            }
        }
        if (verdict instanceof LoaderPipeline.Verdict.Planned planned) {
            for (UmIr.Mod mod : planned.mods()) {
                if (artifact.equals("-")) {
                    artifact = mod.artifact().fileName();
                }
                for (UmIr.UnmappedDeclaration declaration : mod.unmappedDeclarations()) {
                    rows.add(new String[] {
                        dev.unimute.failure.Refusals.UNMAPPED_DECLARATIONS,
                        declaration.declaration(),
                        declaration.pointer(),
                        declaration.reason().replace('\n', ' ')
                    });
                }
            }
        }
        rows.sort(java.util.Comparator.comparing((String[] row) -> row[0])
                .thenComparing(row -> row[2])
                .thenComparing(row -> row[1]));
        StringBuilder body = new StringBuilder();
        char tab = (char) 9;
        char newline = (char) 10;
        for (String[] row : rows) {
            body.append(row[0]).append(tab).append(row[1]).append(tab).append(row[2]).append(tab);
            body.append(row[3]).append(newline);
        }
        String header = "dump-unmapped entries=" + rows.size() + " artifact=" + artifact
                + (clauses.isEmpty() ? "" : " clauses=" + String.join(",", clauses));
        if ("-".equals(target.toString())) {
            out.print(body);
            out.println(header + " (stdout)");
            return EXIT_PLANNED;
        }
        // 写不出来就是环境故障，不在这里折成判决：抛给 execute，由它统一走 EXIT_ERROR。
        Files.writeString(target, body.toString());
        out.println(header + " path=" + target);
        return EXIT_PLANNED;
    }

    /**
     * 写回校验拒绝：{@code WRITTEN_BYTECODE_INVALID} + 类#方法 + 第一处失败的行，走拒绝档（{@value #EXIT_REFUSED}）。
     *
     * <p>不折成 {@value #EXIT_ERROR}：字节坏了是判定结论（我们写坏了），不是环境故障；折成崩溃会让脚本把它
     * 读成「加载器出了问题但不知道哪一类」，而这条码本来就该出现在拒绝报表里。
     */
    private static int refuseWrittenBytecode(
            WrittenBytecodeVerification.WrittenBytecodeInvalid invalid, PrintStream out) {
        LoadRefusal refusal = Refusals.refuse(new dev.unimute.failure.FailureClassifier.Draft(
                invalid.code(),
                invalid.subject(),
                "CLS-022",
                invalid.detail(),
                new Attribution.LoaderInternal(
                        "host-class-loader", "写回宿主类之前，字节必须通过数据流校验", true)));
        out.println("REFUSED");
        out.println("refusal " + refusal);
        RefusalTally tally = RefusalTally.of(List.of(refusal));
        Map<RefusalTally.Bucket, Integer> byBucket = tally.byBucket();
        out.println("tally CAPABILITY_GAP=" + byBucket.get(RefusalTally.Bucket.CAPABILITY_GAP)
                + " LOADER_SELF_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_SELF_DEFECT)
                + " LOADER_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_DEFECT)
                + " MOD_DEFECT=" + byBucket.get(RefusalTally.Bucket.MOD_DEFECT)
                + " MOD_CONFLICT=" + byBucket.get(RefusalTally.Bucket.MOD_CONFLICT)
                + " total=" + tally.total());
        printTallyByCode(tally, out);
        return EXIT_REFUSED;
    }

    /**
     * 一行写清这张表**是什么来历**：我们声明的那份 / 外部表（带码）/ 一条都没给。
     *
     * <p>为什么不合成一个布尔：三档的后续动作不同——「声明表」可以直接信，「外部表」要让人看见它没被核过，
     * 「没给」则是另一条索引路径。折成一个 {@code boolean verified} 会让「外部表」与「没给」在日志里长得一样。
     */
    private static void printMappingsSource(
            dev.unimute.preflight.host.MappingLibrary.Supplied supplied, Path mappings, PrintStream out) {
        if (supplied instanceof dev.unimute.preflight.host.MappingLibrary.Supplied.Declared declared) {
            out.println("mappings-source=declared file=" + declared.file() + " sha256=" + declared.sha256()
                    + " namespaces=" + String.join(",", declared.namespaces())
                    + " —— 与清单声明的那份逐字节一致");
            return;
        }
        if (supplied instanceof dev.unimute.preflight.host.MappingLibrary.Supplied.External external) {
            // 外部表（玩家自己的 Fabric mappings.tiny）：**不核过不等于「没有」，也不等于「已核」**。
            // 照原样用、判定继续，但这一行必须打出来——否则「给错表不报错」那条裂缝就又开了。
            out.println("mappings-source=external code=" + dev.unimute.preflight.host.MappingTables.UNPINNED_CODE
                    + " file=" + (mappings == null ? "<none>" : mappings.getFileName()) + " sha256=" + external.sha256()
                    + " —— 不是加载器声明的那份快照，未经核验；按原样使用，判定继续");
            return;
        }
        out.println("mappings-source=none —— 本次没有任何映射表：宿主按原名索引");
    }

    /**
     * 传进来的表声称是我们声明的那份、字节却不是：**拒绝**（{@value #EXIT_REFUSED}）。
     *
     * <p>为什么不继续：按它算出来的每一个名字都不成立，而症状会出现在模组身上（「它引用了不存在的成员」）。
     * 码用登记过的 {@code MAPPING_TABLE_SHA_MISMATCH}——「核过了、不符」正是这一格。
     */
    private static int refuseReplacedTable(
            dev.unimute.preflight.host.MappingLibrary.Supplied.Replaced replaced, Path mappings, PrintStream out) {
        out.println("REFUSED " + Refusals.MAPPING_TABLE_SHA_MISMATCH + ": 传进来的 " + mappings
                + " 名字是清单里的 " + replaced.file() + "，字节却不是加载器声明的那一份"
                + "（声明 sha256=" + replaced.declaredSha256() + "，实际 sha256=" + replaced.actualSha256()
                + "）：这张表被换过或被改坏，按它算出来的名字一条都不成立");
        return EXIT_REFUSED;
    }

    /**
     * 目标版本没有档案：与制品级拒绝同一条出口（{@value #EXIT_REFUSED}），理由由档案类自己给。
     *
     * <p>为什么不让它落进 {@code refuseUncaught}：那是 {@value #EXIT_ERROR}（崩溃档）。
     * 缺档案是「我们没做到、这次不装载」，玩家要的是「换回有档案的版本」或「等我们补」，
     * 而不是一条崩溃诊断。
     */
    private static int refuseMappingProfile(
            dev.unimute.preflight.host.MappingProfile.MissingProfile missing, PrintStream out) {
        LoadRefusal refusal = missing.refusal();
        out.println("REFUSED");
        out.println("refusal " + refusal);
        RefusalTally tally = RefusalTally.of(List.of(refusal));
        Map<RefusalTally.Bucket, Integer> byBucket = tally.byBucket();
        out.println("tally CAPABILITY_GAP=" + byBucket.get(RefusalTally.Bucket.CAPABILITY_GAP)
                + " LOADER_SELF_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_SELF_DEFECT)
                + " LOADER_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_DEFECT)
                + " MOD_DEFECT=" + byBucket.get(RefusalTally.Bucket.MOD_DEFECT)
                + " MOD_CONFLICT=" + byBucket.get(RefusalTally.Bucket.MOD_CONFLICT)
                + " total=" + tally.total());
        printTallyByCode(tally, out);
        return EXIT_REFUSED;
    }

    /**
     * 嵌套载荷缺口的玩家面行：与「放弃清单」同形（{@code abandoned} 前缀），一条一行。
     *
     * <p>为什么必须印：{@code convert/NestedModules} 把「这一层里还有内嵌 jar，我们只展开一层」记成
     * {@code NESTED_JAR_UNSUPPORTED} 并跳过，外层制品照常装载。若 CLI 判决路径不印它，玩家看到的是
     * 一件 PASS 的制品，而他随包带来的依赖库静默消失——那是「静默少做」。
     */
    static java.util.List<String> nestedNoteLines(java.util.Map<String, java.util.List<String>> notes) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        new java.util.TreeMap<>(notes).forEach((artifact, artifactNotes) -> {
            for (String note : artifactNotes) {
                lines.add("abandoned nested " + artifact + " " + note);
            }
        });
        return java.util.List.copyOf(lines);
    }

    private static int refuseUnusableJar(HostClassLoader.UnusableJarException unusable, PrintStream out) {
        Path jar = unusable.jar();
        LoadRefusal refusal = Refusals.refuse(new dev.unimute.failure.FailureClassifier.Draft(
                HostClassLoader.UnusableJarException.CODE,
                jar == null ? "library-jar" : jar.getFileName().toString(),
                "CLS-022",
                unusable.reason(),
                new Attribution.LoaderInternal("host-class-loader", "输入 jar 必须是可读的 zip 容器", true)));
        out.println("REFUSED");
        out.println("refusal " + refusal);
        RefusalTally tally = RefusalTally.of(List.of(refusal));
        Map<RefusalTally.Bucket, Integer> byBucket = tally.byBucket();
        out.println("tally CAPABILITY_GAP=" + byBucket.get(RefusalTally.Bucket.CAPABILITY_GAP)
                + " LOADER_SELF_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_SELF_DEFECT)
                + " LOADER_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_DEFECT)
                + " MOD_DEFECT=" + byBucket.get(RefusalTally.Bucket.MOD_DEFECT)
                + " MOD_CONFLICT=" + byBucket.get(RefusalTally.Bucket.MOD_CONFLICT)
                + " total=" + tally.total());
        printTallyByCode(tally, out);
        return EXIT_REFUSED;
    }

    /**
     * 索引里同名类来自两份不同代字节：带码拒绝，不做就近取舍。
     *
     * <p>为什么不是崩溃：这是输入（库 jar 集合）的形态，不是我们不变量被破坏，所以走
     * {@value HostCodes#HOST_CLASS_CONFLICT} + 两个来源，而不是 {@code INTERNAL_DEFECT} 的首三帧。
     */
    private static int refuseClassConflict(
            dev.unimute.preflight.host.HostClassIndex.ConflictingClassException conflict, PrintStream out) {
        LoadRefusal refusal = Refusals.refuse(new dev.unimute.failure.FailureClassifier.Draft(
                HostCodes.HOST_CLASS_CONFLICT,
                "host-index",
                "CLS-022",
                conflict.getMessage(),
                new Attribution.LoaderInternal("host-index", "同名类必须来自同一代字节", true)));
        out.println("REFUSED");
        out.println("refusal " + refusal);
        RefusalTally tally = RefusalTally.of(List.of(refusal));
        Map<RefusalTally.Bucket, Integer> byBucket = tally.byBucket();
        out.println("tally CAPABILITY_GAP=" + byBucket.get(RefusalTally.Bucket.CAPABILITY_GAP)
                + " LOADER_SELF_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_SELF_DEFECT)
                + " LOADER_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_DEFECT)
                + " MOD_DEFECT=" + byBucket.get(RefusalTally.Bucket.MOD_DEFECT)
                + " MOD_CONFLICT=" + byBucket.get(RefusalTally.Bucket.MOD_CONFLICT)
                + " total=" + tally.total());
        printTallyByCode(tally, out);
        return EXIT_REFUSED;
    }

    /** {@code --diff-trace} 指向的文件读不出来或不是 trace JSON：**参数错**，不是模组被拒、也不是我们崩了。 */
    static final class UnusableTraceReference extends RuntimeException {
        UnusableTraceReference(String reason) {
            super(reason);
        }
    }

    /**
     * 读 {@code --diff-trace} 那份参照：接受两种形态——trace 本体，或带 {@code trace} 字段的判决文件（golden 是后者）。
     *
     * <p>读不出来就**抛** {@link UnusableTraceReference}，把「文件坏了」与「不是 trace JSON」分成两句话——
     * 不返回空、不吞：返回空会把「我们没取到」说成「这份参照本来就没有」，而那两件事在读者眼里正好相反。
     */
    static LoadTrace readTraceReference(Path path) {
        com.fasterxml.jackson.databind.JsonNode read;
        try {
            read = new com.fasterxml.jackson.databind.ObjectMapper()
                    .readTree(Files.readString(path, StandardCharsets.UTF_8));
        } catch (IOException unreadable) {
            throw new UnusableTraceReference("文件读不出来: " + unreadable + "（" + path + "）");
        }
        com.fasterxml.jackson.databind.JsonNode body = read.has("trace") ? read.path("trace") : read;
        try {
            return LoadTrace.fromJson(body);
        } catch (RuntimeException malformed) {
            throw new UnusableTraceReference("不是 trace JSON（要一份 trace 本体，或带 trace 字段的判决文件）: "
                    + malformed.getClass().getSimpleName() + ": " + malformed.getMessage());
        }
    }

    /** 对照文件不可用：一行人话 + 用法出口，退出码取 {@link #EXIT_USAGE}——路径是玩家给的，不是模组的事。 */
    private static int refuseUnusableTraceReference(UnusableTraceReference unusable, PrintStream err) {
        return usage(err, DIFF_TRACE_FLAG + " " + unusable.getMessage());
    }

    /**
     * 一行对照结论：相同，或第一处分叉在哪一节、第几条、两边各是什么。
     *
     * <p>两侧的 trace 指纹一起印：「同输入」这句话要有凭据，否则读者分不清比的是哪两份东西。
     * {@code index} 在这里印成 1 起（与 {@code TraceDiffer.Divergence#describe} 同一种数法），
     * 免得同一处引用在日志里出现两种序号。
     */
    static String diffLine(Path referencePath, LoadTrace reference, LoadTrace fresh) {
        String head = "trace-diff against=" + referencePath.getFileName()
                + " reference=" + reference.fingerprint() + " fresh=" + fresh.fingerprint();
        java.util.Optional<TraceDiffer.Divergence> divergence = TraceDiffer.firstDivergence(reference, fresh);
        if (divergence.isEmpty()) {
            return head + " identical";
        }
        TraceDiffer.Divergence first = divergence.orElseThrow();
        return head + " divergent section=" + first.section() + " index=" + (first.index() + 1)
                + " expected=" + first.expected() + " actual=" + first.actual();
    }

    /**
     * 计划面的「事件面能力缺口」行：与装载期同一扫描器、同一枚码（{@link dev.unimute.failure.CapabilityGapCodes.Code#EVENT_UNMAPPED}）。
     *
     * <p>为什么计划面也要出：事件缺口此前只在 {@code HostRunner} 里经 {@code EventBinder} 产出，
     * 而判分走的是计划路径——于是「这个模组装了，但它订阅的事件我们派不了」在判决那一面一个字都没有。
     * 这里不新造判据、不改判决，只把已经有的事实搬到看得见的地方。
     */
    private static List<String> eventGapLines(List<UmIr.Mod> mods, List<Path> modJars) throws IOException {
        if (mods.isEmpty()) {
            return List.of();
        }
        Map<String, Path> byFileName = new LinkedHashMap<>();
        for (Path jar : modJars) {
            byFileName.put(jar.getFileName().toString(), jar);
        }
        return eventGapLines(HostRunner.declarationsOf(mods, byFileName));
    }

    /** 计划面的「事件面能力缺口」行（同一份 declarations，供两处共用一次扫描）。 */
    private static List<String> eventGapLines(Map<String, HostRunner.ModDeclarations> declarations) {
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, HostRunner.ModDeclarations> entry : declarations.entrySet()) {
            for (dev.unimute.adapt.event.EventScanResult scan : entry.getValue().events()) {
                for (dev.unimute.adapt.event.UnmappedEventSubscription unmapped : scan.unmapped()) {
                    lines.add("DEBT 放弃：" + unmapped.code() + " 模组=" + entry.getKey() + " " + unmapped.message()
                            + "（计划面可见性：这条在装载期同样记，计划面此前看不见）");
                }
            }
        }
        return lines;
    }

    /**
     * 计划面的「客户端声明能力缺口」行：与装载期 {@code adapt/client/ClientBinder} 同一份 declarations、同一枚码。
     *
     * <p><b>为什么必须补这一处</b>：{@code CLIENT_UNMAPPED} 此前**只有装载期一个产出点**，
     * 计划面的逐条明细里这个码一次都不出现——于是按码聚合的报表把它读成「0 条」，
     * 而这条债早在扫描时就量化过了。装载面能印、计划面印不出来，是同一个事实有两种可见性，
     * 不是两种事实。
     */
    private static List<String> clientGapLines(Map<String, HostRunner.ModDeclarations> declarations) {
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, HostRunner.ModDeclarations> entry : declarations.entrySet()) {
            for (dev.unimute.adapt.client.ClientScanResult<dev.unimute.adapt.client.ClientRegistration> scan
                    : entry.getValue().client()) {
                for (dev.unimute.adapt.client.UnmappedClientDeclaration unmapped : scan.unmapped()) {
                    lines.add("DEBT 放弃："
                            + dev.unimute.failure.CapabilityGapCodes.Code.CLIENT_UNMAPPED.code()
                            + " 模组=" + entry.getKey() + " " + unmapped.message()
                            + "（计划面可见性：这条在装载期同样记，计划面此前看不见）");
                }
            }
        }
        return lines;
    }

    private static int usage(PrintStream err, String problem) {
        return refuseUsage(err, problem);
    }

    /**
     * 参数错的唯一出口：一行拒绝原文（带码时就是那条码）+ 用法，退出码 2。
     *
     * <p>单独有一个名字是因为它是 catch 里唯一的提出路：把「读不懂的映射表」这类例外折成判决而不是崩溃，
     * 折的地方必须写得出来（静默兜底会让一次参数错误长成一次 exit 3）。
     */
    private static int refuseUsage(PrintStream err, String problem) {
        err.println("错误: " + problem);
        err.print(USAGE);
        return EXIT_USAGE;
    }

    /** 生产入口跑的 tick 次数：固定值保证同一输入产出的 trace 逐字节相同。 */
    static final int TRACE_TICKS = 2;

    /** 显式开启真执行的开关：默认路径的判决输出与退出码保持逐字节不变。 */
    static final String EXECUTE_FLAG = "--run";

    /** 原版 jar 作运行期宿主时的映射来源：official → intermediary（Fabric Tiny v2）。 */
    static final String MAPPINGS_FLAG = "--mappings";

    /** 第三方库（{@code libraries/} 下非 MC 的 jar）或它们的目录，可重复。 */
    static final String LIBRARIES_FLAG = "--libraries";

    /** 接口注入表：每行 {@code 类内部名<TAB>接口1,接口2}，由 L3 反推。 */
    static final String FORGE_INTERFACES_FLAG = "--forge-interfaces";

    /** 官方（mojmap）映射文件：给了它，宿主索引换成 mojmap 命名，intermediary 由成员级投影翻译。 */
    static final String MOJMAP_FLAG = "--mojmap";

    /**
     * 模组把目标名写在哪个命名空间：{@code --target-namespace <ns>}，默认 {@code intermediary}。
     *
     * <p>为什么要有这一面：{@link #MOJMAP_FLAG} 那条路要求手里有一份 Mojang 的 ProGuard 文本，
     * 而同一件事实在 Tiny v2 里往往已经有那一列。那张表能自己回答「哪几个命名空间两两之间投影得动」，
     * 我们就不该再要求调用方额外准备一份文本、也不该自己去解析 tiny 的头。
     *
     * <p>命名空间不在表头时带码拒绝（{@code NAMESPACE_UNKNOWN}）而不是退回原名：退回原名等于
     * 「模组写的是官方名，我们当成 intermediary 名去查」，查不到时那句「这个类不存在」会算在模组头上。
     */
    static final String TARGET_NAMESPACE_FLAG = "--target-namespace";

    /**
     * 未承载声明的完整清单出口：{@code --dump-unmapped <path>}，省略路径则写 stdout。
     *
     * <p>拒绝行只印预算内的条目并指向这里，因此这个入口必须能复跑：每行
     * {@code code<TAB>declaration<TAB>location<TAB>reason}，按 {@code (code, location)} 排序。
     * 它<b>不改变任何判决与退出码</b>，只多一条输出通道。
     */
    static final String DUMP_UNMAPPED_FLAG = "--dump-unmapped";

    /**
     * 一个字符之差（漏写 / 多写 / 替换 / 相邻换位）才算「可能是想输入的开关」；差两个以上就是普通参数。
     *
     * <p>为什么不拒绝：这些开关与 MC 自己的参数走同一个循环，判错的代价是把游戏参数吃掉。
     * 所以这里只回答「要不要提醒」，判决仍然交给调用点——提醒一行、照旧透传。
     */
    static boolean nearMiss(String given, String known) {
        if (given.equals(known) || Math.abs(given.length() - known.length()) > 1) {
            return false;
        }
        int i = 0;
        int j = 0;
        int edits = 0;
        while (i < given.length() && j < known.length()) {
            if (given.charAt(i) == known.charAt(j)) {
                i++;
                j++;
                continue;
            }
            if (++edits > 1) {
                return false;
            }
            if (given.length() > known.length()) {
                i++;
                continue;
            }
            if (given.length() < known.length()) {
                j++;
                continue;
            }
            if (i + 1 < given.length() && j + 1 < known.length()
                    && given.charAt(i) == known.charAt(j + 1) && given.charAt(i + 1) == known.charAt(j)) {
                i += 2;
                j += 2;
                continue;
            }
            i++;
            j++;
        }
        return edits + Math.max(given.length() - i, known.length() - j) <= 1;
    }

    /**
     * 严格模式：默认宽松+响亮（能做多少做多少，每条都说出来），{@code --strict} 下任何「我方债」直接拒绝并停止。
     *
     * <p>玩家自己决定要不要冒险，但知情权不能省——所以默认永不静默，严格模式只是把「说出来」升级成「停下来」。
     */
    static final String STRICT_FLAG = "--strict";

    /**
     * trace 对照：{@code --diff-trace <文件>}，跑完把现场 trace 与盘上那份比对。
     *
     * <p>为什么要有这一面：{@code TraceDiffer} 是 CLS-021 的判据（同输入必有同 trace；不同要指出第一处分叉），
     * 而它此前**只有测试能调**——偏偏误杀分析最需要它的就是人（同一批制品、两次运行、第一次分叉在哪）。
     * 这不是第二份比对逻辑：命令行只把两份 trace 交给同一个 {@code TraceDiffer}，判决仍由它做。
     *
     * <p>为什么读不出来算参数错（{@code EXIT_USAGE}=2）而不是拒绝（1）或崩溃（3）：路径是玩家给的，
     * 文件坏了不是模组的事、也不是我们的装配崩了。三种结局里这一条走「不能做并说清为什么」。
     */
    static final String DIFF_TRACE_FLAG = "--diff-trace";

    /**
     * 版本 json：按它列出的 maven 坐标挑库，而不是把 {@code libraries/} 整棵树扫进来。
     *
     * <p>整棵树里同一个库有多个版本（实测 authlib 有 4 个），随便挑一个就是
     * {@code NoSuchMethodError}——那不是我们的映射错了，是依赖版本选错了。
     */
    static final String VERSION_FLAG = "--version-json";

    /** 注入面目录：L4 在给了路径时把注入面写进去，冲突仲裁读它判 GLOBAL_IMPACT。不复用硬编码路径。 */
    static final String INJECTION_SURFACE_FLAG = "--injection-surface";

    /** 从启停清单恢复被移到 .disabled 的模组，恢复完就退出（界面文案承诺过「可从清单恢复」）。 */
    static final String RESTORE_DISABLED_FLAG = "--restore-disabled";

    /**
     * 参与「近似拼错」比对的开关：只有 loader 级的那几个。
     *
     * <p>放在全部开关常量**之后**：静态初始化器不许前向引用（`illegal forward reference`），
     * 而这张表天生要把它们全列一遍。
     *
     * <p>游戏自己的参数（`--username`、`--width`…）不在此列——它们本来就该原样透传，
     * 拿它们去跟我们的开关算编辑距离只会制造噪声。
     */
    private static final List<String> NEAR_MISS_FLAGS = List.of(
            EXECUTE_FLAG, MAPPINGS_FLAG, LIBRARIES_FLAG, FORGE_INTERFACES_FLAG, MOJMAP_FLAG,
            TARGET_NAMESPACE_FLAG,
            DUMP_UNMAPPED_FLAG, STRICT_FLAG, DIFF_TRACE_FLAG, VERSION_FLAG, INJECTION_SURFACE_FLAG,
            RESTORE_DISABLED_FLAG);

    /** 加载器自身的库一律不进运行期父层：它们是输入格式的参考数据，不是运行时主导。 */
    private static final List<String> REFUSED_LIBRARY_PREFIXES =
            List.of("net.minecraftforge:", "cpw.mods:", "net.fabricmc:", "org.spongepowered:mixin:", "com.mojang:forge");

    /** 加载器自身的版本：模组列表第一行显示它，与 {@link ModList#LOADER_ID} 一起构成「加载器也是一个模组」。 */
    static final String LOADER_VERSION = "0.1.0";

    /** 目标游戏版本：品牌串与模组列表都用它，不在两处各写一遍。 */
    static final String GAME_VERSION = "1.20.1";

    /**
     * 每个模组的适配层声明：**从制品的注册点扫描结果构造**，不是空表。
     *
     * <p>为什么只带扫描面、不带源码级调用列表：类文件里的注册标识符多数是运行期算出来的，静态扫描写成
     * 「identifier 已知」就是编造（见 {@link RegistrySiteScanner} 的类注释）。扫描结果回答的是
     * 「这个制品里有几个注册站点、我们认出几个」，启动摘要的四项行与逐条缺口都由它派生。
     *
     * @throws IllegalStateException UMIR 声明的制品没有对应 jar（装配与执行两侧的输入对不上，不静默跳过）
     */
    private static Map<String, HostRunner.ModDeclarations> declarations(
            List<UmIr.Mod> mods, Map<String, Path> jarsByFileName) throws IOException {
        // 装配只有一份（HostRunner.declarationsOf）：游戏内路径读的也是它，两处各写一遍就会出现
        // 「摘要行说 matched=3、绑定那边只看见 2」而谁都没错的情形。
        return HostRunner.declarationsOf(mods, jarsByFileName);
    }

    /**
     * 放行之后真的跑一遍：装载模组类 → 入口点 → 注册/事件/钩子，并把没承载的声明逐条打出来。
     *
     * <p>失败与「通过了但降级」在这里分开：前者返回 {@value #EXIT_REFUSED} 并逐条打印拒绝记录，
     * 后者返回 0 但打出 {@code degraded} 摘要与每条 {@code GAP} 行——放开整件拒绝之后，
     * 可见性就是唯一的兜底。
     */
    private static int runHost(
            List<UmIr.Mod> mods,
            List<Path> modJars,
            Path hostJar,
            Path mappings,
            List<Path> libraryPaths,
            Path versionJson,
            boolean strict,
            dev.unimute.host.LoadClassSet classes,
            JarInjectionTargetRegistry hostIndex,
            PrintStream out)
            throws IOException {
        // --strict 也管监听器：默认宽松（隔离、记全、继续派发），严格档第一个失败即中止。
        EventDispatch.strict(strict);
        Map<String, Path> jarsByFileName = new LinkedHashMap<>();
        for (Path modJar : modJars) {
            jarsByFileName.put(modJar.getFileName().toString(), modJar);
        }
        // 宿主类只由我们的加载器定义（父加载器是平台加载器）：注入层返回的变换后字节由此上场。
        IntermediaryNames names = mappings == null ? null : IntermediaryNames.load(mappings, hostJar);
        // 门面第一行：窗口标题与左下角身份都读这一行，绝不回落到 forge/fabric 字样。
        out.println("brand " + ClientBrand.brand(GAME_VERSION));
        out.println(names == null
                ? "host-namespace jar-native"
                : "host-namespace official->intermediary mapped=" + names.classCount());
        // 库来源只有一条判据：给了 --version-json 就以它为准，共享清单文件 libraries-1.20.1.txt
        // 完全不碰（那份文件被多方并发重写过、一度被写坏成自引用，读它等于拿过期数据当基准）。
        List<Path> libraries;
        if (versionJson == null) {
            libraries = libraryJars(libraryPaths);
        } else {
            libraries = versionLibraries(versionJson, libraryPaths, out, true).jars();
            if (libraries.isEmpty()) {
                // 0 条库会让帧计算与继承链全线退化，症状却是「模组的目标类不存在」——那条假缺口会把结论说反。
                // 所以这里必须响亮地喊，不许安静地继续。
                out.println("WARN 版本 json 没有解析出任何库（" + versionJson.getFileName()
                        + "）：帧解析与继承链会因此退化，模组目标可能被误判为不存在；"
                        + "请核对 --libraries 是否指向该版本的 libraries 目录");
            }
            out.println("library-source version-json=" + versionJson.getFileName() + " resolved=" + libraries.size());
        }
        out.println("host-libraries " + libraries.size());
        // 重写视图必须在库表算完之后建，并且用**这一份** libraries：不带库的重写会在 netty/brigadier
        // 这些库边界上断链，产出少一大截（真机：7436 输入只重写出 4562），下游表现为
        // TARGET_METHOD_ABSENT 与 NoSuchMethodException——两个报错都不指向真正的因。
        RemappedGameClasses game = names == null
                ? null
                : RemappedGameClasses.prepare(HostClassLoader.readClasses(hostJar), names, libraries);
        if (versionJson == null) {
            // 库清单只解析一次、只写一次：L3 的索引构建读同一个文件，两处不各解析一遍版本 json。
            // 形态按 L3 的约定：UTF-8，一行一个 jar 的绝对路径，空行与 # 开头的行忽略。
            Path libraryList = Path.of(System.getProperty("user.home"), ".capy", "work", "host-jar", LIBRARY_LIST_FILE);
            Files.createDirectories(libraryList.getParent());
            writeLibraryList(libraryList, libraries);
            // natives / classifiers 不进清单：natives 不是 class 容器，进了索引只会让 classCount 失真。
            // 本方法的来源只取 downloads.artifact，因此剔除数是 0 而不是「没算过」。
            out.println("library-list " + libraryList + " parsed=" + libraries.size()
                    + " listed=" + libraries.size() + " natives-excluded=0");
        } else {
            out.println("library-list skipped reason=" + VERSION_FLAG + " 独占库来源：不读也不写 " + LIBRARY_LIST_FILE);
        }
        // 顺序固定：先把原版字节改写成 intermediary，再喂注入层，最后定义。注入的目标名就是前者。
        // 宿主类一律备齐：即使一个模组都没声明 mixin 也要，因为宿主自有的注入源（标题界面身份与 Mods 按钮）
        // 每次启动都存在。曾经这里在没有模组 mixin 时直接给空表——那会让自建注入源永远 TARGET_CLASS_ABSENT，
        // 表现为「注入链没接上」，实际是我们自己把宿主类集合清空了。
        Map<String, byte[]> hostClasses = game == null ? HostClassLoader.readClasses(hostJar) : game.allBytes();
        // 注入用的类表 = 宿主字节 + libraries 的字节：帧计算要解析父链，而 netty、brigadier、
        // com.mojang.serialization 这些父类只在 libraries 里，不在客户端 jar 里。少了它们，
        // 注入会以 FRAME_HIERARCHY_UNRESOLVED 收场——那是我们的类表不全，不是模组的错。
        Map<String, byte[]> classTable = new LinkedHashMap<>(hostClasses);
        for (Path library : libraries) {
            for (Map.Entry<String, byte[]> entry : HostClassLoader.readClasses(library).entrySet()) {
                classTable.putIfAbsent(entry.getKey(), entry.getValue());
            }
        }
        HostClassLoader.reportNamespaceOwnership(out::println);
        out.println("injection-class-table " + classTable.size() + " (host=" + hostClasses.size()
                + " libraries=" + libraries.size() + ")");
        // Access Transformer：模组声明的可见性放宽要在**任何原版类被定义之前**就位，
        // 所以在这里装配（此时制品清单已齐），由 HostClassLoader 在定义原版类时应用。
        // 制品自己的 AT 由 parse 逐件读（含 JiJ 嵌套 jar）；Forge 那 468 条 widening 是**我们自己的数据资产**，
        // 随加载器发布在 classpath 上（dev/unimute/host/at/），不读玩家磁盘上的 forge-*-universal.jar。
        dev.unimute.inject.at.AccessTransformerEngine.install(mappings,
                new java.util.ArrayList<>(new java.util.LinkedHashSet<>(jarsByFileName.values())),
                hostIndex.hostView().internalNames(),
                dev.unimute.inject.at.AccessTransformerEngine.versionKey());
        // access 位白名单：与 AT 同一个时机（任何原版类被定义之前）。
        ClassTransforms.install();
        // 往原版类里补成员：与接缝同一个装配点、同一个时机（任何原版类被定义之前）。
        dev.unimute.host.patch.HostPatches.install(mods.size());
        // Forge 的 interface injection：给原版类补 implements IForge*（方法体不写，接口上是 default）。
        // 表由 L3 从补丁 jar 与 vanilla jar 的 implements 差集反推；没给表时启动摘要打 table=absent，
        // 不静默跳过——否则模组撞到的 NoSuchMethodError 会被读成它自己的问题。
        // mod 类重映射的默认来源：宿主索引自带的别名表（mojmap → intermediary）；
        // -Dunimute.modMappings 降级为覆盖项——玩家与启动器都不会传那个属性。
        ModByteProjection.installStartupMappings(hostJar, mappings);
        // 投影校验要用的那份索引：与下面给类型层级的**是同一份**（`hostIndex`，不另建）。
        // 没装它时 HOST_INDEX_TARGET_ABSENT 那一档答不出来，自证行会说 absent，而不是装作「一条都没缺」。
        ProjectedTargetCoverage.install(hostIndex.hostView());
        out.println(ProjectedTargetCoverage.evidence());
        // 类型层级端口接的是本次加载真正在用的那份索引（{@code index()} 而不是另建一份）：
        // {@code @Coerce} 的宽返回靠它判「真能赋值 / 确知不能 / 查不到」，三态一一对应、不许折。
        // 玩家开关的**最后一跳**要自己出声：这一行说的就是这个值从哪来、往下传的是什么。
        // 没有它时，「玩家开了严格模式」与「装配层收到了严格模式」在日志上分不开——今天已经在
        // 「defaultRequire 推 strict」「两参 applyPerSource」两处踩过同一形态。
        out.println("loader-strict strict=" + strict + " source=" + (strict ? "command-line" : "default"));
        // 玩家的 --strict 原样交给注入装配：引擎按这一个布尔决定「缺口记一行继续」还是「带同一个码拒绝」。
        // 不在这里折成 defaultRequire：那是模组的声明，与玩家要不要冒险是两件事。
        InjectionWiring.Applied injection = InjectionWiring.apply(
                mods, jarsByFileName, classTable, HostTypeAssignability.of(hostIndex), strict);
        if (injection.refusal().isPresent()) {
            // 注入阶段的拒绝只在这里成型：判决行 + 退出码，与制品级拒绝同一副措辞。
            InjectionWiring.Applied.Refusal refused = injection.refusal().get();
            // 归因按码取，不一律 LOADER_DEFECT：注入落点冲突是两件模组撞车（MOD_CONFLICT），
            // 「问不了玩家」是环境不满足（LOADER_DEFECT 那一档里的环境类），两者对玩家说的话不同。
            String kind = dev.unimute.failure.LedgerCodes.INJECT_LANDING_CONFLICT.equals(refused.code())
                    ? dev.unimute.failure.FailureKind.MOD_CONFLICT.name()
                    : dev.unimute.failure.FailureKind.LOADER_DEFECT.name();
            String clause = dev.unimute.failure.LedgerCodes.INJECT_LANDING_CONFLICT.equals(refused.code())
                    ? "CLS-001"
                    : "CLS-005";
            out.println("REFUSED");
            out.println("refusal " + kind + "/" + refused.code()
                    + " clause=" + clause + " subject=injection detail="
                    + refused.why().replace(System.lineSeparator(), " "));
            return EXIT_REFUSED;
        }
        out.println(injection.summary());
        // 注入点级的跳过数直接取注入台账（`Applied.absent()` 就是台账里 SKIPPED 那一栏），装配层不重算第二份：
        // 两处各数一遍，迟早出现同一次跳过在两个数里各记一次。计划级那个数早已在判决行印出（`skipped.plan=`），
        // 两者分开印、各有作用域，任何一行自解释。
        out.println("skipped.injectionPoint=" + injection.absent());
        for (String line : injection.ledgerLines()) {
            out.println(line);
        }
        // 缺席与内置站点各占一节，排在模组行之后：两者都不占制品的判决账。
        // 为什么分节而不并进模组行：那个行形被冻结用例钉着（每行 `injection `、含 REFUSED 的行数 == refused()）。
        for (String line : injection.absentLines()) {
            out.println(line);
        }
        for (String line : injection.builtinSites()) {
            out.println(line);
        }
        for (HostRunner.Gap gap : injection.gaps()) {
            out.println(gap.line());
        }
        HostRunner.Outcome outcome;
        ForgeBusBridge.reset();
        try (HostClassLoader hostLoader = names == null
                ? HostClassLoader.open(hostJar, injection.transformedClasses())
                : HostClassLoader.openRemapped(hostJar, injection.transformedClasses(), names, libraries)) {
            // 界面注入要用同一个加载器解析游戏类：登记在这里，注入处理器在游戏运行时会读它。
            HostLoaderHandle.set(hostLoader);
            // 别名按**这一份**视图作答（就是实际用于校验的那一份）：宿主类的几种写法在这里合成同一个 Class。
            hostLoader.hostView(hostIndex.hostView());
            // 自证：接口注入有没有真的落到类上。`interface-injection=` 数的是我们改了几份字节，
            // 这一行是读者一侧的证据——反射看 class_1799 的接口表里到底有没有 IForgeItemStack。
            out.println(InterfaceInjection.selfProof(hostLoader));
            // 模组引用了表里没有任何原版类实现的 Forge 接口时，逐个制品点名：这类引用会在链接期炸，
            // 而炸点在模组代码上——不点名就等于把我们的覆盖缺口算成它的问题。
            for (Map.Entry<String, Path> artifact : jarsByFileName.entrySet()) {
                List<String> unreached = InterfaceInjection.unreachedInterfaces(
                        HostClassLoader.readClasses(artifact.getValue()));
                if (!unreached.isEmpty()) {
                    out.println("interface-injection gap artifact=" + artifact.getKey()
                            + " interfaces=" + String.join(",", unreached)
                            + " code=" + CapabilityGapCodes.Code.INTERFACE_INJECTION_REFERENCE_UNREACHED.code());
                }
            }
            // 自证：宿主加载器里到底能不能取到 ASM。过去这一条只能靠「没报错」推断，
            // 而真失败形态是点击/装配时的 NoClassDefFoundError，日志里看不到「查过」的证据。
            out.println(HostClassLoader.asmProbe(hostLoader));
            // Forge 侧兼容垫片：FMLJavaModLoadingContext.get().getModEventBus() 拿到的是我们自己的总线。
            int shims = ForgeCompat.install();
            out.println("forge-shims verified=" + shims);
            // Fabric 侧同理：ModInitializer 这类类型是我们给的，fabric-loader 不进运行时。
            out.println("fabric-shims verified=" + FabricCompat.install());
            EntrypointArgumentProvider arguments = ForgeEntrypointArguments.combined(
                    NeoForgeEntrypointArguments.declared(), ForgeEntrypointArguments.on(hostLoader));
            // 出口传进去：入口点台账与落地台账走同一条流，不在这里写死 System.out。
            outcome = HostRunner.run(
                    mods, jarsByFileName, hostLoader, arguments, declarations(mods, jarsByFileName), TRACE_TICKS,
                    classes, out::println);
        } finally {
            // 加载器随 try-with-resources 关掉，句柄必须跟着清：留着它，同进程的第二次运行会撞
            // UI_HOST_LOADER_ALREADY_SET，而更糟的是拿到一个**已关掉的**加载器——界面注入会以一个
            // 看不出根因的 NoClassDefFoundError 收场。reset() 的 javadoc 早就写着「一次运行结束时调用」，
            // 但此前没有任何调用点（这正是「定义了清理却没人清理」那一类）。
            HostLoaderHandle.reset();
        }
        for (ForgeBusBridge.Listener listener : ForgeBusBridge.listeners()) {
            out.println(listener.line());
        }
        HostRunner.Report report = outcome instanceof HostRunner.Outcome.Ran ran
                ? ran.report()
                : ((HostRunner.Outcome.Refused) outcome).report();
        for (String execution : report.executed()) {
            out.println("executed " + execution);
        }
        for (String registration : report.registered()) {
            out.println("registered " + registration);
        }
        for (String subscription : report.subscribed()) {
            out.println("subscribed " + subscription);
        }
        for (String hook : report.clientHooks()) {
            out.println("clientHook " + hook);
        }
        // 摘要行与它的缺口逐条相邻打印：四项同一次取出，unmatched 与「按缺口记录处理的规则」紧跟其后。
        out.println(report.registry().line());
        // 声明分量没接线时把这句话说在摘要旁边：registered 那一栏此刻是 UNKNOWN，不是 0——
        // 不然读的人会把「我们没量」读成「模组没注册」。
        if (!report.registry().declarationsWired()) {
            out.println("registry-readback not-wired: 本次未启用注册读回，registered 未量");
        }
        for (String landed : report.registry().ledger()) {
            out.println(landed);
        }
        for (HostRunner.Gap gap : report.gaps()) {
            out.println(gap.line());
        }
        if (!report.gaps().isEmpty()) {
            out.println("DEGRADED " + report.gaps().size() + " gaps");
            for (Map.Entry<String, Integer> count : report.gapCountByCode().entrySet()) {
                // 「按声明计数」写进这一行：它**不是**从上面那些行的行数数出来的，
                // 而是按码分组的声明数——两者在事件缺口上曾经不等（同一件事印了两遍），
                // 谁拿行数当缺口数就会把数字翻倍。
                out.println("gap-count " + count.getKey() + " x" + count.getValue()
                        + "（按声明计数，不是按输出行数）");
            }
        }
        // 落地程度三态与通过率判决是两条轴：这一行只说「进没进运行期、有没有缺口」。
        // 缺口件在这里是 PARTIALLY_EFFECTIVE，而在通过率那一栏记的是「我方债」，不算通过。
        out.println("verdict " + (report.gaps().isEmpty() ? "FULLY_EFFECTIVE" : "PARTIALLY_EFFECTIVE")
                + " gaps=" + report.gaps().size());
        out.println(report.degradedSummary());
        printGaveUp(report, injection, mods, out);
        List<LoadRefusal> refusalList = outcome instanceof HostRunner.Outcome.Refused refused
                ? refused.failures()
                : List.of();
        ModList.InjectionTally injectionTally =
                new ModList.InjectionTally(injection.applied(), injection.located(), injection.refused());
        List<ModList.Entry> entries = ModList.of(LOADER_VERSION, mods, report, refusalList, injectionTally);
        for (int index = 0; index < entries.size(); index++) {
            ModList.Entry entry = entries.get(index);
            out.println(entry.line(index + 1));
            out.println(entry.ledgerLine());
        }
        out.println(ModList.summary(entries));
        if (strict && !report.gaps().isEmpty()) {
            // 严格模式下「我方债」不是可接受的风险：拒绝并停止，不带着缺口继续跑。
            out.println("STRICT-REFUSED gaps=" + report.gaps().size());
            for (HostRunner.Gap gap : report.gaps()) {
                out.println("refusal STRICT/" + gap.code() + " subject=" + gap.modId() + " detail=" + gap.declaration());
            }
            // 同一批里可能既有缺口又有已被拒的件：拒的记录不许因为「先看见缺口」而被吞掉，
            // 四个桶的数字必须是量出来的，不是照着「缺口之外都为 0」填的。
            List<LoadRefusal> alsoRefused =
                    outcome instanceof HostRunner.Outcome.Refused refused ? refused.failures() : List.of();
            for (LoadRefusal refusal : alsoRefused) {
                out.println("refusal " + refusal);
            }
            RefusalTally alongside = RefusalTally.of(alsoRefused);
            Map<RefusalTally.Bucket, Integer> byBucket = alongside.byBucket();
            out.println("tally CAPABILITY_GAP=" + report.gaps().size()
                    + " LOADER_SELF_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_SELF_DEFECT)
                    + " LOADER_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_DEFECT)
                    + " MOD_DEFECT=" + byBucket.get(RefusalTally.Bucket.MOD_DEFECT)
                    + " MOD_CONFLICT=" + byBucket.get(RefusalTally.Bucket.MOD_CONFLICT)
                    + " total=" + (report.gaps().size() + alongside.total()));
            printTallyByCode(alongside, out);
            return EXIT_REFUSED;
        }
        if (outcome instanceof HostRunner.Outcome.Refused refused) {
            out.println("RUN-REFUSED");
            for (LoadRefusal refusal : refused.failures()) {
                out.println("refusal " + refusal);
            }
            RefusalTally tally = RefusalTally.of(refused.failures());
            Map<RefusalTally.Bucket, Integer> byBucket = tally.byBucket();
            out.println("tally CAPABILITY_GAP=" + byBucket.get(RefusalTally.Bucket.CAPABILITY_GAP)
                    + " LOADER_SELF_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_SELF_DEFECT)
                    + " LOADER_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_DEFECT)
                    + " MOD_DEFECT=" + byBucket.get(RefusalTally.Bucket.MOD_DEFECT)
                    + " MOD_CONFLICT=" + byBucket.get(RefusalTally.Bucket.MOD_CONFLICT)
                    + " total=" + tally.total());
            printTallyByCode(tally, out);
            return EXIT_REFUSED;
        }
        return EXIT_PLANNED;
    }

    /** 库清单文件名：写在启动工作目录下，供 L3 的索引构建直接读，不解析第二次版本 json。 */
    static final String LIBRARY_LIST_FILE = "libraries-1.20.1.txt";

    /** 按 L3 约定的形态写库清单：一行一个绝对路径，首行是 # 注释。jar 不存在也照写，由读方显式拒绝。 */
    private static void writeLibraryList(Path target, List<Path> libraries) throws IOException {
        StringBuilder text = new StringBuilder("# unimute 1.20.1 库清单：一行一个 jar 绝对路径，由宿主解析版本 json 得出\n");
        for (Path library : libraries) {
            text.append(library.toAbsolutePath()).append('\n');
        }
        Files.writeString(target, text.toString(), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** {@code --libraries} 的目录展开：目录（含子目录）取其中全部 {@code .jar}，文件原样收下；顺序按路径名固定。 */
    private static List<Path> libraryJars(List<Path> libraryPaths) throws IOException {
        List<Path> jars = new ArrayList<>();
        for (Path path : libraryPaths) {
            if (Files.isDirectory(path)) {
                try (var entries = Files.walk(path)) {
                    entries.filter(entry -> entry.getFileName().toString().endsWith(".jar"))
                            .sorted()
                            .forEach(jars::add);
                }
                continue;
            }
            jars.add(path);
        }
        return List.copyOf(jars);
    }

    /**
     * 版本 json 列出的库 → 实际 jar 路径。
     *
     * <p>只认 {@code downloads.artifact.path}（相对 {@code libraries/} 的 maven 路径），并在
     * {@code --libraries} 给的目录里逐个解析：路径不存在就跳过**并在报告里体现**（数量对不上时
     * 由 {@code host-libraries} 行说明），不做「找不到就换一个版本」的猜测。
     * 加载器自身的库（Forge / NeoForge / fabric-loader / Mixin）逐个拒绝，理由是运行时主导权在我们。
     */
    private static ResolvedLibraries versionLibraries(
            Path versionJson, List<Path> libraryPaths, PrintStream out, boolean report) throws IOException {
        com.fasterxml.jackson.databind.JsonNode root;
        try (java.io.InputStream input = Files.newInputStream(versionJson)) {
            root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(input);
        } catch (com.fasterxml.jackson.core.JacksonException broken) {
            throw new IOException("版本 json 解析失败: " + versionJson.getFileName() + ": " + broken.getMessage());
        }
        List<Path> roots = new ArrayList<>();
        // 典型启动器布局：versions/<id>/<id>.json 与 libraries/ 相距两层。先认它，
        // 因为「给了 --version-json 就以它为准」要能独立成立——不靠调用方额外再传目录。
        Path jsonDirectory = versionJson.toAbsolutePath().getParent();
        if (jsonDirectory != null && jsonDirectory.getParent() != null
                && jsonDirectory.getParent().getParent() != null) {
            Path sibling = jsonDirectory.getParent().getParent().resolve("libraries");
            if (Files.isDirectory(sibling)) {
                roots.add(sibling);
            }
        }
        for (Path path : libraryPaths) {
            if (Files.isDirectory(path)) {
                roots.add(path);
            }
        }
        if (report && !libraryPaths.isEmpty()) {
            out.println("library-roots note=" + VERSION_FLAG + " 优先，--libraries 的目录只作备用查找根"
                    + " roots=" + roots.size());
        }
        List<Path> jars = new ArrayList<>();
        int declared = 0;
        int jsonResolved = 0;
        for (com.fasterxml.jackson.databind.JsonNode library : root.path("libraries")) {
            String name = library.path("name").asText("");
            boolean refused = REFUSED_LIBRARY_PREFIXES.stream().anyMatch(name::startsWith);
            if (refused) {
                continue;
            }
            if (!dev.unimute.preflight.host.LibraryApplicability.isMergeableArtifact(library)) {
                // 平台不适用的库不计入声明的分母：版本 json 里 linux/macos 的 natives 在 Windows 上
                // 本来就不该被加载。把它们算成「声明了但没解析到」会让 coverage 永远 INCOMPLETE——
                // 而那是把「这一版不需要它」写成「我们缺件」，方向正好反了。
                continue;
            }
            String relative = library.path("downloads").path("artifact").path("path").asText("");
            if (relative.isBlank()) {
                // 有些版本 json（Forge/PCL 产物）不带 downloads 段，只给 group:artifact:version。
                // 坐标本身就是路径，按 maven 布局算出来——这不是猜测，是同一条信息的另一种写法。
                relative = mavenPathOf(name);
            }
            if (relative.isBlank()) {
                continue;
            }
            if (relative.contains("@")) {
                // Forge 安装器的内嵌载荷写成 `…-BINPATCH-client@lzma.jar`：它长得像 jar、实际是 lzma 数据。
                // 少数一件不算「我们缺件」——把它算进声明会让 coverage 永远 INCOMPLETE。
                continue;
            }
            if (!relative.endsWith(".jar")) {
                // 版本 json 里也有非 jar 载荷（Forge 安装器的 `@lzma` 内嵌包、mcp_config 的 zip）：
                // 它们不是类库。把它们算进「声明」会让 coverage 永远 INCOMPLETE——那是把「这一版不需要它」
                // 写成「我们缺件」，方向反了。
                continue;
            }
            declared++;
            for (Path candidateRoot : roots) {
                Path jar = candidateRoot.resolve(relative);
                if (Files.isRegularFile(jar)) {
                    jars.add(jar);
                    jsonResolved++;
                    break;
                }
            }
        }
        jars.addAll(libraryJars(libraryPaths.stream().filter(Files::isRegularFile).toList()));
        // declared 与 resolved 分开报：解析出 0 条而 json 里明明有库，是缺陷，不是「这个版本没有库」。
        if (report) {
            out.println("library-json declared=" + declared + " resolved=" + jars.size() + " roots=" + roots.size());
        }
        // 声明数与解析数必须一起交出去：coverage 那一行只能由它算，不能由一个常量顶替。
        return new ResolvedLibraries(
                List.copyOf(jars), java.util.Optional.of(new LibraryManifest(declared, jsonResolved)));
    }

    /**
     * 版本 json 的库规则求值：委托给 {@code preflight/host/LibraryApplicability}。
     *
     * <p>规则只有一份实现：生成宿主索引（{@code HostIndexJarMain --library-version-json}）与运行期
     * （这里）算出来的「声明几条」必须是同一个数，否则 coverage 会因为两处口径不同而永远 INCOMPLETE。
     */
    static boolean applicableOnThisPlatform(com.fasterxml.jackson.databind.JsonNode library) {
        return dev.unimute.preflight.host.LibraryApplicability.appliesOnThisPlatform(library);
    }

    /** {@code group:artifact:version[:classifier]} → maven 布局的相对路径；形态不合就返回空串。 */
    private static String mavenPathOf(String coordinates) {
        String[] parts = coordinates.split(":");
        if (parts.length < 3) {
            return "";
        }
        String group = parts[0].replace('.', '/');
        String artifact = parts[1];
        String version = parts[2];
        String classifier = parts.length > 3 ? "-" + parts[3] : "";
        return group + "/" + artifact + "/" + version + "/" + artifact + "-" + version + classifier + ".jar";
    }

    /**
     * 版本清单这一格的原样事实：清单声明几条、其中几条解析成了文件。
     *
     * <p>{@code resolved} 只数**清单里这一条解析成文件**的件数，不把调用方另外递进来的 jar 算进去——
     * 「声明 8 条、拿到 7 条」是缺口，「另外还递来一件」不是缺口。
     */
    record LibraryManifest(int declared, int resolved) {

        LibraryManifest {
            if (declared < 0 || resolved < 0) {
                throw new IllegalArgumentException("清单条数不得为负: declared=" + declared + " resolved=" + resolved);
            }
            if (resolved > declared) {
                throw new IllegalArgumentException(
                        "解析成功 " + resolved + " 件多于声明 " + declared + " 条：这两个数不是同一份清单的事实");
            }
        }

        boolean complete() {
            return declared == resolved;
        }

        /** 调用方直接递来一整份 jar 清单（没有版本 json）：这一份就是它声明的全部。 */
        static LibraryManifest of(List<Path> jars) {
            return new LibraryManifest(jars.size(), jars.size());
        }
    }

    /**
     * 库解析的两个结局：用哪些 jar，以及**这份清单完不完整**。
     *
     * <p>{@code manifest} 为空表示没有版本 json——「声明几条」这件事我们不知道。它既不是零条，
     * 也不是「全在索引里」，这两种读法都会让 downstream 拿一句我们没资格说的话去判模组的罪。
     */
    record ResolvedLibraries(List<Path> jars, java.util.Optional<LibraryManifest> manifest) {}

    static ResolvedLibraries resolveLibraries(
            Path versionJson, List<Path> libraryPaths, PrintStream out, boolean report) throws IOException {
        return versionJson == null
                ? new ResolvedLibraries(libraryJars(libraryPaths), java.util.Optional.empty())
                : versionLibraries(versionJson, libraryPaths, out, report);
    }

    /**
     * 投影接线的索引：真客户端 jar + 库 jar 建一份 mojmap 命名的索引，再套 intermediary 成员投影。
     *
     * <p>为什么要并库：继承链会经过 {@code io.netty.channel.SimpleChannelInboundHandler} 这类库类型，
     * 不进索引就断在那里，注入目标被判成「继承推断不支持」——那是我们自己的类表不全，不是模组的问题。
     *
     * <p>库↔库同类冲突按既定口径处理：**先到者胜并逐个记 {@code shadowed <类> from <被丢的 jar>}**，
     * 因为同一个类的两个版本（gson 2.10 / 2.10.1）在真实 meta 目录里就是同时存在的，那是环境的常态，
     * 不是模组的问题。宿主↔库冲突不在这里吞：那种情况仍由 {@code HostClassIndex.ofSources} 抛
     * {@code ConflictingClassException}，因为「宿主提供了它」与「库提供了它」不是可以就近取舍的两份副本。
     */
    /**
     * 宿主 jar 的命名空间指纹：{@code class_<N>} 条目数与 {@code net/minecraft/**} 里其余条目数，以及由此判出的空间。
     * **只印不改**——「选错空间要带码拒」与「混合批次怎么处理」另行裁定，这一行先让错误在日志第一眼可见。
     */
    /**
     * 索引的自证面（L5 侧消费的那一半）：{@code choiceLines()} 与 {@code hitLines()} 原样印，{@code unjudgedMemberCount()} 与
     * {@code hasProjection()} 合成一行「我们判不了多少成员、因为投影在不在」。
     *
     * <p>分工（与 L4 约定、不重不漏）：L5 读 {@code choiceLines} 与 {@code unjudgedMemberCount/hasProjection}
     * ——启动摘要面；L4 读 {@code unresolvedProjectionRefusal(subject)} 与 {@code targetOrigin(...)}
     * ——注入台账面。两边各读一份子集，谁都不印对方的，避免同一件事在报表里出现两遍还算成两条证据。
     */
    static void printIndexSelfReport(JarInjectionTargetRegistry index, PrintStream out) {
        List<String> choices = index.choiceLines();
        // 命中行与「我们做了选择」是两件事：前者是「这个名字命中了几条」，后者是「多条时我们选了哪条」。
        // 只印后者时，多匹配这件事在日志里等于没发生过——记了没人读，和没记一样。
        List<String> hits = index.hitLines();
        out.println("index-selfreport choices=" + choices.size()
                + " hits=" + hits.size()
                + " unjudged-members=" + index.unjudgedMemberCount()
                + " projection=" + (index.hasProjection() ? "present" : "absent"));
        for (String line : choices) {
            out.println("index-choice " + line);
        }
        for (String line : hits) {
            out.println("index-hit " + line);
        }
    }

    /**
     * 指纹判不出来时的唯一出口：判「读不开」，不给默认值。
     *
     * <p>为什么这一行必须是三态里的第三态而不是「空 jar」：读不开与「这个 jar 里一条 net/minecraft 都没有」
     * 是两件事，后者是事实、前者是我们的视野缺口。把前者写成后者，下一个人会去查映射表而不去查这口 jar。
     *
     * <p>叫 {@code refuse*} 是因为闸门按名字认「提出路」：它真的产出一行 {@code verdict=unknown} 的缺口证据。
     */
    private static void refuseFingerprint(Path hostJar, IOException unreadable, PrintStream out) {
        out.println("host-index namespace jar=" + hostJar.getFileName()
                + " verdict=unknown reason=jar 读不开（" + unreadable.getMessage() + "）");
    }

    private static void printNamespaceFingerprint(Path hostJar, PrintStream out) {
        long classLike = 0;
        long mojmapLike = 0;
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(hostJar.toFile())) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (!name.startsWith("net/minecraft/") || !name.endsWith(".class")) {
                    continue;
                }
                if (name.substring(name.lastIndexOf('/') + 1).startsWith("class_")) {
                    classLike++;
                } else {
                    mojmapLike++;
                }
            }
        } catch (IOException unreadable) {
            refuseFingerprint(hostJar, unreadable, out);
            return;
        }
        // 判据修正：非 class_ 条目**不是**「另一个命名空间」——`net/minecraft/client/main/Main`、
        // `ClientBrandRetriever`、`DontObfuscate` 这些类在 mojmap 与 intermediary 里本来就同名，
        // 翻成别的才是造假。所以它们记 same_spelling，不参与空间判定。
        // 三态：能判的判，判不出来的写判不出来。`class_ 条目为 0` 这一格**不许**推导成「官方名空间」——
        // 官方名 jar 与「无混淆（identity）jar」在这两个计数上一模一样：两者的类名都不是 class_ 形态。
        // 猜「mojmap」在 26 那种无混淆版本上就是一次假判定，而它会被当成放行依据。
        boolean intermediary = classLike > 0;
        String verdict = intermediary ? "intermediary" : mojmapLike > 0 ? "undecided" : "empty";
        String reason = intermediary
                ? "有 class_ 条目，这个 jar 按 intermediary 编"
                : mojmapLike > 0
                        ? "class_ 条目为 0：官方名空间与无混淆空间在这两个计数上分不开，"
                                + "要等 provenance 说出命名空间或 aliases 表到齐才能判"
                        : "net/minecraft/ 下一个类条目都没有";
        // 「同一身份两个键」才是真正的 mixed 判据，而它必须由生成侧算一次写进 provenance（启动期查表既慢
        // 又会引入第二份判据）。本行如实说「该字段还没有」——缺字段与「aliases=0」是两件事，不许合并。
        out.println("host-index namespace jar=" + hostJar.getFileName() + " verdict=" + verdict
                + " class_entries=" + classLike + " same_spelling=" + mojmapLike
                + " aliases=absent pending=HOST_NAMESPACE_MIXED reason=" + reason
                + "；mixed 那一档（同一身份两个键）等 aliases 到齐才可判，现在既不放行也不拒绝");
    }

    private static JarInjectionTargetRegistry mojmapIndex(
            Path hostJar, Path mappings, Path mojmap, List<Path> libraries,
            java.util.Optional<LibraryManifest> manifest, PrintStream out,
            dev.unimute.preflight.host.HostMemberProjection projection) throws IOException {
        List<Path> kept = deduplicatedLibraries(hostJar, libraries, out::println);
        List<dev.unimute.preflight.host.HostClassIndex.IndexSource> sources = new ArrayList<>();
        sources.add(dev.unimute.preflight.host.HostClassIndex.IndexSource.host(hostJar));
        for (Path library : kept) {
            sources.add(dev.unimute.preflight.host.HostClassIndex.IndexSource.host(library));
        }
        dev.unimute.preflight.host.HostNameMappings mojmapSide =
                dev.unimute.preflight.host.ProguardMappings.open(mojmap, "mojmap").asNameMappings();
        JarInjectionTargetRegistry registry =
                JarInjectionTargetRegistry.fromClientSources(sources, mojmapSide, projection);
        out.println("host-index mojmap classes=" + registry.size() + " sources=" + sources.size());
        reportIndexProvenance(kept, registry.size(), manifest, out::println);
        return registry;
    }

    /**
     * 库 jar 去重：**按类取舍，不整 jar 丢弃**。
     *
     * <p>同一个类的两个版本（gson 2.10 / 2.10.1）在真实 meta 目录里就是并存的，后一个版本往往还带着前一个
     * 版本没有的类；整 jar 丢弃会让那些独占类从索引里消失，下一次假缺口就长这样。被剔过类的库必须先落成
     * 文件（索引只认 jar），临时文件随进程退出删除。
     *
     * <p>宿主↔库同类冲突不在这里吞：那种情况仍由 {@code HostClassIndex.ofSources} 抛
     * {@code ConflictingClassException}——「宿主提供了它」与「库提供了它」不是可以就近取舍的两份副本。
     */
    private static List<Path> deduplicatedLibraries(Path hostJar, List<Path> libraries, Consumer<String> log)
            throws IOException {
        java.util.Set<String> claimed = new java.util.TreeSet<>(classNamesOf(hostJar));
        List<Path> kept = new ArrayList<>();
        int shadowedClasses = 0;
        for (Path library : libraries) {
            java.util.Set<String> names = classNamesOf(library);
            List<String> duplicates = new ArrayList<>();
            for (String name : names) {
                if (claimed.contains(name)) {
                    duplicates.add(name);
                }
            }
            if (duplicates.isEmpty()) {
                claimed.addAll(names);
                kept.add(library);
                continue;
            }
            for (String name : duplicates) {
                log.accept("shadowed " + name + " from " + library.getFileName());
            }
            shadowedClasses += duplicates.size();
            java.util.Set<String> drop = new java.util.HashSet<>(duplicates);
            kept.add(filteredJar(library, drop));
            // 剔完之后**剩下的类也要记进 claimed**：否则后面第三个 jar 与这份 jar 的冲突没人遮，
            // 会一路走到 ofSources 抛 ConflictingClassException。
            names.removeAll(drop);
            claimed.addAll(names);
        }
        log.accept("host-index-library-dedup kept=" + kept.size() + " shadowed=" + shadowedClasses
                + " host=" + hostJar.getFileName());
        return kept;
    }

    /**
     * 索引建源：客户端 jar + 版本 json 声明的全部库，命名空间按映射表换成 {@code intermediary}。
     *
     * <p>接缝与命令行共用这一个建源。此前两边各建一份：接缝走「把宿主类改写到临时目录再索引」，
     * 那条路**库不进索引**，而继承链会经过 netty、brigadier 这类库类型，于是目标被判成「继承推断不支持」
     * ——我们自己类表不全，报出来的却是模组的问题。分叉的方向就是把正常模组判死。
     *
     * <p>为什么不沿用「先改写到临时目录再索引」：索引只需要类事实，那条路为此把整份客户端 jar
     * 重映射一遍并逐个类写盘。现在只读一遍 jar，启动少一次全量重写盘。
     */
    static JarInjectionTargetRegistry intermediaryIndex(
            Path hostJar, Path mappings, List<Path> libraries, Consumer<String> log) throws IOException {
        return intermediaryIndex(
                hostJar, mappings, libraries, java.util.Optional.of(LibraryManifest.of(libraries)), log);
    }

    /**
     * 生产入口：手里有版本清单时走这一条，{@code coverage} 由清单的声明数/解析数决定。
     *
     * <p>两条入口共用同一段建源；差别只在「这份清单完不完整」这一格——它不许由调用形态推断，
     * 只能由调用方交进来的证据说话。
     */
    static JarInjectionTargetRegistry intermediaryIndex(
            Path hostJar, Path mappings, List<Path> libraries,
            java.util.Optional<LibraryManifest> manifest, Consumer<String> log) throws IOException {
        return intermediaryIndex(hostJar, mappings, libraries, manifest, log, null);
    }

    /**
     * 同一条建源，另带一张成员投影（{@code --target-namespace} 那条路用）。
     *
     * <p>投影只影响「成员坐标怎么换算」，索引仍建在宿主自己的命名空间（{@code naming}）上——
     * 两件事分开，才不会出现「索引说这个类叫 A、投影把它翻成 B」的错配。给 {@code null}
     * 就是这条投影出现之前的行为，逐字不变。
     */
    static JarInjectionTargetRegistry intermediaryIndex(
            Path hostJar, Path mappings, List<Path> libraries,
            java.util.Optional<LibraryManifest> manifest, Consumer<String> log,
            dev.unimute.preflight.host.HostMemberProjection projection) throws IOException {
        List<Path> kept = deduplicatedLibraries(hostJar, libraries, log);
        List<dev.unimute.preflight.host.HostClassIndex.IndexSource> sources = new ArrayList<>();
        sources.add(dev.unimute.preflight.host.HostClassIndex.IndexSource.host(hostJar));
        for (Path library : kept) {
            sources.add(dev.unimute.preflight.host.HostClassIndex.IndexSource.host(library));
        }
        dev.unimute.preflight.host.HostNameMappings naming =
                dev.unimute.preflight.host.HostNameMappings.fromTinyV2("intermediary", mappings);
        // 索引与「这份索引完不完整」必须由同一个出口给出：两者分两处写时，coverage 那一半迟早没人填，
        // 而它一旦没人填，「这个类本版本确实没有」就只能永远记成我们的债。
        //
        // `manifest` 在手时它**就是**那一格的事实：声明几条、解析几条。此前这里调的是不带 inventory 的重载，
        // 于是归因行里的库条数永远是 `?`——不是没取到，是取到了没填。三态仍然保留：
        //   manifest 缺席 → `?`（我们没拿到清单，算不出）；在册 0 条 → `0`（清单说这一版没有库）；在册 N 条 → `N`。
        java.util.Optional<JarInjectionTargetRegistry.LibraryInventory> inventory = manifest.map(
                known -> new JarInjectionTargetRegistry.LibraryInventory(known.declared(), known.resolved()));
        JarInjectionTargetRegistry registry =
                JarInjectionTargetRegistry.fromClientSources(sources, naming, projection, inventory.orElse(null));
        reportIndexProvenance(kept, registry.size(), manifest, log);
        return registry;
    }

    /**
     * 「表头里没有这个命名空间」的拒绝行：码与理由都取自映射表那一侧（{@code NamespaceViews} 的投影入口）。
     *
     * <p>为什么借它的异常而不是自己拼一句：{@code NAMESPACE_UNKNOWN} 的产出点只该有一个。
     * 这里拼一份字面量，报表按码聚合时就会出现「同一条事实两个码」，而读的人分不出哪一份是真的。
     *
     * <p>探针类名只用来让那条拒绝抛出来：映射表按「源空间 + 目标空间」查对，探针名查不到任何东西，
     * 于是唯一的例外就是「这一对建不起来」——那正是要报的参数错。
     */
    static int refuseUnknownNamespace(
            dev.unimute.preflight.host.HostNameMappings.NamespaceViews views, String targetNamespace, PrintStream err) {
        try {
            views.projectClass(
                    targetNamespace, dev.unimute.preflight.host.HostMemberProjection.INTERMEDIARY,
                    NAMESPACE_PROBE_CLASS);
        } catch (IllegalArgumentException refused) {
            return refuseUsage(err, String.valueOf(refused.getMessage()));
        }
        // 到了这里说明映射表的两条答案互相矛盾：知道的命名空间与投影能否建起不是同一件事。
        // 那是我方的判据错，不许静默放行——放行的后果是拿一个查不到任何名字的空间去跑整轮加载。
        throw new IllegalStateException("映射表自相矛盾：knowsNamespace(" + targetNamespace
                + ")=false，但投影入口给了答复（探针类 " + NAMESPACE_PROBE_CLASS + "）");
    }

    /**
     * 成员投影：两侧都取同一份 Tiny v2 的列，不经 ProGuard 文本。
     *
     * <p><b>{@code intermediary} 目标空间下也要建这张表</b>（改动于 2026-12-13，证据在下面）。原先这里对
     * intermediary 直接返回空，理由是「模组写的名字就是宿主自己的空间，投影无事可做」。那个理由对 Fabric 线成立，
     * 对 Forge 线不成立：{@code architectury-9.2.14-forge} 的混入类写的是官方名 ——
     * {@code @Mixin(value = net.minecraft.world.level.chunk.storage.ChunkSerializer)}、
     * {@code @Inject(method = "read")}，而宿主索引里的那个类叫 {@code net.minecraft.class_2852}。
     * 没有这张表，{@code intoIndexNamespace} 换不掉类名，最后只能判成
     * {@code MIXIN_TARGET_NAME_NOT_PROJECTED}——把「我们没把名字投过去」写在制品账上。
     *
     * <p>表里没有官方名列时返回空，但<b>不是静默</b>：调用方会因此把官方名目标判成「名字没投过去」，
     * 那条拒绝理由点名的正是缺这张表（见 {@code JarInjectionTargetRegistry#refuseClassUnresolved}）。
     *
     * @param views 表头自证过的命名空间集合：它决定「这张表能不能建起 mojmap↔intermediary 那一对」，
     *              不在这里猜列名
     */
    static java.util.Optional<dev.unimute.preflight.host.HostMemberProjection> projectionFromTiny(
            Path mappings,
            String targetNamespace,
            dev.unimute.preflight.host.HostNameMappings.NamespaceViews views) throws IOException {
        boolean intermediaryTarget =
                dev.unimute.preflight.host.HostMemberProjection.INTERMEDIARY.equals(targetNamespace);
        // 目标空间是宿主自己的空间时，翻译的源列取官方名（Forge 线混入类写的就是官方名）；其余目标空间保持原样。
        String sourceNamespace = intermediaryTarget
                ? dev.unimute.preflight.host.HostMemberProjection.MOJMAP
                : targetNamespace;
        if (intermediaryTarget && !views.knowsNamespace(sourceNamespace)) {
            // 表里没有官方名列：连翻译的源列都没有，硬建一张空表只会让下游多一条「已投影」的假证据。
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(dev.unimute.preflight.host.HostMemberProjection.join(
                dev.unimute.preflight.host.HostNameMappings.fromTinyV2(sourceNamespace, mappings),
                dev.unimute.preflight.host.HostNameMappings.fromTinyV2(
                        dev.unimute.preflight.host.HostMemberProjection.INTERMEDIARY, mappings)));
    }

    /**
     * 探针类名：只为让映射表把「这对命名空间建不起来」那条拒绝抛出来，不参与任何查表结果。
     * 取一个不可能出现在任何映射表里的形态——命中任何真类都会让拒绝变成「查得到这个类」。
     */
    static final String NAMESPACE_PROBE_CLASS = "dev/unimute/NamespaceProbe$NeverMapped";

    /**
     * 本批制品的类表（先到者胜，被丢的那份记在索引的 shadowed 里）。
     *
     * <p><b>读不开的 jar 整份丢弃、一个条目都不进表</b>：{@code HostClassIndex.ofArtifacts} 逐源独立读，
     * 读到一半挂掉的源一个条目都不留——一件坏制品不许把整次启动带成 {@code exit 3}（那是把制品级问题记成
     * 加载器崩溃），也不许留下幽灵索引：某类的父类链来自一份我们其实拒绝了的制品时，症状是「注入打到了
     * 不该打的地方」，而且会以别人的名义出现。
     *
     * <p>失败源由调用方逐条打印并据此**不声称** coverage=COMPLETE；一个都读不开时退回「索引不含制品类表」那一档，
     * 不拿空索引冒充。它不代替制品级拒绝：读不开的制品会在制品读取那一步按
     * {@link dev.unimute.failure.Refusals#MOD_ARCHIVE_UNREADABLE} 被显式拒绝。
     */
    private static dev.unimute.preflight.host.HostClassIndex.ArtifactIndex artifactIndex(List<Path> modJars)
            throws IOException {
        List<dev.unimute.preflight.host.HostClassIndex.IndexSource> sources = new ArrayList<>();
        for (Path jar : modJars) {
            sources.add(dev.unimute.preflight.host.HostClassIndex.IndexSource.artifact(
                    jar.getFileName().toString(), jar));
        }
        return dev.unimute.preflight.host.HostClassIndex.ofArtifacts(sources);
    }

    /**
     * 视野自述：这一行只在一处有用——当我们把「目标找不到」判给模组时，同时说明我们的视野是从哪儿来的。
     *
     * <p>{@code coverage=HOST_COMPLETE} 的含义严格限定为「客户端 jar 与版本 json 声明的全部库都在索引里」。
     * 它**不含制品自己的类**：制品源由转换与预检那一路补，索引这一层不替它答，所以本行不许被读成
     * 「整个加载集都看全了」。
     */
    private static void reportIndexProvenance(
            List<Path> libraries, int indexed, java.util.Optional<LibraryManifest> manifest, Consumer<String> log) {
        log.accept(provenanceLine(libraries, indexed, manifest));
    }

    /**
     * 严格模式中止时的逐条拒绝行：码取自缺口记录本身，不在这里重拼。
     *
     * <p>为什么不让调用点各拼一份：宿主那一侧（{@code report.gaps()}）与转换这一侧（{@code conversionGaps()}）
     * 是两批记录，写成两套拼法就会出现「同一个码在这一侧叫 STRICT/X、在那一侧叫 X」——按码聚合的报表
     * 当场对不上，而这正是 {@code --strict} 唯一要被验收的形式。
     */
    static java.util.List<String> strictRefusalLines(java.util.List<LoaderPipeline.ConversionGap> gaps) {
        java.util.List<String> lines = new ArrayList<>();
        for (LoaderPipeline.ConversionGap gap : gaps) {
            lines.add("refusal STRICT/" + gap.code() + " subject=" + gap.modId()
                    + " detail=" + gap.declaration() + " artifact=" + gap.artifact());
        }
        return lines;
    }

    /**
     * 视野自述那一行的唯一产出点：{@code coverage} 由证据算，不是字面常量。
     *
     * <p>为什么这一格比缺功能严重：本行唯一的用途是「当我们把『目标找不到』判给模组时，说明我们的视野从哪儿来」。
     * 写死 {@code HOST_COMPLETE} 等于在没有清单时也替自己作证，而下游会据此把我们的视野缺口记成模组缺陷——
     * 归因错一次，玩家去找模组作者，作者说不是他的问题，两边都输。
     *
     * <p>三档按「缺的东西能不能点名」划：
     * <ul>
     *   <li>{@code HOST_COMPLETE}：拿到了清单，且清单里每一条都解析成了文件；</li>
     *   <li>{@code HOST_INCOMPLETE}：拿到了清单，但有 {@code declared - resolved} 条没解析成文件——缺几条点几条；</li>
     *   <li>{@code HOST_UNKNOWN}：没有版本清单（只给了 {@code --libraries}），「声明几条」这件事我们不知道。</li>
     * </ul>
     *
     * <p>{@code HOST_UNKNOWN} 不许被读成「零条库」，也不许被读成「全在索引里」：它是「算不出」。
     */
    static String provenanceLine(List<Path> libraries, int indexed, java.util.Optional<LibraryManifest> manifest) {
        String source = libraries.isEmpty() ? "client-jar" : "client-jar+libraries";
        String head = "host-index coverage=";
        if (manifest.isEmpty()) {
            return head + "HOST_UNKNOWN libs=" + libraries.size() + " source=" + source
                    + " provenance=none indexed=" + indexed
                    + " declared=? reason=没有版本清单：清单声明几条算不出，本行不许被读成「全在索引里」";
        }
        LibraryManifest known = manifest.get();
        if (known.complete()) {
            return head + "HOST_COMPLETE libs=" + libraries.size() + " source=" + source
                    + " provenance=none indexed=" + indexed;
        }
        int missing = known.declared() - known.resolved();
        return head + "HOST_INCOMPLETE libs=" + libraries.size() + " source=" + source
                + " provenance=none indexed=" + indexed
                + " declared=" + known.declared() + " resolved=" + known.resolved() + " missing=" + missing
                + " reason=清单里有 " + missing + " 条没解析成文件，加载器没有看全，不许据此判「宿主里没有这个类」";
    }


    /**
     * 把一份库 jar 里被遮蔽的类剔掉，落到临时目录的另一份 jar：索引只认 jar，所以「按类取舍」必须落成文件。
     *
     * <p>临时文件在进程退出时删除；名字里带被剔的类数，出错时一眼看得出是哪一份。
     */
    private static Path filteredJar(Path library, java.util.Set<String> drop) throws IOException {
        Path directory = Files.createTempDirectory("unimute-index-libs");
        directory.toFile().deleteOnExit();
        Path target = directory.resolve(drop.size() + "-" + library.getFileName());
        target.toFile().deleteOnExit();
        try (java.util.zip.ZipFile source = new java.util.zip.ZipFile(library.toFile());
                java.util.zip.ZipOutputStream out =
                        new java.util.zip.ZipOutputStream(Files.newOutputStream(target))) {
            var entries = source.entries();
            while (entries.hasMoreElements()) {
                java.util.zip.ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.endsWith(".class") && drop.contains(name.substring(0, name.length() - ".class".length()))) {
                    continue;
                }
                out.putNextEntry(new java.util.zip.ZipEntry(name));
                try (java.io.InputStream input = source.getInputStream(entry)) {
                    input.transferTo(out);
                }
                out.closeEntry();
            }
        }
        return target;
    }

    /** jar 里直接列出的类内部名（不含 {@code META-INF/versions/} 的多版本副本）：只读中央目录，不读字节。 */
    private static java.util.Set<String> classNamesOf(Path jar) throws IOException {
        java.util.Set<String> names = new java.util.TreeSet<>();
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (!name.endsWith(".class") || name.startsWith("META-INF/")) {
                    continue;
                }
                names.add(name.substring(0, name.length() - ".class".length()));
            }
        }
        return names;
    }

    private static LoadTrace traceOf(RuntimeKernel.Outcome outcome) {
        if (outcome instanceof RuntimeKernel.Outcome.Traced traced) {
            return traced.trace();
        }
        if (outcome instanceof RuntimeKernel.Outcome.Refused refused) {
            return refused.trace();
        }
        throw new IllegalStateException("内核返回了未登记的结果类型: " + outcome);
    }

    private static void printPlanned(
            LoaderPipeline.Verdict.Planned planned, List<Path> modJars, PrintStream out) {
        // 判决行只打一次，且由逐件结果算：只要有一件 gaps>0 或对账不出来，首行就是 REFUSED。
        // 曾经这里无条件打 PASS、下面再逐件打 REFUSED，任何脚本读第一行都会把 15 条缺口的制品记成通过。
        boolean allClean = planned.modIds().stream().allMatch(modId -> {
            GapLedger.Reconciliation reconciliation = planned.reconciliationOf(modId);
            return reconciliation != null && reconciliation.gaps() == 0;
        });
        out.println(allClean ? "PASS" : "REFUSED");
        // 声明面对账：这一行是「PASS 到底读过什么」的证据，不是日志装饰。
        // gaps>0 的制品在这一行就看得出来它是债，不许读成 clean。
        for (String modId : planned.modIds()) {
            GapLedger.Reconciliation reconciliation = planned.reconciliationOf(modId);
            if (reconciliation == null) {
                // 明细行不再以 PASS/REFUSED 开头：判决已在首行给出，明细只报事实，避免被误读成判决。
                out.println("mod " + modId + " registeredMixins=unaccounted carriedMixins=unaccounted"
                        + " gaps=unaccounted (对账缺失，按加载器能力缺口计入分母)");
                continue;
            }
            // 缺口是债不是通过：gaps>0 的制品在我们的明细里明确标成我方债，首行判决也随之变 REFUSED。
            // registeredMixins 说的是「进了对账面的条数」（carried + gaps 恰好等于它），不是「制品声明了多少」——
            // 一个字段答两个问题的那种错，读的人会把这一栏当分母。
            boolean clean = reconciliation.gaps() == 0;
            out.println("mod " + modId + (clean ? "" : " [加载器能力缺口]")
                    + " registeredMixins=" + reconciliation.declarations()
                    + " carriedMixins=" + reconciliation.carried() + " gaps=" + reconciliation.gaps()
                    + (clean ? "" : " (加载器能力缺口：缺口未承载，按 REFUSED 计入通过率分母，不进分子)"));
        }
        out.println("modIds: " + String.join(", ", planned.modIds()));
        for (Map.Entry<String, List<MixinPreflight.SlotClaim>> slot :
                new TreeMap<>(planned.plan().bySlot()).entrySet()) {
            List<MixinPreflight.SlotClaim> claims = new ArrayList<>(slot.getValue());
            claims.sort(Comparator.comparing(MixinPreflight.SlotClaim::modId)
                    .thenComparing(claim -> claim.origin().path())
                    .thenComparing(claim -> claim.origin().pointer()));
            for (MixinPreflight.SlotClaim claim : claims) {
                out.println("slot " + slot.getKey() + " mod=" + claim.modId() + " declared=" + claim.strategy()
                        + " declaredAt=" + claim.origin().path() + " " + claim.origin().pointer());
            }
        }
        for (MixinPreflight.OptionalMixinInapplicable skipped : planned.plan().optionalInapplicable()) {
            out.println("skippedOptional mixin=" + skipped.mixinClass() + " target=" + skipped.target()
                    + " declaredBy=" + skipped.declaredBy() + " origin=" + skipped.origin().path() + " "
                    + skipped.origin().pointer());
        }
        // plugin 门控跳过的**汇总**行：逐条留痕在上面已经有，缺的是「本次一共跳过几条」这一句。
        // 只有用例在调它等于「算得出、没人看得见」。N=0 也要印（那时它自带 reason），
        // 否则「没有跳过」与「没打印」在日志里是同一个形态。
        out.println(planned.plan().conditionalSkipLine());
        // 插件闸门的**视野债**行：带 MixinConfigPlugin 的配置里，mixin 应不应用由插件在 onLoad 决定，
        // 我们静态判不了，所以那些注入只能是 UNKNOWN(reason=plugin-gated)。它与上一行是两件事：
        // 上一行说「目标缺席所以跳过」（已发生的事实），这一行说「我们不知道它应不应用」（视野缺口）。
        // 合成一行，报表上就分不出「我们跳了」与「我们不知道」。N=0 同样要印，理由由该行自带。
        out.println(planned.plan().pluginGatedUnknownLine());
        for (String entry : planned.plan().pluginGatedUnknownEntries()) {
            out.println("mixin-unknown " + entry);
        }
        // 垫片面需求：本次加载被点名的 distinct 垫片类数。**只印需求侧的实数**，不印覆盖率——
        // 带 SHIM 源的索引还没搬进启动路径，没有它算出来的 cov 恒为 0，那是「我们没问」不是「零覆盖」。
        List<MixinPreflight.SlotClaim> allClaims = new ArrayList<>();
        for (List<MixinPreflight.SlotClaim> claims : planned.plan().bySlot().values()) {
            allClaims.addAll(claims);
        }
        dev.unimute.preflight.host.ShimDemand demand = ShimDemandReport.collect(allClaims, modJars);
        out.println(ShimDemandReport.pendingLine(demand));
        // 点名缺的那些垫片类：需求面已经收到全部类引用（不只注入目标），这一行让「缺谁」在启动摘要里可见。
        out.println(ShimDemandReport.missingLine(demand));
        // 模组类投影用的是哪份表：`tables=0` 也要印（那时 source=none）——「表没装上」必须是一个可见形态，
        // 否则它只能靠 dump 与输入逐字节相同才看得出来。
        out.println(ModByteProjection.summaryLine());
        // 本次退过表吗（清单首选那份没随发行物打进去）：这一行进**启动摘要**，不只进日志——
        // 「这次用的是哪张表」是玩家的知情权，而不是我们内部的调试细节。
        for (String notice : dev.unimute.preflight.host.MappingLibrary.fallbackNotices()) {
            out.println(notice);
        }
        // 计划期攒下的宿主缺口（跨父同名库未隔离等）：与启动摘要同一个台账，谁先读到谁打印，
        // 这样「只出计划不启动」的那条路上这些行也不会消失——否则同一批制品走两条路径会有两份不同的话。
        for (String gap : ModByteProjection.drainHostGaps()) {
            out.println(gap);
        }
    }

    /**
     * 部分放行的拒绝段落：首行仍然是 {@code REFUSED}（有制品被拒就是这个值），下面逐条拒绝记录 + tally，
     * 并明说还有哪些模组进了装材集——审查员读明细行，玩家读这一行能看出「谁被拒、谁还在」。
     */
    private static void printRefused(List<LoadRefusal> refusals, List<String> survivingModIds, PrintStream out) {
        out.println("REFUSED");
        for (LoadRefusal refusal : refusals) {
            out.println("refusal " + refusal);
        }
        // 拒绝路径也要把计划期攒的宿主缺口打出来：拒了一部分不等于其余制品的缺口不存在，
        // 而本条路径不经过 printPlanned，漏了这里那些行就只在台账里躺着。
        for (String gap : ModByteProjection.drainHostGaps()) {
            out.println(gap);
        }        RefusalTally tally = RefusalTally.of(refusals);
        Map<RefusalTally.Bucket, Integer> byBucket = tally.byBucket();
        out.println("tally CAPABILITY_GAP=" + byBucket.get(RefusalTally.Bucket.CAPABILITY_GAP)
                + " LOADER_SELF_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_SELF_DEFECT)
                + " LOADER_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_DEFECT)
                + " MOD_DEFECT=" + byBucket.get(RefusalTally.Bucket.MOD_DEFECT)
                + " MOD_CONFLICT=" + byBucket.get(RefusalTally.Bucket.MOD_CONFLICT)
                + " total=" + tally.total());
        printTallyByCode(tally, out);
        out.println("surviving mods=" + String.join(",", survivingModIds));
    }

    /**
     * 按码逐条印。桶回答「这件事归谁」，码回答「到底是什么事」——两份读数都要有才是可复核的：
     * 只有桶时，一次运行里几十条拒绝全落在 {@code LOADER_DEFECT}，人还得自己数哪一类占了多少；
     * 只有码时，读的人分不清这是我们没做到还是模组写错。
     *
     * <p>数据一律取 {@link RefusalTally#byCode()}，<b>不在打印点按台账重数一遍</b>：两处各数一次，
     * 迟早出现同一批拒绝在两个读数里不一致，而那种不一致没人查得出是谁错。
     *
     * <p>0 条要自己说 0：一行都不印的话，读的人无法区分「没有拒绝」与「这一栏没接上」。
     */
    private static void printTallyByCode(RefusalTally tally, PrintStream out) {
        Map<String, Integer> byCode = tally.byCode();
        if (byCode.isEmpty()) {
            out.println("tally-by-code none: 0 条拒绝记录，桶与码都没东西可聚合");
            return;
        }
        StringBuilder line = new StringBuilder("tally-by-code");
        for (Map.Entry<String, Integer> count : byCode.entrySet()) {
            line.append(' ').append(count.getKey()).append('=').append(count.getValue());
        }
        out.println(line);
    }

    private static void printRefused(LoaderPipeline.Verdict.Refused refused, PrintStream out) {
        out.println("REFUSED");
        for (LoadRefusal refusal : refused.refusals()) {
            out.println("refusal " + refusal);
        }
        RefusalTally tally = refused.tally();
        Map<RefusalTally.Bucket, Integer> byBucket = tally.byBucket();
        out.println("tally CAPABILITY_GAP=" + byBucket.get(RefusalTally.Bucket.CAPABILITY_GAP)
                + " LOADER_SELF_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_SELF_DEFECT)
                + " LOADER_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_DEFECT)
                + " MOD_DEFECT=" + byBucket.get(RefusalTally.Bucket.MOD_DEFECT)
                + " MOD_CONFLICT=" + byBucket.get(RefusalTally.Bucket.MOD_CONFLICT)
                + " total=" + tally.total());
        printTallyByCode(tally, out);
    }
}
