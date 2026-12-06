package net.fabricmc.fabric.api.transfer.v1.transaction;

import net.fabricmc.fabric.impl.transfer.transaction.TransactionManagerImpl;

/**
 * 上游 {@code fabric-transfer-api-v1}（Minecraft 1.20.1 的 {@code fabric-api 0.92.2} 里嵌套的
 * {@code fabric-transfer-api-v1-0.92.2.jar}）的 {@code Transaction}。
 *
 * <p><b>依据</b>：该 jar 的 {@code javap -p -s}——五个静态方法（{@code openOuter}、{@code isOpen}、
 * {@code getLifecycle}、{@code openNested(TransactionContext)}、{@code getCurrentUnsafe}）、三个抽象方法
 * （{@code abort}、{@code commit}、{@code close}）、嵌套枚举 {@code Lifecycle}
 * （{@code NONE}、{@code OPEN}、{@code CLOSING}、{@code OUTER_CLOSING}，顺序即 ordinal）。
 *
 * <p><b>语义来源</b>：同版本 {@code sources.jar}。状态机本体在
 * {@link TransactionManagerImpl}：每个线程一个管理器，事务按嵌套深度复用栈里的槽位。
 *
 * <p>实现情况：五个静态方法与三个抽象方法的语义全部落地（抽象方法由管理器实现）；未实现成员：无。
 */
public interface Transaction extends AutoCloseable, TransactionContext {

    /** 开一个最外层事务；同线程上已经有一个开着的最外层事务时抛 {@code IllegalStateException}。 */
    static Transaction openOuter() {
        return TransactionManagerImpl.MANAGERS.get().openOuter();
    }

    /** 当前线程上有没有开着的事务。 */
    static boolean isOpen() {
        return getLifecycle() != Lifecycle.NONE;
    }

    /** 当前线程上最内层事务的生命周期。 */
    static Lifecycle getLifecycle() {
        return TransactionManagerImpl.MANAGERS.get().getLifecycle();
    }

    /**
     * 开一个嵌套事务：父上下文为 {@code null} 时等价于 {@code openOuter()}。
     *
     * <p>上游把这个参数标了可空，行为就是这一句三元式——我们保持同一语义，不额外抛。
     */
    static Transaction openNested(TransactionContext maybeParent) {
        return maybeParent == null ? openOuter() : maybeParent.openNested();
    }

    /** 取当前事务上下文；没有开着的事务时返回 {@code null}（上游语义如此，且标了 {@code @Deprecated}）。 */
    @Deprecated
    static TransactionContext getCurrentUnsafe() {
        return TransactionManagerImpl.MANAGERS.get().getCurrentUnsafe();
    }

    /** 回滚本事务。 */
    void abort();

    /** 提交本事务。 */
    void commit();

    /** 关闭：还是 {@code OPEN} 状态就等价于 {@code abort()}（try-with-resources 靠这条）。 */
    @Override
    void close();

    /** 事务的生命周期。 */
    enum Lifecycle {
        /** 槽位上没有事务。 */
        NONE,
        /** 开着。 */
        OPEN,
        /** 正在跑关闭回调（此时不许再对本事务做操作）。 */
        CLOSING,
        /** 最外层事务正在跑「关闭后」回调。 */
        OUTER_CLOSING
    }
}
