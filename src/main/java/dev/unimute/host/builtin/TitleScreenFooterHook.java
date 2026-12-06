package dev.unimute.host.builtin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 主菜单左下角那行加载器身份：落点是原版主菜单 {@code class_442} 的 {@code render} 末尾。
 *
 * <p>为什么用 {@code RETURN} 而不是改原版那行版本串：原版那一行
 * （{@code Minecraft <版本>/<版本类型>}）是它的门面，我们一个字都不改；我们只在自己那一行
 * 紧接着它写出去——两行同左端点、同字体、同绘制方法，读起来是一段两行的角标。
 *
 * <p>处理器只做一行转发，逻辑与反射都在 {@link TitleFooter}：那里是普通类，静态状态由 JVM 在第一次调用时
 * 完成初始化，与目标类（本处理器被合进去的那一份）的构造顺序无关。
 */
@Mixin(targets = "net.minecraft.class_442")
public final class TitleScreenFooterHook {

    /** 注入处理器由引擎实例化，因此必须是公开无参构造。 */
    public TitleScreenFooterHook() {}

    @Inject(method = "method_25394(Lnet/minecraft/class_332;IIF)V", at = @At("RETURN"))
    public void inject(net.minecraft.class_332 graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        TitleFooter.draw(graphics);
    }
}
