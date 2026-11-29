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
 *
 * <p>第二个注入点 {@code TAIL} 只做一件事：**标题屏建完之后**问一次 {@link FrontNotice} 要不要弹
 * 「本次加载放弃了什么」。为什么必须等到 TAIL：一次性通知是另一个屏幕，在 HEAD 换屏会让标题屏的初始化
 * 在半路被换掉；在 TAIL，{@code init} 已经走完，换屏是普通的一次 {@code setScreen}。
 *
 * <p>两个处理器都只做一行转发，方法体里不出现本类自己的类型（{@code TitleScreenHook.class} /
 * {@code this}）——合入目标类之后那份类型引用没有对应物，会被注入层以
 * {@code MERGE_SELF_TYPE_REFERENCE} 拒掉。
 */
@Mixin(targets = "net.minecraft.class_442")
public final class TitleScreenHook {

    /**
     * 标题界面初始化时被调用（HEAD）。
     *
     * <p>真实动作交给 {@link ModsButton}：本方法只证明注入到达了这个点，并让按钮把自己落地之后读回来的
     * 事实（children 数、坐标、绑的是谁）打出来。失败一律带码抛出，不静默。
     */
    @Inject(method = "method_25426()V", at = @At("HEAD"))
    public void inject(CallbackInfo ci) {
        ModsButton.install();
    }

    /**
     * 标题界面初始化完成时被调用（TAIL）：启动完成的那一刻，弹一次加载报告通知。
     *
     * <p>弹不弹、弹几次由 {@link FrontNotice} 判断；这里只有一行转发，失败在里面折成带码的一行，
     * 绝不会把标题屏的初始化打死。
     */
    @Inject(method = "method_25426()V", at = @At("TAIL"))
    public void afterInit(CallbackInfo ci) {
        FrontNotice.offer();
    }

    /** 注入处理器由引擎实例化，因此必须是公开无参构造：私有可能被引擎判成「处理器形态不支持」。 */
    public TitleScreenHook() {}
}
