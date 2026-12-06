package net.fabricmc.fabric.impl.transfer;

import java.util.AbstractList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.transfer.v1.storage.SlottedStorage;
import net.fabricmc.fabric.api.transfer.v1.storage.Storage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageView;
import net.fabricmc.fabric.api.transfer.v1.storage.base.SingleSlotStorage;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;

/**
 * 上游 {@code fabric-transfer-api-v1}（Minecraft 1.20.1 的 {@code fabric-api 0.92.2} 里嵌套的
 * {@code fabric-transfer-api-v1-0.92.2.jar}）的 {@code net.fabricmc.fabric.impl.transfer.TransferApiImpl}：
 * 整个 transfer API 的少数共享物。
 *
 * <p><b>依据</b>：该 jar 的 {@code javap -p -s}——公开字段 {@code LOGGER}、{@code version}（{@code AtomicLong}）、
 * {@code EMPTY_STORAGE}；公开成员 {@code singletonIterator(T)}、{@code makeListView(SlottedStorage)}；
 * 三个内部类（空存储、单元素迭代器、列表视图）。
 *
 * <p><b>一处刻意的省略</b>：上游的 {@code LOGGER}（{@code org.slf4j.Logger}）这里没有。宿主的编译期与运行期
 * 类路径上都没有 slf4j，编一个假类型顶上去会让 {@code LoggerFactory} 在运行期找不到实现；而这是一个
 * {@code impl} 包里的日志字段，模组不该依赖它。<b>省略写在明处</b>，不提供半个。
 *
 * <p>实现情况：{@code version}、{@code EMPTY_STORAGE}、{@code singletonIterator}、{@code makeListView} 实现；
 * {@code LOGGER} 按上面的理由省略。未实现成员：无。
 */
public class TransferApiImpl {

    /** 每次取「存储版本」就 +1，用来做变更检测。 */
    public static final AtomicLong version = new AtomicLong();

    /** 一个什么都不装的存储；{@code Storage.empty()} 返回的就是它。 */
    public static final Storage<Object> EMPTY_STORAGE = new EmptyStorage();

    /** 只有一个元素的迭代器（上游同样是自造的，不用 {@code Collections} 再包一层）。 */
    public static <T> Iterator<T> singletonIterator(T object) {
        return Collections.singletonList(object).iterator();
    }

    /** 由 {@code getSlot}/{@code getSlotCount} 支撑的只读列表视图——不拷贝，永远读到当前值。 */
    public static <T> List<SingleSlotStorage<T>> makeListView(SlottedStorage<T> storage) {
        return new AbstractList<>() {
            @Override
            public SingleSlotStorage<T> get(int index) {
                return storage.getSlot(index);
            }

            @Override
            public int size() {
                return storage.getSlotCount();
            }
        };
    }

    /** 空存储：插入与抽出都恒为 0，且明确说「不支持」。 */
    private static final class EmptyStorage implements Storage<Object> {

        @Override
        public boolean supportsInsertion() {
            return false;
        }

        @Override
        public long insert(Object resource, long maxAmount, TransactionContext transaction) {
            return 0;
        }

        @Override
        public boolean supportsExtraction() {
            return false;
        }

        @Override
        public long extract(Object resource, long maxAmount, TransactionContext transaction) {
            return 0;
        }

        @Override
        public Iterator<StorageView<Object>> iterator() {
            return Collections.emptyIterator();
        }

        /** 空存储的版本恒为 0：它从不变化，也就不该让调用方以为它变了。 */
        @Override
        public long getVersion() {
            return 0;
        }

        @Override
        public String toString() {
            return "EmptyStorage";
        }
    }
}
