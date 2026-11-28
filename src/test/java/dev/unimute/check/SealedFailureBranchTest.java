package dev.unimute.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * SC007 的可执行证据：sealed 结果类型的失败分支不得被丢弃（命中样本精确命中、合规样本零命中、范围边界零命中、
 * 既有样本不新增发现）。
 *
 * <p>期望值来自样本里的 {@code // expect: SC007} 标记，而不是硬编码行号：少报、多报、指错行都会让集合比较失败。
 */
class SealedFailureBranchTest {

    private static final Path GAP = Path.of("src/test/resources/staticcheck/gap");
    private static final Path VIOLATIONS = Path.of("src/test/resources/staticcheck/violations/Violations.java");
    private static final Pattern MARKER = Pattern.compile("// expect: (SC00[0-9])");

    @Test
    void sealedViolationsHitExactlyTheMarkedLines() throws IOException {
        Path fixture = GAP.resolve("SealedViolations.java");
        List<Finding> findings = StaticCheckRunner.check(List.of(fixture));

        Set<String> actual = new LinkedHashSet<>();
        for (Finding finding : findings) {
            actual.add(finding.rule().name() + "@" + finding.line());
        }

        assertEquals(expectedMarkers(fixture), actual, () -> "发现与样本标记不一致: " + findings);
        assertEquals(8, findings.size(), () -> "SealedViolations 的发现数不符: " + findings);
        assertEquals(8, count(findings, RuleId.SC007), "四种违规形态共 8 条");
    }

    @Test
    void sealedFindingsPointAtSwitchOrCaseLine() throws IOException {
        Path fixture = GAP.resolve("SealedViolations.java");
        for (Finding finding : StaticCheckRunner.check(List.of(fixture))) {
            String line = sourceLine(fixture, finding.line());
            assertTrue(
                    line.contains("switch (") || line.contains("case ") || line.contains("default"),
                    "发现必须指向 switch 行或对应的 case/default 行，实际指向: " + line);
            assertTrue(
                    finding.message().contains("sealed 结果类型"),
                    "发现消息必须点明被丢弃的 sealed 结果类型: " + finding.message());
        }
    }

    @Test
    void sealedFindingsAreOrderedByLine() throws IOException {
        List<Finding> findings = StaticCheckRunner.check(List.of(GAP.resolve("SealedViolations.java")));
        List<Finding> sorted = findings.stream()
                .sorted((left, right) -> left.line() != right.line()
                        ? Long.compare(left.line(), right.line())
                        : Long.compare(left.column(), right.column()))
                .toList();
        assertEquals(sorted, findings, "发现必须按行号稳定排序，否则 CI 日志与机器比对无法复用");
    }

    @Test
    void compliantSealedSwitchesProduceNoFindings() throws IOException {
        List<Finding> findings = StaticCheckRunner.check(List.of(GAP.resolve("SealedCleanSample.java")));
        assertEquals(List.of(), findings, "default -> throw 与全量覆盖都属于合法形态，误报会让规则只能靠豁免绕过");
    }

    /**
     * 缺陷 1 的回归证据：标签是 sealed 父类型时覆盖它的全部 permitted 子类型，不能再报「缺失分支」。
     *
     * <p>样本里同时断言父类型兜底与传递展开的两种写法存在，否则这条测试会因为样本被删而空转。
     */
    @Test
    void parentTypeFallbackCountsAsCoveringEveryPermittedSubtype() throws IOException {
        Path fixture = GAP.resolve("SealedCleanSample.java");
        String source = Files.readString(fixture, StandardCharsets.UTF_8);
        assertTrue(source.contains("case Verdict other ->"), "样本必须保留父类型兜底写法");
        assertTrue(source.contains("case Tree tree ->"), "样本必须保留跨层父类型兜底写法");

        List<Finding> findings = StaticCheckRunner.check(List.of(fixture));
        assertFalse(
                findings.stream().anyMatch(finding -> finding.message().contains("缺失分支")),
                () -> "父类型兜底覆盖全部 permitted 子类型，不得再报缺失分支: " + findings);
        assertEquals(List.of(), findings, () -> "父类型兜底 + 传播属于合规写法: " + findings);
    }

    /**
     * 缺陷 2 的回归证据：失败分支被一个字面量常量顶替时必须命中，且发现指向该 case 行。
     *
     * <p>期望样本给出三条：switch 表达式里的字符串常量、语句式里的 {@code return} 字面量、以及 null 常量。
     */
    @Test
    void constantFallbackIsReportedOnTheCaseLine() throws IOException {
        Path fixture = GAP.resolve("SealedViolations.java");
        List<Finding> constant = StaticCheckRunner.check(List.of(fixture)).stream()
                .filter(finding -> finding.message().contains("兜底常量"))
                .toList();

        assertEquals(3, constant.size(), () -> "用兜底常量顶替失败分支必须命中三处: " + constant);
        for (Finding finding : constant) {
            assertEquals(RuleId.SC007, finding.rule());
            String line = sourceLine(fixture, finding.line());
            assertTrue(
                    line.contains("case Bad bad") || line.contains("\"fallback\"") || line.contains("null"),
                    "常量兜底的发现必须指向产出常量的 case 行，实际指向: " + line);
        }
        Set<Long> lines = new LinkedHashSet<>(constant.stream().map(Finding::line).toList());
        assertEquals(3, lines.size(), "三条常量兜底发现必须落在不同的 case 行上: " + constant);
    }

    @Test
    void outOfScopeSelectorsAreNotJudged() throws IOException {
        List<Finding> findings = StaticCheckRunner.check(List.of(GAP.resolve("SealedOutOfScope.java")));
        assertEquals(List.of(), findings, "非标识符选择子、非 sealed 声明类型都属于已声明的判定边界");
    }

    /**
     * 缺陷 1 的回归证据：嵌套 sealed 的逐叶子 case 由 javac 判穷尽，规则也必须判穷尽。
     *
     * <p>样本里必须同时保留「选择子是中间 sealed 类型」与「选择子是根类型」两种逐叶子写法，
     * 以及「整组处理中间节点」的等价写法，否则这条测试会因为样本被删而空转。
     */
    @Test
    void nestedSealedLeafCoverageIsExhaustive() throws IOException {
        Path fixture = GAP.resolve("SealedNestedLeaves.java");
        String source = Files.readString(fixture, StandardCharsets.UTF_8);
        assertTrue(
                source.contains("sealed interface Bundle extends Node permits Pair, Single"),
                "样本必须保留嵌套 sealed 层级（Node → Bundle → Pair/Single）");
        assertTrue(source.contains("case Pair pair -> pair.left();"), "样本必须保留逐叶子 case（Pair）");
        assertTrue(source.contains("case Single single -> single.only();"), "样本必须保留逐叶子 case（Single）");
        assertTrue(source.contains("case Bundle group:"), "样本必须保留整组处理中间节点的等价写法");

        List<Finding> findings = StaticCheckRunner.check(List.of(fixture));
        assertFalse(
                findings.stream().anyMatch(finding -> finding.message().contains("缺失分支")),
                () -> "逐叶子覆盖是穷尽的，中间节点不得再被报成缺失分支: " + findings);
        assertEquals(List.of(), findings, () -> "嵌套 sealed 的逐叶子处理属于合规写法: " + findings);
    }

    /** 缺陷 1 的另一半：覆盖不全时，缺失集合按叶子列出，而不是中间节点。 */
    @Test
    void missingCoverageIsReportedAsLeavesNotIntermediateNodes() throws IOException {
        Path fixture = GAP.resolve("SealedNestedLeafGaps.java");
        List<Finding> findings = StaticCheckRunner.check(List.of(fixture));

        assertEquals(markedLines(fixture), markersOf(findings), () -> "发现与样本标记不一致: " + findings);
        assertEquals(2, findings.size(), () -> "只覆盖部分叶子必须逐条命中: " + findings);
        for (Finding finding : findings) {
            assertTrue(finding.message().contains("缺失分支"), "发现必须指明缺失了哪些叶子: " + finding.message());
        }
        Finding partial = findings.get(0);
        assertTrue(
                partial.message().contains("Left") && partial.message().contains("Right"),
                "缺失集合必须是 Left / Right 两个叶子: " + partial.message());
        assertFalse(
                partial.message().contains("Branch"),
                "中间节点 Branch 不是覆盖计量的单位，不得出现在缺失分支里: " + partial.message());
    }

    /** 缺陷 2 的回归证据：整表都产常量的 switch 是该类型的正常取值，0 命中。 */
    @Test
    void wholeTableConstantsAreNotPlaceholderFallbacks() throws IOException {
        Path fixture = GAP.resolve("SealedConstantTable.java");
        String source = Files.readString(fixture, StandardCharsets.UTF_8);
        assertTrue(source.contains("case Fine ok -> 1;"), "样本必须保留整表字面量写法");
        assertTrue(source.contains("case Broken failed -> 2;"), "样本必须保留整表字面量写法");
        assertTrue(source.contains("return OK_TEXT;"), "样本必须保留整表常量字段写法");

        List<Finding> findings = StaticCheckRunner.check(List.of(fixture));
        assertEquals(List.of(), findings, () -> "没有分支使用绑定变量时，常量是正常取值而不是兜底顶替: " + findings);
    }

    /**
     * 缺陷 2 / 3 的回归证据：混合形态下，常量字段与无参方法调用同样是「兜底常量顶替」，
     * 并且发现指向各自的 case 行；带参数调用、三元、读绑定变量的字段都不判定。
     */
    @Test
    void mixedFallbackOfFieldAccessAndBareCallIsReported() throws IOException {
        Path fixture = GAP.resolve("SealedMixedFallback.java");
        List<Finding> findings = StaticCheckRunner.check(List.of(fixture));

        assertEquals(markedLines(fixture), markersOf(findings), () -> "发现与样本标记不一致: " + findings);
        assertEquals(4, findings.size(), () -> "两处混合 switch 各两个常量分支: " + findings);
        assertEquals(4, count(findings, RuleId.SC007), "全部命中都必须是 SC007");
        String source = Files.readString(fixture, StandardCharsets.UTF_8);
        assertTrue(source.contains("-> Codes.FALLBACK;") && source.contains("return Codes.FALLBACK;"),
                "样本必须保留常量字段（成员选择）形态");
        assertTrue(source.contains("-> fallbackText();") && source.contains("return fallbackText();"),
                "样本必须保留无参方法调用形态");
        for (Finding finding : findings) {
            assertTrue(
                    sourceLine(fixture, finding.line()).contains("case "),
                    "发现必须指向产出常量的 case 行，实际指向: " + sourceLine(fixture, finding.line()));
        }
    }

    /**
     * 样本之间不得互相削弱：整目录一次扫描的发现必须与逐文件扫描的并集完全一致。
     *
     * <p>sealed 索引按简单名解析，两个样本若在同一个包里声明同名类型，一起扫描时会因为「歧义」退回不判定，
     * 逐文件扫描却仍然命中——那正是隐藏漏判的形态。这条测试把该形态变成可执行的红灯。
     */
    @Test
    void scanningTheWholeGapDirectoryYieldsTheSameFindingsAsEachFileAlone() throws IOException {
        List<Path> files = StaticCheckRunner.collectJavaFiles(List.of(GAP));
        Set<String> together = new LinkedHashSet<>();
        for (Finding finding : StaticCheckRunner.check(files)) {
            together.add(finding.file() + "@" + finding.line() + "#" + finding.rule().name());
        }

        Set<String> oneAtATime = new LinkedHashSet<>();
        for (Path file : files) {
            for (Finding finding : StaticCheckRunner.check(List.of(file))) {
                oneAtATime.add(finding.file() + "@" + finding.line() + "#" + finding.rule().name());
            }
        }

        assertEquals(oneAtATime, together, "整目录扫描与逐文件扫描必须给出同一组发现（同名类型不得让判定静默退化）");
        assertFalse(together.isEmpty(), "gap 目录里必须有命中样本，否则这条测试等于没检查");
    }

    @Test
    void existingViolationFixtureGainsNoNewFindings() throws IOException {
        List<Finding> findings = StaticCheckRunner.check(List.of(VIOLATIONS));
        assertEquals(6, findings.size(), () -> "既有违规样本的发现数不得增加: " + findings);
        assertFalse(
                findings.stream().anyMatch(finding -> finding.rule() == RuleId.SC007),
                () -> "SC007 不得命中既有违规样本: " + findings);
    }

    @Test
    void ruleIsBoundToTheSealedConsumptionClause() {
        assertEquals("CLS-015", RuleId.SC007.clause(), "sealed 失败分支未消费属于 CLS-015");
        assertTrue(RuleId.SC007.description().contains("sealed"), "规则描述必须点明 sealed 形态");
    }

    private static int count(List<Finding> findings, RuleId rule) {
        return (int) findings.stream().filter(finding -> finding.rule() == rule).count();
    }

    private static Set<String> markersOf(List<Finding> findings) {
        Set<String> actual = new LinkedHashSet<>();
        for (Finding finding : findings) {
            actual.add(finding.rule().name() + "@" + finding.line());
        }
        return actual;
    }

    private static Set<String> expectedMarkers(Path fixture) throws IOException {
        Set<String> expected = markedLines(fixture);
        assertEquals(8, expected.size(), "样本里必须有四种形态的命中标记，否则这个测试等于没检查");
        return expected;
    }

    private static Set<String> markedLines(Path fixture) throws IOException {
        Set<String> expected = new LinkedHashSet<>();
        List<String> lines = readLines(fixture);
        for (int index = 0; index < lines.size(); index++) {
            Matcher matcher = MARKER.matcher(lines.get(index));
            if (matcher.find()) {
                expected.add(matcher.group(1) + "@" + (index + 1));
            }
        }
        assertFalse(expected.isEmpty(), "样本里必须有命中标记，否则这个测试等于没检查");
        return expected;
    }

    private static List<String> readLines(Path file) throws IOException {
        try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
            return lines.toList();
        }
    }

    private static String sourceLine(Path file, long line) throws IOException {
        List<String> all = readLines(file);
        return line < 1 || line > all.size() ? "" : all.get((int) line - 1);
    }
}
