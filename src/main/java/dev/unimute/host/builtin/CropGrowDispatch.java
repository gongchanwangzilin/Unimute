package dev.unimute.host.builtin;

import dev.unimute.failure.CapabilityGapCodes;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2680;
import net.minecraftforge.event.level.BlockEvent.CropGrowEvent;
import net.minecraftforge.eventbus.api.Event.Result;

/**
 * 作物生长事件（{@code BlockEvent.CropGrowEvent.Pre/Post}）的派发：每个生长方块的 {@code randomTick} 头尾。
 *
 * <h2>为什么这条路要这样走</h2>
 *
 * <p>上游是拿补丁把 {@code ForgeHooks.onCropsGrowPre(...)} 塞进各生长方块 {@code randomTick} 的生长分支里。
 * 我们没有补丁面，所以用一次宿主自建的注入把「随机刻开始」和「随机刻结束」包起来：HEAD 派发 {@code Pre}，
 * {@code DENY} 时取消这一整刻（这些方法的随机刻里只有生长逻辑，取消等价于「这一步不长」），
 * RETURN 比对这一次刻有没有真的改掉方块状态，改了才派发 {@code Post}。
 *
 * <h2>上游在哪些方块上发这个事件（1.20.x 的补丁面，逐条抄来，不按「听说」）</h2>
 *
 * <ul>
 *   <li>{@code CropBlock}（{@code class_2302}）</li>
 *   <li>{@code StemBlock}（{@code class_2513}）</li>
 *   <li>{@code NetherWartBlock}（{@code class_2421}）</li>
 *   <li>{@code SugarCaneBlock}（{@code class_2523}）——生长在**正上方那一格**，所以这一路要多记一份上方状态</li>
 *   <li>{@code SweetBerryBushBlock}（{@code class_3830}）</li>
 *   <li>{@code ChorusFlowerBlock}（{@code class_2279}）——同甘蔗，长在正上方</li>
 * </ul>
 *
 * <p>{@code CactusBlock}/{@code SaplingBlock}/{@code BambooBlock} 的补丁只加了「区块没载入就不长」这类守卫，
 * <b>不发</b>这个事件，所以这里也没有它们的入口：多造一个入口等于让订阅方收到上游不会发的回调。
 *
 * <h2>与上游的三处差异，都要说出来</h2>
 *
 * <ol>
 *   <li><b>Pre 的触发时机</b>：上游只在「随机数落在生长阈值内」之后才发，我们在每次随机刻的 HEAD 就发。
 *       于是 {@code DEFAULT} 语义下一切照旧；{@code DENY} 语义一致（本来就不长，我们连滚都不滚）；
 *       差别在「被调用次数」——订阅方会看到比上游更多的 {@code Pre}。</li>
 *   <li><b>{@code ALLOW} 做不到</b>：强制推进生长需要绕过原版的随机数判定，宿主没有等价的推力。
 *       收到 {@code ALLOW} 时打一行 {@code crop-grow allow-unsupported …} 并按原版走，
 *       <b>不假装做到了</b>——静默按 {@code DEFAULT} 处理会让模组以为自己的加速生效了。</li>
 *   <li><b>{@code Post} 的判据是「方块真的变了」</b>：上游是在自己的生长分支里显式调用，我们是事后比对。
 *       两边在「长成了才发」上一致；差别是「长成了但状态没变」的形态我们看不见——原版这几条路径里没有这种形态。</li>
 * </ol>
 *
 * <p>参数类型写成 {@code Object} 的理由与 {@link HudDispatch#render} 相同：{@code InjectionWiring} 的
 * {@code HANDLER_CALLS} 要在注入之前按 public 解析这些成员，而那个类看不到 {@code net.minecraft}。
 * 收窄失败一律抛——那意味着注入签名与处理器对不上，每刻都会少派发一次而日志里什么都没有。
 */
public final class CropGrowDispatch {

    /** 这一刻开始时该位置的方块状态，以及（长在上方的方块才需要）正上方那一格的状态。 */
    private record Pending(class_2680 state, class_2680 above) {}

    /** 这次的起点状态；RETURN 时用它判断「有没有真的长」。随机刻只在服务端线程上跑。 */
    private static final ThreadLocal<Map<class_2338, Pending>> PENDING =
            ThreadLocal.withInitial(java.util.HashMap::new);

    /** 「ALLOW 做不到」只提示一次：每刻一行会把日志冲垮，而这条事实一次就够。 */
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    /** 「没有起点状态」也每个位置只提示一次：它是观测不是拒绝，刷屏会把真拒绝淹掉。 */
    private static final Set<String> SKIPPED = ConcurrentHashMap.newKeySet();

    private CropGrowDispatch() {
    }

    /**
     * {@code randomTick} 的 HEAD：派发 {@code Pre}。
     *
     * @param watchAbove 这个方块的生长是否发生在正上方那一格（甘蔗、紫颂花）；是的话连上方状态一起记，
     *                   {@link #after} 才判得出「往上长了」
     * @return 是否取消这一整刻（{@code DENY} 时为真）
     */
    public static boolean before(Object level, Object pos, Object state, boolean watchAbove) {
        class_1937 world = narrow(level, class_1937.class, "level");
        class_2338 position = narrow(pos, class_2338.class, "pos");
        class_2680 blockState = narrow(state, class_2680.class, "state");
        CropGrowEvent.Pre event = new CropGrowEvent.Pre(world, position, blockState);
        dev.unimute.host.EventDispatch.post(event);
        Result result = event.getResult();
        // 取消路径也要记起点：我们自己取消时 RETURN 处理器仍会到达，没有起点就会被误报成「状态丢失」。
        class_2680 above = watchAbove ? world.method_8320(position.method_10084()) : null;
        PENDING.get().put(position, new Pending(blockState, above));
        if (result == Result.DENY) {
            return true;
        }
        if (result == Result.ALLOW && REPORTED.add(position.toString())) {
            System.out.println("crop-grow allow-unsupported pos=" + position
                    + " state=" + blockState + " note=宿主无法强制推进生长，按原版随机刻继续"
                    + " (" + CapabilityGapCodes.Code.BLOCK_EVENT_GROW_ALLOW_UNSUPPORTED.code() + ")");
        }
        return false;
    }

    /** {@code randomTick} 的 RETURN：位置或正上方真的变了才派发 {@code Post}（上游也只在真的长成之后发）。 */
    public static void after(Object level, Object pos) {
        class_1937 world = narrow(level, class_1937.class, "level");
        class_2338 position = narrow(pos, class_2338.class, "pos");
        Pending pending = PENDING.get().remove(position);
        if (pending == null) {
            // 这不许抛：别的模组在同一个方法的 HEAD 上取消随机刻是**正常输入**（它的 mixin 优先级更高时，
            // 我们的 HEAD 处理器不会跑，而 RETURN 仍会到达）。抛出去会让一个完全正常的制品每刻崩一次，
            // 而症状指向它自己。所以按「这一拍没有起点状态、不出 Post」处理，并留一行，只留一次。
            if (SKIPPED.add(position.toString())) {
                System.out.println("crop-grow post-skipped pos=" + position
                        + " reason=no-head-state note=别的注入在 HEAD 上取消了这次随机刻"
                        + " (BLOCK_EVENT_GROW_STATE_LOST)");
            }
            return;
        }
        class_2680 grown = world.method_8320(position);
        boolean grewHere = !grown.equals(pending.state());
        boolean grewAbove = pending.above() != null
                && !world.method_8320(position.method_10084()).equals(pending.above());
        if (grewHere || grewAbove) {
            dev.unimute.host.EventDispatch.post(new CropGrowEvent.Post(world, position, pending.state(), grown));
        }
    }

    private static <T> T narrow(Object value, Class<T> type, String what) {
        if (!type.isInstance(value)) {
            throw new IllegalStateException("CROP_GROW_TYPE_MISMATCH: CropGrowDispatch 的 " + what
                    + " 收到 " + (value == null ? "null" : value.getClass().getName())
                    + "，注入点约定的是 " + type.getName() + "——注入签名与处理器对不上");
        }
        return type.cast(value);
    }
}
