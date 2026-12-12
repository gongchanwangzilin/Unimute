package net.fabricmc.fabric.impl.transfer.transaction;

import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.fabricmc.fabric.api.transfer.v1.transaction.TransactionContext;

/**
 * 上游 {@code fabric-transfer-api-v1}（Minecraft 1.20.1 的 {@code fabric-api 0.92.2} 里嵌套的
 * {@code fabric-transfer-api-v1-0.92.2.jar}）的 {@code TransactionManagerImpl}。
 *
 * <p><b>依据</b>：该 jar 的 {@code javap -p -s}——公开字段 {@code MANAGERS}（{@code ThreadLocal}）、
 * 私有字段 {@code thread}/{@code stack}/{@code outerCloseCallbacks}/{@code currentDepth = -1}、
 * 公开成员 {@code isOpen}/{@code openOuter}/{@code getCurrentUnsafe}/{@code getLifecycle}、
 * 包私有的 {@code open()}/{@code validateCurrentThread()}，以及内部类 {@code TransactionImpl}。
 *
 * upstream: fabric-transfer-api-v1-0.92.2 net/fabricmc/fabric/impl/transfer/transaction/TransactionManagerImpl.java
 * —— 关闭回调里那两个 catch 是上游刻意保留的：**回调抛异常不许把事务管理器的全局状态带坏**，
 * 所以先把异常攒起来、状态推完、最后一起抛。这行凭据是静态检查对它们的唯一放行依据。
 *
 * <p><b>不许把这个「攒完再抛」改成「第一个异常就停」（fail-fast）</b>：停在第一个异常上，后面那些参与者
 * 收不到关闭通知，它们的状态就停在半路——事务没提交、也没回滚，那是比「晚一点抛」严重得多的静默错。
 * 这里的顺序是「推完深度与 lifecycle → 清回调表 → 抛第一个异常（其余 {@code addSuppressed}）」。
 *
 * <p><b>语义来源</b>：同版本 {@code sources.jar}，逐段移植。
 *
 * <p>为什么每个线程一个管理器：上游语义是「事务只在开它的线程上有效」，跨线程使用直接抛。用
 * {@code ThreadLocal} 而不是「一张全局表 + 线程校验」是上游的选择，我们照抄——全局表会让
 * 「另一个线程读到了别人开的事务」变成可能的形态，而它现在只能是异常。
 *
 * <p>实现情况：全部成员实现；未实现成员：无。
 */
public class TransactionManagerImpl {

    /** 每个线程一个管理器。 */
    public static final ThreadLocal<TransactionManagerImpl> MANAGERS = ThreadLocal.withInitial(TransactionManagerImpl::new);

    private final Thread thread = Thread.currentThread();
    private final List<TransactionImpl> stack = new ArrayList<>();
    private final List<TransactionContext.OuterCloseCallback> outerCloseCallbacks = new ArrayList<>();
    private int currentDepth = -1;

    /** 当前线程上有没有开着的事务。 */
    public boolean isOpen() {
        return currentDepth > -1;
    }

    /** 开一个最外层事务；已经有一个开着的时候抛，而不是悄悄嵌一层。 */
    public Transaction openOuter() {
        if (isOpen()) {
            throw new IllegalStateException("An outer transaction is already active on this thread.");
        }

        return open();
    }

    /** 取当前事务；没有就返回 {@code null}，正在跑关闭回调时抛（那时「当前事务」没有意义）。 */
    public TransactionContext getCurrentUnsafe() {
        if (currentDepth == -1) {
            return null;
        } else if (stack.get(currentDepth).lifecycle == Transaction.Lifecycle.OPEN) {
            return stack.get(currentDepth);
        } else {
            throw new IllegalStateException("May not call getCurrentUnsafe() from a close callback.");
        }
    }

    /** 开一个新事务（外层或嵌套），不做任何状态检查——检查在调用方那一侧。 */
    Transaction open() {
        currentDepth++;

        if (stack.size() == currentDepth) {
            stack.add(new TransactionImpl(currentDepth));
        }

        TransactionImpl current = stack.get(currentDepth);
        current.lifecycle = Transaction.Lifecycle.OPEN;
        return current;
    }

    /** 事务只在开它的线程上有效：换线程一律抛，且消息里写清两个线程名。 */
    void validateCurrentThread() {
        if (Thread.currentThread() != thread) {
            String errorMessage = String.format(
                    "Attempted to access transaction state from thread %s, but this transaction is only valid on thread %s.",
                    Thread.currentThread().getName(),
                    thread.getName());
            throw new IllegalStateException(errorMessage);
        }
    }

    /** 当前线程最内层事务的生命周期；没有事务时是 {@code NONE}。 */
    public Transaction.Lifecycle getLifecycle() {
        if (currentDepth == -1) {
            return Transaction.Lifecycle.NONE;
        } else {
            return stack.get(currentDepth).lifecycle;
        }
    }

    /** 栈里的一层：同一个深度会被反复复用，所以 {@code lifecycle} 是可变字段。 */
    private class TransactionImpl implements Transaction {

        final int nestingDepth;
        final List<TransactionContext.CloseCallback> closeCallbacks = new ArrayList<>();
        Lifecycle lifecycle = Lifecycle.NONE;

        TransactionImpl(int nestingDepth) {
            this.nestingDepth = nestingDepth;
        }

        void validateCurrentTransaction() {
            validateCurrentThread();

            if (currentDepth == -1 || stack.get(currentDepth) != this) {
                String errorMessage = String.format(
                        "Transaction function was called on a transaction with depth %d, but the current transaction has depth %d.",
                        nestingDepth,
                        currentDepth);
                throw new IllegalStateException(errorMessage);
            }
        }

        private void validateOpen() {
            if (lifecycle != Lifecycle.OPEN) {
                throw new IllegalStateException("Transaction operation cannot be applied to a closed transaction.");
            }
        }

        @Override
        public Transaction openNested() {
            validateCurrentTransaction();
            validateOpen();
            return open();
        }

        private void close(TransactionContext.Result result) {
            validateCurrentTransaction();
            validateOpen();
            // 先挡住后续操作，再跑回调。
            lifecycle = Lifecycle.CLOSING;

            // 上游注释：回调抛出的异常不许把管理器的全局状态带坏，所以每一条都兜住、最后一起抛。
            RuntimeException closeException = null;

            for (int i = closeCallbacks.size() - 1; i >= 0; i--) {
                try {
                    closeCallbacks.get(i).onClose(this, result);
                } catch (Exception exception) {
                    if (closeException == null) {
                        closeException = new RuntimeException(
                                "Encountered an exception while invoking a transaction close callback.", exception);
                    } else {
                        closeException.addSuppressed(exception);
                    }
                }
            }

            closeCallbacks.clear();

            if (currentDepth == 0) {
                lifecycle = Lifecycle.OUTER_CLOSING;

                for (int i = outerCloseCallbacks.size() - 1; i >= 0; i--) {
                    try {
                        outerCloseCallbacks.get(i).afterOuterClose(result);
                    } catch (Exception exception) {
                        if (closeException == null) {
                            closeException = new RuntimeException(
                                    "Encountered an exception while invoking a transaction outer close callback.", exception);
                        } else {
                            closeException.addSuppressed(exception);
                        }
                    }
                }

                outerCloseCallbacks.clear();
            }

            // 只有这一步会让 openOuter 重新可用。
            currentDepth--;
            lifecycle = Lifecycle.NONE;

            if (closeException != null) {
                throw closeException;
            }
        }

        @Override
        public void abort() {
            close(TransactionContext.Result.ABORTED);
        }

        @Override
        public void commit() {
            close(TransactionContext.Result.COMMITTED);
        }

        @Override
        public void close() {
            // 本线程上开着事务、且这个事务自己还是 OPEN：等价于 abort（try-with-resources 走这里）。
            if (isOpen() && lifecycle == Lifecycle.OPEN) {
                abort();
            }
        }

        @Override
        public int nestingDepth() {
            validateCurrentThread();
            return nestingDepth;
        }

        @Override
        public Transaction getOpenTransaction(int requestedDepth) {
            validateCurrentThread();

            if (requestedDepth < 0) {
                throw new IndexOutOfBoundsException("Nesting depth may not be negative.");
            }

            if (requestedDepth > currentDepth) {
                throw new IndexOutOfBoundsException("There is no open transaction for nesting depth " + requestedDepth);
            }

            TransactionImpl transaction = stack.get(requestedDepth);
            transaction.validateOpen();
            return transaction;
        }

        @Override
        public void addCloseCallback(TransactionContext.CloseCallback closeCallback) {
            validateCurrentThread();
            validateOpen();
            closeCallbacks.add(closeCallback);
        }

        @Override
        public void addOuterCloseCallback(TransactionContext.OuterCloseCallback outerCloseCallback) {
            validateCurrentThread();
            // 上游注释：这里**不**调 validateOpen——关闭回调里登记「关闭后动作」是合法用法；
            // 靠深度判据挡住「本线程根本没有事务」的情形，深度只在 close 的最后一步才变成 -1。
            if (currentDepth == -1) {
                throw new IllegalStateException("There is no open transaction on this thread.");
            }

            outerCloseCallbacks.add(outerCloseCallback);
        }

        @Override
        public String toString() {
            return "Transaction[depth=%d, lifecycle=%s, thread=%s]"
                    .formatted(nestingDepth, lifecycle.name(), thread.getName());
        }
    }
}
