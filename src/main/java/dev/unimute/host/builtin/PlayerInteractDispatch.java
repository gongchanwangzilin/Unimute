package dev.unimute.host.builtin;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.class_1268;
import net.minecraft.class_1657;
import net.minecraft.class_2338;
import net.minecraft.class_2350;
import net.minecraft.class_2846;
import net.minecraft.class_3965;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent.LeftClickBlock.Action;
import net.minecraftforge.eventbus.api.Event.Result;

/**
 * 玩家交互事件（{@code PlayerInteractEvent.RightClickBlock/LeftClickBlock}）的派发：
 * 服务端 {@code ServerPlayerGameMode} 的两个入口。
 *
 * <h2>上游在这两处做什么，我们做到哪一步</h2>
 *
 * <p>上游用补丁把 {@code ForgeHooks.onRightClickBlock}/{@code onLeftClickBlock} 插进
 * {@code ServerPlayerGameMode#useItemOn} 与 {@code #handleBlockBreakAction}，然后按事件的四个字段分支：
 * 取消、{@code useBlock}、{@code useItem}、{@code getCancellationResult()}。
 *
 * <p>我们<b>只实现取消这一档</b>：HEAD 派发事件，被取消就按 {@code getCancellationResult()} 返回（左键则整段跳过）。
 * {@code useBlock}/{@code useItem} 的 {@code DENY}/{@code ALLOW} 需要改写方法中段的分支，宿主没有等价的推力，
 * 所以订阅方一旦设了非 {@code DEFAULT}，这里逐条打一行
 * {@code PLAYER_INTERACT_TRIGGER_UNSUPPORTED}——**不静默按 DEFAULT 处理**：那会让模组以为自己的「阻止方块交互」
 * 生效了，玩家看到的是「模组没反应」。
 *
 * <p>参数类型写成 {@code Object} 的理由与 {@link HudDispatch#render} 相同：{@code InjectionWiring} 的
 * {@code HANDLER_CALLS} 要在注入之前按 public 解析这些成员，而那个类看不到 {@code net.minecraft}。
 */
public final class PlayerInteractDispatch {

    /** 同一处、同一条理由只提示一次：右键每帧都可能到达，每帧一行会把日志冲垮。 */
    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    private PlayerInteractDispatch() {
    }

    /**
     * {@code useItemOn} 的 HEAD：派发 {@code RightClickBlock}。
     *
     * @return 被取消时的 {@code InteractionResult}；没有取消时 {@code null}（调用方据此走原版路径）
     */
    public static Object rightClickBlock(Object player, Object hand, Object hit) {
        class_1657 who = narrow(player, class_1657.class, "player");
        class_1268 whichHand = narrow(hand, class_1268.class, "hand");
        class_3965 hitVec = narrow(hit, class_3965.class, "hit");
        class_2338 position = hitVec.method_17777();
        PlayerInteractEvent.RightClickBlock event =
                new PlayerInteractEvent.RightClickBlock(who, whichHand, position, hitVec);
        dev.unimute.host.EventDispatch.post(event);
        reportIgnored(position, "right-click-block", event.getUseBlock(), event.getUseItem());
        return event.isCanceled() ? event.getCancellationResult() : null;
    }

    /**
     * {@code handleBlockBreakAction} 的 HEAD：派发 {@code LeftClickBlock}。
     *
     * @return 是否取消这一次破坏动作
     */
    public static boolean leftClickBlock(Object player, Object pos, Object direction, Object action) {
        class_1657 who = narrow(player, class_1657.class, "player");
        class_2338 position = narrow(pos, class_2338.class, "pos");
        class_2350 face = narrow(direction, class_2350.class, "direction");
        class_2846.class_2847 packetAction = narrow(action, class_2846.class_2847.class, "action");
        PlayerInteractEvent.LeftClickBlock event =
                new PlayerInteractEvent.LeftClickBlock(who, position, face, Action.convert(packetAction));
        dev.unimute.host.EventDispatch.post(event);
        reportIgnored(position, "left-click-block", event.getUseBlock(), event.getUseItem());
        return event.isCanceled();
    }

    /** 订阅方设了我们还不实现的字段时逐条留痕：静默按 DEFAULT 处理等于替订阅方做了决定。 */
    private static void reportIgnored(class_2338 pos, String site, Result useBlock, Result useItem) {
        if (useBlock != Result.DEFAULT && REPORTED.add(site + "|useBlock|" + pos)) {
            System.out.println("player-interact field-unsupported site=" + site + " pos=" + pos
                    + " field=useBlock value=" + useBlock
                    + " note=宿主只实现「取消」，这一项按原版继续 (PLAYER_INTERACT_TRIGGER_UNSUPPORTED)");
        }
        if (useItem != Result.DEFAULT && REPORTED.add(site + "|useItem|" + pos)) {
            System.out.println("player-interact field-unsupported site=" + site + " pos=" + pos
                    + " field=useItem value=" + useItem
                    + " note=宿主只实现「取消」，这一项按原版继续 (PLAYER_INTERACT_TRIGGER_UNSUPPORTED)");
        }
    }

    private static <T> T narrow(Object value, Class<T> type, String what) {
        if (!type.isInstance(value)) {
            throw new IllegalStateException("PLAYER_INTERACT_TYPE_MISMATCH: PlayerInteractDispatch 的 " + what
                    + " 收到 " + (value == null ? "null" : value.getClass().getName())
                    + "，注入点约定的是 " + type.getName() + "——注入签名与处理器对不上");
        }
        return type.cast(value);
    }
}
