package dev.unimute.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import dev.unimute.contract.ClauseRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

/** 静态检查规则的可执行证据：违规样本精确命中、合规样本零命中、加载器自身零命中（CLS-002/003/014）。 */
class StaticCheckRulesTest {

    private static final Path FIXTURES = Path.of("src/test/resources/staticcheck");
    private static final Path MAIN_SOURCES = Path.of("src/main/java");

    @Test
    void ruleFixturesProduceExpectedFindings() throws IOException {
        Path fixture = FIXTURES.resolve("violations/Violations.java");
        List<Finding> findings = StaticCheckRunner.check(List.of(fixture));

        Map<RuleId, Integer> counts = new EnumMap<>(RuleId.class);
        for (Finding finding : findings) {
            counts.merge(finding.rule(), 1, Integer::sum);
        }

        assertEquals(6, findings.size(), () -> "发现数不符: " + findings);
        assertEquals(1, counts.get(RuleId.SC001), "空 catch 必须命中一次");
        assertEquals(2, counts.get(RuleId.SC002), "仅记录日志与仅兜底返回各命中一次");
        assertEquals(2, counts.get(RuleId.SC003), "两种 null 守卫静默退出各命中一次");
        assertEquals(1, counts.get(RuleId.SC004), "catch 内默认值兜底必须命中一次");

        for (Finding finding : findings) {
            String line = sourceLine(fixture, finding.line());
            if (finding.rule() == RuleId.SC003) {
                assertTrue(line.contains("input == null"), "SC003 必须指向 null 守卫所在行，实际指向: " + line);
            } else {
                assertTrue(line.contains("catch"), "catch 规则必须指向 catch 所在行，实际指向: " + line);
            }
        }
    }

    @Test
    void cleanFixtureProducesNoFindings() throws IOException {
        List<Finding> findings = StaticCheckRunner.check(List.of(FIXTURES.resolve("clean/CleanSample.java")));
        assertEquals(List.of(), findings, "合规写法不得被误报，否则规则会被绕过或被滥用豁免");
    }

    @Test
    void abstainAnnotationSilencesRules() throws IOException {
        List<Finding> findings = StaticCheckRunner.check(List.of(FIXTURES.resolve("abstain/AbstainedSample.java")));
        assertEquals(List.of(), findings, "带 @ExplicitAbstain 的分支必须放行，但标注本身要可审计");
    }

    /**
     * 缺陷 4 的可执行证据：拒绝汇按名字放行是已声明的能力边界，但「一个空方法即可放行」的形态被收掉——
     * 同一个编译单元里声明为空体的拒绝汇名方法不再算提出路，而 {@code Refusals} 的汇聚调用与有实体的
     * 拒绝汇名方法仍然放行。样本标记是期望值来源，指向错误行同样失败。
     */
    @Test
    void emptyRefusalSinkDeclarationsDoNotCountAsReporting() throws IOException {
        Path fixture = FIXTURES.resolve("gap/RefusalSinkSample.java");
        List<Finding> findings = StaticCheckRunner.check(List.of(fixture));

        assertEquals(expectedMarkers(fixture), findings.stream()
                .map(finding -> finding.rule().name() + "@" + finding.line())
                .collect(Collectors.toCollection(LinkedHashSet::new)));
        assertEquals(1, findings.size(), () -> "只有空方法那次 catch 属于静默处理: " + findings);
        assertEquals(RuleId.SC002, findings.get(0).rule());
        assertTrue(
                sourceLine(fixture, findings.get(0).line()).contains("catch (RuntimeException e)"),
                "发现必须指向调用空方法的 catch 行");
    }

    private static Set<String> expectedMarkers(Path fixture) throws IOException {
        Set<String> expected = new LinkedHashSet<>();
        List<String> lines;
        try (Stream<String> stream = Files.lines(fixture, StandardCharsets.UTF_8)) {
            lines = stream.toList();
        }
        Pattern marker = Pattern.compile("// expect: (SC00[0-9])");
        for (int index = 0; index < lines.size(); index++) {
            Matcher matcher = marker.matcher(lines.get(index));
            if (matcher.find()) {
                expected.add(matcher.group(1) + "@" + (index + 1));
            }
        }
        assertTrue(!expected.isEmpty(), "样本里必须有命中标记，否则这个测试等于没检查");
        return expected;
    }

    @Test
    void mainSourcesProduceZeroFindings() throws IOException {
        List<Finding> findings = StaticCheckRunner.checkAll(List.of(MAIN_SOURCES));
        assertEquals(List.of(), findings, "加载器自身源码必须对静态检查零发现，且不依赖任何排除名单（CLS-014）");
    }

    @Test
    void unparsableSourceFailsInsteadOfBeingSkipped(@org.junit.jupiter.api.io.TempDir Path directory) throws IOException {
        Path broken = directory.resolve("Broken.java");
        Files.writeString(broken, "package fixtures;\npublic class Broken {\n    void x( {\n}\n");

        IllegalStateException failure =
                assertThrows(IllegalStateException.class, () -> StaticCheckRunner.check(List.of(broken)));
        assertTrue(failure.getMessage().contains("无法解析"));
    }

    @Test
    void emptyInputIsNotAPass() {
        assertThrows(IllegalArgumentException.class, () -> StaticCheckRunner.check(List.of()));
        assertThrows(IllegalArgumentException.class, () -> StaticCheckRunner.checkAll(List.of()));
    }

    @Test
    void abstainAnnotationMustCiteExistingClause() throws IOException {
        List<String> citedClauses = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        ClauseRegistry registry = ClauseRegistry.getInstance();

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "需要 JDK");
        try (StandardJavaFileManager fileManager =
                compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            List<Path> files = StaticCheckRunner.collectJavaFiles(List.of(MAIN_SOURCES));
            JavacTask task = (JavacTask) compiler.getTask(
                    null, fileManager, null, List.of("-proc:none"), null, fileManager.getJavaFileObjectsFromPaths(files));
            for (CompilationUnitTree unit : task.parse()) {
                new TreeScanner<Void, Void>() {
                    @Override
                    public Void visitAnnotation(AnnotationTree node, Void unused) {
                        if (!node.getAnnotationType().toString().endsWith("ExplicitAbstain")) {
                            return super.visitAnnotation(node, unused);
                        }
                        Map<String, String> arguments = new java.util.HashMap<>();
                        for (ExpressionTree argument : node.getArguments()) {
                            if (argument instanceof AssignmentTree assignment && assignment.getExpression() instanceof LiteralTree literal
                                    && literal.getValue() instanceof String value) {
                                arguments.put(assignment.getVariable().toString(), value);
                            }
                        }
                        String clause = arguments.get("clause");
                        String reason = arguments.get("reason");
                        if (clause == null || clause.isBlank()) {
                            problems.add("弃权标注缺少 clause");
                        } else if (registry.find(clause).isEmpty()) {
                            problems.add("弃权标注引用了不存在的条款: " + clause);
                        } else {
                            citedClauses.add(clause);
                        }
                        if (reason == null || reason.length() < 10) {
                            problems.add("弃权标注缺少具体理由（≥10 字符）");
                        }
                        return super.visitAnnotation(node, unused);
                    }
                }.scan(unit, null);
            }
        }

        assertEquals(List.of(), problems);
        assertTrue(citedClauses.size() <= 8, "豁免过多说明规则与代码形态不匹配，需要修代码而不是加弃权: " + citedClauses);
    }

    @Test
    void ruleIdsAreUniqueAndBoundToClauses() throws IOException {
        Set<String> clauses = new HashSet<>();
        for (RuleId rule : RuleId.values()) {
            assertTrue(ClauseRegistry.getInstance().find(rule.clause()).isPresent(), rule + " 绑定了不存在的条款");
            clauses.add(rule.clause());
            assertTrue(rule.description().length() >= 8);
        }
        try (Stream<Path> files = Files.list(FIXTURES)) {
            assertTrue(files.count() >= 3, "至少要有违规、合规、弃权三类样本");
        }
    }

    private static String sourceLine(Path file, long line) throws IOException {
        try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
            List<String> all = lines.toList();
            if (line < 1 || line > all.size()) {
                return "";
            }
            return all.get((int) line - 1);
        }
    }

    @Test
    void rulesAreDocumented() throws IOException {
        String doc = Files.readString(Path.of("docs/static-check-rules.md"), StandardCharsets.UTF_8);
        for (RuleId rule : RuleId.values()) {
            assertTrue(doc.contains("`" + rule.name() + "`"), "规则未在文档中说明: " + rule);
            assertTrue(doc.contains("`" + rule.clause() + "`") || doc.contains(rule.clause()), "规则未绑定条款: " + rule);
        }
    }
}
