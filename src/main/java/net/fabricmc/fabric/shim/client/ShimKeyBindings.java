package net.fabricmc.fabric.shim.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.class_304;

/**
 * 我们自己登记的键位表（<b>不是上游 API</b>，模组看不到这一层）。
 *
 * <p>为什么需要它：上游的 {@code KeyBindingHelper#registerKeyBinding} 靠 access widener 直接往原版
 * {@code class_304} 的两张私有静态表里插（{@code field_1657}: {@code Map<String, class_304>}、
 * {@code field_1658}: {@code Map<class_3675$class_306, class_304>}）。我们的编译面没有那个加宽，
 * 而两张表的<b>擦除类型都是 {@code Map}</b>——反射时无法按类型把它们分开，按名字猜字段名等于把
 * 「我们不知道」写成「我们知道」。
 *
 * <p>所以这里只做「收得下」：登记顺序即模组调用顺序，宿主把键位接进控制列表时按这张表来做。
 * 在那之前，模组注册的键位<b>不会出现在原版的控制列表里</b>——这是我们的缺口，要在启动摘要里说。
 */
public final class ShimKeyBindings {

    private static final List<class_304> REGISTERED = new ArrayList<>();

    private ShimKeyBindings() {
    }

    /** 登记一个键位；同一个实例重复登记只保留一条。 */
    public static synchronized void register(class_304 keyBinding) {
        Objects.requireNonNull(keyBinding, "keyBinding");
        for (class_304 existing : REGISTERED) {
            if (existing == keyBinding) {
                return;
            }
        }
        REGISTERED.add(keyBinding);
    }

    /** 已登记的键位，按登记顺序。 */
    public static synchronized List<class_304> registered() {
        return List.copyOf(REGISTERED);
    }
}
