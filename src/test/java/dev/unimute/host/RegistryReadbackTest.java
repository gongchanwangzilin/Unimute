package dev.unimute.host;

import dev.unimute.adapt.registry.RegistryKind;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 注册读回的差集逻辑：新增、换类、消失三种结局必须分得开。
 *
 * <p>为什么这条必须有：运行期看到的每个注册数字都是这条差集算出来的。差集弄错——比如把「同 id 换了值类型」
 * 当成没变化、或把删除也算成新增——日志里长得完全正常，而报表会凭空多算或少算注册项。
 * 这条不占启动名额：快照由用例喂，不用起游戏。
 */
class RegistryReadbackTest {

    private static final RegistryKind ITEM = RegistryKind.byKey().get("minecraft:item");

    @Test
    void onlyTheEntriesAddedBetweenTheTwoSnapshotsAreRegistrations() {
        RegistryReadback.Snapshot before = new RegistryReadback.Snapshot(
                Map.of(ITEM, Map.of("minecraft:stick", "Item", "example:already", "Item")));
        RegistryReadback.Snapshot after = new RegistryReadback.Snapshot(
                Map.of(ITEM, Map.of(
                        "minecraft:stick", "Item",
                        "example:already", "Item",
                        "example:new_thing", "Item",
                        "example:block_item", "BlockItem")));

        RegistryReadback.Diff diff = RegistryReadback.diff(before, after);

        assertEquals(2, diff.added().size(), "只有这两条是这次新增的: " + diff.added());
        assertEquals(List.of("example:block_item", "example:new_thing"),
                diff.added().stream().map(HostRegistry.Registration::identifier).toList(), "排序必须确定");
        assertEquals("example", diff.added().get(1).modId(), "归因取标识符的命名空间");
        assertTrue(diff.replaced().isEmpty(), "没有换类: " + diff.replaced());
        assertTrue(diff.removed().isEmpty(), "没有消失: " + diff.removed());
    }

    @Test
    void theSameIdentifierSwitchingToAnotherValueClassIsReportedAsReplaced() {
        RegistryReadback.Snapshot before = new RegistryReadback.Snapshot(
                Map.of(ITEM, Map.of("example:thing", "Item")));
        RegistryReadback.Snapshot after = new RegistryReadback.Snapshot(
                Map.of(ITEM, Map.of("example:thing", "BlockItem")));

        RegistryReadback.Diff diff = RegistryReadback.diff(before, after);

        assertTrue(diff.added().isEmpty(), "它不是新增：id 早就在了: " + diff.added());
        assertEquals(1, diff.replaced().size(), "同一个 id 换值类型必须报出来: " + diff.replaced());
        assertTrue(diff.replaced().get(0).contains("Item -> BlockItem"), diff.replaced().get(0));
    }

    @Test
    void aDisappearingEntryIsNeitherARegistrationNorSilent() {
        RegistryReadback.Snapshot before = new RegistryReadback.Snapshot(
                Map.of(ITEM, Map.of("example:gone", "Item")));
        RegistryReadback.Snapshot after = RegistryReadback.Snapshot.empty();

        RegistryReadback.Diff diff = RegistryReadback.diff(before, after);

        assertTrue(diff.added().isEmpty(), "消失不是注册: " + diff.added());
        assertEquals(List.of("minecraft:item|example:gone"), diff.removed(), "消失要留痕，不许静默吞掉");
    }

    @Test
    void twoIdenticalSnapshotsProduceNothing() {
        RegistryReadback.Snapshot snapshot = new RegistryReadback.Snapshot(
                Map.of(ITEM, Map.of("minecraft:stick", "Item")));

        RegistryReadback.Diff diff = RegistryReadback.diff(snapshot, snapshot);

        assertTrue(diff.added().isEmpty() && diff.replaced().isEmpty() && diff.removed().isEmpty(),
                "两次快照一样就什么都不该产出: " + diff);
    }
}
