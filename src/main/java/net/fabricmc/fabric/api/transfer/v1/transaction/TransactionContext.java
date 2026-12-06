package net.fabricmc.fabric.api.transfer.v1.transaction;

/**
 * 上游 {@code fabric-transfer-api-v1}（Minecraft 1.20.1 的 {@code fabric-api 0.92.2} 里嵌套的
 * {@code fabric-transfer-api-v1-0.92.2.jar}）的 {@code TransactionContext}。
 *
 * <p><b>依据</b>：该 jar 的 {@code javap -p -s}——五个抽象方法（{@code openNested}、{@code nestingDepth}、
 * {@code getOpenTransaction(int)}、{@code addCloseCallback}、{@code addOuterCloseCallback}）与三个嵌套类型
 * {@code CloseCallback}、{@code OuterCloseCallback}、{@code Result}（枚举，常量顺序
 * {@code ABORTED}、{@code COMMITTED}，另有两个判定方法）。
 *
 * <p><b>语义来源</b>：同版本 {@code sources.jar}。实现由 {@code TransactionManagerImpl} 提供。
 *
 * <p>实现情况：接口本身只有声明，全部由 {@code TransactionManagerImpl} 实现；未实现成员：无。
 */
public interface TransactionContext {

    /**
     * 开一个嵌套事务。
     *
     * @throws IllegalStateException 不在开这个事务的线程上调用、或它不是当前事务、或它已经关闭
     */
    Transaction openNested();

    /** 嵌套深度：{@code openOuter()} 开的那个是 0，它的子事务是 1，依此类推。 */
    int nestingDepth();

    /**
     * 取指定嵌套深度的那个事务。
     *
     * @param nestingDepth 查询的深度
     * @throws IndexOutOfBoundsException 该深度上没有开着的事务
     */
    Transaction getOpenTransaction(int nestingDepth);

    /** 登记一个「本事务关闭时」的回调；后登记的**先**运行。 */
    void addCloseCallback(CloseCallback closeCallback);

    /** 登记一个「最外层事务关闭之后」的回调；后登记的**先**运行。 */
    void addOuterCloseCallback(OuterCloseCallback outerCloseCallback);

    /** 事务关闭时调用的回调。 */
    @FunctionalInterface
    interface CloseCallback {

        /**
         * 事务关闭时做事。
         *
         * @param transaction 刚关闭的事务（只允许调 {@code nestingDepth}、{@code getOpenTransaction}、
         *                    {@code addOuterCloseCallback}；父事务上还允许 {@code addCloseCallback}）
         * @param result      这个事务的结果：提交了还是回滚了
         */
        void onClose(TransactionContext transaction, Result result);
    }

    /** 最外层事务关闭之后调用的回调。 */
    @FunctionalInterface
    interface OuterCloseCallback {

        /** 最外层事务关闭之后做事。 */
        void afterOuterClose(Result result);
    }

    /** 事务操作的结果。 */
    enum Result {
        ABORTED,
        COMMITTED;

        /** 是否回滚了。 */
        public boolean wasAborted() {
            return this == ABORTED;
        }

        /** 是否提交了。 */
        public boolean wasCommitted() {
            return this == COMMITTED;
        }
    }
}
