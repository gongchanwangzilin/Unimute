package dev.unimute.inject.upstream;

import dev.unimute.inject.InjectionEngine;
import dev.unimute.inject.upstream.ConformanceCase.Delta;
import dev.unimute.inject.upstream.ConformanceCase.Fixture;
import dev.unimute.inject.upstream.ConformanceCase.Upstream;
import dev.unimute.inject.upstream.ConformanceCase.UpstreamKind;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 矩阵运行器：把 {@link ConformanceCases#all()} 逐条真跑一遍，打印「形态 × 上游期望 × 我们结局 × 类别」，
 * 并把同一张表写成 markdown。
 *
 * <p>纪律：
 *
 * <ol>
 *   <li><b>「我们结局」只能来自一次真实运行</b>：计数是改写后字节码里处理器调用的次数，不是台账文字；
 *       没有跑起来的一律记 {@code 未跑}，不许用推断补。</li>
 *   <li><b>默认不把 delta 变成失败用例</b>：这个入口只打印表。只有「已对齐」的那些行由
 *       {@link ConformanceMatrixTest} 钉住，防止回归。</li>
 *   <li>台账里的拒绝码原样带出来：读者要能分辨「我们拒绝」与「我们崩了」，两者不许并成一栏。</li>
 * </ol>
 *
 * <p>运行入口（不跑 gradle test，单 JVM，避免与仓里其它构建抢内存）：
 *
 * <pre>
 * java -cp build/classes/java/main;build/classes/java/test;&lt;asm jars&gt; \
 *     dev.unimute.inject.upstream.ConformanceRunner
 * </pre>
 */
public final class ConformanceRunner {

    /** 跨线程交接文档：主线程会直接拿它改代码。 */
    static final Path MATRIX_PATH = Path.of(System.getProperty("user.home"),
            ".capy", "drive", "project-unimute", "handoffs", "l4-upstream", "conformance-matrix.md");

    private ConformanceRunner() {}

    /** 一条「我们结局」。 */
    record Observed(Kind kind, int count, List<String> codes, String order, String detail) {

        enum Kind {
            /** 注入写进了字节码。 */
            APPLIED,
            /** 有注入也有拒绝：部分落地。 */
            PARTIAL,
            /** 带码拒绝，字节码没改。 */
            REFUSED,
            /** 有意跳过（可选目标 / 平台类）。 */
            SKIPPED,
            /** 解析出不了任何计划，台账里也一条都没有。 */
            NONE,
            /** 我们抛了未捕获异常。 */
            CRASHED,
            /** 夹具没能跑起来（该栏必须是「未跑」，不是「拒绝」）。 */
            NOT_RUN
        }

        static Observed notRun(String why) {
            return new Observed(Kind.NOT_RUN, 0, List.of(), "", why);
        }

        String describe() {
            return switch (kind) {
                case APPLIED -> "APPLIED ×" + count + (order.isEmpty() ? "" : "（次序 " + order + "）");
                case PARTIAL -> "APPLIED ×" + count + " + REFUSED " + String.join(",", codes);
                case REFUSED -> "REFUSED " + String.join(",", codes);
                case SKIPPED -> "SKIPPED " + String.join(",", codes);
                case NONE -> "无计划（台账 0 行）";
                case CRASHED -> "CRASHED " + detail;
                case NOT_RUN -> "未跑（" + detail + "）";
            };
        }
    }

    /** 矩阵的一行，带上跑出来的结局与算出来的类别。 */
    record Row(ConformanceCase testCase, Observed observed, Delta delta) {}

    /** 跑完整张矩阵；任何单条夹具的异常都只影响它自己那一行。 */
    public static List<Row> run() {
        List<Row> rows = new ArrayList<>();
        for (ConformanceCase testCase : ConformanceCases.all()) {
            Observed observed;
            try {
                observed = observe(testCase);
            } catch (RuntimeException unexpected) {
                observed = new Observed(Observed.Kind.CRASHED, 0, List.of(), "",
                        unexpected.getClass().getSimpleName() + ": " + oneLine(unexpected.getMessage()));
            }
            rows.add(new Row(testCase, observed, classify(testCase.upstream(), observed)));
        }
        return priorityProbe(rows);
    }

    /**
     * priority 敏感性探针：H05/H06 是同一对 Mixin、只对调 {@code priority} 的两次运行。
     *
     * <p>为什么用「两次运行」而不是直接照抄上游的期望次序：这条判据不需要知道上游把回调排在哪一侧，
     * 只需要知道<b>我们的次序是否随 priority 改变</b>。两次次序相同 ⇒ priority 没有进任何判据（本仓
     * {@code src/main} 里也确实没有读取点），而上游的 javadoc 明说 priority 用来给 Mixin 排序。
     * 反过来，次序相反 ⇒ 这条判据至少在工作，交给人去看方向对不对。
     */
    private static List<Row> priorityProbe(List<Row> rows) {
        Row high = null;
        Row swapped = null;
        for (Row row : rows) {
            if ("H05".equals(row.testCase().id())) {
                high = row;
            } else if ("H06".equals(row.testCase().id())) {
                swapped = row;
            }
        }
        if (high == null || swapped == null) {
            return List.copyOf(rows);
        }
        String first = high.observed().order();
        String second = swapped.observed().order();
        boolean sameOrder = !first.isEmpty() && first.equals(second);
        List<Row> probed = new ArrayList<>();
        for (Row row : rows) {
            boolean member = row == high || row == swapped;
            if (!member) {
                probed.add(row);
                continue;
            }
            Delta delta = sameOrder ? Delta.DEVIATES : Delta.ALIGNED;
            String note = sameOrder
                    ? "priority 换值不改变注入次序（两次都是 " + first + "）→ priority 没有进任何判据"
                    : "priority 换值改变了注入次序（" + first + " vs " + second + "）";
            probed.add(new Row(row.testCase(),
                    new Observed(row.observed().kind(), row.observed().count(), row.observed().codes(),
                            row.observed().order(), row.observed().detail() + "；" + note),
                    delta));
        }
        return List.copyOf(probed);
    }

    private static Observed observe(ConformanceCase testCase) {
        Fixture fixture;
        try {
            fixture = testCase.fixture().get();
        } catch (RuntimeException broken) {
            return Observed.notRun("夹具合成失败 " + broken.getClass().getSimpleName() + ": "
                    + oneLine(broken.getMessage()));
        }
        InjectionEngine.Outcome outcome;
        try {
            outcome = InjectionEngine.apply(fixture.mixins(), fixture.hosts());
        } catch (RuntimeException crashed) {
            return new Observed(Observed.Kind.CRASHED, 0, List.of(), "",
                    crashed.getClass().getSimpleName() + ": " + oneLine(crashed.getMessage()));
        }
        byte[] bytes = outcome.transformedClasses().get(Hosts.TARGET_INTERNAL);
        CallLog calls = countCalls(bytes, fixture.watch());
        List<String> codes = outcome.of(InjectionEngine.Status.REFUSED).stream()
                .map(InjectionEngine.LedgerEntry::code)
                .filter(code -> !code.isBlank())
                .distinct()
                .sorted()
                .toList();
        List<String> skipped = outcome.of(InjectionEngine.Status.SKIPPED).stream()
                .map(InjectionEngine.LedgerEntry::code)
                .filter(code -> !code.isBlank())
                .distinct()
                .sorted()
                .toList();
        boolean applied = !outcome.of(InjectionEngine.Status.APPLIED).isEmpty();
        if (applied && !codes.isEmpty()) {
            return new Observed(Observed.Kind.PARTIAL, calls.count(), codes, calls.order(), detailOf(outcome));
        }
        if (applied) {
            return new Observed(Observed.Kind.APPLIED, calls.count(), List.of(), calls.order(), detailOf(outcome));
        }
        if (!codes.isEmpty()) {
            return new Observed(Observed.Kind.REFUSED, 0, codes, "", detailOf(outcome));
        }
        if (!skipped.isEmpty()) {
            return new Observed(Observed.Kind.SKIPPED, 0, skipped, "", detailOf(outcome));
        }
        if (outcome.ledger().isEmpty()) {
            return new Observed(Observed.Kind.NONE, 0, List.of(), "", "解析与改写都没有留下台账行");
        }
        return new Observed(Observed.Kind.NONE, 0, List.of(), "", detailOf(outcome));
    }

    /** 台账里的人可读理由：拒绝优先，其次应用。截断到一行，矩阵里只留要点。 */
    private static String detailOf(InjectionEngine.Outcome outcome) {
        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        if (!refused.isEmpty()) {
            InjectionEngine.LedgerEntry first = refused.get(0);
            return first.code() + ": " + oneLine(first.detail());
        }
        List<InjectionEngine.LedgerEntry> applied = outcome.of(InjectionEngine.Status.APPLIED);
        if (!applied.isEmpty()) {
            return oneLine(applied.get(0).site());
        }
        return "";
    }

    private static String oneLine(String text) {
        if (text == null) {
            return "";
        }
        String flat = text.replace('\n', ' ').replace('\r', ' ').trim();
        return flat.length() <= 220 ? flat : flat.substring(0, 217) + "...";
    }

    /** 改写后字节码里的处理器调用：次数是「几处」的真凭据，次序是 priority 用例的真凭据。 */
    record CallLog(int count, String order) {}

    private static CallLog countCalls(byte[] bytes, ConformanceCase.Watch watch) {
        if (bytes == null) {
            return new CallLog(0, "");
        }
        List<String> hits = new ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                if (!name.equals(watch.method()) || !descriptor.equals(watch.descriptor())) {
                    return null;
                }
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String name2, String descriptor2,
                            boolean isInterface) {
                        for (ConformanceCase.Watch.Handler handler : watch.handlers()) {
                            if (handler.name().equals(name2) && handler.descriptor().equals(descriptor2)) {
                                hits.add(name2);
                            }
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return new CallLog(hits.size(), String.join(",", hits));
    }

    /**
     * 类别判定：只比「上游说会怎样」与「我们真跑出了什么」，不做人工裁量。
     *
     * <p>三条规则：上游落地而我们拒绝 → {@code 缺}；上游硬失败而我们静默接受 → {@code 偏}；其余按种类与
     * 次数比对。刻意不给任何用例开后门——「我们已经尽力」不是类别。
     */
    static Delta classify(Upstream upstream, Observed ours) {
        if (ours.kind() == Observed.Kind.CRASHED) {
            return Delta.DEVIATES;
        }
        if (ours.kind() == Observed.Kind.NOT_RUN) {
            return Delta.DEVIATES;
        }
        if (upstream.kind() == UpstreamKind.FAIL) {
            return ours.kind() == Observed.Kind.REFUSED ? Delta.ALIGNED : Delta.DEVIATES;
        }
        if (upstream.kind() == UpstreamKind.PASS) {
            return ours.kind() == Observed.Kind.APPLIED || ours.kind() == Observed.Kind.SKIPPED
                    ? Delta.ALIGNED
                    : Delta.MISSING;
        }
        if (ours.kind() == Observed.Kind.REFUSED || ours.kind() == Observed.Kind.SKIPPED
                || ours.kind() == Observed.Kind.NONE) {
            return Delta.MISSING;
        }
        if (ours.kind() == Observed.Kind.PARTIAL) {
            return ours.count() == upstream.count() ? Delta.DEVIATES : Delta.MISSING;
        }
        if (ours.count() != upstream.count()) {
            return Delta.DEVIATES;
        }
        if (upstream.order() != null && !upstream.order().equals(ours.order())) {
            return Delta.DEVIATES;
        }
        return Delta.ALIGNED;
    }

    /** 打印矩阵表；调用方决定是否同时落盘。 */
    public static String render(List<Row> rows) {
        Map<String, Integer> byDelta = new TreeMap<>();
        for (Row row : rows) {
            byDelta.merge(row.delta().label(), 1, Integer::sum);
        }
        StringBuilder text = new StringBuilder();
        text.append("| # | 族 | 形态 | 上游期望 | 我们结局 | 类别 |\n");
        text.append("| --- | --- | --- | --- | --- | --- |\n");
        int index = 0;
        for (Row row : rows) {
            index++;
            ConformanceCase testCase = row.testCase();
            text.append("| ").append(index)
                    .append(" | ").append(testCase.family())
                    .append(" | ").append(escape(testCase.shape()))
                    .append(" | ").append(escape(upstreamText(testCase.upstream())))
                    .append(" | ").append(escape(row.observed().describe()))
                    .append(" | ").append(row.delta().label())
                    .append(" |\n");
        }
        text.append('\n').append("合计 ").append(rows.size()).append(" 行：").append(byDelta).append('\n');
        return text.toString();
    }

    private static String upstreamText(Upstream upstream) {
        return switch (upstream.kind()) {
            case APPLIED -> (upstream.order() == null ? "" : "次序 " + upstream.order() + "，")
                    + "注入 " + upstream.count() + " 处"
                    + (upstream.note() == null || upstream.note().isBlank() ? "" : "（" + upstream.note() + "）");
            case FAIL -> "硬失败（" + upstream.note() + "）";
            case PASS -> "不报错（" + upstream.note() + "）";
        };
    }

    /** 完整 markdown：可复跑命令、上游出处、逐行注解原文与我们的判据位置。 */
    public static String markdown(List<Row> rows) {
        String commit = UpstreamFacts.COMMIT;
        StringBuilder text = new StringBuilder();
        text.append("# L4 注入 conformance 矩阵（上游形态 × 我们的结局）\n\n");
        text.append("上游证据：`SpongePowered/Mixin`，clone `--depth 1`，`git rev-parse HEAD` = `")
                .append(commit).append("`。\n\n");
        text.append("对我们的判定位置取自本仓 `src/main/java/dev/unimute/inject/**`（列在每行「我们出处」）。\n\n");
        text.append("复跑（单 JVM，不跑 gradle test，避免与其它构建抢内存）：\n\n");
        text.append("```bash\njava -cp build/classes/java/main")
                .append(java.io.File.pathSeparator).append("build/classes/java/test")
                .append(java.io.File.pathSeparator).append("<asm 9.11.1 jars>")
                .append(" dev.unimute.inject.upstream.ConformanceRunner\n```\n\n");
        text.append("列含义：**上游期望**=上游会怎么处置这条注解；**我们结局**=真跑一遍得到的结局")
                .append("（拒绝码原样，`未跑` 表示夹具没跑起来，不是拒绝）；**类别**=缺 / 偏 / 对齐。\n\n");

        Map<String, List<Row>> byFamily = new LinkedHashMap<>();
        for (Row row : rows) {
            byFamily.computeIfAbsent(row.testCase().family(), unused -> new ArrayList<>()).add(row);
        }
        int index = 0;
        for (Map.Entry<String, List<Row>> family : byFamily.entrySet()) {
            text.append("\n## ").append(family.getKey()).append("\n\n");
            text.append("| # | id | 形态 | 注解原文 | 上游期望 | 我们结局 | 类别 | 我们出处 | 上游出处 |\n");
            text.append("| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n");
            for (Row row : family.getValue()) {
                index++;
                ConformanceCase testCase = row.testCase();
                text.append("| ").append(index)
                        .append(" | `").append(testCase.id()).append('`')
                        .append(" | ").append(escape(testCase.shape()))
                        .append(" | `").append(escape(testCase.annotation())).append('`')
                        .append(" | ").append(escape(upstreamText(testCase.upstream())))
                        .append(" | ").append(escape(row.observed().describe()))
                        .append(" | ").append(row.delta().label())
                        .append(" | ").append(escape(testCase.ourSite()))
                        .append(" | ").append(escape(testCase.evidence()))
                        .append(" |\n");
            }
        }

        text.append("\n## 偏差明细（只列「缺」「偏」，按出现顺序）\n\n");
        boolean any = false;
        index = 0;
        for (Row row : rows) {
            index++;
            if (row.delta() == Delta.ALIGNED) {
                continue;
            }
            any = true;
            text.append("- **#").append(index).append(' ').append(row.delta().label()).append("** ")
                    .append(row.testCase().shape()).append("：上游 ").append(upstreamText(row.testCase().upstream()))
                    .append("；我们 ").append(row.observed().describe()).append('\n');
            if (!row.observed().detail().isEmpty()) {
                text.append("  - 台账原文：").append(escape(row.observed().detail())).append('\n');
            }
        }
        if (!any) {
            text.append("- 无（全部对齐）\n");
        }

        text.append("\n## 上游结局的判据（每条用例引用的原文）\n\n");
        for (Row row : rows) {
            text.append("- `").append(row.testCase().id()).append("` ").append(row.testCase().evidence())
                    .append('\n');
        }
        Map<String, Integer> byDelta = new TreeMap<>();
        for (Row row : rows) {
            byDelta.merge(row.delta().label(), 1, Integer::sum);
        }
        text.append("\n合计 ").append(rows.size()).append(" 行：").append(byDelta).append('\n');
        return text.toString();
    }

    private static String escape(String text) {
        return text == null ? "" : text.replace("|", "\\|").replace("\n", " ");
    }

    public static void main(String[] args) throws IOException {
        List<Row> rows = run();
        System.out.println(render(rows));
        String markdown = markdown(rows);
        Path target = MATRIX_PATH;
        try {
            Files.createDirectories(target.getParent());
            Files.writeString(target, markdown, StandardCharsets.UTF_8);
            System.out.println("matrix written: " + target);
        } catch (IOException notWritable) {
            Path fallback = Path.of("build", "conformance-matrix.md");
            Files.createDirectories(fallback.getParent());
            Files.writeString(fallback, markdown, StandardCharsets.UTF_8);
            System.out.println("matrix written (fallback): " + fallback.toAbsolutePath()
                    + " — 交接路径不可写: " + notWritable.getMessage());
        }
        for (Row row : rows) {
            System.out.println("ROW " + row.testCase().id() + " " + row.delta().label()
                    + " " + row.observed().describe());
        }
        for (Row row : rows) {
            if (row.observed().kind() == Observed.Kind.NOT_RUN) {
                System.out.println("NOT RUN: " + row.testCase().id() + " — " + row.observed().detail());
            }
        }
    }
}
