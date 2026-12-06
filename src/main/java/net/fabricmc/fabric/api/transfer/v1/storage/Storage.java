package net.fabricmc.fabric.api.transfer.v1.storage;

import java.util.Iterator;
import java.util.NoSuchElementException;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;
import net.fabricmc.fabric.impl.transfer.TransferApiImpl;

/**
 * 上游 {@code fabric-transfer-api-v1}（Minecraft 1.20.1 的 {@code fabric-api 0.92.2} 里嵌套的
 * {@code fabric-transfer-api-v1-0.92.2.jar}）的 {@code Storage}。
 *
 * <p><b>依据</b>：该 jar 的 {@code javap -p -s} 与 {@code javap -p -c}——成对出现的三组：
 * {@code insert}/{@code extract}、{@code supportsInsertion}/{@code supportsExtraction}（默认均 {@code true}）、
 * {@code iterator}/{@code nonEmptyIterator}/{@code nonEmptyViews}；外加静态 {@code empty()}、{@code asClass()}，
 * 默认 {@code getVersion()}、{@code simulateInsert}/{@code simulateExtract}、{@code exactView(T)}。
 *
 * <p><b>两条按字节码照抄的语义</b>：
 * <ul>
 *   <li>{@code empty()} 返回的是 {@code TransferApiImpl.EMPTY_STORAGE} 这一个**共享实例**——
 *       不是每次新建，模组可能拿它做身份比较；</li>
 *   <li>{@code exactView(T)} 的默认实现**直接返回 {@code null}**（上游就是 {@code aconst_null; areturn}），
 *       由具体实现覆盖。这里不改成抛异常：那会把「默认空视图」变成模组没想到的崩溃。</li>
 * </ul>
 *
 * <p>{@code simulateInsert}/{@code simulateExtract} 的上游实现转发给 {@code StorageUtil}，语义是
 * 「开一个嵌套事务、做完就关（不提交即回滚）、返回那一笔的数量」。我们直接写成同一个形状，
 * 少一层转发但结果一致。
 *
 * <p>实现情况：全部默认方法与静态方法实现；{@code insert}/{@code extract}/{@code iterator} 由存储实现。
 * 未实现成员：无。
 */
public interface Storage<T> extends Iterable<StorageView<T>> {

    /** 一个什么都不装的存储（共享实例）。 */
    @SuppressWarnings("unchecked")
    static <T> Storage<T> empty() {
        return (Storage<T>) TransferApiImpl.EMPTY_STORAGE;
    }

    /** 这个存储收不收东西；默认 {@code true}，只读存储覆盖成 {@code false}。 */
    default boolean supportsInsertion() {
        return true;
    }

    /**
     * 往存储里塞资源。
     *
     * @return 实际塞进去的量
     */
    long insert(T resource, long maxAmount, TransactionContext transaction);

    /** 这个存储放不放东西出来；默认 {@code true}。 */
    default boolean supportsExtraction() {
        return true;
    }

    /**
     * 从存储里抽资源。
     *
     * @return 实际抽出的量
     */
    long extract(T resource, long maxAmount, TransactionContext transaction);

    @Override
    Iterator<StorageView<T>> iterator();

    /** 只迭代非空的视图（上游用 Guava 的 {@code Iterators.filter}，这里是同语义的本地迭代器）。 */
    default Iterator<StorageView<T>> nonEmptyIterator() {
        Iterator<StorageView<T>> iterator = iterator();

        return new Iterator<>() {
            private StorageView<T> next = advance();

            private StorageView<T> advance() {
                while (iterator.hasNext()) {
                    StorageView<T> view = iterator.next();

                    if (!view.isResourceBlank()) {
                        return view;
                    }
                }

                return null;
            }

            @Override
            public boolean hasNext() {
                return next != null;
            }

            @Override
            public StorageView<T> next() {
                if (next == null) {
                    throw new NoSuchElementException();
                }

                StorageView<T> current = next;
                next = advance();
                return current;
            }
        };
    }

    /** {@link #nonEmptyIterator()} 的可重复取用形式。 */
    default Iterable<StorageView<T>> nonEmptyViews() {
        return this::nonEmptyIterator;
    }

    /**
     * 取一个「版本号」，用来做变更检测。
     *
     * @throws IllegalStateException 在事务里调用——事务未提交时状态还没定，报版本号没有意义
     */
    default long getVersion() {
        if (Transaction.isOpen()) {
            throw new IllegalStateException("getVersion() may not be called during a transaction.");
        }

        return TransferApiImpl.version.getAndIncrement();
    }

    /** {@code Storage<T>} 的 {@code Class}，方便泛型场景取类型。 */
    @SuppressWarnings("unchecked")
    static <T> Class<Storage<T>> asClass() {
        return (Class<Storage<T>>) (Class<?>) Storage.class;
    }

    /** 模拟插入：开嵌套事务、插入、不提交即回滚，返回那一笔的数量。 */
    default long simulateInsert(T resource, long maxAmount, TransactionContext transaction) {
        try (Transaction nested = Transaction.openNested(transaction)) {
            return insert(resource, maxAmount, nested);
        }
    }

    /** 模拟抽出：同上。 */
    default long simulateExtract(T resource, long maxAmount, TransactionContext transaction) {
        try (Transaction nested = Transaction.openNested(transaction)) {
            return extract(resource, maxAmount, nested);
        }
    }

    /** 取承载指定资源的那个视图；上游默认返回 {@code null}，由具体实现覆盖。 */
    default StorageView<T> exactView(T resource) {
        return null;
    }
}
