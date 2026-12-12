package dev.unimute.host;

import dev.unimute.adapt.event.EventKind;
import dev.unimute.adapt.registry.RegistryKind;
import dev.unimute.failure.CapabilityGapCodes;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 运行期注册/事件 API 的落点：模组调用注册与订阅时，答案来自这里，而不是某个上游加载器。
 *
 * <p>为什么需要桥：真实制品里没有源码，也就没有「回调类 + 回调方法」这种可静态读出的描述。
 * 注册与订阅唯一可靠的证据形态是**调用真的发生了**——所以写在 {@code Registry.register} 与
 * {@code Event.register} 走进来的那一刻记录，派发时直接调用模组交进来的监听器对象。
 *
 * <p>模组归属由 {@link #enter}/{@link #leave} 标在调用线程上：
 * <ul>
 *   <li>有归属 → 记模组账，{@code Report.registered} 里出现 {@code @modId} 后缀；</li>
 *   <li>没有归属（原版类自己的静态初始化也会走这条路）→ 记 {@code origin=VANILLA}，
 *       <b>不计入模组账</b>——否则 {@code registrations} 这个数会把原版自带内容算成模组的成果。</li>
 * </ul>
 *
 * <p>本类是「宿主 API 由我们作答」的唯一入口：拦下之后<b>不执行原方法体</b>（我们这里没有初始化过的
 * {@code SimpleRegistry} 内部状态，穿透只会 NPE），语义是「记录 + 返回注册值」。
 */
public final class HostBridge {

    /** 一条落表的注册事实：五个字段一个不少，验收时能回答「这个物品是谁注册的」。 */
    public record Registered(
            String registryId, String identifier, String entryType, String sourceModId, String originEnv) {

        public Registered {
            requireText(registryId, "registered.registryId");
            requireText(identifier, "registered.identifier");
            requireText(entryType, "registered.entryType");
            requireText(sourceModId, "registered.sourceModId");
            requireText(originEnv, "registered.originEnv");
        }

        /** 报告行：与 {@code RegistryBinder} 写进 {@code Report.registered} 的格式一致，计数口径不变。 */
        public String line() {
            return registryId + "|" + identifier + " <- " + entryType + " @" + sourceModId
                    + " origin=" + originEnv;
        }
    }

    private static final String VANILLA = "VANILLA";
    private static final String MOD_ENV = "MOD";

    private static final ThreadLocal<String> CURRENT_MOD = new ThreadLocal<>();
    private static HostRegistry registry;
    private static HostEvents events;
    private static ClientHooks clientHooks;
    private static List<String> registeredLines = List.of();
    private static List<String> subscribedLines = List.of();
    private static List<String> tickLines = List.of();
    /** 已经记过证据的 (锚点, 监听器) 键：tick 每秒 20 行会把日志与报告冲垮，同一对只记第一次。 */
    private static final java.util.Set<String> TICK_EVIDENCE = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** 「钩子骨架没装」这条缺口只记一次：它是宿主装配缺陷，按 tick 重复记只会把台账淹掉。 */
    private static boolean tickHooksMissingRecorded;
    /** 归因：这一条是加载器没做到（缺功能是加载器的债，不是模组写错）。 */
    public static final String ATTRIBUTION_OURS = "加载器未做到";

    /** 归因：证据不足以判断是谁的问题——写「未归因」，不许猜一个。 */
    public static final String ATTRIBUTION_UNATTRIBUTED = "未归因";

    /**
     * 一条宿主门面缺口：码 + 主体 + 人话 + 归因，四段一个不少。
     *
     * <p>为什么要有主体与归因两栏而不是一条自由文本：读的人第一句问的是「哪个类 / 哪个界面」，
     * 第二句问的是「这是你们没做到还是模组写错」。自由文本里这两件事经常只剩一件，于是
     * 「少了一个按钮」会被读成「模组有问题」。{@link #line()} 是**唯一的文本形态**：即时日志与
     * 启动摘要用的是同一份，不各拼一套措辞。
     */
    public record FacadeGap(String code, String subject, String detail, String attribution) {

        public FacadeGap {
            Objects.requireNonNull(code, "gap.code");
            Objects.requireNonNull(subject, "gap.subject");
            Objects.requireNonNull(detail, "gap.detail");
            Objects.requireNonNull(attribution, "gap.attribution");
        }

        /** 一行：{@code 码 subject=主体 attribution=归因：人话}。 */
        public String line() {
            return code + " subject=" + subject + " attribution=" + attribution + "：" + detail;
        }
    }

    /** 宿主自己的界面/门面建不起来时的缺口：与注册/订阅/tick 同一套台账口径，逐条带码。 */
    private static List<FacadeGap> gapLines = List.of();

    private HostBridge() {}

    /**
     * 安装本次运行的可观测面。
     *
     * @param registry        注册表（写侧与读侧同一个权威）
     * @param events          事件派发器（订阅在这里落表）
     * @param hooks           客户端钩子骨架（tick 订阅在这里落表）
     * @param registeredLines 已注册行列表（由执行器持有，本类往里追加，口径与 {@code RegistryBinder} 一致）
     * @param subscribedLines 已订阅行列表
     * @param tickLines       tick 派发证据行
     */
    public static void install(
            HostRegistry registry,
            HostEvents events,
            ClientHooks hooks,
            List<String> registeredLines,
            List<String> subscribedLines,
            List<String> tickLines) {
        HostBridge.registry = Objects.requireNonNull(registry, "registry");
        HostBridge.events = Objects.requireNonNull(events, "events");
        HostBridge.clientHooks = Objects.requireNonNull(hooks, "hooks");
        HostBridge.registeredLines = Objects.requireNonNull(registeredLines, "registeredLines");
        HostBridge.subscribedLines = Objects.requireNonNull(subscribedLines, "subscribedLines");
        HostBridge.tickLines = Objects.requireNonNull(tickLines, "tickLines");
    }

    /** 本次运行结束：清掉静态面，避免下一次运行读到上一次的表。 */
    public static void reset() {
        registry = null;
        events = null;
        clientHooks = null;
        registeredLines = List.of();
        subscribedLines = List.of();
        tickLines = List.of();
        TICK_EVIDENCE.clear();
        tickHooksMissingRecorded = false;
        gapLines = List.of();
        // tick 自证行的节流状态与钩子表同一时机清掉：下一次派发要重新打一次「首次」行，
        // 否则第二次启动的日志里一行派发证据都没有，而「没打过」与「没派发」在日志上长得一样。
        dev.unimute.host.builtin.ClientTickDispatch.resetEvidence();
        dev.unimute.host.EntrypointInvoker.resetEvidence();
        CURRENT_MOD.remove();
    }

    /** 进入某个模组的执行上下文（入口点调用前后由执行器成对调用）。 */
    public static void enter(String modId) {
        CURRENT_MOD.set(Objects.requireNonNull(modId, "modId"));
    }

    /** 离开模组上下文；没有上下文时保持「无归属」而不是猜一个模组。 */
    public static void leave() {
        CURRENT_MOD.remove();
    }

    /** 当前归属模组；无归属时返回 {@code null}（原版自己的注册走这条路）。 */
    public static String currentMod() {
        return CURRENT_MOD.get();
    }

    /**
     * {@code Registry.register(registry, id, value)} 的落点：记录并返回注册值，不执行原方法体。
     *
     * <p>注册表种类按注册值类推断（{@link RegistryKind} 白名单），不依赖 {@code Registries} 字段的身份——
     * 那些字段名在 intermediary 里同样是混淆的，拿名字去比会把判据绑死在一张表上。
     *
     * @return 原样返回 {@code value}：模组拿到的是它自己造的对象，与 Fabric 的返回语义一致
     */
    public static Object register(Object identifier, Object value) {
        String unrecorded = recordOrReason(identifier, value);
        if (unrecorded != null) {
            throw new IllegalStateException(unrecorded);
        }
        return value;
    }

    /**
     * 原版 {@code Registry.register(Registry, ResourceLocation, T)} 的**包装**：先记账，再原样调用原版方法。
     *
     * <p>为什么是包装而不是替代：包装在任何情况下都不改变游戏行为——我们最多记错账，不会让模组注册失败；
     * 自己实现注册语义一旦有偏差，崩点会落在游戏里、落在模组看不到的地方。
     *
     * <p>为什么记账失败只留一行而不抛：记账是我们的事，注册是模组的事，两件事不许互相污染。
     * 反向的错（把「记不上」变成「注册失败」）代价大得多。
     *
     * @return 原版方法的返回值，原样返回
     */
    public static Object method_10230(Object registry, Object identifier, Object value) {
        String unrecorded = recordOrReason(identifier, value);
        if (unrecorded != null) {
            registeredLines.add("registry unrecorded " + String.valueOf(identifier) + " —— " + unrecorded);
        }
        return invokeOriginalRegister(registry, identifier, value);
    }

    /**
     * 记一条注册；记不上时返回理由（{@code null} 表示记上了）。
     *
     * <p>返回理由而不是抛，是因为两个调用方的要求相反：垫片调用方（{@link #register}）应当抛，
     * 包装调用方（{@link #method_10230}）必须继续把注册做完。判断逻辑只写这一份。
     */
    private static String recordOrReason(Object identifier, Object value) {
        Objects.requireNonNull(value, "value");
        String mod = CURRENT_MOD.get();
        String origin = mod == null ? VANILLA : MOD_ENV;
        String sourceMod = mod == null ? VANILLA : mod;
        String idText = String.valueOf(identifier);
        String entryType = valueTypeOf(value.getClass());
        RegistryKind kind = kindOf(entryType);
        if (kind == null) {
            return "宿主不认识的注册值类型 " + value.getClass().getName() + "（注册 " + idText + "）：白名单只有 "
                    + RegistryKind.ITEM.valueClasses() + " / " + RegistryKind.BLOCK.valueClasses() + " / "
                    + RegistryKind.ENTITY_TYPE.valueClasses();
        }
        HostRegistry target = registry;
        if (target == null) {
            return "宿主注册表没有安装：记账无处可写（注册本身照旧走原版方法）";
        }
        HostRegistry.Result result = target.register(sourceMod, kind, idText, entryType);
        Registered registered = new Registered(kind.key(), idText, entryType, sourceMod, origin);
        if (result instanceof HostRegistry.Result.Registered) {
            if (mod != null) {
                registeredLines.add(registered.line());
            }
            return null;
        }
        return "这条注册没有进宿主台账: " + kind.key() + "|" + idText + " 的结果是 " + result;
    }

    /** 原版注册方法的缓存：按注册表实例的类取一次，之后直接用。 */
    private static final java.util.Map<Class<?>, java.lang.reflect.Method> ORIGINAL_REGISTER =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 转调原版 {@code method_10230}：异常原样抛出，模组看到的行为与未经拦截时一致。 */
    private static Object invokeOriginalRegister(Object registry, Object identifier, Object value) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(identifier, "identifier");
        java.lang.reflect.Method method = ORIGINAL_REGISTER.computeIfAbsent(
                registry.getClass(), type -> RegistryBridge.registerMethod(type.getClassLoader()));
        try {
            return method.invoke(null, registry, identifier, value);
        } catch (java.lang.reflect.InvocationTargetException threw) {
            Throwable cause = threw.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("原版注册调用抛了受检异常: " + cause, cause);
        } catch (IllegalAccessException denied) {
            throw new IllegalStateException("原版注册方法不可访问: " + method, denied);
        }
    }

    /**
     * 按标识符查回一条注册：读侧与写侧同一张表，缺了它模组注册完再 {@code get(id)} 就是 null。
     *
     * @return 注册值类型与归属模组；没有这条注册时返回 {@code null}
     */
    public static String describe(String identifier) {
        HostRegistry target = requireRegistry();
        for (RegistryKind kind : RegistryKind.values()) {
            var found = target.find(kind, String.valueOf(identifier));
            if (found.isPresent()) {
                HostRegistry.Registration registration = found.get();
                return registration.kind().key() + "|" + registration.identifier() + " <- "
                        + registration.valueClass() + " @" + registration.modId();
            }
        }
        return null;
    }

    /** 事件订阅的落点：模组交进来的监听器对象直接进 live 通道。 */
    public static void subscribe(String point, Object listener) {
        Objects.requireNonNull(listener, "listener");
        EventKind kind = eventKindOf(point);
        if (kind != null) {
            HostEvents.Result result = requireEvents().subscribeLive(kind, modIdOrVanilla(), listener);
            if (result instanceof HostEvents.Result.Subscribed subscribed) {
                subscribedLines.add(subscribed.subscription().kind().key() + " <- "
                        + subscribed.subscription().callbackClass() + "#"
                        + subscribed.subscription().callbackMethod() + " @"
                        + subscribed.subscription().modId());
            }
            return;
        }
        String tickPoint = tickPointOf(point);
        if (tickPoint != null) {
            ClientHooks.Result result = requireHooks().bindLive(modIdOrVanilla(), tickPoint, listener);
            if (result instanceof ClientHooks.Result.Bound bound) {
                tickLines.add("hook bound point=" + bound.binding().point() + " listener="
                        + bound.binding().listener() + " mod=" + bound.binding().modId());
            }
            return;
        }
        throw new IllegalStateException("宿主没有这个事件/钩子注册点：" + point
                + "（允许 " + EventKind.whitelist().keySet() + " 与 START_CLIENT_TICK/END_CLIENT_TICK）");
    }

    /**
     * 客户端 tick 的派发点（{@code START_CLIENT_TICK} / {@code END_CLIENT_TICK}）：**产品路径的唯一出口**。
     *
     * <p>为什么它必须在这里而不是在装配处：装配（{@code HostLauncher.bindInGame}）只把钩子表装上，
     * 而「每 tick 调一次」这个动作只能由游戏自己的 tick 触发。此前 {@code fireTick} 只在无游戏的命令行路径
     * （{@code HostRunner.execute}）里被调用，产品路径装了钩子却没有派发点——模组的 {@code ClientTickEvents}
     * 在真游戏里永不触发，日志里也没有一行说明，属于「注册成功了、永远不会被调用」这一类最贵的静默。
     *
     * <p>三栏结果原样交回调用方（它是唯一会打印自证行的地方）：调用成功、声明了但接不到监听器、监听器抛异常。
     * 证据行只在**同一对 (锚点, 监听器) 第一次真的被调用**时写入，否则 20 次/秒的 tick 会把台账淹没。
     *
     * <p>钩子骨架没装上（{@code HostBridge.install} 没调）时**不抛**：那会以每 tick 一次的频率把游戏打死。
     * 记一条门面缺口（只记一次）并返回空派发——「没有派发点」这件事必须留痕，但不能成为新的崩溃点。
     */
    public static ClientHooks.TickDispatch fireClientTick(String point, Object context) {
        Objects.requireNonNull(point, "point");
        ClientHooks hooks = clientHooks;
        if (hooks == null) {
            if (!tickHooksMissingRecorded) {
                tickHooksMissingRecorded = true;
                recordGap(CapabilityGapCodes.Code.CLIENT_HOOK_UNRESOLVED.code(), "client-tick:" + point,
                        "宿主没有安装客户端钩子骨架，这一轮的模组 tick 钩子不会被调用（产品路径未接线）",
                        ATTRIBUTION_OURS);
            }
            return new ClientHooks.TickDispatch(List.of(), List.of(), List.of());
        }
        ClientHooks.TickDispatch dispatched = hooks.fireTick(point, context);
        for (ClientHooks.Binding binding : dispatched.delivered()) {
            if (TICK_EVIDENCE.add(binding.key())) {
                recordTick(point, binding.listener(), binding.modId());
            }
        }
        for (HostFailure failure : dispatched.failures()) {
            tickLines.add("tick failure " + failure.code() + " " + failure.detail());
        }
        return dispatched;
    }

    /** 本次登记的客户端钩子条数：自证行要能说出「装了 N 条」，否则 {@code dispatched=0} 分不清是没有钩子还是没派发。 */
    public static int clientHookCount() {
        ClientHooks hooks = clientHooks;
        return hooks == null ? 0 : hooks.size();
    }

    /** tick 派发证据行：由执行器在真的调用到监听器之后写入。 */
    /**
     * 记一条宿主门面的能力缺口：玩家的界面上少了一样东西，必须有一行带码的证据。
     *
     * <p>调用点在我们自己的注入处理器里——那里的失败不许把游戏打死，但也不许无声无息。
     */
    public static FacadeGap recordGap(String code, String subject, String detail, String attribution) {
        FacadeGap gap = new FacadeGap(code, subject, detail, attribution);
        List<FacadeGap> lines = new ArrayList<>(gapLines);
        lines.add(gap);
        gapLines = List.copyOf(lines);
        return gap;
    }

    /** 归因不明的缺口：证据不足就写「未归因」，不许猜一个更顺耳的。 */
    public static FacadeGap recordGap(String code, String subject, String detail) {
        return recordGap(code, subject, detail, ATTRIBUTION_UNATTRIBUTED);
    }

    /**
     * 本次运行记下的门面缺口（顺序与记录顺序一致）。
     *
     * <p><b>谁在读。</b>{@code HostLauncher.reportAbandoned}——启动摘要「本次加载我们放弃了什么」那一节，
     * 逐条打印 {@link FacadeGap#line()}。此前这里没有任何读者：AT 的成员定位不到、界面建不起来那批
     * 带码事实全落进这个列表再没人看，等于「定义了却没人消费」的藏账。
     */
    public static List<FacadeGap> gaps() {
        return gapLines;
    }

    public static void recordTick(String point, String listenerHandle, String modId) {
        tickLines.add("tick fired point=" + point + " listener=" + listenerHandle + " mod=" + modId);
    }

    private static String modIdOrVanilla() {
        String mod = CURRENT_MOD.get();
        return mod == null ? VANILLA : mod;
    }

    /**
     * 注册值类 → 白名单简单名：沿父类链按<b>名字</b>比对，不装载额外的类。
     *
     * <p>按名字而不是 {@code instanceof}：装载 {@code Item} 会触发它的静态初始化，而我们的宿主还没有
     * 完整的注册表底座——判类型这件事不该有副作用。
     */
    /**
     * 注册值的基类简单名：沿父类链往上找，**认哪个基类由 {@link RegistryKind} 说了算**。
     *
     * <p>此前这里硬编码了四个 FQN（Item / BlockItem / Block / EntityType），于是另外十四种基类
     * （声音、粒子、方块实体、村民职业、附魔、药水、状态效果…）永远返回自己的简单名，
     * 而 {@link #kindOf} 认不出它们 → 这条注册既没有值类型也没有槽位，**永远到不了回读**
     * ——账上写着「注册过」，差集里永远看不见它。
     *
     * <p>判据改为由枚举驱动：白名单认哪个简单名，这里就返回哪个。加一种槽位只改
     * {@link RegistryKind}，这里不会漏，因为「有没有值类型」和「有没有槽位」共用同一份名单。
     *
     * <p>代价（写明，不藏）：按**简单名**比较，所以自己写一个同名的 {@code Block} 也会命中。
     * 这与 {@link RegistryKind} 的既定口径一致（模组侧的构造形态本来就按基类收敛），
     * 而且落到这里的东西必须真的被当作那个基类注册进注册表，误认的后果是台账里多一行，不是错装。
     */
    private static String valueTypeOf(Class<?> type) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            String simple = current.getSimpleName();
            if (kindOf(simple) != null) {
                return simple;
            }
        }
        return type.getSimpleName();
    }

    private static RegistryKind kindOf(String entryType) {
        for (RegistryKind kind : RegistryKind.values()) {
            if (kind.supportsValueClass(entryType)) {
                return kind;
            }
        }
        return null;
    }

    private static EventKind eventKindOf(String point) {
        for (EventKind kind : EventKind.values()) {
            if (kind.fabricConstant().endsWith("." + point)) {
                return kind;
            }
        }
        return null;
    }

    private static String tickPointOf(String point) {
        return switch (point) {
            case "START_CLIENT_TICK", "END_CLIENT_TICK" -> point;
            default -> null;
        };
    }

    private static HostRegistry requireRegistry() {
        if (registry == null) {
            throw new IllegalStateException("宿主注册表没有安装：HostBridge.install 未调用就发生了注册调用");
        }
        return registry;
    }

    private static HostEvents requireEvents() {
        if (events == null) {
            throw new IllegalStateException("宿主派发器没有安装：HostBridge.install 未调用就发生了事件订阅");
        }
        return events;
    }

    private static ClientHooks requireHooks() {
        if (clientHooks == null) {
            throw new IllegalStateException("宿主钩子骨架没有安装：HostBridge.install 未调用就发生了客户端钩子订阅");
        }
        return clientHooks;
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 不得为空白");
        }
    }
}
