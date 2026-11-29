package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 归因表的两条不变式与那一档「取决于覆盖」。
 *
 * <p>这张表存在的原因不是好看：分桶此前读 {@code isCapabilityGap}，而拒绝链上同一个码又由
 * {@code Refusals.capabilityGap} 写死成「我方缺陷」——同一个码两个答案，报表与日志会互相指认对方在撒谎。
 */
class AttributionTableTest {

    /** 每个能力缺口码都必须在归因表里有答案；漏一个就抛，不许默认值。 */
    @Test
    void everyRegisteredGapCodeHasAnAnswer() {
        for (String code : CapabilityGapCodes.all()) {
            assertTrue(AttributionTable.tryOf(code).isPresent(), "缺口码没有登记归因: " + code);
        }
    }

    /** 未登记的码不许被静默归桶——默认值正是这张表要消灭的那个东西。 */
    @Test
    void unknownCodeThrowsInsteadOfDefaulting() {
        assertTrue(AttributionTable.tryOf("NO_SUCH_CODE").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> AttributionTable.of("NO_SUCH_CODE"));
    }

    /** 文本不成形是模组写坏了，不是我们的债——这条与「缺口」是两件事，各答各的。 */
    @Test
    void malformedSelectorIsTheModsFaultEvenThoughItStaysInTheEnum() {
        assertEquals(
                AttributionTable.Debt.MOD_DEFECT,
                AttributionTable.of(CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED.code()));
    }

    /**
     * 取决于覆盖的那一档：唯一变量是「有没有正面证据说明视野完整」。
     *
     * <p>两个方向各一条断言，缺一条这个判据就可能是常量（只测一侧等于没测）。
     */
    @Test
    void memberUnresolvedDependsOnCoverageAndNothingElse() {
        String code = CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code();
        assertTrue(AttributionTable.dependsOnCoverage(code));
        assertEquals(AttributionTable.Debt.MOD_DEFECT, AttributionTable.of(code, true));
        assertEquals(AttributionTable.Debt.OUR_DEBT, AttributionTable.of(code, false));
        assertEquals(
                AttributionTable.Debt.OUR_DEBT, AttributionTable.of(code),
                "不带覆盖证据时必须落在我方：判不了不许折成模组坏了");
    }

    /** 冲突只在「两个不同来源撞车」时成立，同制品重复注册是模组自己的事。 */
    @Test
    void duplicateRegistrationSplitsByWhetherTheSourceIsTheSameArtifact() {
        assertEquals(
                AttributionTable.Debt.MOD_CONFLICT, AttributionTable.of(Refusals.REGISTRY_IDENTIFIER_DUPLICATE));
        assertEquals(
                AttributionTable.Debt.MOD_DEFECT, AttributionTable.of(Refusals.REGISTRY_IDENTIFIER_REDECLARED));
    }

    /** 键集合自检：表里的键必须都能在码表或拒绝码常量里找到归宿。 */
    @Test
    void tableKeysAreAllBackedByDeclaredCodes() {
        TreeSet<String> known = new TreeSet<>(CapabilityGapCodes.all());
        known.addAll(CapabilityGapCodes.notCapabilityGaps());
        for (String code : AttributionTable.keys()) {
            boolean declared = known.contains(code)
                    || code.equals(Refusals.MOD_METADATA_MISSING)
                    || code.equals(Refusals.MOD_METADATA_AMBIGUOUS)
                    || code.equals(Refusals.MOD_ARCHIVE_UNREADABLE)
                    || code.equals(Refusals.DEPENDENCY_CYCLE)
                    || code.equals(Refusals.MOD_ID_DUPLICATE)
                    || code.equals(Refusals.PROVIDES_IMPERSONATES)
                    || code.equals(Refusals.REGISTRY_IDENTIFIER_DUPLICATE)
                    || code.equals(Refusals.REGISTRY_IDENTIFIER_REDECLARED)
                    || code.equals(Refusals.TRACE_INVALID)
                    || code.equals(Refusals.REGISTRY_DUPLICATE_ENTRY)
                    || code.equals(Refusals.UNMAPPED_DECLARATIONS);
            assertTrue(declared, "归因表里的码没有任何声明处: " + code);
        }
        assertEquals(
                Optional.of(AttributionTable.Debt.MOD_CONFLICT),
                AttributionTable.tryOf(Refusals.MOD_ID_DUPLICATE));
    }
}
