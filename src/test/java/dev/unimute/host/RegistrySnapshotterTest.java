package dev.unimute.host;

import dev.unimute.adapt.registry.RegistryKind;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 拍快照：同一槽位不许两个来源，读不出来的表必须响。
 *
 * <p>为什么这两条必须先有：差集是拿两张快照减出来的，快照错一位、差集就整片错，而那种错在真启动日志里
 * 长得完全正常。更坏的一种是「某张表读不出来就跳过」——跳过的后果是把「我们没读到」变成「这次没有新增」，
 * 而差集本身永远不会对这件事发表意见。
 */
class RegistrySnapshotterTest {

    private static final RegistryKind ITEM = RegistryKind.byKey().get("minecraft:item");
    private static final RegistryKind BLOCK = RegistryKind.byKey().get("minecraft:block");

    @Test
    void takesEveryViewIntoOneSnapshotWithDeterministicOrder() {
        RegistryReadback.Snapshot snapshot = RegistrySnapshotter.take(List.of(
                new RegistrySnapshotter.View(BLOCK, "Registries.BLOCK",
                        () -> Map.of("example:block", "Block")),
                new RegistrySnapshotter.View(ITEM, "Registries.ITEM",
                        () -> Map.of("example:z_item", "Item", "example:a_item", "Item"))));

        assertEquals(3, snapshot.entries().values().stream().mapToInt(Map::size).sum(),
                "两张表都要进快照: " + snapshot);
        assertEquals(List.of("example:a_item", "example:z_item"),
                List.copyOf(snapshot.entries().get(ITEM).keySet()), "标识符必须排序，快照要能逐字节比对");
    }

    @Test
    void readsThroughTheViewEachTimeInsteadOfCaching() {
        int[] calls = {0};
        RegistrySnapshotter.View view = new RegistrySnapshotter.View(ITEM, "Registries.ITEM", () -> {
            calls[0]++;
            return Map.of("example:item", "Item");
        });

        RegistrySnapshotter.take(List.of(view));
        RegistrySnapshotter.take(List.of(view));

        assertEquals(2, calls[0]++, "读取入口每次都要重新读：缓存上一次会把差集算成空");
    }

    @Test
    void twoViewsClaimingTheSameSlotIsOurOwnAssemblyBug() {
        List<RegistrySnapshotter.View> views = List.of(
                new RegistrySnapshotter.View(ITEM, "Registries.ITEM", () -> Map.of("a:b", "Item")),
                new RegistrySnapshotter.View(ITEM, "第二次装配", () -> Map.of("a:c", "Item")));

        IllegalStateException thrown =
                assertThrows(IllegalStateException.class, () -> RegistrySnapshotter.take(views));

        assertTrue(thrown.getMessage().contains("两个来源"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("第二次装配"), "要点名是哪个来源: " + thrown.getMessage());
    }

    @Test
    void anUnreadableTableFailsLoudlyInsteadOfBecomingNoChange() {
        List<RegistrySnapshotter.View> views = List.of(new RegistrySnapshotter.View(
                ITEM, "Registries.ITEM",
                () -> {
                    throw new IllegalStateException("注册表被替换过");
                }));

        RegistrySnapshotter.SnapshotFailed thrown =
                assertThrows(RegistrySnapshotter.SnapshotFailed.class, () -> RegistrySnapshotter.take(views));

        assertEquals(ITEM, thrown.kind(), "失败记录必须点名是哪张表");
        assertTrue(thrown.getMessage().contains("注册表被替换过"), thrown.getMessage());
    }
}
