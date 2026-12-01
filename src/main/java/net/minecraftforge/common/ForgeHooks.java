package net.minecraftforge.common;

import net.minecraft.class_1657;
import net.minecraft.class_2680;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.IEventBus;

/**
 * Forge 的「原版钩子」面（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.ForgeHooks}）。
 *
 * <p>上游这个类有一千多行，绝大多数成员是「Forge 改原版行为时插进去的钩子」，宿主不跑那段原版流程就用不到。
 * 这里按**上游签名**实现我们真实会被模组调到的那部分，未实现的成员**不声明**——调用它们的模组在链接期
 * 拿到 {@code NoSuchMethodError}，而不是拿到一个编出来的常量继续跑到别的分支上去崩。
 *
 * <p><b>已实现</b>：
 * <ul>
 *   <li>{@link #isCorrectToolForDrops}: 上游 {@code ForgeHooks.java:229}。语义逐行照抄：
 *       方块不要求正确工具 → 投 {@code PlayerEvent.HarvestCheck}（上游 {@code ForgeEventFactory.doPlayerHarvestCheck}，
 *       被取消即「挖不动」）；要求正确工具 → 直接问玩家 {@code Player#hasCorrectToolForDrops}。
 *       两条都走原版判据，我们不加自己的工具规则。</li>
 * </ul>
 */
public final class ForgeHooks {

    private ForgeHooks() {
    }

    /**
     * 这个玩家用当前手持能不能挖下这个方块（上游:229）。
     *
     * <p>上游写法：
     * <pre>
     * if (!state.requiresCorrectToolForDrops())
     *     return ForgeEventFactory.doPlayerHarvestCheck(player, state, true);
     * return player.hasCorrectToolForDrops(state);
     * </pre>
     * 其中 {@code doPlayerHarvestCheck} 就是「投 {@code HarvestCheck}，返回事件未被取消时的 {@code success}」。
     * 这里按同一形态实现：事件被取消（或监听器把 {@code canHarvest} 置假）就返回假，
     * 不因为我们没有 {@code ForgeEventFactory} 这一层就把事件吞掉——吞掉的话，
     * 监听 {@code HarvestCheck} 的模组会「注册成功但永远收不到事件」。
     *
     * @param state  目标方块状态
     * @param player 玩家
     * @return 能不能挖下
     */
    public static boolean isCorrectToolForDrops(class_2680 state, class_1657 player) {
        if (!state.method_29291()) {
            PlayerEvent.HarvestCheck check = new PlayerEvent.HarvestCheck(player, state, true);
            IEventBus bus = MinecraftForge.EVENT_BUS;
            boolean cancelled = bus.post(check);
            return !cancelled && check.canHarvest();
        }
        return player.method_7305(state);
    }
}
