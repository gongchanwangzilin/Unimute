package net.fabricmc.fabric.api.event.player;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_1657;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2586;
import net.minecraft.class_2680;

/**
 * 上游 {@code fabric-api 0.92.12}（Minecraft 1.20.1）的 {@code PlayerBlockBreakEvents}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>上游公开面三项加三个嵌套接口：{@code BEFORE}、{@code AFTER}、{@code CANCELED}，以及
 * {@code Before#beforeBlockBreak}、{@code After#afterBlockBreak}、{@code Canceled#onBlockBreakCanceled}。
 * 全部实现，无未实现成员。签名逐字取自 {@code fabric-events-interaction-v0-0.92.12.jar} 的
 * {@code javap} 输出（{@code class_1937} 世界、{@code class_1657} 玩家、{@code class_2338} 方块坐标、
 * {@code class_2680} 方块状态、{@code class_2586} 方块实体，可能为 {@code null}）。
 *
 * <h2>三态语义</h2>
 *
 * <p>{@code BEFORE} 是唯一的布尔事件：任一监听器返回 {@code false} 即「不许破坏」。这里的聚合顺序是
 * 「全部调完、任何一个 false 都算 false」，与上游的「按顺序调、遇到 false 即为止」在结果上等价——
 * 副作用只有在后续监听器有 observable 行为时才不同，上游选择的是提前终止，本实现照抄提前终止。
 *
 * <h2>派发点</h2>
 *
 * <p>宿主还没有真实派发点：订阅会被记下来，回调一次都不会发生，启动摘要里以 {@code DEBT … EVENT_UNMAPPED} 说明。
 */
public final class PlayerBlockBreakEvents {

    private PlayerBlockBreakEvents() {
    }

    /** 破坏之前的否决权：返回 {@code false} 表示取消这次破坏。 */
    public static final Event<Before> BEFORE = EventFactory.createArrayBacked(Before.class,
            listeners -> (world, player, pos, state, entity) -> {
                for (Before listener : listeners) {
                    if (!listener.beforeBlockBreak(world, player, pos, state, entity)) {
                        return false;
                    }
                }
                return true;
            });

    /** 破坏之后的通知：返回值无意义，全部调用。 */
    public static final Event<After> AFTER = EventFactory.createArrayBacked(After.class,
            listeners -> (world, player, pos, state, entity) -> {
                for (After listener : listeners) {
                    listener.afterBlockBreak(world, player, pos, state, entity);
                }
            });

    /** 破坏被取消时的通知：返回值无意义，全部调用。 */
    public static final Event<Canceled> CANCELED = EventFactory.createArrayBacked(Canceled.class,
            listeners -> (world, player, pos, state, entity) -> {
                for (Canceled listener : listeners) {
                    listener.onBlockBreakCanceled(world, player, pos, state, entity);
                }
            });

    /** 破坏之前。 */
    public interface Before {

        /**
         * @return {@code false} 取消本次破坏；{@code true} 继续
         */
        boolean beforeBlockBreak(class_1937 world, class_1657 player, class_2338 pos, class_2680 state,
                class_2586 blockEntity);
    }

    /** 破坏之后。 */
    public interface After {

        void afterBlockBreak(class_1937 world, class_1657 player, class_2338 pos, class_2680 state,
                class_2586 blockEntity);
    }

    /** 破坏被取消。 */
    public interface Canceled {

        void onBlockBreakCanceled(class_1937 world, class_1657 player, class_2338 pos, class_2680 state,
                class_2586 blockEntity);
    }
}
