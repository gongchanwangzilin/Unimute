package dev.unimute.host.builtin;

import dev.unimute.host.EventDispatch;
import net.minecraftforge.event.ForgeEventFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 客户端 tick 的派发点：原版 {@code Minecraft#tick}（{@code class_310#method_1574()V}）的头尾。
 *
 * <p><b>为什么是这个方法</b>：{@code ClientTickEvents.START_CLIENT_TICK/END_CLIENT_TICK} 在上游是
 * 「每个客户端 tick 开始/结束」，而 {@code Minecraft#tick()} 正是那个 tick 的唯一实现
 * （intermediary 名取自官方映射：{@code c ennet/minecraft/client/Minecraft net/minecraft/class_310}
 * 下的 {@code m ()V s tick method_1574}）。HEAD / RETURN 就是上游那两个锚点，不多不少。
 *
 * <p><b>为什么必须有一条真注入</b>：产品路径此前只把钩子表装上、没有派发点，模组的 tick 回调永不触发。
 * 派发逻辑全在 {@link ClientTickDispatch}，这里只做两件事：HEAD 报「开始了」，RETURN 报「结束了」。
 * 站点解析不到时引擎按缺席记账（{@code builtin-site … state=absent}），日志里不会有「看起来派发了」的假象。
 *
 * <p><b>两条总线都在这一处派发</b>：Fabric 料的 {@code ClientTickEvents} 与 Forge 料的
 * {@code TickEvent.ClientTickEvent}（经 {@code ForgeEventFactory#onPreClientTick}）。此前只派发前者，
 * 而后者在本仓有 4 个 {@code onPre/PostClientTick}、{@code onRenderTickStart} 一类的产出点**零调用方**——
 * 一个只订阅 {@code ClientTickEvent} 的 Forge 模组，在我们的游戏里每 tick 一次也收不到，日志里没有一行。
 * 这是「注册成功了、永远不会被调用」的第二个面，所以在这里一并接上，并把 Forge 侧的投递条数印在
 * 同一行自证行上（{@code forge=N}）——0 条也是结论，不许静默。
 *
 * <p>Forge 事件先派发、Fabric 后派发：自证行由 Fabric 那次打印，这样这一行里的 {@code forge=N}
 * 已经是本 tick 的数，而不是上一个 tick 的。
 *
 * <p>体型与 {@link InGameHudHook}/{@link CropGrowHook} 一致：不取消任何东西
 * （{@code Minecraft#tick} 被取消等于游戏停摆），所以这里不声明 {@code cancellable}。
 */
@Mixin(targets = "net.minecraft.class_310")
public final class ClientTickHook {

    /** 注入处理器由引擎实例化，因此必须是公开无参构造。 */
    public ClientTickHook() {}

    @Inject(method = "method_1574()V", at = @At("HEAD"))
    public void unimuteClientTickStart(CallbackInfo ci) {
        int beforeForge = EventDispatch.deliveredCount();
        ForgeEventFactory.onPreClientTick();
        ClientTickDispatch.start(net.minecraft.class_310.method_1551(),
                EventDispatch.deliveredCount() - beforeForge);
    }

    @Inject(method = "method_1574()V", at = @At("RETURN"))
    public void unimuteClientTickEnd(CallbackInfo ci) {
        int beforeForge = EventDispatch.deliveredCount();
        ForgeEventFactory.onPostClientTick();
        ClientTickDispatch.end(net.minecraft.class_310.method_1551(),
                EventDispatch.deliveredCount() - beforeForge);
    }
}
