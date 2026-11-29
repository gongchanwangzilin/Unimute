package dev.unimute.host.builtin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 宿主自有的注入源（{@code owner=HOST source=BUILTIN}）：在主菜单初始化时执行我们自己的代码。
 *
 * <p>为什么走注入而不是等模组：这一个是**我们自己的门面**——玩家在标题界面看到的「Mods」按钮必须由我们
 * 画上去，而不是任何上游加载器画的。它也不依赖任何模组声明，所以每一次启动都会跑。
 *
 * <p>目标是中间名 {@code class_442}（原版 TitleScreen）、方法 {@code method_25426}（{@code init}）。
 * 注入点选 HEAD 而不是 RETURN，原因是 {@code Screen#init} 是 final 的，它内部先清空 children 再调子类的
 * {@code init}：在子类 {@code init} 的 HEAD 加控件不会被清掉，而在外面更晚的时机反而会。
 */
@Mixin(targets = "net.minecraft.class_442")
public final class TitleScreenHook {

    /**
     * 标题界面初始化时被调用。
     *
     * <p>v1 只证明「注入真的到达了这一行」：真正把按钮加进 children 的代码在下一步，
     * 因为那一步要用反射按中间名去拿 {@code MinecraftClient.getInstance().currentScreen} 并构造控件。
     * 这一行不写假话——它只声明自己到达了注入点。
     */
    @Inject(method = "method_25426()V", at = @At("HEAD"))
    public void inject(CallbackInfo ci) {
        System.out.println("unimute ui: title screen init hooked (owner=HOST source=BUILTIN)");
    }

    /** 注入处理器由引擎实例化，因此必须是公开无参构造：私有可能被引擎判成「处理器形态不支持」。 */
    public TitleScreenHook() {}
}
