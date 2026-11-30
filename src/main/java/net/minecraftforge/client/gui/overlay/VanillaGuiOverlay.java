package net.minecraftforge.client.gui.overlay;

import net.minecraft.class_2960;

/**
 * 原版 HUD 叠加层（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.gui.overlay.VanillaGuiOverlay}），顺序与上游逐个一致。
 *
 * <p><b>哪些是真值</b>：26 个常量、它们各自的名字（{@code minecraft:xxx}）、{@code id()}、{@code type()}、
 * 以及枚举顺序——语料在**方法体**里取了其中 11 个常量（{@code CROSSHAIR} 4、{@code HOTBAR} 2、
 * {@code BOSS_EVENT_PROGRESS} 2、{@code POTION_ICONS} 2，其余各 1），它们被当集合键、被 {@code ==} 比、
 * 被拿去 {@code id()}。所以常量必须是真实例、id 必须与上游逐字相同（差一个字，模组按 id 找叠加层就找不到）。
 *
 * <p><b>哪些不是</b>：{@code overlay} 一到被派发就抛（{@link ForgeGui#unimplementedOverlay}）。原因是本宿主
 * 没有 HUD 派发路径——{@code GuiOverlayManager.init()} 没有调用点，{@code RenderGuiOverlayEvent} 也还没落地，
 * 所以这些 lambda 从来没有执行时机；而它们的上游方法体是 1000+ 行绘制代码（原版 HUD 重绘），
 * 我们没有图形环境去核对。这里选择「结构照上游、执行即响亮失败」，不写看起来像实现却没人验过的绘制代码。
 *
 * <p>因此 lambda 里<b>不写</b>上游那些 {@code hideGui}/{@code shouldDrawSurvivalElements} 之类的守卫：
 * 守卫只决定「要不要画」，而画的那一步一定会抛；把守卫写死在这里只会让人以为这条路径通了。
 */
public enum VanillaGuiOverlay {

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

    private final class_2960 id;
    final IGuiOverlay overlay;
    NamedGuiOverlay type;

    VanillaGuiOverlay(String id) {
        this.id = new class_2960("minecraft", id);
        // 已移植的那三条走真实现；其余 23 条仍是占位（调它必抛并留一行痕）。
        // 判据按 id 写死而不是按枚举名：顺序或命名变了也仍然指到同一条叠加层。
        this.overlay = switch (id) {
            case "player_health" -> (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
                    gui.renderHealth(screenWidth, screenHeight, guiGraphics);
            case "armor_level" -> (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
                    gui.renderArmor(guiGraphics, screenWidth, screenHeight);
            case "food_level" -> (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
                    gui.renderFood(screenWidth, screenHeight, guiGraphics);
            default -> (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
                    ForgeGui.unimplementedOverlay(this.id);
        };
    }

    /** 上游：{@code new ResourceLocation("minecraft", id)}。 */
    public class_2960 id() {
        return id;
    }

    /** 上游：注册完成后由 {@code GuiOverlayManager} 回填；未回填前是 {@code null}（上游同样 {@code @Nullable}）。 */
    public NamedGuiOverlay type() {
        return type;
    }
}
