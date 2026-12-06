package net.fabricmc.fabric.api.client.keybinding.v1;

import java.util.Objects;
import net.fabricmc.fabric.shim.client.ShimKeyBindings;
import net.minecraft.class_304;
import net.minecraft.class_3675;

/**
 * 上游 {@code fabric-key-binding-api-v1 0.92.2}（Minecraft 1.20.1）的 {@code KeyBindingHelper}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>公开面逐字取自 {@code javap -p -s}：私有构造器加两个静态方法
 * {@code registerKeyBinding(class_304) -> class_304} 与
 * {@code getBoundKeyOf(class_304) -> class_3675$class_306}。
 *
 * <h2>行为</h2>
 *
 * <ul>
 *   <li>{@link #registerKeyBinding}：校验非空、记进我们的键位表、把同一个实例原样返回
 *       （上游也是返回入参，模组习惯写 {@code var key = KeyBindingHelper.registerKeyBinding(new ...)}）。</li>
 *   <li>{@link #getBoundKeyOf}：读原版公开的 {@code method_1429()}（{@code getBoundKey}）——
 *       上游靠加宽直接读字段，读的是同一份数据，所以这里没有可观察差异。</li>
 * </ul>
 *
 * <h2>与上游的差异</h2>
 *
 * <ul>
 *   <li><b>B（不可继承）</b>：上游的 {@code registerKeyBinding} 把键位插进原版 {@code class_304} 的两张
 *       私有静态表。那两张表的擦除类型都是 {@code Map}（{@code field_1657}: id → 键位，
 *       {@code field_1658}: 物理键 → 键位），反射无法按类型区分，按名字猜等于伪造事实。
 *       我们因此只登记、不改原版表——<b>模组注册的键位暂时不会出现在原版的控制列表里</b>。</li>
 *   <li><b>B（视野）</b>：即使登记表被宿主读走，宿主也还没有「把键位接进控制列表」这一步。
 *       这一条与上一条一起进启动摘要的缺口栏。</li>
 * </ul>
 */
public final class KeyBindingHelper {

    private KeyBindingHelper() {
    }

    /**
     * 登记一个键位。
     *
     * @param keyBinding 模组新建的键位
     * @return 同一个实例，便于链式写法
     */
    public static class_304 registerKeyBinding(class_304 keyBinding) {
        Objects.requireNonNull(keyBinding, "keyBinding");
        ShimKeyBindings.register(keyBinding);
        return keyBinding;
    }

    /**
     * 取这个键位当前绑定的物理键。
     *
     * @param keyBinding 键位
     * @return 当前绑定
     */
    public static class_3675.class_306 getBoundKeyOf(class_304 keyBinding) {
        return Objects.requireNonNull(keyBinding, "keyBinding").method_1429();
    }
}
