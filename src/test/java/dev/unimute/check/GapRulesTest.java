package dev.unimute.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * SC005 / SC006 的可执行证据（CLS-003）：命中样本逐行精确命中、合规样本零命中、既有违规样本不新增发现。
 *
 * <p>期望值来自样本里的 {@code // expect: SC00N} 标记，而不是硬编码行号，因此样本改动不会被「测试忘了改」
 * 掩盖：少报、多报、指错行都会让集合比较失败。
 */
class GapRulesTest {

    private static final Path GAP = Path.of("src/test/resources/staticcheck/gap");
    private static final Path VIOLATIONS = Path.of("src/test/resources/staticcheck/violations/Violations.java");
    private static final Pattern MARKER = Pattern.compile("// expect: (SC00[0-9])");

    @Test
    void gapViolationsHitExactlyTheMarkedLines() throws IOException {
        List<Finding> findings = StaticCheckRunner.check(List.of(GAP.resolve("GapViolations.java")));

        Set<String> actual = new LinkedHashSet<>();
        for (Finding finding : findings) {
            actual.add(finding.rule().name() + "@" + finding.line());
        }

        assertEquals(expectedMarkers(GAP.resolve("GapViolations.java")), actual, () -> "发现与样本标记不一致: " + findings);
        assertEquals(7, findings.size(), () -> "GapViolations 的发现数不符: " + findings);
        assertEquals(3, count(findings, RuleId.SC005), "SC005 应命中 3 次（isNull、nonNull 的 else、取反的 nonNull）");
        assertEquals(4, count(findings, RuleId.SC006), "SC006 应命中 4 次（isEmpty、isPresent 的 else、取反的 isPresent、Optional.ofNullable）");
    }

    @Test
    void gapFindingsPointAtTheGuardCondition() throws IOException {
        Path fixture = GAP.resolve("GapViolations.java");
        for (Finding finding : StaticCheckRunner.check(List.of(fixture))) {
            String line = sourceLine(fixture, finding.line());
            assertTrue(line.contains("if ("), "发现必须指向守卫所在行，实际指向: " + line);
            assertTrue(
                    line.contains("Objects.isNull")
                            || line.contains("Objects.nonNull")
                            || line.contains("isEmpty()")
                            || line.contains("isPresent()"),
                    "守卫行必须包含被判定的谓词: " + line);
            assertTrue(
                    finding.message().startsWith(finding.rule() == RuleId.SC005 ? "Objects.isNull/Objects.nonNull" : "Optional.isEmpty"),
                    "发现消息必须点明规则形态: " + finding.message());
        }
    }

    @Test
    void gapFindingsAreOrderedByFileLineAndColumn() throws IOException {
        List<Finding> findings = StaticCheckRunner.check(List.of(GAP.resolve("GapViolations.java")));
        List<Finding> sorted = findings.stream()
                .sorted((left, right) -> left.line() != right.line()
                        ? Long.compare(left.line(), right.line())
                        : Long.compare(left.column(), right.column()))
                .toList();
        assertEquals(sorted, findings, "发现必须按行号稳定排序，否则 CI 日志与机器比对无法复用");
    }

    @Test
    void compliantGuardsProduceNoFindings() throws IOException {
        List<Finding> findings = StaticCheckRunner.check(List.of(GAP.resolve("GapCleanSample.java")));
        assertEquals(List.of(), findings, "抛出或走拒绝汇的守卫不得被误报，否则规则只能靠豁免绕过");
    }

    @Test
    void nonOptionalReceiversAreOutOfScope() throws IOException {
        List<Finding> findings = StaticCheckRunner.check(List.of(GAP.resolve("GapNonOptionalReceivers.java")));
        assertEquals(List.of(), findings, "String/List 的 isEmpty 守卫不属于 SC006 的语法范围，这是已声明的限制");
    }

    @Test
    void existingViolationFixtureGainsNoNewFindings() throws IOException {
        List<Finding> findings = StaticCheckRunner.check(List.of(VIOLATIONS));
        assertEquals(6, findings.size(), () -> "既有违规样本的发现数不得增加: " + findings);
        assertTrue(
                findings.stream().noneMatch(finding -> finding.rule() == RuleId.SC005 || finding.rule() == RuleId.SC006),
                () -> "新规则不得命中既有违规样本: " + findings);
    }

    @Test
    void newRulesAreBoundToTheSilentDegradationClause() {
        assertEquals("CLS-003", RuleId.SC005.clause(), "Objects 守卫静默退出属于禁止静默降级");
        assertEquals("CLS-003", RuleId.SC006.clause(), "Optional 守卫静默退出属于禁止静默降级");
    }

    private static int count(List<Finding> findings, RuleId rule) {
        return (int) findings.stream().filter(finding -> finding.rule() == rule).count();
    }

    private static Set<String> expectedMarkers(Path fixture) throws IOException {
        Set<String> expected = new LinkedHashSet<>();
        List<String> lines;
        try (Stream<String> stream = Files.lines(fixture, StandardCharsets.UTF_8)) {
            lines = stream.toList();
        }
        for (int index = 0; index < lines.size(); index++) {
            Matcher matcher = MARKER.matcher(lines.get(index));
            if (matcher.find()) {
                expected.add(matcher.group(1) + "@" + (index + 1));
            }
        }
        assertTrue(expected.size() >= 2, "样本里必须有命中标记，否则这个测试等于没检查");
        return expected;
    }

    private static String sourceLine(Path file, long line) throws IOException {
        try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
            List<String> all = lines.toList();
            return line < 1 || line > all.size() ? "" : all.get((int) line - 1);
        }
    }
}
