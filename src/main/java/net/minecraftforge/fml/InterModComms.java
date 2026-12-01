package net.minecraftforge.fml;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * 模组之间的「我这边准备好了，你来拿」消息板（对标 {@code net.minecraftforge:fmlcore:1.20.1-47.4.28}
 * 里同名类；方法体、队列形态与**消费即出队**的语义按 {@code javap -p -c} 逐条对齐）。
 *
 * <p>上游语义里有三条容易漏掉、而且漏了就一定会被模组撞上的：
 * <ol>
 *   <li>{@code sendTo} 在接收方**没装**时返回 {@code false} 且不入队——它是模组判断「对方在不在」的依据；</li>
 *   <li>三参数 {@code sendTo} 的发送方取 {@link ModLoadingContext#getActiveContainer()} 的 modid，
 *       不是「调用者类所在模组」（我们按上游同样从上下文取）；</li>
 *   <li>{@code getMessages} 取走的条目会**从队列里移除**（上游的 {@code QueueFilteringSpliterator}
 *       在 {@code accept} 之后调 {@code iterator.remove()}）。所以同一条消息只能被处理一次，
 *       重复调 {@code getMessages} 拿到的是后来的新消息——把它做成「只读快照」会让模组的 IMC 被处理两遍。</li>
 * </ol>
 *
 * <p><b>已实现</b>：{@link #sendTo(String, String, String, Supplier)}、{@link #sendTo(String, String, Supplier)}、
 * {@link #getMessages(String)}、{@link #getMessages(String, Predicate)}、{@link IMCMessage} 全成员。
 * 过滤谓词吃的是 {@code IMCMessage.method}（上游字节码里读的就是这个字段）。
 */
public class InterModComms {

    private static final ConcurrentMap<String, ConcurrentLinkedQueue<IMCMessage>> containerQueues =
            new ConcurrentHashMap<>();

    public InterModComms() {}

    /**
     * 发给 {@code modId} 的某个 {@code method}（不带接收方法名过滤）。
     *
     * <p>发送方记的是当前活动容器（上游同形）。
     */
    public static boolean sendTo(String modId, String method, Supplier<?> thing) {
        if (!ModList.get().isLoaded(modId)) {
            return false;
        }
        containerQueues.computeIfAbsent(modId, ignored -> new ConcurrentLinkedQueue<>())
                .add(new IMCMessage(
                        ModLoadingContext.get().getActiveContainer().getModId(), modId, method, thing));
        return true;
    }

    /**
     * 同 {@link #sendTo(String, String, Supplier)}，但额外记一个 {@code targetMod}（接收方用它再筛一遍）。
     */
    public static boolean sendTo(String senderModId, String modId, String method, Supplier<?> thing) {
        if (!ModList.get().isLoaded(modId)) {
            return false;
        }
        containerQueues.computeIfAbsent(modId, ignored -> new ConcurrentLinkedQueue<>())
                .add(new IMCMessage(senderModId, modId, method, thing));
        return true;
    }

    /** 取 {@code modId} 的消息，按 {@code method} 过滤；**取走的条目出队**（上游同形）。 */
    public static Stream<IMCMessage> getMessages(String modId, Predicate<String> methodFilter) {
        ConcurrentLinkedQueue<IMCMessage> queue = containerQueues.get(modId);
        if (queue == null) {
            return Stream.empty();
        }
        return StreamSupport.stream(new QueueFilteringSpliterator(queue, methodFilter), false);
    }

    /** 取 {@code modId} 的全部消息（上游的谓词是 {@code s -> true}）。 */
    public static Stream<IMCMessage> getMessages(String modId) {
        return getMessages(modId, method -> true);
    }

    /**
     * 一条 IMC 消息（上游 record 四个分量，顺序 {@code senderModId, modId, method, messageSupplier}）。
     *
     * <p>{@code getMessageSupplier()} 的泛型形态也照抄：上游是 {@code <T> Supplier<T>}，
     * 调用方按自己的类型接，擦除后是 {@code Supplier}。
     */
    public record IMCMessage(String senderModId, String modId, String method, Supplier<?> messageSupplier) {

        public String getSenderModId() {
            return senderModId;
        }

        public String getModId() {
            return modId;
        }

        public String getMethod() {
            return method;
        }

        @SuppressWarnings("unchecked")
        public <T> Supplier<T> getMessageSupplier() {
            return (Supplier<T>) messageSupplier;
        }

        @Override
        public String toString() {
            return "IMCMessage[from " + senderModId + " to " + modId + " method " + method + "]";
        }
    }

    /**
     * 上游同名的迭代器式切分器：匹配到的消息 {@code accept} 之后立刻 {@code remove}（消费即出队）。
     */
    private static final class QueueFilteringSpliterator implements java.util.Spliterator<IMCMessage> {

        private final ConcurrentLinkedQueue<IMCMessage> queue;
        private final java.util.Iterator<IMCMessage> iterator;
        private final Predicate<String> methodFilter;

        QueueFilteringSpliterator(ConcurrentLinkedQueue<IMCMessage> queue, Predicate<String> methodFilter) {
            this.queue = queue;
            this.iterator = queue.iterator();
            this.methodFilter = methodFilter;
        }

        @Override
        public boolean tryAdvance(java.util.function.Consumer<? super IMCMessage> action) {
            while (iterator.hasNext()) {
                IMCMessage message = iterator.next();
                if (methodFilter.test(message.method())) {
                    action.accept(message);
                    iterator.remove();
                    return true;
                }
            }
            return false;
        }

        @Override
        public void forEachRemaining(java.util.function.Consumer<? super IMCMessage> action) {
            while (tryAdvance(action)) {
                // 逐条消费，直到取空
            }
        }

        @Override
        public java.util.Spliterator<IMCMessage> trySplit() {
            return null;
        }

        @Override
        public long estimateSize() {
            return queue.size();
        }

        @Override
        public int characteristics() {
            return java.util.Spliterator.NONNULL;
        }
    }
}
