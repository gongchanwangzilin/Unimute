package dev.unimute.host.builtin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 窗口标题归我们：原版每设一次标题，我们就在它之后补一次我们的。
 *
 * <p>目标与方法是 1.20.1 的 intermediate 名：{@code class_1041}（{@code RenderSystem} 持有的窗口类）、
 * {@code method_4474(Ljava/lang/String;)V}（{@code setTitle}）。挂在这个方法的 RETURN 上而不是在某处设一次：
 * 原版启动过程会设好几次标题（建窗口、加载进度、进世界），只覆盖某一处，后面那次就换回去了——
 * 用户截图里那个 {@code Minecraft* 1.20.1} 正是这个形态。
 *
 * <p><b>处理器只做一件事：调 {@link WindowBrand}。</b>所有状态与逻辑都在那个普通类里，原因写在它的类注释上：
 * 处理器被合进目标类时，引用的本类静态字段会跟着搬过去而初始化不跟，目标类在自己构造期调处理器就读到
 * {@code null}，{@code ThreadLocal.get()} 直接 NPE，客户端死在标题屏之前（真实栈已抓到一次）。
 */
@Mixin(targets = "net.minecraft.class_1041")
public final class WindowTitleHook {

    /** 注入处理器由引擎实例化，因此必须是公开无参构造。 */
    public WindowTitleHook() {}

    @Inject(method = "method_4474(Ljava/lang/String;)V", at = @At("RETURN"))
    public void inject(CallbackInfo ci) {
        WindowBrand.enforce();
    }
}
