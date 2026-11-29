package dev.unimute.host;

import dev.unimute.failure.HostCodes;
import dev.unimute.adapt.client.ClientHook;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 客户端钩子骨架：注册点登记得住、tick 打得出去、渲染线程有一个明确的入口。
 *
 * <p>本轮刻意只做骨架，因为「没有图形环境」不是拒绝模组的理由：
 * <ul>
 *   <li>{@link #headless()} 为真时（当前一律为真：宿主还没有窗口），渲染线程上的动作按调用点内联执行，
 *       而不是排队等一个永远不会到来的渲染线程；</li>
 *   <li>没有客户端钩子的模组完全合法，空实现是允许的——「模组不需要客户端钩子」与「模组要求了宿主
 *       支持不了的东西」是两件事，前者不产生任何记录；</li>
 *   <li>只有「登记了钩子但宿主没有对应注册点」才带码拒绝，缺口写成
 *       {@code CLIENT_HOOK_UNSUPPORTED} / {@code CLIENT_HOOK_UNRESOLVED}，不静默吞掉。</li>
 * </ul>
 *
 * <p>登记与派发顺序固定为 (注册点, 锚点, 模组标识, 监听器描述)，与登记顺序无关。
 */
public final class ClientHooks {

    /** 一条已登记的客户端钩子。 */
    public record Binding(ClientHook hook, String point, String listener, String modId) {

        public Binding {
            Objects.requireNonNull(hook, "binding.hook");
            requireText(point, "binding.point");
            requireText(listener, "binding.listener");
            requireText(modId, "binding.modId");
        }

        public String key() {
            return hook.key() + "|" + point + "|" + modId + "|" + listener;
        }
    }

    public sealed interface Result {
        record Bound(Binding binding) implements Result {}

        record Duplicate(Binding existing) implements Result {}

        record Rejected(HostFailure failure) implements Result {}

        /**
         * 宿主没有这个注册点/锚点：**能力缺口**，不是拒绝。
         *
         * <p>为什么单独一格而不是复用 {@link Rejected}：缺口默认继续加载并在摘要里逐条列出来，
         * 拒绝会让整件制品消失。两者混在一格里，调用方只能二选一，问题就会被推给下游去猜。
         */
        record Gap(HostRunner.Gap gap) implements Result {}
    }

    /** 与 {@link HostEvents.ListenerResolver} 同一形状：要么接上，要么给一条明确的缺口理由。 */
    @FunctionalInterface
    public interface ListenerResolver {
        HostEvents.Resolution resolve(String modId, String listener);
    }

    private final Set<Binding> bindings = new LinkedHashSet<>();
    /** live 通道：运行期交进来的 tick 监听器对象本身，键是 {@link Binding#key()}。 */
    private final Map<String, Object> live = new java.util.LinkedHashMap<>();
    private final ListenerResolver resolver;
    private final boolean headless;

    public ClientHooks(ListenerResolver resolver, boolean headless) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.headless = headless;
    }

    /** 没有图形环境的默认宿主：渲染线程动作内联执行，钩子照常登记。 */
    public static ClientHooks headless(ListenerResolver resolver) {
        return new ClientHooks(resolver, true);
    }

    public boolean headless() {
        return headless;
    }

    public Result bind(String modId, ClientHook hook, String point, String listener) {
        Objects.requireNonNull(modId, "modId");
        if (hook == null) {
            return new Result.Gap(new HostRunner.Gap(
                    HostCodes.CLIENT_HOOK_UNSUPPORTED,
                    modId,
                    "模组 " + modId + " 登记的客户端注册点宿主没有：宿主只有 " + ClientHook.byKey().keySet()));
        }
        if (point == null || !hook.supportsPoint(point)) {
            return new Result.Gap(new HostRunner.Gap(
                    HostCodes.CLIENT_HOOK_UNSUPPORTED,
                    modId,
                    "注册点 " + hook.key() + " 上宿主没有锚点 " + point + "（允许: " + hook.points() + "）"));
        }
        Binding binding = new Binding(hook, point, listener, modId);
        for (Binding existing : bindings) {
            if (existing.key().equals(binding.key())) {
                return new Result.Duplicate(existing);
            }
        }
        bindings.add(binding);
        return new Result.Bound(binding);
    }

    /**
     * 运行期绑定一条 tick 钩子：监听器对象本身留在表上，派发时直接调用。
     *
     * @param listener 模组交进来的对象；描述用它的类名，供日志与记账定位
     */
    public Result bindLive(String modId, String point, Object listener) {
        Objects.requireNonNull(modId, "modId");
        Objects.requireNonNull(listener, "listener");
        ClientHook hook = ClientHook.TICK;
        Result bound = bind(modId, hook, point, listener.getClass().getName());
        if (bound instanceof Result.Bound done) {
            live.put(done.binding().key(), listener);
        }
        return bound;
    }

    /** 一次 tick 派发的三栏结果：调用成功、声明了但接不到监听器、监听器抛异常。 */
    public record TickDispatch(List<Binding> delivered, List<Binding> unresolved, List<HostFailure> failures) {

        public TickDispatch {
            delivered = List.copyOf(delivered);
            unresolved = List.copyOf(unresolved);
            failures = List.copyOf(failures);
        }

        public boolean clean() {
            return failures.isEmpty();
        }
    }

    /**
     * 派发一次客户端 tick 的钩子（{@code START_CLIENT_TICK} 或 {@code END_CLIENT_TICK}）。
     *
     * <p>一个订阅都没有时三栏都是空的——空实现是合法的，不是缺口。
     * 「宿主还没接上监听器」与「监听器抛异常」分栏：前者是能力缺口，后者才是模组缺陷。
     */
    public TickDispatch fireTick(String point, Object tickContext) {
        Objects.requireNonNull(point, "point");
        List<Binding> delivered = new ArrayList<>();
        List<Binding> unresolved = new ArrayList<>();
        List<HostFailure> failures = new ArrayList<>();
        for (Binding binding : ordered()) {
            if (binding.hook() != ClientHook.TICK || !binding.point().equals(point)) {
                continue;
            }
            HostEvents.Resolution resolution = resolver.resolve(binding.modId(), binding.listener());
            if (resolution instanceof HostEvents.Resolution.Unresolved) {
                unresolved.add(binding);
                continue;
            }
            HostEvents.Listener listener = ((HostEvents.Resolution.Bound) resolution).listener();
            try {
                listener.onEvent(tickContext);
                delivered.add(binding);
            } catch (Exception | LinkageError thrown) {
                failures.add(HostFailure.refuseModDefect(
                        binding.modId(),
                        HostCodes.CLIENT_HOOK_FAILED,
                        "CLS-022",
                        "客户端钩子 " + binding.point() + " 的监听器 " + binding.listener() + " 抛出 "
                                + thrown.getClass().getName() + ": " + thrown.getMessage(),
                        List.of("client/" + binding.point())));
            }
        }
        return new TickDispatch(delivered, unresolved, failures);
    }

    /**
     * 渲染线程入口的骨架：宿主没有渲染线程时内联执行，有渲染线程时由它负责排队。
     *
     * <p>这一轮不排队、也不拒绝：渲染相关的动作在没有窗口的宿主上内联执行仍然是正确的语义
     * （它们只在真正需要绘制时才依赖窗口），把模组挡在这个入口外面才是错的。
     */
    public void onRenderThread(Runnable action) {
        Objects.requireNonNull(action, "action").run();
    }

    /** 已登记的客户端钩子，按固定顺序。 */
    public List<Binding> bindings() {
        return ordered();
    }

    public int size() {
        return bindings.size();
    }

    private List<Binding> ordered() {
        List<Binding> sorted = new ArrayList<>(bindings);
        sorted.sort(Comparator.comparing((Binding binding) -> binding.hook().key())
                .thenComparing(Binding::point)
                .thenComparing(Binding::modId)
                .thenComparing(Binding::listener));
        return List.copyOf(sorted);
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Binding 字段不得为空: " + field);
        }
    }
}
