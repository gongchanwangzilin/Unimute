package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.adapt.registry.RegistryKind;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 台账与读回的对账：三档必须分得开，而且两个总数都要在那一行里。
 *
 * <p>为什么不合并成一个数：两类差异的归因正好相反——**台账有、读回没有**是我们记了却没落地
 * （静默少做，最严重那一档）；**读回有、台账没有**是模组绕过了我们的桥（我们的覆盖面缺口，不是模组错）。
 * 只印 diff 不印两个总数，读的人分不出是哪一类。
 */
class RegistryReadbackReconciliationTest {

    private static final HostRegistry.Registration ITEM_SWORD =
            new HostRegistry.Registration(RegistryKind.ITEM, "fixture:sword", "Item", "fixture");

    @Test
    void bothNumbersAndTheDiffAppearOnOneLine() {
        RegistryReadbackWiring.Reconciliation reconciliation =
                RegistryReadbackWiring.reconcile(List.of(), List.of());
        assertEquals(
                "registry-readback registered_ledger=3 registered_readback=5 diff=+0/-0",
                reconciliation.line(3, 5));
    }

    @Test
    void ledgerEntryWithoutReadbackIsSilentUnderDoing() {
        RegistryBridge.Landed landed =
                new RegistryBridge.Landed("minecraft:item", "fixture:sword", "fixture");
        RegistryReadbackWiring.Reconciliation reconciliation =
                RegistryReadbackWiring.reconcile(List.of(landed), List.of());

        assertEquals(1, reconciliation.ledgerOnly().size());
        assertTrue(reconciliation.readbackOnly().isEmpty());
        assertEquals(1, reconciliation.gaps().size());
        HostRunner.Gap gap = reconciliation.gaps().get(0);
        assertEquals("REGISTRY_SLOT_UNSUPPORTED", gap.code());
        assertEquals("fixture", gap.modId());
        assertTrue(gap.declaration().contains("静默少做"), "归因必须写明是我们做了没落地: " + gap.declaration());
    }

    @Test
    void readbackEntryWithoutLedgerIsOurCoverageGap() {
        RegistryReadbackWiring.Reconciliation reconciliation =
                RegistryReadbackWiring.reconcile(List.of(), List.of(ITEM_SWORD));

        assertEquals(1, reconciliation.readbackOnly().size());
        assertTrue(reconciliation.ledgerOnly().isEmpty());
        HostRunner.Gap gap = reconciliation.gaps().get(0);
        assertEquals("REGISTRY_UNMAPPED", gap.code());
        assertTrue(gap.declaration().contains("覆盖面缺口"), gap.declaration());
        assertTrue(gap.declaration().contains("不是模组写错"), gap.declaration());
    }

    @Test
    void matchingEntriesProduceNoGap() {
        RegistryBridge.Landed landed =
                new RegistryBridge.Landed("minecraft:item", "fixture:sword", "fixture");
        RegistryReadbackWiring.Reconciliation reconciliation =
                RegistryReadbackWiring.reconcile(List.of(landed), List.of(ITEM_SWORD));

        assertTrue(reconciliation.ledgerOnly().isEmpty());
        assertTrue(reconciliation.readbackOnly().isEmpty());
        assertTrue(reconciliation.gaps().isEmpty(), "对得上就没有缺口");
    }

    /** 差异行顺序固定：同一输入两次对账逐字节相同。 */
    @Test
    void differenceLinesAreDeterministic() {
        RegistryBridge.Landed a = new RegistryBridge.Landed("minecraft:item", "fixture:b", "fixture");
        RegistryBridge.Landed b = new RegistryBridge.Landed("minecraft:item", "fixture:a", "fixture");
        RegistryReadbackWiring.Reconciliation reconciliation =
                RegistryReadbackWiring.reconcile(List.of(a, b), List.of());
        List<String> lines = reconciliation.lines();
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).endsWith("minecraft:item|fixture:a mod=fixture"), lines.toString());
        assertTrue(lines.get(1).endsWith("minecraft:item|fixture:b mod=fixture"), lines.toString());
    }
}
