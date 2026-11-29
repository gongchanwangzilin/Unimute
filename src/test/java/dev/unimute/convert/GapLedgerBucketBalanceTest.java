package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 未承载声明分流的桶合计必须等于输入条数，而「声明总数」不是对账。
 *
 * <p>来由：{@code Reconciliation} 的合计是 {@code carried + gaps}，所以它那条
 * 「承载 + 缺口 = 声明」的不变量恒真，抓不到任何东西；它能挡住的最多是把合计算错的构造方。
 * 真正能失败的地方在 {@link GapLedger#split} 的出口：输入是制品侧的原始清单，三桶是分流结果，
 * 差一条就说明分流路径里有一次 {@code continue} 既没进桶也没留痕。
 */
class GapLedgerBucketBalanceTest {

    @Test
    void everyInputEntryLandsInExactlyOneBucket() {
        List<UmIr.UnmappedDeclaration> input = List.of(
                new UmIr.UnmappedDeclaration("mixinConfig.unknownKey", "a.mixins.json#/unknownKey", "键没映射"),
                new UmIr.UnmappedDeclaration("mc-version-undeclared", "fabric.mod.json#/depends", "没声明版本"),
                new UmIr.UnmappedDeclaration("nested-jar-expanded:META-INF/jars/x.jar", "fabric.mod.json#/jars/0", "已展开"),
                new UmIr.UnmappedDeclaration("no-such-code-anywhere", "fabric.mod.json#/x", "挂不上已登记的码"));

        GapLedger.Split split = GapLedger.split(input, java.util.Set.of("mixinConfig.unknownKey"));

        assertEquals(input.size(), split.gaps().size() + split.blocked().size() + split.notes().size(),
                () -> "三桶合计必须等于输入: " + split);
        assertEquals(1, split.gaps().size(), () -> "键缺口一条: " + split.gaps());
        assertEquals(2, split.notes().size(), () -> "未声明版本与已展开的内层容器都是观测: " + split.notes());
        assertEquals(1, split.blocked().size(), () -> "挂不上码的一条仍然硬拒: " + split.blocked());
    }

    @Test
    void expandedNestedJarIsAnObservationWhileUnreadableContainerIsADebt() {
        assertEquals(GapLedger.Kind.OBSERVATION, GapLedger.kindOf("nested-jar-expanded:META-INF/jars/x.jar"));
        assertEquals(GapLedger.Kind.OBSERVATION, GapLedger.kindOf("nested-library:META-INF/jars/y.jar"));
        assertEquals(GapLedger.Kind.GAP, GapLedger.kindOf("nested-jar:META-INF/jars/z.jar"));
    }

    @Test
    void reconciliationTotalIsCarriedPlusGapsAndCannotDetectADrop() {
        // 合计由两项相加得出，所以「两项之和 = 合计」恒真：这里断言的是它的真实语义，
        // 不是「对账通过」。能挡住非法构造（合计与明细不一致）就到此为止。
        GapLedger.Reconciliation reconciliation = new GapLedger.Reconciliation(5, 3, 2);
        assertEquals(reconciliation.carried() + reconciliation.gaps(), reconciliation.declarations());
        assertThrows(IllegalStateException.class, () -> new GapLedger.Reconciliation(7, 3, 2));
    }

    @Test
    void unparseableRangeNamesOnlyTheUnreadableClauses() {
        TargetVersion verdict = TargetVersion.decide(
                List.of("[1.20.1", "1.19.2"), "fabric", List.of(), "fabric.mod.json");

        TargetVersion.Unparseable unparseable = assertInstanceOf(TargetVersion.Unparseable.class, verdict);
        assertEquals(List.of("[1.20.1"), unparseable.clauses(), "只点名读不懂的那条，别把好的子句也一起指出来");
        assertTrue(unparseable.raw().contains("1.19.2"), unparseable.raw());
    }
}
