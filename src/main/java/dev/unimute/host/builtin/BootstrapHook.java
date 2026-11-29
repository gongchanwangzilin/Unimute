package dev.unimute.host.builtin;

import dev.unimute.host.PendingEntrypoints;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 宿主自有的注入源（{@code owner=HOST source=BUILTIN}）：原版引导一结束就触发待执行入口点。
 *
 * <p>为什么是这个位置：原版 {@code net.minecraft.server.Bootstrap.bootStrap()} 由
 * {@code net.minecraft.client.main.Main} 调用，它在原版注册表（{@code BuiltInRegistries}）装填完之前就返回了
 * 我们的执行时机，于是任何碰注册表的入口点都撞 {@code IllegalStateException: Not bootstrapped}。
 * 把入口点挂到 {@code bootStrap()} 的 RETURN 上，是「注册表已就绪、客户端还没初始化」这一格：
 * 这是 ModInitializer 该跑的时候，而不是我们自己挑的时候。
 *
 * <p>名字来源（逐条可查，不猜）：
 *
 * <ul>
 *   <li>类 {@code net.minecraft.server.Bootstrap} → 混淆名 {@code acs}
 *       （{@code maps/client-mappings-1.20.1.txt:43020}），→ intermediary {@code net/minecraft/class_2966}
 *       （{@code maps/intermediary/mappings/mappings.tiny:12670}）；</li>
 *   <li>方法 {@code bootStrap()V} → 混淆名 {@code a}（同上文件 {@code 43031}），→ {@code method_12851}，
 *       描述符 {@code ()V}（{@code mappings.tiny:12674}）。</li>
 * </ul>
 *
 * <p>处理器体只做一件事：{@link PendingEntrypoints#triggerFromBootstrap()}。触发器自己带一次性守卫，
 * 因为 RETURN 注入在有多条返回指令的方法上会插入多处——「引导状态」是进程级事实，入口点不能跑第二遍。
 */
@Mixin(targets = BootstrapHook.TARGET_CLASS)
public final class BootstrapHook {

    /** 原版引导类的 intermediary 名（mojmap {@code net.minecraft.server.Bootstrap}）。 */
    public static final String TARGET_CLASS = "net.minecraft.class_2966";

    /** {@code bootStrap()V} 的 intermediary 名；兜底路径按它反射调用，与注入点同一个方法。 */
    public static final String BOOT_STRAP = "method_12851";

    /** 引导方法的描述符：无参无返回，因此注入点不消耗任何栈上的值。 */
    public static final String BOOT_STRAP_DESCRIPTOR = "()V";

    /**
     * 引导方法返回时被调用。
     *
     * <p>必须是 {@code static}：目标是静态方法 {@code bootStrap()V}，注入层对「静态方法里调实例处理器」直接拒绝
     * （{@code MERGE_INSTANCE_HANDLER_IN_STATIC_METHOD}）——那是对的，因为静态方法里根本没有 {@code this} 可传。
     */
    @Inject(method = "method_12851()V", at = @At("RETURN"))
    public static void inject(CallbackInfo ci) {
        PendingEntrypoints.triggerFromBootstrap();
    }
}
