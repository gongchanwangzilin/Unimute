package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LoadReportTest {

    private static LoadReport.Detail injection(String subject, LoadReport.StepStatus status) {
        String detail = status.positive() ? null : "目标是 " + subject + "，理由见台账";
        String code = status.negative() ? "MIXIN_TARGET_MEMBER_UNRESOLVED" : null;
        return new LoadReport.Detail(LoadReport.Kind.INJECTION, subject, status, code, detail);
    }

    @Test
    void artifactsAndDetailsAreSortedRegardlessOfInputOrder() {
        LoadReport first = new LoadReport(List.of(
                new LoadReport.Artifact(
                        "b.jar",
                        LoadReport.Loader.FORGE,
                        LoadReport.Verdict.FULLY_EFFECTIVE,
                        List.of(injection("z.z()V", LoadReport.StepStatus.APPLIED))),
                new LoadReport.Artifact(
                        "a.jar",
                        LoadReport.Loader.FABRIC,
                        LoadReport.Verdict.FULLY_EFFECTIVE,
                        List.of(
                                injection("m.m()V", LoadReport.StepStatus.APPLIED),
                                injection("a.a()V", LoadReport.StepStatus.APPLIED)))));
        LoadReport second = new LoadReport(List.of(
                new LoadReport.Artifact(
                        "b.jar",
                        LoadReport.Loader.FORGE,
                        LoadReport.Verdict.FULLY_EFFECTIVE,
                        List.of(injection("z.z()V", LoadReport.StepStatus.APPLIED))),
                new LoadReport.Artifact(
                        "a.jar",
                        LoadReport.Loader.FABRIC,
                        LoadReport.Verdict.FULLY_EFFECTIVE,
                        List.of(
                                injection("m.m()V", LoadReport.StepStatus.APPLIED),
                                injection("a.a()V", LoadReport.StepStatus.APPLIED)))));
        assertEquals(first.toJson(), second.toJson(), "输入顺序不许影响输出：确定性是报表能被 diff 的前提");
        assertEquals("a.jar", first.artifacts().get(0).name());
        assertEquals(
                List.of("a.a()V", "m.m()V"),
                first.artifacts().get(0).details().stream().map(LoadReport.Detail::subject).toList());
    }

    @Test
    void noObservationIsUnknownNeverEffective() {
        assertEquals(
                LoadReport.Verdict.UNKNOWN, LoadReport.Artifact.deriveVerdict(List.of()), "零条记录不是「完全生效」");
        assertThrows(
                IllegalArgumentException.class,
                () -> new LoadReport.Artifact("a.jar", LoadReport.Loader.FABRIC, LoadReport.Verdict.UNKNOWN, List.of()),
                "结论是算出来的：UNKNOWN 必须在明细里交代为什么判定不了");
        assertEquals(
                List.of("a.jar（FABRIC）：制品 a.jar → 算不出来：计划模式不产出注入台账"),
                new LoadReport(List.of(LoadReport.Artifact.unknown(
                                "a.jar", LoadReport.Loader.FABRIC, "计划模式不产出注入台账")))
                        .abandonedLines(),
                "算不出来要出现在「放弃了什么」那一节，而不是消失在报表里");
    }

    @Test
    void negativeDetailMustCarryCode() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new LoadReport.Detail(
                        LoadReport.Kind.INJECTION, "t.t()V", LoadReport.StepStatus.REFUSED, null, "理由"),
                "负例不带码会在按码聚合时落进「其它」，等于这条拒绝消失");
    }

    @Test
    void partiallyEffectiveMustPointAtWhatIsMissing() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new LoadReport.Artifact(
                        "a.jar",
                        LoadReport.Loader.FABRIC,
                        LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                        List.of(injection("t.t()V", LoadReport.StepStatus.APPLIED))),
                "部分生效必须说清差在哪，否则「部分」只是一个安慰词");
        assertEquals(
                LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                LoadReport.Artifact.deriveVerdict(List.of(
                        injection("t.t()V", LoadReport.StepStatus.APPLIED),
                        injection("u.u()V", LoadReport.StepStatus.LOCATED))));
    }

    @Test
    void abandonedLinesAreNotAggregated() {
        LoadReport report = new LoadReport(List.of(new LoadReport.Artifact(
                "a.jar",
                LoadReport.Loader.FABRIC,
                LoadReport.Verdict.REFUSED,
                List.of(
                        injection("t.t()V", LoadReport.StepStatus.REFUSED),
                        injection("u.u()V", LoadReport.StepStatus.REFUSED)))));
        List<String> lines = report.abandonedLines();
        assertEquals(2, lines.size(), "两条失败就是两行：合并成一行读者就不知道少了哪个功能");
        assertTrue(lines.get(0).contains("[MIXIN_TARGET_MEMBER_UNRESOLVED]"), lines.get(0));
    }

    @Test
    void jsonRoundTripKeepsUnknownAndCodes(@TempDir Path directory) throws Exception {
        LoadReport report = new LoadReport(List.of(
                new LoadReport.Artifact(
                        "a.jar",
                        LoadReport.Loader.NEOFORGE,
                        LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                        List.of(
                                injection("t.t()V", LoadReport.StepStatus.APPLIED),
                                injection("u.u()V", LoadReport.StepStatus.REFUSED))),
                LoadReport.Artifact.unknown("c.jar", LoadReport.Loader.UNKNOWN, "来源格式判不出来")));
        // 这里只验 toJson/fromJson 的往返，不再经过任何「写文件」的入口：产品里唯一的写方是
        // LoadReportWriter.writeWithPhase（它还要带 phase/path/landing），LoadReport 自己那份写口已删。
        Path written = directory.resolve("unimute-report.json");
        Files.writeString(written, report.toJson().toPrettyString());
        assertTrue(Files.isRegularFile(written));
        LoadReport parsed = LoadReport.fromJson(Files.readString(written));
        assertEquals(report.toJson(), parsed.toJson(), "写出去的与读回来的是同一份");
        assertEquals(
                1, parsed.verdictCounts().get(LoadReport.Verdict.UNKNOWN), "UNKNOWN 是一个真实结论，不许被吞成「其它」");
        assertEquals(1, parsed.codeCounts().get("MIXIN_TARGET_MEMBER_UNRESOLVED"));
    }
}
