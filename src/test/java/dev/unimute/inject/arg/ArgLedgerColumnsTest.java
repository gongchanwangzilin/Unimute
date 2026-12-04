package dev.unimute.inject.arg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.inject.LedgerCodes;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * {@link ArgLedgerCodes} 是实参族缺口事实与台账码之间唯一的翻译点。这张表要钉的是**分栏口径**，
 * 不是某一条码的取值：报表按码聚合，一条事实若落进两栏，读的人无法判断「覆盖面小了」与
 * 「实参族特有的问题」是两件事还是一件事。
 *
 * <p>三条判据：
 *
 * <ul>
 *   <li>每条 {@link ArgGapCode} 都有映射（漏一条就是报表里一栏没人登记）；</li>
 *   <li><b>同一事实只落一栏</b>：唯一落到 mixin 族专有视野码上的是 {@code TARGET_NOT_INDEXED}，
 *       它与 preflight / 宿主视图注册表产出的 {@code MIXIN_TARGET_COVERAGE_UNPROVEN} 是同一个事实；</li>
 *   <li>不许落到 {@code MIXIN_REQUIRED_*}：那族归因是模组缺陷（「有证据证明目标不在」），
 *       借它等于把我们没看全记到模组头上。</li>
 * </ul>
 */
class ArgLedgerColumnsTest {

    @Test
    void everyArgGapCodeHasALedgerColumnAndNoTwoFactsShareOne() {
        Map<ArgGapCode, String> table = new LinkedHashMap<>();
        for (ArgGapCode code : ArgGapCode.values()) {
            String ledger = ArgLedgerCodes.of(code);
            assertFalse(ledger.isBlank(), "缺口事实没有台账码，报表里这一栏就没人登记: " + code);
            assertTrue(ledger.matches("[A-Z][A-Z0-9]*_[A-Z0-9_]+"), "码形态不对: " + ledger);
            table.put(code, ledger);
        }
        assertEquals(ArgGapCode.values().length, table.size(), table.toString());
        Set<String> distinct = new LinkedHashSet<>(table.values());
        assertEquals(table.size(), distinct.size(),
                "两条不同的缺口事实落进了同一个码：报表上它们会被并成一栏，读的人看不出是两件事——"
                        + "确实要并就必须在这条用例里写明理由: " + table);
    }

    @Test
    void notIndexedLandsInTheSameColumnAsTheMixinFamilyCoverageGap() {
        assertEquals(CapabilityGapCodes.Code.MIXIN_TARGET_COVERAGE_UNPROVEN.code(),
                ArgLedgerCodes.of(ArgGapCode.TARGET_NOT_INDEXED),
                "「这个名字不在我们视野里」只有一栏：preflight、宿主视图注册表与实参族必须同码，"
                        + "否则同一份缺失会被拆成两栏数");
        assertTrue(CapabilityGapCodes.isCapabilityGap(CapabilityGapCodes.Code.MIXIN_TARGET_COVERAGE_UNPROVEN.code()),
                "这一档是缺口（继续加载、摘要里吵一行），不是拒绝：判成拒绝等于让整件制品没进运行期");
    }

    @Test
    void absentMethodLandsInTheMemberUnresolvedColumn() {
        assertEquals(LedgerCodes.TARGET_MEMBER_UNRESOLVED, ArgLedgerCodes.of(ArgGapCode.TARGET_METHOD_ABSENT),
                "「名字与描述符都不命中」与注入点族同一形态同码，否则同一份缺失会被拆成两栏");
    }

    @Test
    void crossFamilyMappingsAreExactlyTheTwoDeclaredFacts() {
        Set<String> crossing = new LinkedHashSet<>();
        for (ArgGapCode code : ArgGapCode.values()) {
            String ledger = ArgLedgerCodes.of(code);
            if (!ledger.startsWith("ARG_") && !ledger.startsWith("AT_")) {
                crossing.add(ledger);
            }
        }
        // 三条跨族，各自都是一个事实：视野没覆盖这个名字（mixin 族同一栏）、
        // 名字+描述符都不命中、目标类在任何来源里都不存在。后两条用的是不分族的通用台账码，
        // 与注入点族同码正是「同一事实只落一栏」；多出第四条就必须在这里写明它是什么事实。
        assertEquals(Set.of(
                        CapabilityGapCodes.Code.MIXIN_TARGET_COVERAGE_UNPROVEN.code(),
                        LedgerCodes.TARGET_MEMBER_UNRESOLVED,
                        LedgerCodes.TARGET_CLASS_ABSENT),
                crossing,
                "跨族映射多了一条或少了一条：每一条都要说明它与 mixin 族是同一个事实，"
                        + "否则就该留在 ARG_ 自己那一栏: " + crossing);
    }

    @Test
    void noArgGapBorrowsAModDefectCode() {
        for (ArgGapCode code : ArgGapCode.values()) {
            String ledger = ArgLedgerCodes.of(code);
            assertFalse(ledger.startsWith("MIXIN_REQUIRED_"),
                    "MIXIN_REQUIRED_* 归因是模组缺陷（有证据证明目标不在），"
                            + "实参族每一条都是我们没承载，借这些码就是把视野缺口记到模组头上: "
                            + code + " -> " + ledger);
        }
    }
}
