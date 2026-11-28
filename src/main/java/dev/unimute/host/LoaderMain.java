package dev.unimute.host;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.RefusalTally;
import dev.unimute.failure.Refusals;
import dev.unimute.preflight.MixinPreflight;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 生产入口的可运行入口：把 {@link LoaderPipeline#loadAgainstHostJar} 的结论变成进程退出码与文本。
 *
 * <p>用法：{@code java -cp <classpath> dev.unimute.host.LoaderMain <hostJar> <modJar>...}。
 * 结论写 stdout，用法与参数错误写 stderr。
 *
 * <p>退出码固定三档：
 * <ul>
 *   <li>{@value #EXIT_PLANNED}：全部转换与预检通过，stdout 打印 mod id 列表与静态计划的插槽；</li>
 *   <li>{@value #EXIT_REFUSED}：拒绝加载，stdout 逐条打印 {@code kind/code/clause/subject/detail}，
 *       最后一行是 {@link RefusalTally} 的四个桶与 {@code total}；</li>
 *   <li>{@value #EXIT_USAGE}：参数错误（缺 host jar、缺模组 jar、路径不存在或不指向普通文件），
 *       打印用法并以 2 退出，绝不把参数错误当成「通过」。</li>
 * </ul>
 *
 * <p><b>IO 错误不折算成退出码</b>：文件系统故障（路径不可读、读取中途失败）是环境问题，不是「通过」也不是
 * 「拒绝」，因此 {@link IOException} 照常抛出，由 JVM 以非零退出码和堆栈终止进程——这样它不会被误读成
 * 三档判决之一，也不会被静默吞掉。只有参数错误走 {@value #EXIT_USAGE}。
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

    private static final String USAGE = """
            用法: java -cp <classpath> dev.unimute.host.LoaderMain <hostJar> <modJar>...
              <hostJar>  宿主 jar：注入目标类结构的来源
              <modJar>   一个或多个待加载的模组 jar（按文件名排序后依次转换）
            退出码: 0=通过（打印 mod id 与插槽）, 1=拒绝（逐条打印拒绝记录与分桶计数）, 2=参数错误
            """;

    private LoaderMain() {}

    /**
     * 进程入口：只负责把 {@link #run(String[])} 的返回值交给 {@link System#exit(int)}。
     *
     * @throws IOException 制品不可读；见类注释，IO 错误不折算成三档判决
     */
    public static void main(String[] args) throws IOException {
        System.exit(run(args));
    }

    /**
     * 一次完整的入口调用，返回退出码而不是终止进程——测试直接调它，测试 JVM 不会被 {@link System#exit} 杀掉。
     *
     * @throws IOException 制品不可读；见类注释
     */
    public static int run(String[] args) throws IOException {
        return run(args, System.out, System.err);
    }

    static int run(String[] args, PrintStream out, PrintStream err) throws IOException {
        List<Path> paths = new ArrayList<>();
        for (String argument : args) {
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
