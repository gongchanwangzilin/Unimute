package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.report.Buckets;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 文案表的两向自检：**有产出点的码必须有文案**，**有文案的码必须能从码串入口算出一次落地**。
 *
 * <p>两向都要，是因为只做一向等于单向偏置：
 *
 * <ul>
 *   <li>只查「有文案 → 能落地」：新码加了产出点却忘了写人话，玩家读到一串大写码名，这条永远发现不了；</li>
 *   <li>只查「有产出点 → 有文案」：文案表可以为了凑数把码全填上，而其中一半的码产品里根本没有产出点，
 *       报表看起来覆盖完备、实际是纸面覆盖。</li>
 * </ul>
 *
 * <p><b>producible 集合从 {@code src/main} 的引用点扫出来，不手维护名单。</b>判据与
 * {@code HostCodesTest#producedCodes} 同一形状：码表文件本身之外，某处出现过
 * {@code Refusals.<码>} / {@code CapabilityGapCodes.Code.<码>} / {@code "<码>"} 即算有产出点。
 * 三条实现上的坑，各对应一次误判：
 *
 * <ol>
 *   <li><b>注释里提到不算产出点</b>：{@code {@code Refusals.X} 拒绝} 这类 javadoc 到处都是，
 *       把它算成产出点，等于「注释里写一遍就有人会抛」——所以扫描前先剥注释，剥的时候认字符串字面量，
 *       否则 {@code "http://…"} 会把一整行后面全当注释吃掉；</li>
 *   <li><b>码表文件自己不算产出点</b>：{@code Refusals} / {@code CapabilityGapCodes} / {@code CodeLabels}
 *       里每个常量都写着同一个字面量，不排除的话「有产出点」恒真；{@code AttributionTable} / {@code LedgerCodes}
 *       / {@code EventCodes} / {@code HostCodes} 同理——它们是登记表，不是产出点；</li>
 *   <li><b>测试里出现过不算产出点</b>：这条用例只扫 {@code src/main/java}，测试目录不进扫描面。</li>
 * </ol>
 *
 * <p>还没写文案的码不靠「条数 ≤ N」兜着，靠一张**逐条带归属层 + 消解条件 + 真实路径**的待补清单：
 * 用例断言「有产出点但没文案」的集合与清单**逐条相等**（不是条数相等——条数相等会放过换一批的情况），
 * 所以清单只许变小：某条补上文案后还留在清单里，这里直接报。
 */
class CodeLabelCoverageTest {

    private static final Path MAIN = Path.of("src/main/java");

    /**
     * 码表与登记表：里面的字面量是「登记」，不是「产出」。
     *
     * <p>{@code Refusals} / {@code CapabilityGapCodes} 声明码，{@code CodeLabels} 声明文案，
     * {@code AttributionTable} 声明归因，{@code LedgerCodes} / {@code EventCodes} 是记账事件码的码表
     * （另一张表，按定义不进拒绝码表的产出面），{@code HostCodes} 是宿主诊断码表。
     * 七个文件都只「说这个码存在」，没有一个「把码递进拒绝记录」。
     */
    private static final Set<String> TABLES = Set.of(
            "dev/unimute/failure/Refusals.java",
            "dev/unimute/failure/CapabilityGapCodes.java",
            "dev/unimute/failure/CodeLabels.java",
            "dev/unimute/failure/AttributionTable.java",
            "dev/unimute/failure/LedgerCodes.java",
            "dev/unimute/failure/EventCodes.java",
            "dev/unimute/failure/HostCodes.java");

    /** 人话里不该出现的词：与 {@link CodeLabels} 的判据同一份口径，这里只用来交叉核对。 */
    private static final List<String> BANNED_PLAYER_WORDS =
            List.of("class_", "exception", "null", "未知错误", "未知");

    /** 码形态：大写字母 + 下划线。 */
    private static final Pattern CODE_SHAPE = Pattern.compile("[A-Z][A-Z0-9]*_[A-Z0-9_]+");

    /** 条款号形态。 */
    private static final Pattern CLAUSE_SHAPE = Pattern.compile("CLS-\\d{3}|-");

    /** 一条待补：码、归属层（谁来消）、消解条件（怎么消）、真实路径（凭据）。 */
    private record Pending(String code, String owner, String resolution, String path) {}

    /**
     * 有产出点、还没写文案的码：**只许变小**。
     *
     * <p>每一条现在都记「我方债、未结」，不进任何「已清」计数，也不与 {@code OK: 0 findings} 并列成通过。
     * 归属层只写「谁产出它」，不写「它该归谁」——后者由产出点的 {@code Attribution} 算，不由这张表折。
     *
     * <p>两栏分开，因为消解方式不同：
     *
     * <ul>
     *   <li>Refusals 一侧三条：产出点已经在产品里（转换器与宿主各一处），补文案是纯文案工作；</li>
     *   <li>CapabilityGapCodes 一侧十一条：这些码只进缺口台账的 {@code notes}（启动摘要「放弃了什么」那节），
     *       文案要等 L2 那张 14 行表落地后与产出点同批写，先写会与 L2 的表撞车。</li>
     * </ul>
     */
    private static final Map<String, Pending> PENDING_LABELS = pendingLabels();

    private static Map<String, Pending> pendingLabels() {
        Map<String, Pending> pending = new LinkedHashMap<>();
        // ── Refusals 一侧：有产出点、缺文案 ────────────────────────────────────
        pending.put(
                Refusals.TARGET_VERSION_MISMATCH,
                new Pending(
                        Refusals.TARGET_VERSION_MISMATCH,
                        "L2（convert/**）",
                        "三个转换器都改走 CodeLabels.require(code, attribution) 的统一出口后随同批补文案；"
                                + "在此之前这条只登记、不写文案（写成模组缺陷会让「谁是责任人」由码表折第二次）",
                        "src/main/java/dev/unimute/convert/FabricConverter.java"));
        pending.put(
                Refusals.EVENT_DISPATCH_FAILED,
                new Pending(
                        Refusals.EVENT_DISPATCH_FAILED,
                        "L5（host/**）",
                        "事件派发的拒绝点接进码串入口（RefusalLine.format / Buckets.place）后补文案；"
                                + "现在这条只在宿主内部记一条拒绝记录，玩家侧文案随那处接线同批写",
                        "src/main/java/dev/unimute/host/HostEvents.java"));
        pending.put(
                Refusals.REGISTRY_NAMESPACE_RESERVED,
                new Pending(
                        Refusals.REGISTRY_NAMESPACE_RESERVED,
                        "L5（host/**）",
                        "注册面把这条接到码串入口后补文案；保留命名空间是模组侧的事，"
                                + "但文案要等 L5 的注册面接线落地才有执行面",
                        "src/main/java/dev/unimute/host/HostRegistry.java"));
        // ── CapabilityGapCodes 一侧：只进缺口台账 notes，等 L2 的 14 行表 ──────
        pending.put(
                CapabilityGapCodes.Code.BLOCK_EVENT_GROW_ALLOW_UNSUPPORTED.code(),
                new Pending(
                        CapabilityGapCodes.Code.BLOCK_EVENT_GROW_ALLOW_UNSUPPORTED.code(),
                        "L2（convert/** · 作物生长 ALLOW 的映射面）",
                        "等 L2 的 14 行表落地后与产出点同批写文案；这条现在挂在缺口台账 notes 上",
                        "src/main/java/dev/unimute/host/builtin/CropGrowDispatch.java"));
        pending.put(
                CapabilityGapCodes.Code.CAPABILITY_DATA_NOT_PERSISTED.code(),
                new Pending(
                        CapabilityGapCodes.Code.CAPABILITY_DATA_NOT_PERSISTED.code(),
                        "L5（host/** · 能力数据持久化）",
                        "能力数据真的开始持久化时这条不再产出，届时从本清单删掉；文案随那条落地同批写",
                        "src/main/java/dev/unimute/host/HostLauncher.java"));
        pending.put(
                CapabilityGapCodes.Code.CLIENT_GUI_CUSTOMIZE_UNDISPATCHED.code(),
                new Pending(
                        CapabilityGapCodes.Code.CLIENT_GUI_CUSTOMIZE_UNDISPATCHED.code(),
                        "L5（adapt/** · 客户端 GUI 转发）",
                        "客户端 GUI 定制真的转发进宿主时这条不再产出；文案随转发接线同批写",
                        "src/main/java/dev/unimute/host/UndispatchedClientEvents.java"));
        pending.put(
                CapabilityGapCodes.Code.ENTRYPOINT_METHOD_REFERENCE_UNRESOLVED.code(),
                new Pending(
                        CapabilityGapCodes.Code.ENTRYPOINT_METHOD_REFERENCE_UNRESOLVED.code(),
                        "L2（convert/** · 入口点方法引用）",
                        "入口点方法引用的解析落地后补文案；它与 ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED 分属"
                                + "「我们不支持这种形态」与「我们解析不出这个落点」两栏，文案不能合成一句",
                        "src/main/java/dev/unimute/convert/GapLedger.java"));
        pending.put(
                CapabilityGapCodes.Code.EVENT_DISPATCH_INCOMPLETE.code(),
                new Pending(
                        CapabilityGapCodes.Code.EVENT_DISPATCH_INCOMPLETE.code(),
                        "L5（host/** · 事件派发）",
                        "等 host/** 的产出点贴出「派发中途停下」与「派发本身抛了」可区分的真实产出行，"
                                + "再按那一栏写文案（现在它按缺口记账、不按通过算）",
                        "src/main/java/dev/unimute/host/HostEvents.java"));
        pending.put(
                CapabilityGapCodes.Code.EVENT_TYPE_UNSUPPORTED.code(),
                new Pending(
                        CapabilityGapCodes.Code.EVENT_TYPE_UNSUPPORTED.code(),
                        "L5（host/** · 事件类型表）",
                        "事件类型表补齐后这条不再产出；文案随补表同批写",
                        "src/main/java/dev/unimute/host/HostEvents.java"));
        pending.put(
                CapabilityGapCodes.Code.INTERFACE_INJECTION_REFERENCE_UNREACHED.code(),
                new Pending(
                        CapabilityGapCodes.Code.INTERFACE_INJECTION_REFERENCE_UNREACHED.code(),
                        "L4（inject/** · 接口注入）",
                        "接口注入的引用解析落地后补文案；那条路现在只在宿主自检里记一行",
                        "src/main/java/dev/unimute/host/LoaderMain.java"));
        pending.put(
                CapabilityGapCodes.Code.INTERFACE_INJECTION_SUPER_UNSUPPORTED.code(),
                new Pending(
                        CapabilityGapCodes.Code.INTERFACE_INJECTION_SUPER_UNSUPPORTED.code(),
                        "L4（inject/** · 接口注入）",
                        "接口注入支持带 super 的目标后补文案；这条讲「这种形态我们没实现」，是我们的债",
                        "src/main/java/dev/unimute/host/InterfaceInjection.java"));
        pending.put(
                CapabilityGapCodes.Code.NESTED_LIBRARY_UNISOLATED.code(),
                new Pending(
                        CapabilityGapCodes.Code.NESTED_LIBRARY_UNISOLATED.code(),
                        "L2（convert/** · 嵌套库隔离）",
                        "嵌套载荷能真的隔离加载后这条不再产出；文案随隔离落地同批写",
                        "src/main/java/dev/unimute/host/LoaderPipeline.java"));
        pending.put(
                CapabilityGapCodes.Code.REGISTRY_VALUE_ABSENT.code(),
                new Pending(
                        CapabilityGapCodes.Code.REGISTRY_VALUE_ABSENT.code(),
                        "L5（host/** · 注册面）",
                        "注册面把「槽位根本没有」与「槽位形态不认」分栏接线后补文案：两条玩家要做的事不同",
                        "src/main/java/dev/unimute/host/HostRegistry.java"));
        pending.put(
                CapabilityGapCodes.Code.RESOURCE_PACK_FORMAT_INCOMPATIBLE.code(),
                new Pending(
                        CapabilityGapCodes.Code.RESOURCE_PACK_FORMAT_INCOMPATIBLE.code(),
                        "L2（convert/** · 资源包格式）",
                        "资源包格式表接进制品读取后补文案；这条现在只在报表侧记一行，不阻断加载",
                        "src/main/java/dev/unimute/report/ResourceOverlay.java"));
        return Map.copyOf(pending);
    }

    /**
     * 方向一：**有产出点的码必须有文案**；还没写的，必须逐条登记在待补清单里。
     *
     * <p>断言的是集合相等而不是条数：条数相等会放过「补了一条、漏了一条」这种一进一出的漂移。
     */
    @Test
    void everyProducibleCodeHasALabel() throws IOException {
        Set<String> producible = producibleCodes();
        List<String> missing = new ArrayList<>();
        for (String code : producible) {
            if (CodeLabels.of(code).isPresent() || PENDING_LABELS.containsKey(code)) {
                continue;
            }
            missing.add(code);
        }
        assertTrue(
                missing.isEmpty(),
                () -> "这些码在 src/main 里有产出点，却没有文案、也不在待补清单里——"
                        + "玩家会读到一个他看不懂的码名: " + missing + "；已扫到的产出码: " + producible);
        assertEquals(
                Set.copyOf(PENDING_LABELS.keySet()),
                difference(producible, CodeLabels.all()),
                "「有产出点但没文案」的集合必须与待补清单逐条相等；"
                        + "清单多了说明有条码已经补上文案（清单只许变小），少了说明新码漏登记");
    }

    /** 待补清单只许变小：补上文案的码还挂在清单里，就是拿清单当豁免。 */
    @Test
    void pendingLabelLedgerDoesNotGoStale() {
        List<String> stale = new ArrayList<>();
        for (String code : PENDING_LABELS.keySet()) {
            if (CodeLabels.of(code).isPresent()) {
                stale.add(code);
            }
        }
        assertEquals(List.of(), stale, "这些码已经有文案，却还挂在待补清单上——清单只许变小，留着它就是给自己留豁免");
    }

    /** 待补清单里的每一条都要说得出「谁产出它、怎么消、哪一行是凭据」——判不出就派活，不许留一条空话。 */
    @Test
    void pendingLabelEntriesNameOwnerResolutionAndRealPath() throws IOException {
        List<String> incomplete = new ArrayList<>();
        for (Pending pending : PENDING_LABELS.values()) {
            if (pending.owner().isBlank() || pending.resolution().isBlank() || pending.path().isBlank()) {
                incomplete.add(pending.code() + " 缺归属层/消解条件/真实路径");
                continue;
            }
            Path file = Path.of(pending.path());
            if (!Files.isRegularFile(file)) {
                incomplete.add(pending.code() + " 的路径不存在: " + pending.path());
                continue;
            }
            String text = stripComments(Files.readString(file, StandardCharsets.UTF_8));
            if (!mentions(text, pending.code())) {
                incomplete.add(pending.code() + " 的路径里根本没有这个码: " + pending.path()
                        + "（凭据必须是产出点本身，不是随便一个文件）");
            }
        }
        assertEquals(List.of(), incomplete, "待补清单的每一条都要能独立复核");
    }

    /** 方向二：**有文案的码必须能从码串入口算出一次落地**（人话在、指路按归属定形、分区算得出）。 */
    @Test
    void everyLabeledCodeCanBePlacedFromTheCodeStringEntry() {
        List<String> broken = new ArrayList<>();
        for (String code : CodeLabels.all()) {
            CodeLabels.Label label = CodeLabels.require(code);
            if (label.player().isBlank() || label.fix().isBlank() || label.clause().isBlank()) {
                broken.add(code + " 的文案有空段");
                continue;
            }
            if (label.player().length() > CodeLabels.PLAYER_LIMIT) {
                broken.add(code + " 的人话超过 " + CodeLabels.PLAYER_LIMIT + " 字（" + label.player().length() + "）");
                continue;
            }
            if (CODE_SHAPE.matcher(label.player()).find()) {
                broken.add(code + " 的人话里出现了码名: " + label.player());
                continue;
            }
            String lower = label.player().toLowerCase(java.util.Locale.ROOT);
            for (String banned : BANNED_PLAYER_WORDS) {
                if (lower.contains(banned)) {
                    broken.add(code + " 的人话里出现了「" + banned + "」");
                }
            }
            if (!CLAUSE_SHAPE.matcher(label.clause()).matches()) {
                broken.add(code + " 的条款号不成形: " + label.clause());
            }
            Buckets.Placement placement = Buckets.place(code);
            if (!placement.registered()) {
                broken.add(code + " 有文案，码串入口却报「没有登记」");
                continue;
            }
            if (!placement.sentence().equals(label.player()) || !placement.clause().equals(label.clause())) {
                broken.add(code + " 的码串入口没有取到本表的人话与条款");
            }
            Buckets.Zone expected = label.owner().map(Buckets::zoneOf).orElse(Buckets.Zone.UNCLASSIFIED);
            if (placement.zone() != expected) {
                broken.add(code + " 的分区是 " + placement.zone() + "，表里那一栏该是 " + expected);
            }
        }
        assertEquals(List.of(), broken, "每条文案都必须能被产出点直接拿去落地");
    }

    /** 文案表里不许出现码表里没有的码：那样一条文案永远没有产出点，是纸面覆盖。 */
    @Test
    void noLabelWithoutADeclaredCode() {
        Set<String> declared = new LinkedHashSet<>(Refusals.declaredCodes());
        for (CapabilityGapCodes.Code code : CapabilityGapCodes.Code.values()) {
            declared.add(code.code());
        }
        Set<String> phantom = difference(CodeLabels.all(), declared);
        assertEquals(Set.of(), phantom, "这些码在文案表里、却不在任何码表里：没有声明处的文案不算登记");
        assertFalse(CodeLabels.all().isEmpty(), "文案表为空说明登记整体没落地，这条用例会替它假绿");
    }

    /** 有产出点、没文案的码的集合 = 产出码 − 有文案的码。 */
    private static Set<String> difference(Set<String> from, Set<String> remove) {
        Set<String> rest = new LinkedHashSet<>(from);
        rest.removeAll(remove);
        return rest;
    }

    /** 扫 {@code src/main/java}：码表文件之外，出现过 {@code Refusals.<码>} / {@code CapabilityGapCodes.Code.<码>} / {@code "<码>"}。 */
    private static Set<String> producibleCodes() throws IOException {
        List<String> codes = new ArrayList<>(Refusals.declaredCodes());
        for (CapabilityGapCodes.Code code : CapabilityGapCodes.Code.values()) {
            codes.add(code.code());
        }
        Set<String> found = new LinkedHashSet<>();
        try (Stream<Path> walk = Files.walk(MAIN)) {
            for (Path file : walk.filter(path -> path.toString().endsWith(".java")).toList()) {
                String relative = MAIN.relativize(file).toString().replace('\\', '/');
                if (TABLES.contains(relative)) {
                    continue;
                }
                String text = stripComments(Files.readString(file, StandardCharsets.UTF_8));
                for (String code : codes) {
                    if (mentions(text, code)) {
                        found.add(code);
                    }
                }
            }
        }
        return found;
    }

    private static boolean mentions(String text, String code) {
        return text.contains("\"" + code + "\"")
                || text.contains("Refusals." + code)
                || text.contains("CapabilityGapCodes.Code." + code);
    }

    /**
     * 剥掉注释，保留字符串与字符字面量。
     *
     * <p>为什么要自己走一遍而不是用正则：{@code "http://…"} 里的 {@code //} 不是注释起点，
     * 用 {@code //[^\n]*} 一把梭会把那一行后面的代码一起吃掉，于是「注释里提到」的码反过来被判成有产出点。
     */
    static String stripComments(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int index = 0;
        int length = source.length();
        while (index < length) {
            char current = source.charAt(index);
            if (current == '"' || current == '\'') {
                char quote = current;
                out.append(current);
                index++;
                while (index < length) {
                    char inner = source.charAt(index);
                    out.append(inner);
                    if (inner == '\\' && index + 1 < length) {
                        out.append(source.charAt(index + 1));
                        index += 2;
                        continue;
                    }
                    index++;
                    if (inner == quote) {
                        break;
                    }
                }
                continue;
            }
            if (current == '/' && index + 1 < length && source.charAt(index + 1) == '/') {
                while (index < length && source.charAt(index) != '\n') {
                    index++;
                }
                continue;
            }
            if (current == '/' && index + 1 < length && source.charAt(index + 1) == '*') {
                index += 2;
                while (index + 1 < length && !(source.charAt(index) == '*' && source.charAt(index + 1) == '/')) {
                    index++;
                }
                index = Math.min(index + 2, length);
                continue;
            }
            out.append(current);
            index++;
        }
        return out.toString();
    }

    /** 供同一批用例复用：扫描器自己的两条正例，证明它在该算的形态上真的算、在该排除的形态上真的排除。 */
    @Test
    void theScannerReadsCodePointsAndIgnoresComments() throws IOException {
        Set<String> producible = producibleCodes();
        assertTrue(producible.contains(Refusals.REGISTRY_DUPLICATE), "注册项重名在生产代码里真有产出点");
        assertTrue(producible.contains(Refusals.TARGET_VERSION_MISMATCH), "目标版本判定在三个转换器里产出");
        assertTrue(
                !producible.contains("AT_SLICE_ID_UNKNOWN"),
                "只在码表与文案表里出现的码不许被算成有产出点");
        assertEquals(
                "a  b",
                stripComments("a /* \"not a string\" */ b").trim(),
                "块注释要剥掉（注释两侧的空格原样留着：扫描器只认 token，合并空白会把两个标识符粘成一个）");
        assertEquals(
                "x \"//y\"",
                stripComments("x \"//y\" // tail").trim(),
                "字符串里的 // 不是注释起点");
    }

    /** 反方向的正例：一个只在注释里出现的码不许被算成有产出点。 */
    @Test
    void codesMentionedOnlyInCommentsAreNotProducible() {
        String source = "/** {@code Refusals.EVENT_PAYLOAD_UNAVAILABLE} 拒绝 */\nclass X {}\n";
        assertFalse(
                mentions(stripComments(source), "EVENT_PAYLOAD_UNAVAILABLE"),
                "注释里提到一万遍也没人会抛它");
        assertTrue(mentions("Refusals.EVENT_PAYLOAD_UNAVAILABLE", "EVENT_PAYLOAD_UNAVAILABLE"));
        assertEquals(Optional.empty(), CodeLabels.of("SOMETHING_ELSE"), "未登记的码不许猜文案");
    }
}
