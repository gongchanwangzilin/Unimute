package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadReport;
import dev.unimute.host.LoadReportHandle;
import java.util.LinkedHashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 启动卡片上的「缺 N」与它后面那一串「缺 X」必须是<b>同一个集合</b>。
 *
 * <h2>修的是什么</h2>
 *
 * <p>计数走 {@link LoadOutcomeModel} → {@code LoadReportHandle.lost}（负例 ＋ {@code LOCATED} ＋
 * {@code SKIPPED} ＋ {@code UNKNOWN}），而卡片上列出来的条目原来自带一份 status 清单
 * （只收 {@code GAP/REFUSED/NOT_REGISTERED/NOT_DISPATCHED}）。两边各算一遍的后果是
 * 「卡片说缺 5 项、后面只列 2 条」——数字与明细各说一套，玩家没法信，去查日志也查不出第三条。
 *
 * <p>启动侧读的是 json、不 import 那一层的类型，所以 {@link SplashMods#countsAsLoss} 只能按名字判。
 * 这一条用例就是那份名字清单的锚：<b>两个方向都断</b>——{@code lost} 为真的档必须收，为假的档必须不收。
 * 改一侧漏另一侧，这里会红，而不是在屏幕上变成两个数。
 */
class SplashGapListMatchesCountTest {

    @Test
    void theCardListAndTheGapCountUseExactlyTheSameStatusSet() {
        Set<String> counted = new LinkedHashSet<>();
        for (LoadReport.StepStatus status : LoadReport.StepStatus.values()) {
            LoadReport.Detail detail = new LoadReport.Detail(
                    LoadReport.Kind.GAP, "subject", status, "SOME_CODE", "理由");
            if (LoadReportHandle.lost(detail)) {
                counted.add(status.name());
            }
        }
        Set<String> listed = new LinkedHashSet<>();
        for (LoadReport.StepStatus status : LoadReport.StepStatus.values()) {
            if (SplashMods.countsAsLoss(status.name())) {
                listed.add(status.name());
            }
        }
        assertEquals(counted, listed,
                "启动卡片列出的缺口与「缺 N」必须是同一个集合：只差一档就会让数字与明细互相矛盾");
    }

    @Test
    void aSkippedInjectionIsCountedAndListed() {
        assertTrue(LoadReportHandle.lost(new LoadReport.Detail(
                        LoadReport.Kind.INJECTION, "类#方法", LoadReport.StepStatus.SKIPPED, "CODE", "上游允许缺席，但确实没生效")),
                "SKIPPED 是「没生效」，计数必须收");
        assertTrue(SplashMods.countsAsLoss("SKIPPED"), "SKIPPED 必须在卡片上列出来，否则数字比列表大");
        assertFalse(SplashMods.countsAsLoss("APPLIED"), "生效的明细不许进缺口清单");
        assertFalse(SplashMods.countsAsLoss("NOT_APPLICABLE"), "「这一维不存在」是正面事实，不是缺口");
    }
}
