package net.fabricmc.fabric.api.transfer.v1.transaction.base;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;

/**
 * 上游 {@code fabric-transfer-api-v1}（Minecraft 1.20.1 的 {@code fabric-api 0.92.2} 里嵌套的
 * {@code fabric-transfer-api-v1-0.92.2.jar}）的 {@code SnapshotParticipant}。
 *
 * <p><b>依据</b>：该 jar 的 {@code javap -p -s}——实现 {@code TransactionContext$CloseCallback} 与
 * {@code TransactionContext$OuterCloseCallback} 两个接口；一个私有字段 {@code List<T> snapshots}；
 * 成员为公开构造器、{@code createSnapshot}/{@code readSnapshot}（抽象、protected）、
 * {@code releaseSnapshot}/{@code onFinalCommit}（默认空实现、protected）、
 * {@code updateSnapshots}/{@code onClose}/{@code afterOuterClose}（公开）。
 *
 * <p><b>语义来源</b>：同版本 {@code sources.jar}，逐段移植。快照按**嵌套深度**存放在同一个列表里：
 * 深一层的新事务要自己再存一份，子事务提交时若上一层还没有快照，就把这份快照往上挪一层并重新登记回调——
 * 这样「父事务提交、子事务已提交」时不必重复回读，而「父事务回滚」时仍能退回到最初的状态。
 *
 * <p><b>注意</b>：这个类**不会**替调用方调 {@code markDirty()}，那是 {@link #onFinalCommit()} 的事，
 * 子类必须自己覆盖。
 *
 * <p>实现情况：全部成员实现；未实现成员：无。
 */
public abstract class SnapshotParticipant<T>
        implements TransactionContext.CloseCallback, TransactionContext.OuterCloseCallback {

    private final List<T> snapshots = new ArrayList<>();

    /** 造一份当前状态的快照，<b>不许返回 null</b>（返回 null 会抛 {@code NullPointerException}）。 */
    protected abstract T createSnapshot();

    /** 回滚到某份快照。 */
    protected abstract void readSnapshot(T snapshot);

    /** 快照用完了，可以缓存或丢掉。 */
    protected void releaseSnapshot(T snapshot) {
    }

    /** 最外层事务提交成功之后的动作（{@code markDirty()}、邻居更新这类不可撤销的事放这里）。 */
    protected void onFinalCommit() {
    }

    /**
     * 在即将修改自身状态之前调用：保证本事务深度的快照已经存好，并登记好关闭回调。
     */
    public void updateSnapshots(TransactionContext transaction) {
        // 上游注释：先把列表撑到够深。
        while (snapshots.size() <= transaction.nestingDepth()) {
            snapshots.add(null);
        }

        if (snapshots.get(transaction.nestingDepth()) == null) {
            T snapshot = createSnapshot();
            Objects.requireNonNull(snapshot, "Snapshot may not be null!");

            snapshots.set(transaction.nestingDepth(), snapshot);
            transaction.addCloseCallback(this);
        }
    }

    @Override
    public void onClose(TransactionContext transaction, TransactionContext.Result result) {
        T snapshot = snapshots.set(transaction.nestingDepth(), null);

        if (result.wasAborted()) {
            readSnapshot(snapshot);
            releaseSnapshot(snapshot);
        } else if (transaction.nestingDepth() > 0) {
            if (snapshots.get(transaction.nestingDepth() - 1) == null) {
                // 上一层还没有快照：把这份挪上去，并在那一层登记回调。
                snapshots.set(transaction.nestingDepth() - 1, snapshot);
                transaction.getOpenTransaction(transaction.nestingDepth() - 1).addCloseCallback(this);
            } else {
                releaseSnapshot(snapshot);
            }
        } else {
            releaseSnapshot(snapshot);
            transaction.addOuterCloseCallback(this);
        }
    }

    @Override
    public void afterOuterClose(TransactionContext.Result result) {
        // 上游注释：这里的结果必然是 COMMITTED——只有外层事务成功关闭时才会被登记。
        onFinalCommit();
    }
}
