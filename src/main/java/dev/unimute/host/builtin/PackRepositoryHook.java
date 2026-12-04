package dev.unimute.host.builtin;

import dev.unimute.host.builtin.packs.PackMount;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import net.minecraft.class_3288;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 宿主自有的注入源：把模组 jar 挂成资源包与数据包，并把栈顺序钉成「原版 &lt; 模组 &lt; 玩家资源包」。
 *
 * <p>目标是中间名 {@code class_3283}（原版 {@code PackRepository}）。为什么是它而不是客户端那个入口：
 * 客户端资源与世界数据走的是同一个类，只是构造时给的 {@code RepositorySource} 不同；在这一个类里接一次，
 * 两条通道就都在，而按包类型分别 hook 两处会漏掉第三处（世界数据包界面会自己再建一个仓库）。
 *
 * <p><b>为什么不是构造器</b>：`<init>` 只是 `ImmutableSet.copyOf(sources)` 存进 final 字段，追加不了；
 * 而 {@code reload()} 每次都会重算 {@code discoverAvailable()}，在那张返回表上并入我们的包，`/reload`、
 * 数据包界面、世界加载三处都自然覆盖。
 *
 * <p><b>为什么还要第二个注入点</b>：可用不等于有序。`rebuildSelected` 的返回值才是
 * {@code openAllSelected()} 交给资源管理器的顺序，而 `FallbackResourceManager` 从列表末尾往前取第一个命中
 * ——所以顺序必须由我们重排，不能指望 `Position` 的插入语义恰好排对。
 */
@Mixin(targets = "net.minecraft.class_3283")
public final class PackRepositoryHook {

    /**
     * 并入我们的包：`discoverAvailable()` 的返回表。
     *
     * <p><b>{@code cancellable = true} 不是可选项。</b>{@code setReturnValue} 在上游语义里先调
     * {@code CallbackInfo#cancel()}，没声明可取消就抛 {@code CancellationException}——第七轮真实启动正是这么死的
     * （`The call method_29212()Ljava/util/Map; is not cancellable`）。同理，凡是会 {@code cancel()} 或
     * {@code setReturnValue()} 的处理器都必须声明它，这一条由 {@code BuiltinHookCancellableDeclaredTest} 按字节扫。
     *
     * <p><b>必须 {@code setReturnValue}</b>，而且是**合并后的新表**：上游那张表是 {@code ImmutableMap}，
     * 改它直接 {@code UnsupportedOperationException}（第六轮真实启动死在 {@code Initializing game}）；
     * 就算可写，不回写等于没做——调用方读的是这个方法的返回值。
     *
     * <p>返回 {@code null} 时**不 set**：那说明我们没拿到原返回值（RETURN 回调没带进来），
     * 这时写一个我们编的表会把「我们没拿到」变成「上游没有包」。
     */
    @Inject(method = "method_29212()Ljava/util/Map;", at = @At("RETURN"), cancellable = true)
    public void unimuteMergePacks(CallbackInfoReturnable<Map> ci) {
        Map<String, class_3288> merged = PackMount.merged(ci.getReturnValue());
        if (merged != null) {
            ci.setReturnValue(merged);
        }
    }

    /** 重排选中包：`rebuildSelected(Collection)` 的返回列表。 */
    @Inject(method = "method_29208(Ljava/util/Collection;)Ljava/util/List;", at = @At("RETURN"), cancellable = true)
    public void unimuteOrderPacks(Collection<String> selected, CallbackInfoReturnable<List> ci) {
        ci.setReturnValue(PackMount.reorder(selected, ci.getReturnValue()));
    }

    /** 注入处理器由引擎实例化，因此必须是公开无参构造。 */
    public PackRepositoryHook() {
    }
}
