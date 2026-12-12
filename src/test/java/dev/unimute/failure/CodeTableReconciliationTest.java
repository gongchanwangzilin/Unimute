package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 对账判据本身的两条方向都要有用例：该拒的形态真的拒了，该放的形态真的放了。
 *
 * <p>只在真树上断言「三类差异为零」是不行的——那会把「扫描器什么都没扫到」当成干净（本项目已经踩过：
 * 一条判据从上线起永远查到空，被兜底逻辑掩盖了整整一轮）。所以这里用一个造出来的小树把三类差异
 * 逐条钉住，再在真树上只断言形态（登记↔常量↔事件码三张表不打架、扫描确实覆盖到了源码）。
 *
 * <p>真树上的三类差异是<b>报给人裁定的</b>，不是自动修：一类（有码无产出点）要么补产出点、要么删登记，
 * 二类（裸字符串）要改产出点所在文件——那不在码表这一笔的归属里。因此这个用例不断言它们为空，
 * 由 {@code scripts/reconcile-code-tables.sh} 的退出码与报告承担。
 */
class CodeTableReconciliationTest {

    @TempDir
    Path temp;

    @Test
    void detectsAllThreeKindsOfDriftOnAFixtureTree() throws IOException {
        Path root = fixture(false, false);

        CodeTableReconciliation.Report report = CodeTableReconciliation.run(root);

        assertEquals(List.of(), report.violations, "小树的登记表与常量表是对齐的，不该有形态违规");
        assertEquals(List.of("ALPHA"), codes(report.bareLiterals), "产出点写了裸字符串的那一条要被抓到");
        assertTrue(sourcesOf(report.bareLiterals).get(0).endsWith("Bare.java:5"),
                "裸字符串要指到具体一行，否则修的人还得自己找: " + sourcesOf(report.bareLiterals));
        assertEquals(List.of("GAMMA_CODE"), codes(report.unregisteredProduction), "拒绝汇在抛、码表没登记的那一条要被抓到");
        assertEquals(List.of("DELTA"), codes(report.testOnly), "只在测试里出现的码要单独成一类");
        assertEquals(List.of("EPSILON"), codes(report.noProductionPoint), "登记了但产品从不抛的码要单独成一类");
        assertFalse(codes(report.noProductionPoint).contains("ALPHA"), "有常量引用的码不是「无产出点」");
        assertFalse(codes(report.noProductionPoint).contains("BETA"), "缺口码枚举被引用也算产出点");
    }

    @Test
    void eventCodeInsideRefusalTableIsAViolation() throws IOException {
        Path root = fixture(true, false);

        CodeTableReconciliation.Report report = CodeTableReconciliation.run(root);

        assertTrue(report.violations.stream().anyMatch(violation -> violation.contains("EVENT_ONE")),
                "事件码混进拒绝码表必须报违规（它会把通过率的分母判死）: " + report.violations);
    }

    @Test
    void registeredCodeWithoutConstantIsAViolation() throws IOException {
        Path root = fixture(false, true);

        CodeTableReconciliation.Report report = CodeTableReconciliation.run(root);

        assertTrue(report.violations.stream().anyMatch(violation -> violation.contains("OMEGA")),
                "登记了却没有常量声明是违规，不是「有码无产出点」: " + report.violations);
    }

    @Test
    void repositoryTreeKeepsTheThreeTablesInShape() throws IOException {
        Path root = repositoryRoot();

        CodeTableReconciliation.Report report = CodeTableReconciliation.run(root);

        assertEquals(List.of(), report.violations, "登记表、常量表、事件码表之间的形态对不上");
        assertTrue(report.registeredCodes >= 100, "登记项数不对，先确认码表没被读成空: " + report.registeredCodes);
        assertTrue(report.mainFiles >= 100 && report.testFiles >= 100,
                "扫不到源码时「零差异」是假绿，扫到的文件数必须报出来: main="
                        + report.mainFiles + " test=" + report.testFiles);
    }

    private static List<String> codes(List<CodeTableReconciliation.Finding> findings) {
        return findings.stream().map(CodeTableReconciliation.Finding::code).toList();
    }

    private static List<String> sourcesOf(List<CodeTableReconciliation.Finding> findings) {
        return findings.stream().map(CodeTableReconciliation.Finding::source).toList();
    }

    private Path repositoryRoot() throws IOException {
        Path candidate = Path.of("").toAbsolutePath().normalize();
        while (candidate != null) {
            if (Files.isRegularFile(candidate.resolve("docs/refusal-codes.json"))) {
                return candidate;
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException("从 " + Path.of("").toAbsolutePath() + " 往上找不到仓库根（docs/refusal-codes.json）");
    }

    /**
     * 造一棵只有四件事的小树：一个有产出点的码、一个只在测试里出现的码、一个登记了但从不产出的码、
     * 一个拒绝汇在抛却没登记的码；外加一处裸字符串产出点。
     */
    private Path fixture(boolean eventCodeRegisteredAsRefusal, boolean registerCodeWithoutConstant) throws IOException {
        write("docs/refusal-codes.json", """
                {
                  "reportVersion": 1,
                  "entries": [
                    {"code": "ALPHA", "kind": "refusal", "category": "MOD_DEFECT", "clause": "CLS-001", "zh_hint": "x"},
                    {"code": "BETA", "kind": "gap", "category": "LOADER_DEBT", "clause": "CLS-006", "zh_hint": "x"},
                    {"code": "DELTA", "kind": "refusal", "category": "MOD_DEFECT", "clause": "CLS-001", "zh_hint": "x"},
                    {"code": "EPSILON", "kind": "gap", "category": "LOADER_DEBT", "clause": "CLS-006", "zh_hint": "x"}%s%s
                  ]
                }
                """.formatted(
                eventCodeRegisteredAsRefusal
                        ? ",\n    {\"code\": \"EVENT_ONE\", \"kind\": \"gap\", \"category\": \"LOADER_DEBT\", \"clause\": \"-\", \"zh_hint\": \"x\"}"
                        : "",
                registerCodeWithoutConstant
                        ? ",\n    {\"code\": \"OMEGA\", \"kind\": \"gap\", \"category\": \"LOADER_DEBT\", \"clause\": \"CLS-006\", \"zh_hint\": \"x\"}"
                        : ""));
        write("src/main/java/dev/unimute/failure/Refusals.java", """
                package dev.unimute.failure;

                public final class Refusals {
                    public static final String ALPHA = "ALPHA";
                    public static final String DELTA = "DELTA";
                    public static final String EPSILON = "EPSILON";

                    private Refusals() {}
                }
                """);
        write("src/main/java/dev/unimute/failure/CapabilityGapCodes.java", """
                package dev.unimute.failure;

                public final class CapabilityGapCodes {
                    public enum Code {
                        BETA;

                        public String code() {
                            return name();
                        }
                    }
                }
                """);
        write("src/main/java/dev/unimute/failure/EventCodes.java", """
                package dev.unimute.failure;

                public final class EventCodes {
                    public static final String EVENT_ONE = "EVENT_ONE";

                    private EventCodes() {}
                }
                """);
        write("src/main/java/dev/unimute/failure/CodeLabels.java", """
                package dev.unimute.failure;

                final class CodeLabels {
                    private CodeLabels() {}
                }
                """);
        write("src/main/java/dev/unimute/failure/AttributionTable.java", """
                package dev.unimute.failure;

                final class AttributionTable {
                    private AttributionTable() {}
                }
                """);
        write("src/main/java/dev/unimute/convert/Good.java", """
                package dev.unimute.convert;

                class Good {
                    String refusal() {
                        return dev.unimute.failure.Refusals.ALPHA;
                    }

                    String gap() {
                        return dev.unimute.failure.CapabilityGapCodes.Code.BETA.code();
                    }
                }
                """);
        write("src/main/java/dev/unimute/convert/Bare.java", """
                package dev.unimute.convert;

                class Bare {
                    void emit(StringBuilder out) {
                        refuse("ALPHA");
                    }
                }
                """);
        write("src/main/java/dev/unimute/convert/Unregistered.java", """
                package dev.unimute.convert;

                class Unregistered {
                    void emit(StringBuilder out) {
                        refuse("GAMMA_CODE");
                    }
                }
                """);
        write("src/test/java/dev/unimute/convert/AlphaTest.java", """
                package dev.unimute.convert;

                class AlphaTest {
                    String code() {
                        return dev.unimute.failure.Refusals.DELTA;
                    }
                }
                """);
        return temp;
    }

    private void write(String relative, String content) throws IOException {
        Path file = temp.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }
}
