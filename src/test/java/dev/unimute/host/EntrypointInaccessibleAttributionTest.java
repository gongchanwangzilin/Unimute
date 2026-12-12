package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.AttributionTable;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.CrashDiagnostic;
import dev.unimute.failure.EventCodes;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.RefusalTally;
import dev.unimute.failure.Refusals;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 入口点的两个「拿不到构造器」场景必须分属两个债主，且互不兜底。
 *
 * <p>行为面（「类里没有无参构造器 → ABSENT」）由 {@code ConstructorAbsenceAttributionTest} 用真实字节码钉住；
 * 「构造器存在但 private → INACCESSIBLE」的行为用例要造一个 private 构造器的类，还没写（见报告「未验证」）。
 * 这里先钉住**归因这条线**：两个码各自的债主、桶、以及「不可访问不是能力缺口」这条边界。
 */
class EntrypointInaccessibleAttributionTest {

    private static LoadRefusal refusal(String code, boolean loaderDebt) {
        return loaderDebt
                ? Refusals.capabilityGap(
                        "host-class-loader",
                        "入口点构造器不可访问时必须开放它（setAccessible）",
                        "CLS-022",
                        code,
                        "examplemod",
                        "入口点构造器不可访问：这是加载器没做 setAccessible，不是模组写错")
                : Refusals.capabilityGap(
                        "host-class-loader",
                        "入口点类必须声明可调用的构造器",
                        "CLS-022",
                        code,
                        "examplemod",
                        "入口点类没有可调用的构造器：这是模组的声明与字节码不一致");
    }

    @Test
    void theTwoCodesHaveDifferentDebtors() {
        assertEquals(
                AttributionTable.Debt.MOD_DEFECT,
                AttributionTable.of(Refusals.ENTRYPOINT_CONSTRUCTOR_ABSENT),
                "构造器真的不存在是模组写错了");
        assertEquals(
                AttributionTable.Debt.OUR_DEBT,
                AttributionTable.of(Refusals.ENTRYPOINT_INACCESSIBLE),
                "存在但不可访问是我们没做 setAccessible：记我方债");

        assertNotEquals(
                Refusals.ENTRYPOINT_CONSTRUCTOR_ABSENT,
                Refusals.ENTRYPOINT_INACCESSIBLE,
                "两个码不许是同一个值，否则两个债主在报表里又被折成一个");
        assertFalse(
                CapabilityGapCodes.isCapabilityGap(Refusals.ENTRYPOINT_INACCESSIBLE),
                "我方债不等于「我们还没实现」：它进自缺陷桶，不进缺口桶");
        assertFalse(EventCodes.isEventCode(Refusals.ENTRYPOINT_INACCESSIBLE), "它是拒绝码，不是事件码");
        assertTrue(Refusals.declaredCodes().contains(Refusals.ENTRYPOINT_INACCESSIBLE), "它必须在拒绝码表里登记");
    }

    @Test
    void bucketsFollowTheDebtors() {
        RefusalTally absent = RefusalTally.of(List.of(refusal(Refusals.ENTRYPOINT_CONSTRUCTOR_ABSENT, false)));
        RefusalTally inaccessible = RefusalTally.of(List.of(refusal(Refusals.ENTRYPOINT_INACCESSIBLE, true)));

        assertEquals(1, absent.count(RefusalTally.Bucket.MOD_DEFECT), "缺构造器进模组缺陷桶");
        assertEquals(0, absent.count(RefusalTally.Bucket.LOADER_SELF_DEFECT), "缺构造器不许记成我们的债");

        assertEquals(1, inaccessible.count(RefusalTally.Bucket.LOADER_SELF_DEFECT), "不可访问进自缺陷桶");
        assertEquals(0, inaccessible.count(RefusalTally.Bucket.MOD_DEFECT), "不可访问不许记成模组的错");
        assertEquals(0, inaccessible.count(RefusalTally.Bucket.CAPABILITY_GAP), "我方债不等于能力缺口");

        assertEquals(1, inaccessible.total(), "一条记录只算一次");
        assertEquals(
                inaccessible.total(),
                Arrays.stream(RefusalTally.Bucket.values()).mapToInt(inaccessible::count).sum(),
                "四桶之和必须等于 total");
    }

    @Test
    void theCrashPageTextIsNotSharedWithTheseCodes() {
        assertEquals("INTERNAL_DEFECT", CrashDiagnostic.CODE, "崩溃码只有这一个来源");
        assertNotEquals(CrashDiagnostic.CODE, Refusals.ENTRYPOINT_INACCESSIBLE, "入口点不可访问不是崩溃");
    }
}
