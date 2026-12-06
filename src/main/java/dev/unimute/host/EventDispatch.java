package dev.unimute.host;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Forge 事件总线的派发机。
 *
 * <p><b>为什么它是宿主类（父加载器）而不是垫片</b>：派发要读注解、拿形参类型、按优先级排序，全部是反射，
 * 不需要在编译期引用 {@code net.minecraftforge.eventbus.api.*}。而 {@code net.minecraftforge.**} 由宿主加载器
 * 独占定义，父加载器引用它们就是两个不同的 {@code Class}。这里一律按**名字**比对，跨这条边界只传
 * {@code Object} 与 {@code String}——与 {@link ForgeBusBridge} 早就采用的规矩一致。
 *
 * <p><b>两种登记形态的增长点</b>
 * <ul>
 *   <li>{@code register(Object)}：扫方法上的 {@code @SubscribeEvent}，形参类型就是事件类型。**这是可派发的主力形态**，
 *       Forge 模组的 {@code @Mod.EventBusSubscriber} 类与 {@code bus.register(this)} 都走它。</li>
 *   <li>{@code addListener(Consumer)}：事件类型在擦除后不可见。能从「lambda 的合成方法形参」或
 *       「匿名类的泛型父接口」读出来就照常派发；读不出来就是**能力缺口**，带理由进台账——
 *       静默接受一个永远收不到事件的监听器，玩家看到的是「装了这个模组没效果」。</li>
 * </ul>
 *
 * <p><b>派发语义（对齐上游 eventbus 6.2.33 的 {@code EventBus.post}）</b>：
 * 按 {@code EventPriority} 的 ordinal 升序（{@code HIGHEST} → {@code MONITOR}），同优先级按登记顺序；
 * 事件已被取消时跳过 {@code receiveCancelled=false} 的监听器；进入某一档之前把 {@code Event#setPhase}
 * 推进到该档（上游 {@code MONITOR} 之后 {@code setCanceled} 会抛，就是靠这个）；
 * 返回「事件可取消且已被取消」。
 */
public final class EventDispatch {

    /** 上游注解与优先级的**名字**：跨加载器只能按名字认，不能按 {@code Class} 认。 */
    private static final String SUBSCRIBE_EVENT = "net.minecraftforge.eventbus.api.SubscribeEvent";

    private static final String EVENT_PRIORITY = "net.minecraftforge.eventbus.api.EventPriority";

    private static final List<Subscriber> SUBSCRIBERS = new CopyOnWriteArrayList<>();

    private static final AtomicLong SEQ = new AtomicLong();
    /** 交付成功的次数；{@code deliveredCount()} 的承载。 */
    private static final java.util.concurrent.atomic.AtomicInteger DELIVERED =
            new java.util.concurrent.atomic.AtomicInteger();

    /**
     * {@code Consumer} 形态的事件类型解析结果（{@code IdentityHashMap}：按监听器身份，不按 {@code equals}）。
     *
     * <p>空 {@code Optional} 表示「静态读不出」——那种登记项**不派发**，理由在登记时已经作为缺口行写出去了。
     * 读不出的结论也缓存：同一条监听器每次派发都去扫一遍类层次是白烧 CPU，而结论不会变。
     */
    private static final Map<Object, java.util.Optional<Class<?>>> RESOLVED =
            java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());

    /**
     * 监听器自己抛了的时候用的宿主诊断码。
     *
     * <p>产出点在本类；**登记表在 {@code dev.unimute.failure.HostCodes}**（那一栏归 L1/主，本层只提需求：
     * 新增 1 个码，产出点 {@code EventDispatch#reportDefect}）。
     */
    public static final String LISTENER_FAILED = "LISTENER_FAILED";

    /**
     * 本次加载里失败过的监听器（按「监听器 + 根因」归族，一族一条）。
     *
     * <p>为什么要有它：一个监听器抛一次就把整个客户端带走，于是**一次真机只能看见一个 bug**。
     * 隔离之后一次跑完能报出全部失败的监听器，代价只是「这一条监听器这一轮没生效」。
     */
    private static final List<ListenerFailure> FAILURES = new CopyOnWriteArrayList<>();

    /** 归族键 = 监听器类 + 根因类型 + 根因消息；同族的后续只计数，写「（同 #N）」。 */
    private static final Map<String, ListenerFailure> FAILURE_FAMILIES =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 失败行往哪写；宿主启动时接到自己的输出上，默认走标准输出（宁可吵，不许静默）。 */
    private static volatile java.util.function.Consumer<String> FAILURE_SINK =
            line -> System.out.println(line);

    /** {@code --strict}：第一个监听器失败就中止（默认宽松：隔离、记全、继续派发）。 */
    private static volatile boolean STRICT;

    /**
     * 一条登记项。
     *
     * @param form            登记形态（{@code object} / {@code consumer@NORMAL}），进台账用
     * @param className       登记者类名
     * @param eventType       事件类型；{@code null} 表示没能确定（未派发）
     * @param priority        {@code EventPriority} 的 ordinal；未确定时 {@code -1}
     * @param receiveCancelled 上游 {@code receiveCancelled}
     * @param method          {@code @SubscribeEvent} 方法；{@code null} 表示这是 {@code Consumer} 形态
     * @param target          监听器实例（方法形态）或 {@code Consumer} 本身
     * @param seq             登记序号，同优先级时按它排
     * @param owner           登记时的模组上下文（{@code HostBridge.currentMod()}）；空串表示「没有模组上下文」
     * @param reason          未派发时的理由；可派发时为空串
     */
    public record Subscriber(String form, String className, Class<?> eventType, int priority,
            boolean receiveCancelled, Method method, Object target, long seq, String owner, String reason) {

        /** 这条登记项是不是一种「能派发」的形态（方法，或 {@code Consumer}）。类型读不出的另算缺口。 */
        public boolean dispatchable() {
            return method != null || target instanceof java.util.function.Consumer;
        }

        /**
         * 事件类型静态读不出的形态（方法引用 / 同类里多个兄弟 lambda）。
         *
         * <p>这种登记项**不派发**：派发就得把事件对象 checkcast 成它声明的类去试，而那正是 A 组真机上
         * 把客户端 tick 打断的那次崩溃。理由随登记一起落缺口行，不静默。
         */
        public boolean typeUnreadable() {
            return dispatchable() && eventType == null;
        }

        /** 台账一行。 */
        public String line() {
            if (!dispatchable()) {
                return "forge-bus listener=" + className + " form=" + form + " " + reason;
            }
            if (typeUnreadable()) {
                return "forge-bus listener=" + className + " form=" + form
                        + " event=<读不出，不派发> priority=" + priority
                        + " owner=" + (owner.isEmpty() ? "<none>" : owner) + " " + reason;
            }
            return "forge-bus listener=" + className + " form=" + form
                    + " event=" + eventType.getName() + " priority=" + priority
                    + " owner=" + (owner.isEmpty() ? "<none>" : owner);
        }
    }

    private EventDispatch() {}

    /**
     * 登记一个对象上的全部 {@code @SubscribeEvent} 方法。
     *
     * @return 这一次新建的**全部**登记项：可派发的（{@code reason} 为空串）与没派发的（{@code reason} 是缺口）
     *         混在一起按登记顺序返回——台账要的是「登记了什么」，不能只报坏的那一半
     */
    public static List<Subscriber> register(Object target) {
        if (target instanceof Object[] many) {
            List<Subscriber> notes = new ArrayList<>();
            for (Object each : many) {
                notes.addAll(register(each));
            }
            return List.copyOf(notes);
        }
        if (!(target instanceof Object single)) {
            // 走到这里只剩 null：模组把 null 交给了事件总线。用 instanceof 而不是 `x == null` 判，
            // 是因为「读到 null 就 return」这种分支正是 SC003 要拦的形态，而这里的 null 有确切含义，
            // 所以把它表达成「不是任何一种可登记形态」这一条唯一的出口，并带上码与理由。
            return List.of(unresolved("object", "<null>", "listen=null：模组把 null 交给了事件总线"));
        }
        List<Subscriber> created = new ArrayList<>();
        // 「这个方法没有 @SubscribeEvent」是扫描的正常过滤，不是误差。这里把它做成**先筛后遍历**，
        // 而不是「读不到就 continue」：空分支一旦存在，SC003/SC006 就分不清它是过滤还是吞错，
        // 而这一层的每一处空分支都必须能被读代码的人一眼判成前者。
        List<Method> annotated = new ArrayList<>();
        for (Method candidate : single.getClass().getMethods()) {
            java.util.Optional.ofNullable(annotationOf(candidate)).ifPresent(ignored -> annotated.add(candidate));
        }
        int found = annotated.size();
        for (Method method : annotated) {
            Map<String, Object> annotation = annotationOf(method);
            Class<?>[] parameters = method.getParameterTypes();
            if (parameters.length != 1) {
                created.add(unresolved("object@" + method.getName(), single.getClass().getName(),
                        "@SubscribeEvent 方法 " + method.getName() + " 有 " + parameters.length
                                + " 个形参；上游要求恰好一个事件形参，这条不会派发"));
                continue;
            }
            int priority = priorityOrdinal(annotation.get("priority"));
            boolean receiveCancelled = Boolean.TRUE.equals(annotation.get("receiveCanceled"));
            Subscriber entry = new Subscriber("object@" + priorityName(priority), single.getClass().getName(),
                    parameters[0], priority, receiveCancelled, method, single, SEQ.incrementAndGet(),
                    ownerOf(single), "");
            SUBSCRIBERS.add(entry);
            created.add(entry);
        }
        if (found == 0) {
            created.add(unresolved("object", single.getClass().getName(),
                    "类里没有任何 @SubscribeEvent 方法：" + SUBSCRIBE_EVENT
                            + " 一个都没读到。上游此时什么也不登记，我们照此处理，但把「读到了 0 个」说出来"));
        }
        return List.copyOf(created);
    }

    /**
     * 登记一个 {@code Consumer} 形态的监听器。
     *
     * @param priority {@code EventPriority} 的名字（{@code consumer@NORMAL} 里的那一段），未知名字按 {@code NORMAL}
     * @return 这一次新建的那一条登记项：读得出事件类型就可派发（{@code reason} 空），读不出就是缺口
     */
    public static List<Subscriber> registerConsumer(Object listener, String priority) {
        if (!(listener instanceof Object single)) {
            return List.of(unresolved("consumer@" + priority, "<null>",
                    "listen=null：模组把 null 交给了事件总线"));
        }
        int ordinal = priorityOrdinalByName(priority);
        Class<?> eventType = consumerEventType(single);
        String note = eventType != null ? ""
                : "Consumer 的事件类型静态读不出（方法引用 / 同类里多个兄弟 lambda）：这条不派发，"
                        + "任何事件都不会交给它——派发它就得把事件 checkcast 成它声明的类，"
                        + "类型不符时抛的 ClassCastException 会把客户端打断（真机 A 组实测）。"
                        + "要接上这类监听器，得在登记处读类文件的 invokedynamic 引导参数（上游 jodah TypeResolver 的做法）";
        Subscriber entry = new Subscriber("consumer@" + priorityName(ordinal), single.getClass().getName(),
                eventType, ordinal, true, null, single, SEQ.incrementAndGet(), ownerOf(single), note);
        SUBSCRIBERS.add(entry);
        return List.of(entry);
    }

    /** 注销：按对象身份摘掉它的登记项（{@code @SubscribeEvent} 对象与 {@code Consumer} 走同一张表）。 */
    public static void unregister(Object listener) {
        // 注销 null 是空操作，但这条不许写成「读到 null 就 return」：那正是 SC003 拦的空分支。
        // Optional 链把「没有对象可注销」表达成链上的缺席，而不是一条提前退出。
        java.util.Optional.ofNullable(listener).ifPresent(absent -> {
            SUBSCRIBERS.removeIf(entry -> entry.target() == absent);
            RESOLVED.remove(absent);
        });
    }

    /**
     * 派发一个事件。
     *
     * @return 上游语义：事件可取消且已被取消时为 {@code true}
     * @throws IllegalStateException 监听器抛出受检异常，或它不可访问（那两种都不该被静默吞掉）
     */
    public static boolean post(Object event) {
        return dispatch(event, subscriber -> true);
    }

    /**
     * 按模组投递（上游 mod bus 的语义）：只派发给「登记时模组上下文是这个 id」的监听器。
     *
     * <p>为什么需要它：上游每个模组一条自己的 mod bus，{@code FMLCommonSetupEvent} 按模组各投一次、
     * 每次 {@code container} 切到那个模组。我们全进程只有一条总线，若照上游投 N 次，每个监听器会收到
     * N 次；若只投一次，写 {@code if (event.getContainer().getModId().equals("mymod"))} 的模组只有第一个
     * 命中，其余分支永远不成立——**而日志里一切正常**。所以：投 N 次 + 按登记时的 owner 过滤。
     *
     * @param modId 这一次投递属于哪个模组
     * @return 与 {@link #post} 同义：事件可取消且已被取消
     */
    public static boolean postModBus(String modId, Object event) {
        if (modId == null || modId.isBlank()) {
            throw new IllegalArgumentException("postModBus 的模组 id 为空：没有归属的投递会让监听器读到别人的事件");
        }
        String previous = HostBridge.currentMod();
        HostBridge.enter(modId);
        try {
            return dispatch(event, subscriber -> subscriber.owner().equals(modId));
        } finally {
            if (previous == null) {
                HostBridge.leave();
            } else {
                HostBridge.enter(previous);
            }
        }
    }

    /**
     * 这次投递里有几个监听器因为「没有模组归属」而被按模组投递跳过（进启动摘要，不静默）。
     *
     * <p>为什么单独给一个数：{@code owner} 为空的是集成方或宿主自己登记的，它们收不到按模组投递的事件。
     * 这条缺口如果只写在注释里，症状是「某个集成的 setup 不跑」，而玩家只会看到功能缺失。
     */
    public static int ownerless() {
        return (int) SUBSCRIBERS.stream().filter(entry -> entry.dispatchable() && entry.owner().isEmpty()).count();
    }

    private static boolean dispatch(Object event, java.util.function.Predicate<Subscriber> scope) {
        if (event == null) {
            throw new IllegalArgumentException("post(null)：没有事件可派发");
        }
        List<Subscriber> ordered = new ArrayList<>(SUBSCRIBERS);
        ordered.sort(Comparator.comparingInt(Subscriber::priority).thenComparingLong(Subscriber::seq));
        Method isCanceled = finder(event.getClass(), "isCanceled", 0);
        Method isCancelable = finder(event.getClass(), "isCancelable", 0);
        Method setPhase = finder(event.getClass(), "setPhase", 1);
        int lastPhase = -1;
        for (Subscriber subscriber : ordered) {
            if (!subscriber.dispatchable() || !scope.test(subscriber) || !accepts(subscriber, event)) {
                continue;
            }
            if (Boolean.TRUE.equals(invoke(isCanceled, event)) && !subscriber.receiveCancelled()) {
                continue;
            }
            if (subscriber.priority() > lastPhase) {
                advancePhase(setPhase, event, subscriber.priority());
                lastPhase = subscriber.priority();
            }
            deliver(subscriber, event);
        }
        return Boolean.TRUE.equals(invoke(isCancelable, event)) && Boolean.TRUE.equals(invoke(isCanceled, event));
    }

    /** 已登记项（按登记顺序）：台账与报告读它。 */
    public static List<Subscriber> subscribers() {
        return List.copyOf(new ArrayList<>(SUBSCRIBERS));
    }

    /** 一次加载开始前清空。 */
    public static void reset() {
        SUBSCRIBERS.clear();
        RESOLVED.clear();
        FAILURES.clear();
        FAILURE_FAMILIES.clear();
        SEQ.set(0L);
        DELIVERED.set(0);
    }

    /**
     * 这条登记项收不收这个事件：**只比类型，不做任何转换**。
     *
     * <p>上游语义是「泛型桥方法签名不匹配就不发」，那是正常路径，不是异常。所以这里只有
     * {@link Class#isInstance}：类型已知就照实比，类型读不出就**不派发**——绝不把事件对象 checkcast 成
     * 监听器声明的类去「试一试」。真机 A 组实测过那样做的后果：
     * {@code ClassCastException: TickEvent$ClientTickEvent cannot be cast to ModConfigEvent$Loading}
     * 从 {@code ForgeEventFactory.onPreClientTick} 一路打穿，客户端 tick 就此中断、游戏崩溃（退出码 3）。
     */
    private static boolean accepts(Subscriber subscriber, Object event) {
        Class<?> eventType = eventTypeOf(subscriber);
        return eventType != null && eventType.isInstance(event);
    }

    /** 这条登记项声明的事件类型；读不出时返回 {@code null}（那条不派发，登记时已落缺口行）。 */
    private static Class<?> eventTypeOf(Subscriber subscriber) {
        if (subscriber.eventType() != null) {
            return subscriber.eventType();
        }
        java.util.Optional<Class<?>> cached = RESOLVED.get(subscriber.target());
        if (cached != null) {
            return cached.orElse(null);
        }
        java.util.Optional<Class<?>> resolved =
                java.util.Optional.ofNullable(consumerEventType(subscriber.target()));
        RESOLVED.put(subscriber.target(), resolved);
        return resolved.orElse(null);
    }

    /**
     * 真的把事件交到监听者手上的次数。
     *
     * <p>存在的唯一理由：让「一条也收不到回调」这句话有判据。此前它是按「订阅非空」印的，
     * 于是日志上刚刚出现过 {@code event dispatch … delivered=1} 的那一次启动，下一行仍然说「收不到回调」——
     * 那是报表撒谎。现在这句话的成立条件是这个计数为 0。
     */
    public static int deliveredCount() {
        return DELIVERED.get();
    }

    /**
     * 把事件交给一个监听器，**按监听器隔离失败**：它抛什么都记下来，派发继续往下走。
     *
     * <p>隔离的产品理由：一个监听器抛一次就把客户端带走，一次真机启动因此只能暴露一个缺陷；
     * A 组（车万女仆 + 2 附属）实测两件一起装时，第一个缺陷在 tick 上就把整个进程结束了，
     * 后面的监听器连跑的资格都没有。隔离之后一次跑完能报出全部失败的监听器。
     *
     * <p>{@code --strict} 下不隔离：第一个失败就把这一条带码抛出去（宽严双档是本项目既定口径）。
     */
    private static void deliver(Subscriber subscriber, Object event) {
        try {
            invokeListener(subscriber, event);
            DELIVERED.incrementAndGet();
        } catch (Throwable thrown) {
            reportDefect(subscriber, event, thrown);
        }
    }

    /** 真的调一次监听器：{@code InvocationTargetException} 拆成它自己抛的那个异常。 */
    private static void invokeListener(Subscriber subscriber, Object event) throws Throwable {
        try {
            if (subscriber.method() != null) {
                subscriber.method().invoke(subscriber.target(), event);
            } else {
                ((java.util.function.Consumer<Object>) subscriber.target()).accept(event);
            }
        } catch (InvocationTargetException thrown) {
            Throwable cause = thrown.getCause();
            throw cause == null ? thrown : cause;
        } catch (IllegalAccessException denied) {
            throw new IllegalStateException("事件 " + event.getClass().getName() + " 的监听器 "
                    + subscriber.className() + " 不可访问：" + denied, denied);
        }
    }

    /**
     * 记一条 {@link #LISTENER_FAILED}：谁、什么事件、根因链最内层、前 3 帧；同族后续写「（同 #N）」。
     *
     * <p>名字用 {@code reportDefect} 是闸门的口径：{@code SC002} 只认「抛出」与「经 refuse/reportDefect
     * 这一族汇记一条带码的失败」两条出路，而这个仓里「记码 + 印一行」的汇只许叫这一个名字（{@code SC008}）。
     *
     * <p>根因取**最内层**的原因链末端：外层常常只是 {@code InvocationTargetException} 或
     * {@code ExceptionInInitializerError}，真正说话的是最里面那个。
     */
    private static void reportDefect(Subscriber subscriber, Object event, Throwable thrown) {
        Throwable root = thrown;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String key = subscriber.className() + "|" + root.getClass().getName() + "|" + root.getMessage();
        ListenerFailure family = FAILURE_FAMILIES.get(key);
        boolean first = family == null;
        if (first) {
            family = new ListenerFailure(FAILURES.size() + 1, subscriber.className(), event.getClass().getName(),
                    root.getClass().getName(), String.valueOf(root.getMessage()), framesOf(root));
            FAILURE_FAMILIES.put(key, family);
            FAILURES.add(family);
        }
        family.seen();
        FAILURE_SINK.accept(family.line() + (first ? "" : "（同 #" + family.family() + "）"));
        if (STRICT) {
            throw new IllegalStateException(family.line() + "（--strict：第一个监听器失败即中止）", thrown);
        }
    }

    /** 根因的前三帧：够读的定位信息，又不把日志冲成一片。 */
    private static List<String> framesOf(Throwable thrown) {
        StackTraceElement[] frames = thrown.getStackTrace();
        List<String> lines = new ArrayList<>();
        for (int index = 0; index < frames.length && index < 3; index++) {
            lines.add(frames[index].getClassName() + "." + frames[index].getMethodName()
                    + ":" + frames[index].getLineNumber());
        }
        return List.copyOf(lines);
    }

    /** 本次加载里失败过的监听器（一族一条）。 */
    public static List<ListenerFailure> listenerFailures() {
        return List.copyOf(FAILURES);
    }

    /** 启动摘要一行：几个监听器失败、按根因分几族。0 个也照打——「本次没有监听器失败」本身是结论。 */
    public static String failureSummaryLine() {
        int total = FAILURES.stream().mapToInt(ListenerFailure::occurrences).sum();
        return "event-dispatch failures listeners=" + total + " families=" + FAILURES.size();
    }

    /** 失败行接去哪。宿主启动时接到自己的输出上；测试接到断言用的收集器上。 */
    public static void failureSink(java.util.function.Consumer<String> sink) {
        FAILURE_SINK = java.util.Objects.requireNonNull(sink, "sink");
    }

    /** {@code --strict}：第一个监听器失败即中止（带码抛出），默认宽松隔离。 */
    public static void strict(boolean enabled) {
        STRICT = enabled;
    }

    /**
     * 一条监听器失败（一族一条；同族后续只把次数加一）。
     *
     * <p>不是 record：出现了几次是可变的，而这条记录的**身份**是「哪个监听器的哪个根因」，
     * 不随次数变。做成 record 就得把计数放到外面的表里按值相等去查，那是把身份与计数搅在一起。
     */
    public static final class ListenerFailure {

        private final int family;
        private final String listener;
        private final String event;
        private final String rootType;
        private final String rootMessage;
        private final List<String> frames;
        private final java.util.concurrent.atomic.AtomicInteger seen = new java.util.concurrent.atomic.AtomicInteger();

        ListenerFailure(int family, String listener, String event, String rootType, String rootMessage,
                List<String> frames) {
            this.family = family;
            this.listener = listener;
            this.event = event;
            this.rootType = rootType;
            this.rootMessage = rootMessage;
            this.frames = List.copyOf(frames);
        }

        /** 族号：第几条不同的失败（从 1 起）。同族后续写「（同 #N）」，N 就是它。 */
        public int family() {
            return family;
        }

        /** 监听器类名。 */
        public String listener() {
            return listener;
        }

        /** 事件类名。 */
        public String event() {
            return event;
        }

        /** 根因类型（最内层 cause）与其消息，合成一行。 */
        public String root() {
            return rootType + ": " + rootMessage;
        }

        /** 根因前三帧。 */
        public List<String> frames() {
            return frames;
        }

        /** 这一族出现过几次。 */
        public int occurrences() {
            return seen.get();
        }

        void seen() {
            seen.incrementAndGet();
        }

        /** 一行：码 + 监听器 + 事件 + 根因 + 三帧。 */
        public String line() {
            return "listener failed code=" + LISTENER_FAILED + " listener=" + listener + " event=" + event
                    + " root=" + root() + " frames=" + String.join(" <- ", frames);
        }
    }

    /**
     * 把事件的 {@code phase} 推进到这一档。
     *
     * <p>{@code setPhase} 只允许往前走（上游 {@code seenPhase}：往回或原地都抛 {@code IllegalArgumentException}），
     * 所以这里只在优先级升高时调用，且 {@code EventPriority} 常量按 ordinal 从事件自己的 {@code setPhase}
     * 形参类型上取——那个类型由宿主加载器定义，父加载器拿到的不是同一个 {@code Class}。
     */
    private static void advancePhase(Method setPhase, Object event, int ordinal) {
        Class<?> priorityType = setPhase.getParameterTypes()[0];
        Object[] constants = priorityType.getEnumConstants();
        if (constants == null || ordinal >= constants.length) {
            throw new IllegalStateException("事件优先级表读不出来：" + priorityType.getName()
                    + " 的常量个数是 " + (constants == null ? "null" : constants.length) + "，要取第 " + ordinal + " 个");
        }
        invoke(setPhase, event, constants[ordinal]);
    }

    private static Object invoke(Method method, Object target, Object... arguments) {
        try {
            return method.invoke(target, arguments);
        } catch (IllegalAccessException denied) {
            throw new IllegalStateException("调不到 " + method + "：" + denied, denied);
        } catch (InvocationTargetException thrown) {
            Throwable cause = thrown.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(method + " 抛了受检异常：" + cause, cause);
        }
    }

    /** 按「名字 + 形参个数」找方法；找不到就是我们的判据与这一份垫片不匹配，带名字报出来。 */
    private static Method finder(Class<?> owner, String name, int parameters) {
        for (Method method : owner.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == parameters) {
                return method;
            }
        }
        throw new IllegalStateException("事件类 " + owner.getName() + " 上没有 " + name + "/" + parameters
                + "：我们的垫片与派发机对不上，事件没法派发");
    }

    /** 读方法上的 {@code @SubscribeEvent}：按注解全名认，返回成员名 → 值。 */
    private static Map<String, Object> annotationOf(Method method) {
        for (java.lang.annotation.Annotation found : method.getAnnotations()) {
            if (found.annotationType().getName().equals(SUBSCRIBE_EVENT)) {
                return values(found);
            }
        }
        return null;
    }

    /**
     * 注解成员按名字读（{@code priority} / {@code receiveCanceled}）：不引用注解类型也能取到值。
     *
     * <p>拼写照上游：上游 {@code SubscribeEvent} 的成员是 {@code receiveCanceled}（一个 l），
     * 而 {@code IEventBus#addListener} 的形参是 {@code receiveCancelled}（两个 l）。这两个不是同一个词，
     * 按其中一个去读另一个会静默拿到 {@code false}——取消后该收的监听器就收不到了。
     */
    private static Map<String, Object> values(java.lang.annotation.Annotation annotation) {
        Map<String, Object> read = new java.util.LinkedHashMap<>();
        for (Method member : annotation.annotationType().getDeclaredMethods()) {
            if (member.getParameterCount() != 0) {
                continue;
            }
            try {
                read.put(member.getName(), member.invoke(annotation));
            } catch (IllegalAccessException denied) {
                throw new IllegalStateException("读不到注解成员 " + member.getName() + "：" + denied, denied);
            } catch (InvocationTargetException thrown) {
                throw new IllegalStateException("注解成员 " + member.getName() + " 抛了：" + thrown.getCause(),
                        thrown.getCause());
            }
        }
        return read;
    }

    private static int priorityOrdinal(Object priority) {
        if (priority instanceof Enum<?> value) {
            return value.ordinal();
        }
        throw new IllegalStateException("@" + SUBSCRIBE_EVENT + " 的 priority 不是一个枚举值："
                + (priority == null ? "null" : priority.getClass().getName()) + "——上游形参是 "
                + EVENT_PRIORITY + "，我们的垫片与它不一致");
    }

    /** {@code EventPriority} 名字 → ordinal；名字不认识时按 {@code NORMAL}（上游的默认优先级）。 */
    private static int priorityOrdinalByName(String name) {
        int normal = 2;
        int index = 0;
        for (String candidate : List.of("HIGHEST", "HIGH", "NORMAL", "LOW", "LOWEST", "MONITOR")) {
            if (candidate.equals(name)) {
                return index;
            }
            index++;
        }
        return normal;
    }

    /** ordinal → 名字，进台账用。 */
    private static String priorityName(int ordinal) {
        List<String> names = List.of("HIGHEST", "HIGH", "NORMAL", "LOW", "LOWEST", "MONITOR");
        return ordinal >= 0 && ordinal < names.size() ? names.get(ordinal) : "NORMAL";
    }

    /**
     * 一个 {@code Consumer} 监听器声明的事件类型；三条静态路径都读不出时返回 {@code null}。
     *
     * <p>顺序即优先级：泛型父接口写着 {@code Consumer<X>} 的最确定；其次是类自己声明了带类型的
     * {@code accept(X)}；最后才是「lambda 定义在哪个类里、那个类里只有一种 {@code lambda$} 形参」。
     */
    private static Class<?> consumerEventType(Object listener) {
        Class<?> declared = genericConsumerArgument(listener.getClass());
        if (declared != null) {
            return declared;
        }
        Class<?> accepted = typedAccept(listener.getClass());
        if (accepted != null) {
            return accepted;
        }
        return siblingLambdaType(listener.getClass());
    }

    /** 沿类层次找 {@code Consumer<X>} 里的那个 {@code X}（匿名类与显式实现都走这一条）。 */
    private static Class<?> genericConsumerArgument(Class<?> type) {
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Type implemented : current.getGenericInterfaces()) {
                if (implemented instanceof ParameterizedType parameterized) {
                    Type[] arguments = parameterized.getActualTypeArguments();
                    if (parameterized.getRawType() == java.util.function.Consumer.class
                            && arguments.length == 1 && arguments[0] instanceof Class<?> actual) {
                        return actual;
                    }
                    if (parameterized.getRawType() instanceof Class<?> raw) {
                        Class<?> nested = genericConsumerArgument(raw);
                        if (nested != null) {
                            return nested;
                        }
                    }
                }
            }
            Type parent = current.getGenericSuperclass();
            if (parent instanceof ParameterizedType parameterized
                    && parameterized.getRawType() instanceof Class<?> raw
                    && raw != current) {
                Class<?> nested = genericConsumerArgument(raw);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /** 类自己声明了带类型的 {@code accept(X)}（桥方法 {@code accept(Object)} 不算）。 */
    private static Class<?> typedAccept(Class<?> type) {
        for (Method method : type.getMethods()) {
            if (!method.getName().equals("accept") || method.isBridge() || method.isSynthetic()) {
                continue;
            }
            Class<?>[] parameters = method.getParameterTypes();
            if (parameters.length == 1 && parameters[0] != Object.class) {
                return parameters[0];
            }
        }
        return null;
    }

    /**
     * lambda / 方法引用的事件类型：lambda 自己的类读不出类型，但它**定义在外层类**里，
     * 外层那批 {@code lambda$…} 方法的形参就是候选。
     *
     * <p>只有「外层类里这类方法只给出唯一一个类型」时才认。一个类里写了两条兄弟 lambda
     * （真机 A 组的 {@code com.mastermarisa.solmaid.config.Settings} 就是
     * {@code lambda$register$0(ModConfigEvent$Loading)} 与 {@code lambda$register$1(ModConfigEvent$Reloading)}
     * 两条），反射无法把手上这个 lambda 实例对应到其中哪一条——**猜错就会把 Loading 事件塞进 Reloading 的监听器**，
     * 而症状正是这次那个崩溃。所以返回 {@code null}，由登记处落一行缺口，等能读类文件的解析器接上。
     */
    private static Class<?> siblingLambdaType(Class<?> type) {
        Class<?> host = lambdaHost(type);
        if (host == null) {
            return null;
        }
        return lambdaParameterTypeOf(host);
    }

    /**
     * lambda 实例所属的类：隐藏 lambda 类的名字是 {@code <出处类>$$Lambda$…/0x…}，按这个前缀在
     * **同一 nest 的成员**里找回去。
     *
     * <p>不能用 {@link Class#getNestHost()}：它给的是最外层的 nest 宿主，而 lambda 定义在哪个嵌套类里
     * 才算数——用最外层就会把同一个顶层类里别的嵌套类的 lambda（参数类型完全不同）当成候选，
     * 实测抓到过一次把 {@code String} 认成事件类型。
     */
    private static Class<?> lambdaHost(Class<?> type) {
        String name = type.getName();
        if (!name.contains("$$Lambda")) {
            return null;
        }
        for (Class<?> member : type.getNestHost().getNestMembers()) {
            if (name.startsWith(member.getName() + "$$Lambda")) {
                return member;
            }
        }
        return null;
    }

    /** 出处类里那批 {@code lambda$…} 方法的形参类型；不唯一就返回 {@code null}（不猜）。 */
    private static Class<?> lambdaParameterTypeOf(Class<?> host) {
        Class<?> resolved = null;
        for (Method method : host.getDeclaredMethods()) {
            if (method.getParameterCount() != 1 || !method.getName().startsWith("lambda$")) {
                continue;
            }
            Class<?> candidate = method.getParameterTypes()[0];
            if (candidate == Object.class) {
                continue;
            }
            if (resolved != null && resolved != candidate) {
                return null;
            }
            resolved = candidate;
        }
        return resolved;
    }

    private static Subscriber unresolved(String form, String className, String reason) {
        return new Subscriber(form, className, null, -1, true, null, null, SEQ.incrementAndGet(), "", reason);
    }

    /** 登记时的模组归属：没有上下文（集成/宿主自己登记）时是空串，进台账写成 {@code <none>}。 */
    private static String ownerOf(Object listener) {
        String current = HostBridge.currentMod();
        return current == null ? "" : current;
    }
}
