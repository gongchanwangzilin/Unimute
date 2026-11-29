package dev.unimute.host;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.RefusalTally;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.MixinPreflight;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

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
 * <p>本类不含判定逻辑：判决只来自 {@link LoaderPipeline}，这里只做参数校验、排序与打印。
 * 插槽按插槽键升序、同键内按 (mod id, 声明位置) 升序打印，与 {@link Map#copyOf} 的迭代顺序无关。
 */
public final class LoaderMain {

    public static final int EXIT_PLANNED = 0;
    public static final int EXIT_REFUSED = 1;
    public static final int EXIT_USAGE = 2;
    public static final int EXIT_ERROR = 3;

    private static final String USAGE = """
            用法: java -cp <classpath> dev.unimute.host.LoaderMain [--run] <hostJar> <modJar>...
              --run      放行后继续真的执行：装载模组类、跑入口点、落注册表、派发事件与 tick 钩子，
                         并打印每条执行记录与「降级 N 个模组 / M 条声明未承载」的缺口行
              <hostJar>  宿主 jar：注入目标类结构的来源
              <modJar>   一个或多个待加载的模组 jar（按文件名排序后依次转换）
            退出码: 0=通过（打印 mod id 与插槽，--run 时再打印执行记录）, 1=拒绝（逐条打印拒绝记录与分桶计数）,
                    2=参数错误, 3=未捕获异常（环境故障，不是判决）
            """;

    private LoaderMain() {}

    /** 进程入口：判决交给 {@link #execute}，只负责把返回值交给 {@link System#exit(int)}。 */
    public static void main(String[] args) {
        System.exit(execute(args, System.out, System.err));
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
        } catch (IOException | RuntimeException failure) {
            return refuseUncaught(failure, err);
        } catch (LinkageError failure) {
            // 定义类失败（缺 Code 属性、版本过高、名字重复）是装配层的崩溃，不是判决：
            // 让它带着 JVM 默认的 1 退出会被脚本读成「模组被拒绝」，因此折成本档。
            return refuseUncaught(failure, err);
        }
    }

    /**
     * 未捕获异常的唯一出口：stderr 写诊断，返回 {@value #EXIT_ERROR}。类名在这里出现是对的——这是崩溃诊断，
     * 不是拒绝理由（拒绝理由不含异常类名，见 {@code dev.unimute.failure.LoadRefusal}）。
     */
    private static int refuseUncaught(Throwable failure, PrintStream err) {
        err.println("ERROR 加载器因未捕获的异常终止（退出码 " + EXIT_ERROR + "，不是三档判决之一）: "
                + failure.getClass().getName() + ": " + failure.getMessage());
        return EXIT_ERROR;
    }

    /**
     * 一次完整的入口调用，返回退出码而不是终止进程——测试直接调它，测试 JVM 不会被 {@link System#exit} 杀掉。
     *
     * @throws IOException 制品不可读；见类注释，IO 错误不是拒绝
     */
    public static int run(String[] args) throws IOException {
        return run(args, System.out, System.err);
    }

    static int run(String[] args, PrintStream out, PrintStream err) throws IOException {
        boolean execute = false;
        List<Path> paths = new ArrayList<>();
        for (String argument : args) {
            if (EXECUTE_FLAG.equals(argument)) {
                if (execute) {
                    return usage(err, "重复指定了 " + EXECUTE_FLAG + "：它只需要出现一次");
                }
                execute = true;
                continue;
            }
            paths.add(Path.of(argument));
        }
        if (paths.size() < 2) {
            return usage(err, paths.isEmpty()
                    ? "缺少宿主 jar 与模组 jar：本入口至少需要 <hostJar> <modJar>"
                    : "只给了宿主 jar " + paths.get(0) + "，没有待加载的模组 jar");
        }
        Path hostJar = paths.get(0);
        if (!Files.isRegularFile(hostJar)) {
            return usage(err, "宿主 jar 不存在或不是普通文件: " + hostJar);
        }
        List<Path> modJars = new ArrayList<>();
        for (Path modJar : paths.subList(1, paths.size())) {
            if (!Files.isRegularFile(modJar)) {
                return usage(err, "模组 jar 不存在或不是普通文件: " + modJar);
            }
            modJars.add(modJar);
        }

        return switch (LoaderPipeline.loadAgainstHostJar(modJars, hostJar)) {
            case LoaderPipeline.Verdict.Planned planned -> {
                LoadTrace trace = traceOf(RuntimeKernel.run(modJars, hostJar, TRACE_TICKS));
                List<String> traceProblems = TraceValidator.problems(trace);
                if (!traceProblems.isEmpty()) {
                    LoadRefusal refusal = Refusals.capabilityGap(
                            "loader-main",
                            "放行前必须给出自洽的 trace：trace 不自洽说明装配层已经出错",
                            "CLS-025",
                            "TRACE_INVALID",
                            planned.modIds().toString(),
                            "trace 校验未通过，拒绝放行: " + String.join(" | ", traceProblems));
                    out.println("REFUSED");
                    out.println("refusal " + refusal);
                    out.println("tally CAPABILITY_GAP=1 LOADER_DEFECT=0 MOD_DEFECT=0 MOD_CONFLICT=0 total=1");
                    yield EXIT_REFUSED;
                }
                printPlanned(planned, out);
                RefusalTally tally = RefusalTally.of(List.of(), planned.plan().skipped());
                out.println("skipped=" + tally.skipped());
                out.println("traceFingerprint: " + trace.fingerprint());
                if (execute) {
                    yield runHost(planned.mods(), modJars, hostJar, out);
                }
                yield EXIT_PLANNED;
            }
            case LoaderPipeline.Verdict.Refused refused -> {
                printRefused(refused, out);
                yield EXIT_REFUSED;
            }
        };
    }

    private static int usage(PrintStream err, String problem) {
        err.println("错误: " + problem);
        err.print(USAGE);
        return EXIT_USAGE;
    }

    /** 生产入口跑的 tick 次数：固定值保证同一输入产出的 trace 逐字节相同。 */
    static final int TRACE_TICKS = 2;

    /** 显式开启真执行的开关：默认路径的判决输出与退出码保持逐字节不变。 */
    static final String EXECUTE_FLAG = "--run";

    /** 加载器自身的版本：模组列表第一行显示它，与 {@link ModList#LOADER_ID} 一起构成「加载器也是一个模组」。 */
    static final String LOADER_VERSION = "0.1.0";

    /**
     * 放行之后真的跑一遍：装载模组类 → 入口点 → 注册/事件/钩子，并把没承载的声明逐条打出来。
     *
     * <p>失败与「通过了但降级」在这里分开：前者返回 {@value #EXIT_REFUSED} 并逐条打印拒绝记录，
     * 后者返回 0 但打出 {@code degraded} 摘要与每条 {@code GAP} 行——放开整件拒绝之后，
     * 可见性就是唯一的兜底。
     */
    private static int runHost(List<UmIr.Mod> mods, List<Path> modJars, Path hostJar, PrintStream out)
            throws IOException {
        Map<String, Path> jarsByFileName = new LinkedHashMap<>();
        for (Path modJar : modJars) {
            jarsByFileName.put(modJar.getFileName().toString(), modJar);
        }
        // 宿主类只由我们的加载器定义（父加载器是平台加载器）：注入层返回的变换后字节由此上场。
        Map<String, byte[]> hostClasses = HostClassLoader.readClasses(hostJar);
        InjectionWiring.Applied injection = InjectionWiring.apply(mods, jarsByFileName, hostClasses);
        out.println(injection.summary());
        for (String line : injection.ledgerLines()) {
            out.println(line);
        }
        for (HostRunner.Gap gap : injection.gaps()) {
            out.println(gap.line());
        }
        HostRunner.Outcome outcome;
        ForgeBusBridge.reset();
        try (HostClassLoader hostLoader = HostClassLoader.open(hostJar, injection.transformedClasses())) {
            // Forge 侧兼容垫片：FMLJavaModLoadingContext.get().getModEventBus() 拿到的是我们自己的总线。
            int shims = ForgeCompat.install(hostLoader);
            out.println("forge-shims defined=" + shims);
            // Fabric 侧同理：ModInitializer 这类类型是我们给的，fabric-loader 不进运行时。
            out.println("fabric-shims defined=" + FabricCompat.install(hostLoader));
            EntrypointArgumentProvider arguments = ForgeEntrypointArguments.combined(
                    NeoForgeEntrypointArguments.declared(), ForgeEntrypointArguments.on(hostLoader));
            outcome = HostRunner.run(mods, jarsByFileName, hostLoader, arguments, Map.of(), TRACE_TICKS);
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
        for (HostRunner.Gap gap : report.gaps()) {
            out.println(gap.line());
        }
        if (!report.gaps().isEmpty()) {
            out.println("DEGRADED " + report.gaps().size() + " gaps");
            for (Map.Entry<String, Integer> count : report.gapCountByCode().entrySet()) {
                out.println("gap-count " + count.getKey() + " x" + count.getValue());
            }
        }
        out.println(report.degradedSummary());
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
        if (outcome instanceof HostRunner.Outcome.Refused refused) {
            out.println("RUN-REFUSED");
            for (LoadRefusal refusal : refused.failures()) {
                out.println("refusal " + refusal);
            }
            RefusalTally tally = RefusalTally.of(refused.failures());
            Map<RefusalTally.Bucket, Integer> byBucket = tally.byBucket();
            out.println("tally CAPABILITY_GAP=" + byBucket.get(RefusalTally.Bucket.CAPABILITY_GAP)
                    + " LOADER_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_DEFECT)
                    + " MOD_DEFECT=" + byBucket.get(RefusalTally.Bucket.MOD_DEFECT)
                    + " MOD_CONFLICT=" + byBucket.get(RefusalTally.Bucket.MOD_CONFLICT)
                    + " total=" + tally.total());
            return EXIT_REFUSED;
        }
        return EXIT_PLANNED;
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

    private static void printPlanned(LoaderPipeline.Verdict.Planned planned, PrintStream out) {
        out.println("PASS");
        out.println("modIds: " + String.join(", ", planned.modIds()));
        for (Map.Entry<String, List<MixinPreflight.SlotClaim>> slot :
                new TreeMap<>(planned.plan().bySlot()).entrySet()) {
            List<MixinPreflight.SlotClaim> claims = new ArrayList<>(slot.getValue());
            claims.sort(Comparator.comparing(MixinPreflight.SlotClaim::modId)
                    .thenComparing(claim -> claim.origin().path())
                    .thenComparing(claim -> claim.origin().pointer()));
            for (MixinPreflight.SlotClaim claim : claims) {
                out.println("slot " + slot.getKey() + " mod=" + claim.modId() + " strategy=" + claim.strategy()
                        + " declaredAt=" + claim.origin().path() + " " + claim.origin().pointer());
            }
        }
        for (MixinPreflight.OptionalMixinInapplicable skipped : planned.plan().optionalInapplicable()) {
            out.println("skippedOptional mixin=" + skipped.mixinClass() + " target=" + skipped.target()
                    + " declaredBy=" + skipped.declaredBy() + " origin=" + skipped.origin().path() + " "
                    + skipped.origin().pointer());
        }
    }

    private static void printRefused(LoaderPipeline.Verdict.Refused refused, PrintStream out) {
        out.println("REFUSED");
        for (LoadRefusal refusal : refused.refusals()) {
            out.println("refusal " + refusal);
        }
        RefusalTally tally = refused.tally();
        Map<RefusalTally.Bucket, Integer> byBucket = tally.byBucket();
        out.println("tally CAPABILITY_GAP=" + byBucket.get(RefusalTally.Bucket.CAPABILITY_GAP)
                + " LOADER_DEFECT=" + byBucket.get(RefusalTally.Bucket.LOADER_DEFECT)
                + " MOD_DEFECT=" + byBucket.get(RefusalTally.Bucket.MOD_DEFECT)
                + " MOD_CONFLICT=" + byBucket.get(RefusalTally.Bucket.MOD_CONFLICT)
                + " total=" + tally.total());
    }
}
