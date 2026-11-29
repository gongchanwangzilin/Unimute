package dev.unimute.inject.upstream;

import dev.unimute.inject.InjectionEngine;
import dev.unimute.inject.upstream.ConformanceCase.Fixture;
import dev.unimute.inject.upstream.ConformanceCase.Upstream;
import dev.unimute.inject.upstream.ConformanceCase.UpstreamKind;
import dev.unimute.inject.upstream.ConformancePolicy.Bucket;
import dev.unimute.inject.upstream.ConformancePolicy.Entry;
import dev.unimute.inject.upstream.ConformancePolicy.Strict;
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
 * 矩阵运行器 v2：把 {@link ConformanceCases#all()} 逐条真跑一遍，按主导者 2026-11-29 的裁定分四栏
 * （误杀 / 漏洞 / 能力缺口 / 对齐），打印并落盘。
 *
 * <p>与 v1 的三处差别：
 *
 * <ol>
 *   <li>分栏是**政策**（{@link ConformancePolicy}），不再用「缺/偏/对齐」这种中性词；
 *       每一行还要回答「`--strict` 下该不该拒」与「修完拿哪条上游判据算对齐」。</li>
 *   <li>政策声明与实跑结局不一致的行标 {@code 矛盾}，由测试判失败——政策写错和形态写错一样不许过。</li>
 *   <li>「我们结局」除了次数与次序，还带落点指令序号（{@code @#N}）：`@Slice` 端点被拒后仍按全方法落地那种
 *       形态，只有落点序号能把它和「落在上游会选的那条指令上」区分开。</li>
 * </ol>
 *
 * <p>运行入口（单 JVM，不跑 gradle test）：
 *
 * <pre>
 * java -cp build/classes/java/main;build/classes/java/test;&lt;asm jars&gt; \
 *     dev.unimute.inject.upstream.ConformanceRunner
 * </pre>
 */
public final class ConformanceRunner {

    /** 跨线程交接文档。 */
    static final Path MATRIX_PATH = Path.of(System.getProperty("user.home"),
            ".capy", "drive", "project-unimute", "handoffs", "l4-upstream", "conformance-matrix.md");

    private ConformanceRunner() {}

    /** 一条「我们结局」。 */
    record Observed(Kind kind, int count, List<String> codes, String order, int firstSite, String detail) {

        enum Kind {
            APPLIED,
            /** 有注入也有拒绝：部分落地。 */
            PARTIAL,
            REFUSED,
            SKIPPED,
            NONE,
            CRASHED,
            NOT_RUN
        }

        static Observed simple(Kind kind, String detail) {
            return new Observed(kind, 0, List.of(), "", -1, detail);
        }

        static Observed notRun(String why) {
            return simple(Kind.NOT_RUN, why);
        }

        boolean refused() {
            return kind == Kind.REFUSED || kind == Kind.PARTIAL || kind == Kind.SKIPPED || kind == Kind.NOT_RUN;
        }

        boolean applied() {
            return kind == Kind.APPLIED || kind == Kind.PARTIAL;
        }

        String describe() {
            String site = firstSite >= 0 ? " @#" + firstSite : "";
            return switch (kind) {
                case APPLIED -> "APPLIED ×" + count + (order.isEmpty() ? "" : "（次序 " + order + "）") + site;
                case PARTIAL -> "APPLIED ×" + count + (order.isEmpty() ? "" : "（次序 " + order + "）") + site
                        + " + REFUSED " + String.join(",", codes);
                case REFUSED -> "REFUSED " + String.join(",", codes);
                case SKIPPED -> "SKIPPED " + String.join(",", codes);
                case NONE -> "无计划（台账 0 行）";
                case CRASHED -> "CRASHED " + detail;
                case NOT_RUN -> "未跑（" + detail + "）";
            };
        }
    }

    /** 矩阵一行：形态 + 实跑结局 + 政策 + 政策是否与实跑一致。 */
    record Row(ConformanceCase testCase, Observed observed, Entry policy, boolean contradiction) {

        Bucket bucket() {
            return policy.bucket();
        }

        /**
         * 渲染用的类别文字。**次序是我们自定的行必须自带这个标注**：写成「对齐」而实际是我们挑的先后，
         * 比没有次序更糟——下一个人会拿它当上游判据去改别的东西。
         */
        String bucketLabel() {
            return policy.selfDefinedOrder() ? policy.bucket().label() + "（次序自定）" : policy.bucket().label();
        }

        /**
         * 「账实是否相符」：台账说已生效，字节码里到底写了几处。
         *
         * <p>这是**独立于四栏的一根轴**，不是某一族的备注：上游会落 N 处、我们账记 {@code APPLIED} 却一处没写，
         * 症状是不炸、日志干净、玩家少功能——最难查的一类，而且它在四栏里可能被记成「对齐」（F01 修复前就是）。
         * 所以每一行都要单独回答这一格，谁都不许拿「台账绿」代替「字节码改了」。
         *
         * @return 少写的处数；0 表示相符或这一行本来就不该有回调
         */
        int silentShortfall() {
            if (observed.kind() != Observed.Kind.APPLIED || testCase.upstream().kind() != UpstreamKind.APPLIED) {
                return 0;
            }
            return Math.max(0, testCase.upstream().count() - observed.count());
        }

        String fillText() {
            if (silentShortfall() > 0) {
                return "少做 " + silentShortfall() + " 处（账记已生效）";
            }
            return observed.kind() == Observed.Kind.APPLIED ? "相符" : "—";
        }
    }

    public static List<Row> run() {
        List<Row> rows = new ArrayList<>();
        for (ConformanceCase testCase : ConformanceCases.all()) {
            Entry policy = ConformancePolicy.of(testCase.id());
            Observed observed;
            try {
                observed = observe(testCase);
            } catch (RuntimeException unexpected) {
                observed = Observed.simple(Observed.Kind.CRASHED,
                        unexpected.getClass().getSimpleName() + ": " + oneLine(unexpected.getMessage()));
            }
            rows.add(new Row(testCase, observed, policy, contradicts(testCase.upstream(), observed, policy)));
        }
        return priorityProbe(rows);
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
            return Observed.simple(Observed.Kind.CRASHED,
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
        List<InjectionEngine.LedgerEntry> skippedEntries = outcome.of(InjectionEngine.Status.SKIPPED);
        List<String> skipped = skippedEntries.stream()
                // 零匹配的跳过没有拒绝码（那不是拒绝），码是空串；用一句人话顶替，别让「有理由的跳过」
                // 被当成「什么都没发生」——后者会让 C01/C08 这种行看起来像我们压根没跑。
                .map(entry -> entry.code().isBlank() ? "零匹配放行" : entry.code())
                .distinct()
                .sorted()
                .toList();
        boolean applied = !outcome.of(InjectionEngine.Status.APPLIED).isEmpty();
        if (applied && !codes.isEmpty()) {
            return new Observed(Observed.Kind.PARTIAL, calls.count(), codes, calls.order(), calls.firstSite(),
                    detailOf(outcome));
        }
        if (applied) {
            return new Observed(Observed.Kind.APPLIED, calls.count(), List.of(), calls.order(), calls.firstSite(),
                    detailOf(outcome));
        }
        if (!codes.isEmpty()) {
            return new Observed(Observed.Kind.REFUSED, 0, codes, "", -1, detailOf(outcome));
        }
        if (!skipped.isEmpty()) {
            return new Observed(Observed.Kind.SKIPPED, 0, skipped, "", -1, detailOf(outcome));
        }
        if (outcome.ledger().isEmpty()) {
            return Observed.simple(Observed.Kind.NONE, "解析与改写都没有留下台账行");
        }
        return Observed.simple(Observed.Kind.NONE, detailOf(outcome));
    }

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
        List<InjectionEngine.LedgerEntry> skipped = outcome.of(InjectionEngine.Status.SKIPPED);
        if (!skipped.isEmpty()) {
            return oneLine(skipped.get(0).detail());
        }
        return "";
    }

    static String oneLine(String text) {
        if (text == null) {
            return "";
        }
        String flat = text.replace('\n', ' ').replace('\r', ' ').trim();
        return flat.length() <= 220 ? flat : flat.substring(0, 217) + "...";
    }

    /** 改写后字节码里的处理器调用：次数、次序、第一次落点的指令序号。 */
    record CallLog(int count, String order, int firstSite) {}

    private static CallLog countCalls(byte[] bytes, ConformanceCase.Watch watch) {
        if (bytes == null) {
            return new CallLog(0, "", -1);
        }
        List<String> hits = new ArrayList<>();
        int[] first = {-1};
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                if (!name.equals(watch.method()) || !descriptor.equals(watch.descriptor())) {
                    return null;
                }
                int[] cursor = {0};
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitInsn(int opcode) {
                        cursor[0]++;
                    }

                    @Override
                    public void visitIntInsn(int opcode, int operand) {
                        cursor[0]++;
                    }

                    @Override
                    public void visitVarInsn(int opcode, int varIndex) {
                        cursor[0]++;
                    }

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        cursor[0]++;
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String name2, String descriptor2) {
                        cursor[0]++;
                    }

                    @Override
                    public void visitJumpInsn(int opcode, org.objectweb.asm.Label label) {
                        cursor[0]++;
                    }

                    @Override
                    public void visitLdcInsn(Object value) {
                        cursor[0]++;
                    }

                    @Override
                    public void visitIincInsn(int varIndex, int increment) {
                        cursor[0]++;
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String name2, String descriptor2,
                            boolean isInterface) {
                        for (ConformanceCase.Watch.Handler handler : watch.handlers()) {
                            if (handler.name().equals(name2) && handler.descriptor().equals(descriptor2)) {
                                if (first[0] < 0) {
                                    first[0] = cursor[0];
                                }
                                hits.add(name2);
                            }
                        }
                        cursor[0]++;
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return new CallLog(hits.size(), String.join(",", hits), first[0]);
    }

    /**
     * 政策核对：声明的分栏必须与实跑结局相容。
     *
     * <p>四种判据：对齐 = 与上游一致；误杀 = 上游放行而我们拒；漏洞 = 上游拒绝而我们落了字节；
     * 能力缺口 = 上游放行而我们整条拒（原语没有）。**没有任何一栏允许「声明与实跑不一致还过」。**
     */
    static boolean contradicts(Upstream upstream, Observed ours, Entry policy) {
        if (policy.probeVerified()) {
            return false;
        }
        boolean upstreamAccepts = upstream.kind() == UpstreamKind.APPLIED || upstream.kind() == UpstreamKind.PASS;
        boolean upstreamRejects = upstream.kind() == UpstreamKind.FAIL;
        return switch (policy.bucket()) {
            case ALIGNED -> !matches(upstream, ours);
            case FALSE_KILL -> !(upstreamAccepts && ours.refused());
            // 漏洞有两种形态，判据都要拦住：
            // ①「上游拒绝、我们放」——坏模组进来后在运行期炸在别处；
            // ②「账记 APPLIED、字节码没写」——上游落了 N 处，我们一条回调都没写而台账全绿，
            //    玩家少了功能却查不到（F01/F04 就是这一种，见 ConformancePolicy）。
            // 漏洞的判据是「我们的字节码不是上游会产出的那一份」：
            // ① 上游拒绝、我们放；② 上游落地而我们落地的条数/次序与它不同（含少写一条、写错一条处理器）。
            case HOLE -> !((upstreamRejects && ours.applied())
                    || (upstream.kind() == UpstreamKind.APPLIED
                            && ours.kind() == Observed.Kind.APPLIED
                            && !matches(upstream, ours)));
            case GAP -> !(upstreamAccepts && ours.refused());
        };
    }

    /** 结局是否与上游一致（含「两方都拒」）。 */
    static boolean matches(Upstream upstream, Observed ours) {
        return switch (upstream.kind()) {
            case APPLIED -> ours.kind() == Observed.Kind.APPLIED
                    && ours.count() == upstream.count()
                    && (upstream.order() == null || upstream.order().equals(ours.order()));
            case FAIL -> ours.kind() == Observed.Kind.REFUSED;
            case PASS -> ours.kind() == Observed.Kind.APPLIED || ours.kind() == Observed.Kind.SKIPPED;
        };
    }

    /**
     * priority 敏感性探针：H05/H06 是同一对 Mixin、只对调 {@code priority} 的两次运行。
     *
     * <p>判据不需要知道上游把回调排在哪一侧，只需要知道**我们的次序是否随 priority 改变**：两次相同 ⇒
     * priority 没有进任何判据；两次相反 ⇒ 这条判据至少在工作。
     */
    private static List<Row> priorityProbe(List<Row> rows) {
        Row first = null;
        Row swapped = null;
        for (Row row : rows) {
            if ("H05".equals(row.testCase().id())) {
                first = row;
            } else if ("H06".equals(row.testCase().id())) {
                swapped = row;
            }
        }
        if (first == null || swapped == null) {
            return List.copyOf(rows);
        }
        String orderA = first.observed().order();
        String orderB = swapped.observed().order();
        boolean insensitive = !orderA.isEmpty() && orderA.equals(orderB);
        List<Row> probed = new ArrayList<>();
        for (Row row : rows) {
            if (row != first && row != swapped) {
                probed.add(row);
                continue;
            }
            Observed observed = row.observed();
            String note = insensitive
                    ? "priority 换值不改变注入次序（两次都是 " + orderA + "）→ priority 没有进任何判据"
                    : "priority 换值改变了注入次序（" + orderA + " vs " + orderB + "）";
            Observed annotated = new Observed(observed.kind(), observed.count(), observed.codes(),
                    observed.order(), observed.firstSite(), observed.detail() + "；" + note);
            probed.add(new Row(row.testCase(), annotated, row.policy(), !insensitive));
        }
        return List.copyOf(probed);
    }

    /** 四栏计数。 */
    static Map<Bucket, Integer> counts(List<Row> rows) {
        Map<Bucket, Integer> byBucket = new LinkedHashMap<>();
        for (Bucket bucket : Bucket.values()) {
            byBucket.put(bucket, 0);
        }
        for (Row row : rows) {
            byBucket.merge(row.bucket(), 1, Integer::sum);
        }
        return byBucket;
    }

    private static String countText(Map<Bucket, Integer> counts) {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<Bucket, Integer> entry : counts.entrySet()) {
            if (text.length() > 0) {
                text.append(" / ");
            }
            text.append(entry.getKey().label()).append(' ').append(entry.getValue());
        }
        return text.toString();
    }

    public static String render(List<Row> rows) {
        StringBuilder text = new StringBuilder();
        text.append("| # | id | 形态 | 上游期望（依据版本） | 我们结局 | 账实 | 类别 | --strict |\n");
        text.append("| --- | --- | --- | --- | --- | --- | --- |\n");
        int index = 0;
        for (Row row : rows) {
            index++;
            ConformanceCase testCase = row.testCase();
            text.append("| ").append(index)
                    .append(" | `").append(testCase.id()).append('`')
                    .append(" | ").append(escape(testCase.shape()))
                    .append(" | ").append(escape(upstreamText(testCase.upstream())))
                    .append(" | ").append(escape(row.observed().describe()))
                    .append(" | ").append(row.bucket().label())
                    .append(" | ").append(row.policy().strict().label())
                    .append(" |\n");
        }
        text.append('\n').append("合计 ").append(rows.size()).append(" 行：")
                .append(countText(counts(rows))).append('\n');
        long contradictions = rows.stream().filter(Row::contradiction).count();
        text.append("政策与实跑矛盾：").append(contradictions).append(" 行\n");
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

    public static String markdown(List<Row> rows) {
        StringBuilder text = new StringBuilder();
        text.append("# L4 注入 conformance 矩阵 v3（上游形态 × 我们结局 × 修法分栏）\n\n");
        text.append("上游证据：`SpongePowered/Mixin` 两个 clone —— master `--depth 1` = `")
                .append(UpstreamFacts.COMMIT)
                .append("`（0.8.7 世代，非次序类行的出处），标签 `0.8.5` = `")
                .append(UpstreamFacts.COMMIT_085)
                .append("`（1.20.1 生产环境实际跑的那一代）。两者都不进任何 classpath。\n\n");
        text.append("跑的是哪棵树：`l4/conformance-corpus` 合入 `fix/L4-receiver-type`（HEAD `8964d5a4`）之后的树。")
                .append("v2 → v3 加了三条行：`H07`（同一方法既有 `@Overwrite` 又有 `@Inject`，次序决定回调整块还在不在）、")
                .append("`H08`（`@Shadow` **方法**声明不存在且无人引用）、`F07`（同一 `INVOKE` 上 `@Inject` 与 `@Redirect` 的先后）；")
                .append("并按修后的实跑结果翻栏 `C01 C04 C07 C08 E06 H03 I01`。")
                .append("口径修正：次序类的两行不再引用 0.8.7 的相位数值，改按 **0.8.5** 核（见下）；")
                .append("`F07` 的先后退回「本项目自定」，不再算对齐上游。\n\n");
        text.append("分栏按主导者 2026-11-29 的裁定：**上游宽松的地方我们跟着宽松，我们的严格只允许出现在 `--strict` 下**。\n")
                .append("四栏的定义与逐行政策在 `ConformancePolicy.java`，分栏与实跑矛盾的行会被标出来并由测试判失败。\n\n");
        text.append("复跑（单 JVM，不跑 gradle test）：\n\n");
        text.append("```bash\njava -cp build/classes/java/main")
                .append(java.io.File.pathSeparator).append("build/classes/java/test")
                .append(java.io.File.pathSeparator).append("<asm 9.11.1 jars>")
                .append(" dev.unimute.inject.upstream.ConformanceRunner\n```\n\n");
        text.append("**上游依据的版本有两个，不许混**：1.20.1 生产环境（Forge / NeoForge / fabric-loader ≤0.15）跑的是 "
                        + "**Mixin 0.8.5**（`SpongePowered/Mixin@155314e6`），它**没有分相概念**——"
                        + "`MixinApplicatorStandard:374-400` 只有 MAIN/PREINJECT/INJECT 三轮，"
                        + "`MixinTargetContext:1346,1353` 按 injectors 列表顺序逐个注入，`InjectionInfo` 也没有 order 成员；"
                        + "**0.8.7 世代**（master `@4053421`）才有 EARLY/DEFAULT/LATE/REDIRECT 那套相位数值。")
                .append((char) 10)
                .append((char) 10)
                .append("次序类的行（`H07`、`F07`）按 **0.8.5** 核对，出处栏写成 `@155314e6`；"
                        + "其余行的出处栏写 `@4053421`（master）。**哪一行按哪一代核过，看出处栏的 commit 就够了。**"
                        + "次序口径：`H07` 的「合并先于注入」是 0.8.5 的轮次结构直接给出的，算对齐；"
                        + "`F07` 的「INJECT 先于 REDIRECT」**是本项目自定的**（0.8.5 只按声明顺序），矩阵里印成「对齐（次序自定）」。")
                .append((char) 10)
                .append((char) 10);
        text.append("列含义：**上游期望**=上游源码规定的结局（未在本地运行上游）；**我们结局**=真跑一遍的结局，")
                .append("`@#N` 是第一次落点的指令序号；**类别**=误杀 / 漏洞 / 能力缺口 / 对齐；")
                .append("**--strict**=该形态在严格模式下应不应该拒。\n\n");

        Map<ConformancePolicy.Bucket, Integer> counts = counts(rows);
        text.append("合计 ").append(rows.size()).append(" 行：").append(countText(counts)).append("。\n\n");

        Map<String, List<Row>> byFamily = new LinkedHashMap<>();
        for (Row row : rows) {
            byFamily.computeIfAbsent(row.testCase().family(), unused -> new ArrayList<>()).add(row);
        }
        int index = 0;
        for (Map.Entry<String, List<Row>> family : byFamily.entrySet()) {
            text.append("\n## ").append(family.getKey()).append("\n\n");
            text.append("| # | id | 形态 | 注解原文 | 上游期望（依据版本） | 我们结局 | 账实 | 类别 | --strict | 修完算对齐的上游判据 | 我们出处 | 上游出处（版本·commit） |\n");
            text.append("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |\n");
            for (Row row : family.getValue()) {
                index++;
                ConformanceCase testCase = row.testCase();
                text.append("| ").append(index)
                        .append(" | `").append(testCase.id()).append('`')
                        .append(" | ").append(escape(testCase.shape()))
                        .append(" | `").append(escape(testCase.annotation())).append('`')
                        .append(" | ").append(escape(upstreamText(testCase.upstream())))
                        .append(" | ").append(escape(row.observed().describe()))
                        .append(" | ").append(row.fillText())
                        .append(" | ").append(row.bucketLabel())
                        .append(" | ").append(row.policy().strict().label())
                        .append(" | ").append(escape(row.policy().alignedWhen()))
                        .append(" | ").append(escape(testCase.ourSite()))
                        .append(" | ").append(escape(testCase.evidence()))
                        .append(" |\n");
            }
        }

        for (Bucket bucket : List.of(Bucket.FALSE_KILL, Bucket.HOLE, Bucket.GAP)) {
            text.append("\n## ").append(bucket.label()).append("（").append(counts.get(bucket)).append(" 行）\n\n");
            boolean any = false;
            index = 0;
            for (Row row : rows) {
                index++;
                if (row.bucket() != bucket) {
                    continue;
                }
                any = true;
                text.append("- **#").append(index).append(" `").append(row.testCase().id()).append("`** ")
                        .append(row.testCase().shape()).append("：上游 ")
                        .append(upstreamText(row.testCase().upstream())).append("；我们 ")
                        .append(row.observed().describe()).append("；修完算对齐的判据 ")
                        .append(row.policy().alignedWhen()).append('\n');
                if (!row.observed().detail().isEmpty()) {
                    text.append("  - 台账原文：").append(escape(row.observed().detail())).append('\n');
                }
            }
            if (!any) {
                text.append("- 无\n");
            }
        }

        text.append("\n## 政策核对\n\n");
        long contradictions = rows.stream().filter(Row::contradiction).count();
        text.append("政策声明与实跑结局矛盾 **").append(contradictions).append(" 行**");
        if (contradictions == 0) {
            text.append("：每一栏都能被这一次运行区分开。\n");
        } else {
            text.append("：\n\n");
            index = 0;
            for (Row row : rows) {
                index++;
                if (row.contradiction()) {
                    text.append("- #").append(index).append(" `").append(row.testCase().id()).append("` 声明 ")
                            .append(row.bucket().label()).append("，实跑 ").append(row.observed().describe())
                            .append('\n');
                }
            }
        }

        text.append("\n## 上游判据坐标（每行引用的原文）\n\n");
        for (Row row : rows) {
            text.append("- `").append(row.testCase().id()).append("` ").append(row.testCase().evidence())
                    .append('\n');
        }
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
            System.out.println("ROW " + row.testCase().id() + " " + row.bucket().label()
                    + (row.contradiction() ? " 矛盾" : "") + " " + row.observed().describe());
        }
    }
}
