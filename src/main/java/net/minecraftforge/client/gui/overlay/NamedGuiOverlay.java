package net.minecraftforge.client.gui.overlay;

import net.minecraft.class_2960;

/**
 * 「有名字的叠加层」（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.gui.overlay.NamedGuiOverlay}）。
 *
 * <p>它是原版 HUD 各段的名字（{@code minecraft:hotbar} 这类）与顺序号的来源：模组用
 * {@code RegisterGuiOverlaysEvent.registerAbove(VanillaGuiOverlay.HOTBAR.id(), ...)} 把自己的叠加层
 * 挂在原版某一段的上面，所以 {@link #id()} 的返回值必须是**真的标识符**——
 * 给 null 或空串会让「挂在谁上面」这一步静默失效（叠加层还在，位置全错）。
 */
public interface NamedGuiOverlay {

    /** 这一段的标识符（例如 {@code minecraft:hotbar}）。 */
    class_2960 id();

    /**
     * 这一段的顺序名，供排序与诊断读。
     *
     * <p>声明成 {@code default} 而不是抽象方法：{@link VanillaGuiOverlay} 是枚举，
     * 枚举的 {@code name()} 是 {@code final} 的，子类无法覆盖——把它写成抽象方法会让那个枚举编不过。
     */
    default String name() {
        return id().toString();
    }
}
