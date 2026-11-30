package net.minecraftforge.client.settings;

/**
 * 按键修饰键（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.client.settings.KeyModifier}）。
 *
 * <p>语料里用到的是常量本身（{@code KeyModifier.NONE} 6 次）：模组在构造 {@code KeyMapping}
 * 时把「需要按住哪个修饰键」当参数传下去，所以<b>枚举常量必须是真常量</b>，顺序照上游
 * （{@code CONTROL}、{@code SHIFT}、{@code ALT}、{@code NONE}）——模组会按 {@code ordinal()} 存进配置。
 *
 * <p><b>未实现</b>：{@code getActiveModifier()}（以及 {@code isKeyCodeModifier(...)}——它的参数类型是
 * {@code com.mojang.blaze3d.platform.InputConstants$Key}，那个类型的 intermediary 名我们还没核，所以不声明）。
 * 它们要问真实的输入状态，而我们的输入层还没有接线；被调用时抛带码异常，
 * 不返回 {@code NONE}——「没按修饰键」和「我们不知道」对模组来说是两个完全不同的世界。
 */
public enum KeyModifier {

    CONTROL,
    SHIFT,
    ALT,
    NONE;

    /** 上游的 {@code MODIFIER_VALUES}：除 {@code NONE} 之外的三个（顺序照上游）。 */
    public static final KeyModifier[] MODIFIER_VALUES = {CONTROL, SHIFT, ALT};

    /** 上游：当前按住的那个修饰键。 */
    public static KeyModifier getActiveModifier() {
        throw new UnsupportedOperationException("CLIENT_INPUT_UNSUPPORTED: KeyModifier.getActiveModifier() 需要读真实输入状态，"
                + "我们的输入层还没接线；返回 NONE 会让「按着 Shift」与「没按」变成同一件事");
    }

    /** 上游：可选的修饰键列表（含/不含 {@code NONE}）。 */
    public static java.util.List<KeyModifier> getValues(boolean includeNone) {
        return includeNone
                ? java.util.List.of(CONTROL, SHIFT, ALT, NONE)
                : java.util.List.of(MODIFIER_VALUES);
    }
}
