package net.fabricmc.fabric.api.transfer.v1.storage.base;

import java.util.Collections;
import java.util.Iterator;
import net.fabricmc.fabric.api.transfer.v1.storage.SlottedStorage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;

/**
 * 上游 {@code fabric-transfer-api-v1}（Minecraft 1.20.1 的 {@code fabric-api 0.92.2} 里嵌套的
 * {@code fabric-transfer-api-v1-0.92.2.jar}）的 {@code SingleSlotStorage}：既是「一格的存储」，
 * 又是「只有一个槽位的分槽存储」。
 *
 * <p><b>依据</b>：该 jar 的 {@code javap -p -s} 与 {@code javap -p -c}——三个默认方法：
 * {@code iterator()}（上游 {@code TransferApiImpl.singletonIterator(this)}，即只有一个元素的迭代器）、
 * {@code getSlotCount()}（恒 1）、{@code getSlot(int)}（{@code slot != 0} 时抛
 * {@code IndexOutOfBoundsException("Slot N does not exist in a single-slot storage.")}，否则返回 {@code this}）。
 *
 * <p>实现情况：三个默认方法全部实现，语义与消息文本同上游；其余成员来自 {@link StorageView} 与
 * {@link SlottedStorage}。未实现成员：无。
 */
public interface SingleSlotStorage<T> extends SlottedStorage<T>, StorageView<T> {

    @Override
    default Iterator<StorageView<T>> iterator() {
        return Collections.<StorageView<T>>singletonList(this).iterator();
    }

    @Override
    default int getSlotCount() {
        return 1;
    }

    @Override
    default SingleSlotStorage<T> getSlot(int slot) {
        if (slot != 0) {
            throw new IndexOutOfBoundsException("Slot " + slot + " does not exist in a single-slot storage.");
        }

        return this;
    }
}
