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
        assertEquals(5, findings.size(), () -> "SealedViolations 的发现数不符: " + findings);
        assertEquals(5, count(findings, RuleId.SC007), "三种违规形态共 5 条");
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

    @Test
    void outOfScopeSelectorsAreNotJudged() throws IOException {
        List<Finding> findings = StaticCheckRunner.check(List.of(GAP.resolve("SealedOutOfScope.java")));
        assertEquals(List.of(), findings, "非标识符选择子、非 sealed 声明类型都属于已声明的判定边界");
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

    private static Set<String> expectedMarkers(Path fixture) throws IOException {
        Set<String> expected = new LinkedHashSet<>();
        List<String> lines = readLines(fixture);
        for (int index = 0; index < lines.size(); index++) {
            Matcher matcher = MARKER.matcher(lines.get(index));
            if (matcher.find()) {
                expected.add(matcher.group(1) + "@" + (index + 1));
            }
        }
        assertEquals(5, expected.size(), "样本里必须有三种形态的命中标记，否则这个测试等于没检查");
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
