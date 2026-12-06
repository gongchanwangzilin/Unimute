package net.fabricmc.fabric.api.client.keybinding.v1;

import java.lang.reflect.Field;
import java.util.Objects;
import net.minecraft.class_304;
import net.minecraft.class_310;
import net.minecraft.class_3675;

/**
 * 上游 {@code fabric-key-binding-api-v1 1.0.37+1802ada577}（Minecraft 1.20.1）的 {@code KeyBindingHelper}。
 *
 * <p><b>依据</b>：{@code fabric-key-binding-api-v1-1.0.37+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}；原版 {@code class_304} 的字段表取自
 * {@code libs/minecraft-1.20.1-intermediary.jar} 的 {@code javap -p}：
 * {@code field_1654} = 默认键（final）、{@code field_1655} = 当前绑定的键。
 *
 * <h2>对齐情况（逐成员）</h2>
 *
 * <ul>
 *   <li>{@link #getBoundKeyOf(class_304)}——<b>已实现</b>。上游经 mixin 访问器
 *       {@code KeyBindingAccessor#fabric_getBoundKey()} 读当前绑定键；我们改不了原版字节码，
 *       所以反射读<b>同一个字段</b> {@code class_304.field_1655}（字段在 {@code javap -p} 里核过，
 *       类型 {@code class_3675$class_306}），读到的就是真值，不是编出来的默认键。
 *       注意不能用原版的 {@code method_1429()}：它返回的是 {@code field_1654}（默认键），
 *       在玩家改键之后与当前绑定键不是一回事。</li>
 *   <li>{@link #registerKeyBinding(class_304)}——<b>按缺口码拒绝</b>，但把上游的两条前置判据先做完：
 *       {@code requireNonNull(keyBinding, "key binding cannot be null")}，
 *       以及「{@code GameOptions} 已经初始化就抛 {@code IllegalStateException}」。
 *       缺的是**合并点**：上游把键位收进 {@code KeyBindingRegistryImpl.MODDED_KEY_BINDINGS}，
 *       再由打进 {@code GameOptions} 的 mixin 在构造时并进按键表；我们没有那条注入，
 *       收下键位也永远不会出现在控制设置里。所以不返回、不静默登记。</li>
 * </ul>
 */
public final class KeyBindingHelper {

    /** {@code class_304.field_1655}（当前绑定的键）：只解析一次，之后复用。 */
    private static volatile Field boundKeyField;

    private KeyBindingHelper() {
    }

    /**
     * 登记一个模组键位。
     *
     * <p>上游两条前置判据先执行（消息文本照抄），随后按缺口码拒绝——缺「键位并入 {@code GameOptions}」。
     */
    public static class_304 registerKeyBinding(class_304 keyBinding) {
        Objects.requireNonNull(keyBinding, "key binding cannot be null");
        class_310 client = class_310.method_1551();
        if (client != null && client.field_1690 != null) {
            throw new IllegalStateException("GameOptions has already been initialised");
        }
        dev.unimute.host.RegistryBridge.shimMemberUnimplemented(
                "fabric",
                "KeyBindingHelper#registerKeyBinding",
                "键位并入 GameOptions（MODDED_KEY_BINDINGS 的合并点，上游由打进 GameOptions 的 mixin 承担）");
        throw new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + " KeyBindingHelper.registerKeyBinding 需要把模组键位并进 GameOptions 的按键表"
                        + "（上游收进 KeyBindingRegistryImpl.MODDED_KEY_BINDINGS，再由注入进 GameOptions 的 mixin 合并），"
                        + "宿主没有这条注入，因此不实现。key=" + keyBinding.method_1423()
                        + "。这里不返回 keyBinding 本身：返回它等于告诉模组「已登记」，"
                        + "而玩家的控制设置里永远不会有这一项。");
    }

    /**
     * 这个键位当前绑的是什么键。
     *
     * <p>反射读 {@code class_304.field_1655}——与上游 mixin 访问器读的是同一个字段。
     */
    public static class_3675.class_306 getBoundKeyOf(class_304 keyBinding) {
        Objects.requireNonNull(keyBinding, "keyBinding");
        try {
            return (class_3675.class_306) field().get(keyBinding);
        } catch (IllegalAccessException | RuntimeException denied) {
            dev.unimute.host.RegistryBridge.shimMemberUnimplemented(
                    "fabric",
                    "KeyBindingHelper#getBoundKeyOf",
                    "class_304.field_1655 的可读性（上游经 mixin 访问器，我们经反射）");
            throw new UnsupportedOperationException(
                    dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                            + " KeyBindingHelper.getBoundKeyOf 读不到 class_304.field_1655（当前绑定键）："
                            + denied.getClass().getName() + ": " + denied.getMessage()
                            + "。上游经 mixin 访问器读同一个字段，我们没有那条注入，只能反射；"
                            + "反射被拒时如实抛，不返回默认键顶替（默认键与当前绑定键不是一回事）。",
                    denied);
        }
    }

    /** {@code class_304.field_1655}：只解析一次；找不到就是真的找不到，让调用点带码抛。 */
    private static Field field() {
        Field cached = boundKeyField;
        if (cached != null) {
            return cached;
        }
        synchronized (KeyBindingHelper.class) {
            if (boundKeyField == null) {
                try {
                    Field found = class_304.class.getDeclaredField("field_1655");
                    found.setAccessible(true);
                    boundKeyField = found;
                } catch (NoSuchFieldException missing) {
                    throw new IllegalStateException(
                            "class_304 里没有 field_1655（当前绑定键）：索引与运行期原版类不是同一版，"
                                    + "这不是模组的问题", missing);
                }
            }
            return boundKeyField;
        }
    }
}
