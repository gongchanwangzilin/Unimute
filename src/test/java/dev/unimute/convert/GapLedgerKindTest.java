package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.ir.UmIr;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 未承载声明的三种身份必须由 {@link GapLedger.Kind} 判定，不靠字段名或字符串前缀暗示。
 *
 * <p>混掉的后果是「把负债说成通过」：判 {@link GapLedger.Kind#GAP} 的制品按 REFUSED（我方）计、
 * 不进通过率分子；判 {@link GapLedger.Kind#OBSERVATION} 的是制品压根没声明，不该让正常制品变成有债。
 */
class GapLedgerKindTest {

    private static UmIr.UnmappedDeclaration declaration(String name) {
        return new UmIr.UnmappedDeclaration(name, "x#y", "理由：这一条没有承载");
    }

    @Test
    void observationIsAnAbsenceNotADebt() {
        assertEquals(GapLedger.Kind.OBSERVATION, GapLedger.kindOf("mc-version-undeclared"));
    }

    @Test
    void registeredCapabilityIsAGapWeOwe() {
        assertEquals(GapLedger.Kind.GAP, GapLedger.kindOf("languageAdapters"));
        assertEquals(GapLedger.Kind.GAP, GapLedger.kindOf("[[accessTransformers]]"));
    }

    @Test
    void unregisteredAndUncountableAreBlockedSoTheLoadRefuses() {
        assertEquals(GapLedger.Kind.BLOCKED, GapLedger.kindOf("mixinConfig.injectors.defaultRequire=2 (a.mixins.json)"));
        assertEquals(GapLedger.Kind.BLOCKED, GapLedger.kindOf("somethingNobodyRegistered"));
    }

    /**
     * access widener 的命名空间不是 intermediary：**我们现在有码了**（`ACCESS_WIDENER_UNSUPPORTED`），
     * 所以它不再是「连码都挂不上」的 BLOCKED，而是我方债的 GAP —— 记缺口、继续加载、启动摘要点名，
     * `--strict` 下才升级成拒绝。硬拒会把正常制品判死，那正是这条口径要避免的。
     */
    @Test
    void accessWidenerNamespaceIsOurDebtWithItsOwnCodeInsteadOfBlocked() {
        assertEquals(GapLedger.Kind.GAP, GapLedger.kindOf("accessWidener.namespace=named"));
        assertEquals(GapLedger.Kind.GAP, GapLedger.kindOf("accessWidener"));
        // 「有码」这件事本身要可查：判 GAP 的前提是码表登记了它，否则 GAP 只是换了名字的 BLOCKED。
        assertTrue(CapabilityGapCodes.isCapabilityGap("ACCESS_WIDENER_UNSUPPORTED"),
                "ACCESS_WIDENER_UNSUPPORTED 必须登记为能力缺口码，否则它不构成「我们的债」");
    }

    @Test
    void observationsStayOutOfTheDebtCountButSurviveInTheIr() {
        GapLedger.Split split =
                GapLedger.split(List.of(declaration("mc-version-undeclared"), declaration("languageAdapters")));

        assertEquals(1, split.gaps().size(), "只有一条是真缺口");
        assertTrue(split.blocked().isEmpty());
        assertEquals(1, split.notes().size(), "观察项单独一档，不混进缺口");
        assertFalse(
                split.gaps().stream().anyMatch(gap -> gap.declaration().equals("mc-version-undeclared")),
                "制品没声明不是我们的债");
    }

    @Test
    void gapReasonSaysDebtInsteadOfClaimingAPass() {
        GapLedger.Split split = GapLedger.split(List.of(declaration("languageAdapters")));

        String reason = split.gaps().get(0).reason();
        assertTrue(reason.contains("REFUSED"), "理由必须写明本件按 REFUSED 计: " + reason);
        assertTrue(reason.contains("不进通过率分子"), reason);
        assertFalse(reason.contains("降级加载"), "降级加载不是判决词，会把负债说成通过: " + reason);
    }
}
