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
 *       失败逐条收集而不是中断整轮。<b>但这条只在荷载完整时成立</b>：事件对象里缺协作对象（我们这条路径上
 *       没有服务端/玩家实例）时，同一个异常进 {@code incomplete} 栏，按我方缺口记——见 {@link #fire} 的重载。</li>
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
     * 一次派发的结果，四栏分开：
     * <ul>
     *   <li>{@code delivered}：真的调用成功；</li>
     *   <li>{@code unresolved}：只有声明、宿主还接不到监听器（能力缺口，记进报告，不判模组缺陷）；</li>
     *   <li>{@code failures}：监听器自己抛异常，而<strong>我们是带着完整事件对象派发的</strong>（模组缺陷，会导致整包拒绝）；</li>
     *   <li>{@code incomplete}：监听器抛异常，但这一派的荷载本来就不全（例如服务端实例在我们这条路径上不存在）。
     *       这些不能记成模组缺陷：分不出「它自己写坏了」与「它依赖的东西我们没给」，而把我们的缺口算到模组头上，
     *       玩家会去找模组作者，作者会说不是他的问题——两边都输。</li>
     * </ul>
     * 把「宿主没接上」「我们给的东西不全」与「模组自己炸了」混成一栏，会让缺口被算成模组缺陷——那是误杀。
     */
    /**
     * 构造不出事件对象时的那一次派发：**一个监听器都不调**，全部记「荷载不全」。
     *
     * <p>为什么不是「递一个标记串」。模组的监听器形参是 {@code ServerStartingEvent} 这类具体类，
     * 递一个 {@code String} 过去，模组第一行 {@code event.getServer()} 就会 {@code ClassCastException}/
     * {@code NoSuchMethodError}——那是我们编的事实，而且崩溃栈会把这一帧指给我们。同理也不许造一个
     * 「能跑但没有行为」的占位服务端：模组会在那上面做真实操作，炸在离根因十万八千里的地方。
     *
     * <p>三结局因此是：做了（{@code delivered} +1）/ 不能做（{@code incomplete} 逐条 + 摘要打印）/
     * 做了一部分（同一次派发里两者都有）。「递个假对象让它自己崩」不是合法结局。
     */
    public Dispatch skip(EventKind kind, String reason) {
        List<Incomplete> incomplete = new ArrayList<>();
        for (Subscription subscription : subscriptions.getOrDefault(kind, Set.of())) {
            incomplete.add(new Incomplete(GAP_DISPATCH_INCOMPLETE, subscription, reason));
        }
        return new Dispatch(List.of(), List.of(), List.of(), incomplete);
    }

    public record Dispatch(
            List<Subscription> delivered,
            List<Subscription> unresolved,
            List<HostFailure> failures,
            List<Incomplete> incomplete) {

        public Dispatch {
            delivered = List.copyOf(delivered);
            unresolved = List.copyOf(unresolved);
            failures = List.copyOf(failures);
            incomplete = List.copyOf(incomplete);
        }

        /** 荷载完整的那一次派发：没有 {@code incomplete} 栏。 */
        public Dispatch(
                List<Subscription> delivered, List<Subscription> unresolved, List<HostFailure> failures) {
            this(delivered, unresolved, failures, List.of());
        }
    }

    /**
     * 「这一派没做到」的缺口码：本路径没有能触发它的协作对象，或事件对象根本构造不出。
     *
     * <p>派发台账（{@link Incomplete#code()}）与缺口台账（{@code HostRunner} 的 gap 行）都用这一个常量：
     * 同一件事两处各写一份字面量，迟早一处改了另一处没改，报表按码汇总就分成两个码。
     */
    public static final String GAP_DISPATCH_INCOMPLETE =
            dev.unimute.failure.CapabilityGapCodes.Code.EVENT_DISPATCH_INCOMPLETE.code();

    /**
     * 一条「这次派发没做到」的记录。
     *
     * <p>{@code code} 与缺口台账那一侧**是同一个常量**（{@link HostEvents#GAP_DISPATCH_INCOMPLETE}）：
     * 同一个事实在两处各记一次时，只要有一处把可聚合的那半（码）丢了，报表按码汇总就对不上，
     * 读者只能去 {@code detail} 里抠字符串——抠字符串等于把行文变成契约，改一个字就红。
     *
     * @param code 缺口码（已登记/共用同一个常量，不许在产出点写字面量）
     * @param subscription 出事的订阅
     * @param detail 人读的原文（异常类名与消息，或我们为什么没派发），进缺口台账供复核
     */
    public record Incomplete(String code, Subscription subscription, String detail) {

        public Incomplete {
            Objects.requireNonNull(code, "incomplete.code");
            if (code.isBlank()) {
                throw new IllegalArgumentException("缺口码不得为空白：空串在报表里会变成「未登记码」，那条缺口就从统计里消失了");
            }
            Objects.requireNonNull(subscription, "incomplete.subscription");
            if (detail == null || detail.isBlank()) {
                throw new IllegalArgumentException("荷载不全的异常详情不得为空白");
            }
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
                    dev.unimute.failure.CapabilityGapCodes.Code.EVENT_TYPE_UNSUPPORTED.code(),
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
                    dev.unimute.failure.CapabilityGapCodes.Code.EVENT_TYPE_UNSUPPORTED.code(),
                    "CLS-004",
                    modId,
                    "模组 " + modId + " 订阅了宿主没有的事件类型：宿主只有 " + EventKind.byKey().keySet() + " 六种"));
        }
        java.lang.reflect.Method callable = callableMethodOf(listener);
        if (callable == null) {
            return new Result.Rejected(HostFailure.refuseLoaderGap(
                    "host-events",
                    dev.unimute.failure.CapabilityGapCodes.Code.EVENT_LISTENER_UNRESOLVED.code(),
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
     * 派发一次事件，荷载按**完整**处理。
     *
     * @param event 事件对象；监听器拿到的是同一个对象，宿主不加工也不复制
     */
    public Dispatch fire(EventKind kind, Object event) {
        return fire(kind, event, true);
    }

    /**
     * 派发一次事件。
     *
     * @param event 事件对象；监听器拿到的是同一个对象，宿主不加工也不复制
     * @param payloadComplete 这一派的荷载是否完整，也就是监听器可能依赖的协作对象（服务端实例、玩家实例）
     *        是否都在事件对象里。为 {@code false} 时监听器抛出的异常进 {@link Dispatch#incomplete()}：
     *        那种情形下我们分不出「它自己写坏了」与「它依赖的东西我们没给」，按我方缺口记，
     *        绝不记成模组缺陷
     */
    public Dispatch fire(EventKind kind, Object event, boolean payloadComplete) {
        Objects.requireNonNull(kind, "kind");
        List<Subscription> ordered = new ArrayList<>(subscriptions.getOrDefault(kind, Set.of()));
        ordered.sort(Comparator.comparing(Subscription::modId)
                .thenComparing(Subscription::callbackClass)
                .thenComparing(Subscription::callbackMethod));
        List<Subscription> delivered = new ArrayList<>();
        List<Subscription> unresolved = new ArrayList<>();
        List<HostFailure> failures = new ArrayList<>();
        List<Incomplete> incomplete = new ArrayList<>();
        for (Subscription subscription : ordered) {
            LiveListener liveListener = live.get(subscription.key());
            if (liveListener != null) {
                try {
                    callLive(liveListener, event);
                    delivered.add(subscription);
                } catch (RuntimeException | LinkageError thrown) {
                    refuseDispatch(liveListener.handle() + "#" + liveListener.method(), kind,
                            subscription, thrown, payloadComplete, failures, incomplete);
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
            String label = subscription.callbackClass() + "#" + subscription.callbackMethod();
            try {
                listener.onEvent(event);
                delivered.add(subscription);
            } catch (RuntimeException | LinkageError thrown) {
                refuseDispatch(label, kind, subscription, thrown, payloadComplete, failures, incomplete);
            } catch (Exception thrown) {
                refuseDispatch(label, kind, subscription, thrown, payloadComplete, failures, incomplete);
            }
        }
        return new Dispatch(delivered, unresolved, failures, incomplete);
    }

    /**
     * 监听器抛异常时的唯一出口：荷载完整才记模组缺陷，不完整就记我方缺口。
     *
     * <p>为什么这条必须在同一个地方判：同一件事有两个读者（拒绝列表与缺口台账），两处各判一次，
     * 迟早会出现「同一条异常在报表里既是模组缺陷又是能力缺口」。
     *
     * <p>叫 {@code refuse*} 是因为闸门按名字认「提出路」：这条 catch 不是吞掉异常，它产出的是一行带码的记录
     * （{@code EVENT_DISPATCH_FAILED} 或缺口行），派发本身继续往下走——一个模组炸了不许把整次派发带走，
     * 但也不许什么都不留下。
     */
    private static void refuseDispatch(
            String listenerLabel,
            EventKind kind,
            Subscription subscription,
            Throwable thrown,
            boolean payloadComplete,
            List<HostFailure> failures,
            List<Incomplete> incomplete) {
        String detail = "监听器 " + listenerLabel + " 处理 " + kind.key() + " 时抛出 "
                + thrown.getClass().getName() + ": " + thrown.getMessage();
        if (!payloadComplete) {
            incomplete.add(new Incomplete(GAP_DISPATCH_INCOMPLETE, subscription, detail
                    + "（本次派发的荷载不全：事件对象里缺协作对象，分不出是模组自身的问题还是我们没给，记我方缺口）"));
            return;
        }
        failures.add(HostFailure.refuseModDefect(
                subscription.modId(),
                dev.unimute.failure.Refusals.EVENT_DISPATCH_FAILED,
                "CLS-022",
                detail,
                List.of("event/" + kind.key() + "#" + listenerLabel)));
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
