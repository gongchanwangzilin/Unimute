package net.fabricmc.fabric.api.transfer.v1.storage;

import java.util.AbstractList;
import java.util.List;
import net.fabricmc.fabric.api.transfer.v1.storage.base.SingleSlotStorage;

/**
 * 上游 {@code fabric-transfer-api-v1}（Minecraft 1.20.1 的 {@code fabric-api 0.92.2} 里嵌套的
 * {@code fabric-transfer-api-v1-0.92.2.jar}）的 {@code SlottedStorage}。
 *
 * <p><b>依据</b>：该 jar 的 {@code javap -p -s}——两个抽象方法 {@code getSlotCount()}、{@code getSlot(int)}
 * 与一个默认方法 {@code getSlots()}。
 *
 * <p>默认方法在上游转发给 {@code TransferApiImpl.makeListView(this)}：一个**由 {@code getSlot} 支撑的
 * 只读列表视图**（{@code get(i)} 就是 {@code getSlot(i)}，不是先拷贝一份）。这里就地实现同一种视图：
 * 拷贝出来的列表会在「槽位增删」后与存储不一致，而视图永远读到当前值。
 *
 * <p>实现情况：默认方法实现；两个抽象方法由存储实现。未实现成员：无。
 */
public interface SlottedStorage<T> extends Storage<T> {

    /** 槽位数量。 */
    int getSlotCount();

    /** 取第 {@code slot} 格。 */
    SingleSlotStorage<T> getSlot(int slot);

    /** 所有槽位的只读视图（实时反映存储状态）。 */
    default List<SingleSlotStorage<T>> getSlots() {
        return new AbstractList<>() {
            @Override
            public SingleSlotStorage<T> get(int index) {
                return getSlot(index);
            }

            @Override
            public int size() {
                return getSlotCount();
            }
        };
    }
}
