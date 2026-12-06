package net.fabricmc.fabric.api.transfer.v1.storage;

import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;

/**
 * 上游 {@code fabric-transfer-api-v1}（Minecraft 1.20.1 的 {@code fabric-api 0.92.2} 里嵌套的
 * {@code fabric-transfer-api-v1-0.92.2.jar}）的 {@code StorageView}。
 *
 * <p><b>依据</b>：该 jar 的 {@code javap -p -s}——五个抽象方法（{@code extract}、{@code isResourceBlank}、
 * {@code getResource}、{@code getAmount}、{@code getCapacity}）与一个默认方法 {@code getUnderlyingView()}；
 * 默认方法的字节码就是 {@code aload_0; areturn}，即**返回自己**。
 *
 * <p>实现情况：默认方法 `getUnderlyingView` 实现；其余为声明，由具体存储实现。未实现成员：无。
 */
public interface StorageView<T> {

    /**
     * 尝试从这一格抽出资源。
     *
     * @param maxAmount 最多抽多少
     * @param transaction 事务上下文
     * @return 实际抽出的量
     */
    long extract(T resource, long maxAmount, TransactionContext transaction);

    /** 这一格是不是空的（没有资源）。 */
    boolean isResourceBlank();

    /** 这一格装的是什么资源。 */
    T getResource();

    /** 当前存量。 */
    long getAmount();

    /** 容量上限。 */
    long getCapacity();

    /**
     * 取这一格背后真正的那个视图：包装类一律转发到它的内层视图。
     *
     * <p>上游默认返回 {@code this}——包装类（过滤/只读等）覆盖它来指回内层。
     */
    default StorageView<T> getUnderlyingView() {
        return this;
    }
}
