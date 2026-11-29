package dev.unimute.host;

import dev.unimute.adapt.event.EventKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 宿主的事件派发器：订阅真的挂在表上，派发真的走到监听器。
 *
 * <p>三条口径：
 * <ul>
 *   <li>事件类型只认能力白名单（{@link EventKind}）。白名单之外没有种类，因此订阅进来必然是缺口拒绝，
 *       而不是「静默忽略一条我们不懂的事件」；</li>
 *   <li>监听器解析不出来（例如扫描只给出「某个类的 {@code <clinit>} 里的 lambda」）不隐藏：订阅仍然登记，
 *       但派发时记录 {@code EVENT_LISTENER_UNRESOLVED}，让缺口在报告里看得见；</li>
 *   <li>监听器自己抛异常 → {@code EVENT_DISPATCH_FAILED}（MOD_DEFECT），同一事件的其它监听器照常派发，
 *       失败逐条收集而不是中断整轮。</li>
 * </ul>
 *
 * <p>派发顺序固定为 (事件类型名, 模组标识, 回调类名, 回调方法名)，与登记顺序无关。
 */
public final class HostEvents {

    /** 一条已登记的订阅：事件类型、归属模组、回调的两个静态事实。 */
    public record Subscription(EventKind kind, String modId, String callbackClass, String callbackMethod) {

        public Subscription {
            Objects.requireNonNull(kind, "subscription.kind");
            requireText(modId, "subscription.modId");
            requireText(callbackClass, "subscription.callbackClass");
            requireText(callbackMethod, "subscription.callbackMethod");
        }

        public String key() {
            return kind.key() + "|" + modId + "|" + callbackClass + "|" + callbackMethod;
        }
    }

    /** 订阅结论：登记成功、重复登记、或带码拒绝。 */
    public sealed interface Result {
        record Subscribed(Subscription subscription) implements Result {}

        record Duplicate(Subscription existing) implements Result {}

        record Rejected(HostFailure failure) implements Result {}
    }

    /**
     * 一次派发的结果，三栏分开：
     * <ul>
     *   <li>{@code delivered}：真的调用成功；</li>
     *   <li>{@code unresolved}：只有声明、宿主还接不到监听器（能力缺口，记进报告，不判模组缺陷）；</li>
     *   <li>{@code failures}：监听器自己抛异常（模组缺陷，会导致整包拒绝）。</li>
     * </ul>
     * 把「宿主没接上」与「模组自己炸了」混成一栏，会让缺口被算成模组缺陷——那是误杀。
     */
    public record Dispatch(
            List<Subscription> delivered, List<Subscription> unresolved, List<HostFailure> failures) {

        public Dispatch {
            delivered = List.copyOf(delivered);
            unresolved = List.copyOf(unresolved);
            failures = List.copyOf(failures);
        }

        public boolean clean() {
            return failures.isEmpty();
        }
    }

    /** 监听器解析的两种结论：接上了，或者接不上并说明理由。没有第三种（null 被取消）。 */
    public sealed interface Resolution {
        record Bound(Listener listener) implements Resolution {}

        record Unresolved(String reason) implements Resolution {

            public Unresolved {
                if (reason == null || reason.isBlank()) {
                    throw new IllegalArgumentException("接不上的理由不得为空白：缺口要能被人看懂");
                }
            }
        }
    }

    /**
     * 监听器解析：把「回调类 + 回调方法」变成一个可调用的对象或一条明确的缺口理由。
     *
     * <p>{@link Resolution.Unresolved} 的订阅仍留在表上，派发时按 {@code EVENT_LISTENER_UNRESOLVED}
     * 记进报告的缺口栏，绝不用空操作假装调用过。
     */
    @FunctionalInterface
    public interface ListenerResolver {
        Resolution resolve(String modId, String callbackClass, String callbackMethod);
    }

    /** 一个可调用的监听器：收到事件对象后执行回调。 */
    @FunctionalInterface
    public interface Listener {
        void onEvent(Object event) throws Exception;
    }

    private final Map<EventKind, Set<Subscription>> subscriptions = new EnumMap<>(EventKind.class);
    /** live 通道：运行期交进来的监听器对象本身，键是 {@link Subscription#key()}。 */
    private final Map<String, LiveListener> live = new java.util.LinkedHashMap<>();
    private final ListenerResolver resolver;

    /**
     * 运行期订阅：不靠「回调类 + 回调方法」这种源码级描述，直接存模组交进来的对象。
     *
     * <p>真实制品里 lambda 与匿名类的形状千变万化，靠字符串描述只能猜；订阅登记发生在模组调用
     * {@code register(listener)} 的那一刻，那就把那个对象本身留下来，派发时直接调用。
     */
    public record LiveListener(String handle, String method, Object listener) {

        public LiveListener {
            requireText(handle, "live.handle");
            requireText(method, "live.method");
            Objects.requireNonNull(listener, "live.listener");
        }
    }

    public HostEvents(ListenerResolver resolver) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
    }

    public Result subscribe(String modId, EventKind kind, String callbackClass, String callbackMethod) {
        Objects.requireNonNull(modId, "modId");
        if (kind == null) {
            return new Result.Rejected(HostFailure.refuseLoaderGap(
                    "host-events",
                    "EVENT_TYPE_UNSUPPORTED",
                    "CLS-004",
                    modId,
                    "模组 " + modId + " 订阅了宿主没有的事件类型：宿主只有 " + EventKind.byKey().keySet() + " 六种"));
        }
        Subscription subscription = new Subscription(kind, modId, callbackClass, callbackMethod);
        Set<Subscription> table = subscriptions.computeIfAbsent(kind, key -> new LinkedHashSet<>());
        for (Subscription existing : table) {
            if (existing.key().equals(subscription.key())) {
                return new Result.Duplicate(existing);
            }
        }
        table.add(subscription);
        return new Result.Subscribed(subscription);
    }

    /**
     * 运行期订阅一条：登记成与声明式订阅同一种 {@link Subscription}，因此报告与计数口径完全一致。
     *
     * @param listener 模组交进来的监听器对象；识别不出可调用方法的形状时按缺口拒绝，不假装登记成功
     */
    public Result subscribeLive(EventKind kind, String modId, Object listener) {
        Objects.requireNonNull(modId, "modId");
        Objects.requireNonNull(listener, "listener");
        if (kind == null) {
            return new Result.Rejected(HostFailure.refuseLoaderGap(
                    "host-events",
                    "EVENT_TYPE_UNSUPPORTED",
                    "CLS-004",
                    modId,
                    "模组 " + modId + " 订阅了宿主没有的事件类型：宿主只有 " + EventKind.byKey().keySet() + " 六种"));
        }
        java.lang.reflect.Method callable = callableMethodOf(listener);
        if (callable == null) {
            return new Result.Rejected(HostFailure.refuseLoaderGap(
                    "host-events",
                    "EVENT_LISTENER_UNRESOLVED",
                    "CLS-004",
                    modId,
                    "模组 " + modId + " 交给事件的监听器 " + listener.getClass().getName()
                            + " 没有可调用的单参方法，宿主无法派发"));
        }
        Result subscribed = subscribe(modId, kind, listener.getClass().getName(), callable.getName());
        if (subscribed instanceof Result.Subscribed subscribedOne) {
            live.put(
                    subscribedOne.subscription().key(),
                    new LiveListener(listener.getClass().getName(), callable.getName(), listener));
        }
        return subscribed;
    }

    /**
     * 监听器对象上唯一的单参方法：lambda 与匿名类都只有一个，接口的默认方法不算。
     *
     * @return 找不到时返回 {@code null}，由调用方按缺口拒绝
     */
    static java.lang.reflect.Method callableMethodOf(Object listener) {
        for (java.lang.reflect.Method method : listener.getClass().getDeclaredMethods()) {
            if (method.getParameterCount() == 1 && !method.isSynthetic()) {
                method.trySetAccessible();
                return method;
            }
        }
        for (java.lang.reflect.Method method : listener.getClass().getMethods()) {
            if (method.getParameterCount() == 1 && method.getDeclaringClass() != Object.class) {
                method.trySetAccessible();
                return method;
            }
        }
        return null;
    }

    /**
     * 派发一次事件。
     *
     * @param event 事件对象；监听器拿到的是同一个对象，宿主不加工也不复制
     */
    public Dispatch fire(EventKind kind, Object event) {
        Objects.requireNonNull(kind, "kind");
        List<Subscription> ordered = new ArrayList<>(subscriptions.getOrDefault(kind, Set.of()));
        ordered.sort(Comparator.comparing(Subscription::modId)
                .thenComparing(Subscription::callbackClass)
                .thenComparing(Subscription::callbackMethod));
        List<Subscription> delivered = new ArrayList<>();
        List<Subscription> unresolved = new ArrayList<>();
        List<HostFailure> failures = new ArrayList<>();
        for (Subscription subscription : ordered) {
            LiveListener liveListener = live.get(subscription.key());
            if (liveListener != null) {
                try {
                    callLive(liveListener, event);
                    delivered.add(subscription);
                } catch (RuntimeException | LinkageError thrown) {
                    failures.add(HostFailure.refuseModDefect(
                            subscription.modId(),
                            "EVENT_DISPATCH_FAILED",
                            "CLS-022",
                            "监听器 " + liveListener.handle() + "#" + liveListener.method() + " 处理 "
                                    + kind.key() + " 时抛出 " + thrown.getClass().getName() + ": "
                                    + thrown.getMessage(),
                            List.of("event/" + kind.key() + "#" + liveListener.handle())));
                }
                continue;
            }
            Resolution resolution = resolver.resolve(
                    subscription.modId(), subscription.callbackClass(), subscription.callbackMethod());
            if (resolution instanceof Resolution.Unresolved) {
                unresolved.add(subscription);
                continue;
            }
            Listener listener = ((Resolution.Bound) resolution).listener();
            try {
                listener.onEvent(event);
                delivered.add(subscription);
            } catch (RuntimeException | LinkageError thrown) {
                failures.add(HostFailure.refuseModDefect(
                        subscription.modId(),
                        "EVENT_DISPATCH_FAILED",
                        "CLS-022",
                        "监听器 " + subscription.callbackClass() + "#" + subscription.callbackMethod()
                                + " 处理 " + kind.key() + " 时抛出 " + thrown.getClass().getName() + ": "
                                + thrown.getMessage(),
                        List.of("event/" + kind.key() + "#" + subscription.callbackClass())));
            } catch (Exception thrown) {
                failures.add(HostFailure.refuseModDefect(
                        subscription.modId(),
                        "EVENT_DISPATCH_FAILED",
                        "CLS-022",
                        "监听器 " + subscription.callbackClass() + "#" + subscription.callbackMethod()
                                + " 处理 " + kind.key() + " 时抛出 " + thrown.getClass().getName() + ": "
                                + thrown.getMessage(),
                        List.of("event/" + kind.key() + "#" + subscription.callbackClass())));
            }
        }
        return new Dispatch(delivered, unresolved, failures);
    }

    /** 调用运行期监听器：一个参数，事件对象原样传进去。 */
    private static void callLive(LiveListener liveListener, Object event) {
        java.lang.reflect.Method callable = callableMethodOf(liveListener.listener());
        if (callable == null) {
            throw new IllegalStateException("运行期监听器 " + liveListener.handle() + " 在派发时已没有可调用方法");
        }
        try {
            callable.invoke(liveListener.listener(), event);
        } catch (java.lang.reflect.InvocationTargetException thrown) {
            Throwable cause = thrown.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof LinkageError broken) {
                throw broken;
            }
            throw new IllegalStateException(cause == null ? "监听器抛出未知异常" : cause.getMessage(), cause);
        } catch (IllegalAccessException refused) {
            throw new IllegalStateException("运行期监听器无法反射调用: " + refused.getMessage(), refused);
        }
    }

    /** 某一事件类型上的全部订阅，按固定顺序。 */
    public List<Subscription> subscriptions(EventKind kind) {
        List<Subscription> ordered = new ArrayList<>(subscriptions.getOrDefault(kind, Set.of()));
        ordered.sort(Comparator.comparing(Subscription::modId)
                .thenComparing(Subscription::callbackClass)
                .thenComparing(Subscription::callbackMethod));
        return List.copyOf(ordered);
    }

    public int size() {
        int total = 0;
        for (Set<Subscription> table : subscriptions.values()) {
            total += table.size();
        }
        return total;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Subscription 字段不得为空: " + field);
        }
    }
}
