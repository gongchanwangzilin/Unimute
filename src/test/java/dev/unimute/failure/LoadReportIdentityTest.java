package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 模组屏要显示 id / 版本 / 作者，所以这三样必须**在报告里**，且只有一个产出方。
 *
 * <p>三种结局在数据里要是三个值：解析成功、没有声明（作者为空是合法缺席）、声明了但读不懂
 * （写 UNKNOWN 并带码）。混成一个值，屏幕就只能显示空白，而空白与「没作者」在玩家眼里一样。
 */
class LoadReportIdentityTest {

    private static LoadReport.Artifact artifact(LoadReport.Identity identity) {
        return new LoadReport.Artifact(
                "example.jar",
                LoadReport.Loader.FABRIC,
                LoadReport.Verdict.FULLY_EFFECTIVE,
                List.of(new LoadReport.Detail(
                        LoadReport.Kind.ARTIFACT, "example", LoadReport.StepStatus.APPLIED, null, null)),
                identity);
    }

    @Test
    void identitySurvivesTheJsonRoundTrip() throws IOException {
        LoadReport report = new LoadReport(
                List.of(artifact(LoadReport.Identity.of("example", "1.2.3", List.of("Ada", "Bob")))));
        LoadReport read = LoadReport.fromJson(report.toJson().toString());
        LoadReport.Identity identity = read.artifacts().get(0).identity();
        assertEquals("example", identity.modId());
        assertEquals("1.2.3", identity.modVersion());
        assertEquals(List.of("Ada", "Bob"), identity.authors());
        assertNull(identity.code(), "解析成功的一件不该带身份缺口码");
    }

    @Test
    void absentAuthorsStayAnEmptyListInsteadOfAFabricatedName() throws IOException {
        LoadReport report = new LoadReport(List.of(artifact(LoadReport.Identity.of("example", "1.2.3", List.of()))));
        LoadReport read = LoadReport.fromJson(report.toJson().toString());
        assertTrue(read.artifacts().get(0).identity().authors().isEmpty(), "没写作者就是空列表，不许编一个默认名字");
        assertEquals("id=example version=1.2.3 authors=-", read.artifacts().get(0).identity().describe());
    }

    @Test
    void unknownIdentityIsAValueWithACodeNotABlank() {
        LoadReport.Identity unknown = LoadReport.Identity.unknown();
        assertEquals(LoadReport.Identity.UNKNOWN, unknown.modId());
        assertEquals(LoadReport.Identity.UNKNOWN, unknown.modVersion());
        assertEquals(
                CapabilityGapCodes.Code.MOD_IDENTITY_UNKNOWN.code(),
                unknown.code(),
                "显示 UNKNOWN 时必须能说清这是我们没接上，而不是制品没有 id");
    }
}
