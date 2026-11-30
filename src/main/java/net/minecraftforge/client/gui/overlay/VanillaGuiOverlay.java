package net.minecraftforge.client.gui.overlay;

import net.minecraft.class_2960;

/**
 * 原版 HUD 的各段（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.gui.overlay.VanillaGuiOverlay}）。
 *
 * <p>它是<b>枚举</b>，而且常量与 {@code id()} 的字符串是从上游 {@code javap -c} 的静态初始化里
 * 逐个抄出来的（{@code VIGNETTE}→{@code minecraft:vignette} … {@code PLAYER_LIST}→{@code minecraft:player_list}）。
 * 顺序照抄上游的 {@code <clinit>}，因为模组会用 {@code ordinal()} 或者 {@code switch} 排序 HUD。
 *
 * <p>为什么 id 要在 {@link #id()} 里现造而不是在 {@code <clinit>} 里存一份：模组常在它自己的
 * {@code <clinit>} 里读 {@code VanillaGuiOverlay.HOTBAR.id()}，那一刻我们还没走到客户端装配。
 * 现造只要求 {@code ResourceLocation} 能加载，不要求注册表已就绪。代价是每次调用一个新实例——
 * {@code ResourceLocation} 按值比较，模组用 {@code equals} 或当 map 键都照常工作。
 */
public enum VanillaGuiOverlay implements NamedGuiOverlay {

    VIGNETTE("vignette"),
    SPYGLASS("spyglass"),
    HELMET("helmet"),
    FROSTBITE("frostbite"),
    PORTAL("portal"),
    HOTBAR("hotbar"),
    CROSSHAIR("crosshair"),
    BOSS_EVENT_PROGRESS("boss_event_progress"),
    PLAYER_HEALTH("player_health"),
    ARMOR_LEVEL("armor_level"),
    FOOD_LEVEL("food_level"),
    AIR_LEVEL("air_level"),
    MOUNT_HEALTH("mount_health"),
    JUMP_BAR("jump_bar"),
    EXPERIENCE_BAR("experience_bar"),
    ITEM_NAME("item_name"),
    SLEEP_FADE("sleep_fade"),
    POTION_ICONS("potion_icons"),
    DEBUG_TEXT("debug_text"),
    FPS_GRAPH("fps_graph"),
    RECORD_OVERLAY("record_overlay"),
    TITLE_TEXT("title_text"),
    SUBTITLES("subtitles"),
    SCOREBOARD("scoreboard"),
    CHAT_PANEL("chat_panel"),
    PLAYER_LIST("player_list");

    private static final String NAMESPACE = "minecraft";

    private final String path;

    VanillaGuiOverlay(String path) {
        this.path = path;
    }

    @Override
    public class_2960 id() {
        return new class_2960(NAMESPACE, path);
    }

    /** 上游的 {@code type()}：枚举常量本身就是那个「有名字的叠加层」。 */
    public NamedGuiOverlay type() {
        return this;
    }
}
