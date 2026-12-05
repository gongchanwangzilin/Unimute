package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.ir.UmIr;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * {@code GapLedger#codeOf} 的兜底：没登记码的声明名必须抛，不许静默变成「一条没有码的拒绝」。
 *
 * <h2>为什么这条兜底值钱</h2>
 *
 * <p>以前兜底返回 {@code null}，于是「新写了一个产出点但忘了登记码」这件事的唯一后果是：那条声明在按码聚合
 * 的报表里凭空消失，而代码里没有一行会红。这一栏的账要能对上，判据就不能靠人记得。
 *
 * <p>本文件三组用例，唯一变量都是「那个判别条件在不在」：
 *
 * <ol>
 *   <li>同一个声明名，{@code metadataKeys} 里有它 → 进缺口桶（{@code METADATA_KEY_UNSUPPORTED}）；
 *   <li>{@code metadataKeys} 里没有它 → 抛，且点名那个声明名；
 *   <li>故意无码的两条（{@code injection-selector-absent}、{@code defaultRequire=…}）仍然判 {@code BLOCKED}，
 *       不抛——把这两条也一起抛掉，等于把「我们选择硬拒绝」改成崩溃。
 * </ol>
 */
class GapLedgerUnclassifiedDeclarationTest {

    private static final String UNREGISTERED = "someNewMetadataKey";

    @Test
    void declarationThatIsAKnownMetadataKeyBecomesAGap() {
        GapLedger.Split split = GapLedger.split(
                List.of(new UmIr.UnmappedDeclaration(UNREGISTERED, "fabric.mod.json#/" + UNREGISTERED, "v1 没有该键")),
                Set.of(UNREGISTERED));

        assertEquals(1, split.gaps().size(), "判别条件在：应当进缺口桶，实际: " + split);
        assertEquals(
                CapabilityGapCodes.Code.METADATA_KEY_UNSUPPORTED.code(),
                split.gaps().get(0).code(),
                "元数据键的码只有一个来源，不许在这里另起一个");
        assertTrue(split.blocked().isEmpty(), "进缺口桶的声明不该同时被拒绝，实际: " + split.blocked());
    }

    @Test
    void declarationWithoutARegisteredCodeIsLoudInsteadOfSilent() {
        List<UmIr.UnmappedDeclaration> unmapped = List.of(
                new UmIr.UnmappedDeclaration(UNREGISTERED, "fabric.mod.json#/" + UNREGISTERED, "v1 没有该键"));

        IllegalStateException raised = assertThrows(
                IllegalStateException.class,
                () -> GapLedger.split(unmapped),
                "判别条件不在：必须抛，不许静默返回 null 让它变成一条没有码的拒绝");
        assertTrue(
                raised.getMessage().contains(UNREGISTERED),
                () -> "抛出的理由要点名是哪个声明名没登记，实际: " + raised.getMessage());
    }

    @Test
    void theTwoDeliberateHardRefusalsStillHaveNoCodeAndDoNotThrow() {
        GapLedger.Split split = GapLedger.split(List.of(
                new UmIr.UnmappedDeclaration("injection-selector-absent", "a/Mixin.class", "注解没写 method"),
                new UmIr.UnmappedDeclaration(
                        "mixinConfig.injectors.defaultRequire=2", "mod.mixins.json#/defaultRequire", "至少注入两次")));

        assertEquals(2, split.blocked().size(), "这两条是我们选择的硬拒绝，实际: " + split);
        assertTrue(split.gaps().isEmpty(), "它们不许被算成债，实际: " + split.gaps());
    }
}
