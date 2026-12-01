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
 * <p><b>为什么每条 lambda 都写成「构造器实参」而不是构造器里的 switch</b>：
 * 上游的 26 条 lambda 是枚举常量自带的实现体，编译后在 {@code <clinit>} 里生成
 * {@code lambda$static$0} … {@code lambda$static$25}（按声明顺序）。
 * 真实制品会**按这个名字注入**：embeddium 对 {@code VanillaGuiOverlay.lambda$static$0} 下 {@code @Redirect}。
 * 写成构造器里的 switch 时，生成的名字是 {@code lambda$new$N}——名字对不上，注入目标在我们的类里
 * 「不存在」，于是这件制品的注入被判失败，而根因是我们自己的形态。
 *
 * <p><b>哪些不是</b>：占位叠加层一被派发就抛（{@link ForgeGui#unimplementedOverlay}）。原因是本宿主
 * 没有 HUD 派发路径——{@code GuiOverlayManager.init()} 没有调用点，{@code RenderGuiOverlayEvent} 也还没落地，
 * 所以这些 lambda 从来没有执行时机；而它们的上游方法体是 1000+ 行绘制代码，我们没有图形环境去核对。
 * 这里选择「结构照上游、执行即响亮失败」，不写看起来像实现却没人验过的绘制代码。
 */
public enum VanillaGuiOverlay {

    VIGNETTE("vignette", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "vignette"))),
    SPYGLASS("spyglass", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "spyglass"))),
    HELMET("helmet", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "helmet"))),
    FROSTBITE("frostbite", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "frostbite"))),
    PORTAL("portal", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "portal"))),
    HOTBAR("hotbar", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "hotbar"))),
    CROSSHAIR("crosshair", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "crosshair"))),
    BOSS_EVENT_PROGRESS("boss_event_progress", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "boss_event_progress"))),
    PLAYER_HEALTH("player_health", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            gui.renderHealth(screenWidth, screenHeight, guiGraphics)),
    ARMOR_LEVEL("armor_level", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            gui.renderArmor(guiGraphics, screenWidth, screenHeight)),
    FOOD_LEVEL("food_level", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            gui.renderFood(screenWidth, screenHeight, guiGraphics)),
    AIR_LEVEL("air_level", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "air_level"))),
    MOUNT_HEALTH("mount_health", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "mount_health"))),
    JUMP_BAR("jump_bar", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "jump_bar"))),
    EXPERIENCE_BAR("experience_bar", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "experience_bar"))),
    ITEM_NAME("item_name", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "item_name"))),
    SLEEP_FADE("sleep_fade", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "sleep_fade"))),
    POTION_ICONS("potion_icons", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "potion_icons"))),
    DEBUG_TEXT("debug_text", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "debug_text"))),
    FPS_GRAPH("fps_graph", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "fps_graph"))),
    RECORD_OVERLAY("record_overlay", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "record_overlay"))),
    TITLE_TEXT("title_text", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "title_text"))),
    SUBTITLES("subtitles", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "subtitles"))),
    SCOREBOARD("scoreboard", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "scoreboard"))),
    CHAT_PANEL("chat_panel", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "chat_panel"))),
    PLAYER_LIST("player_list", (gui, guiGraphics, partialTick, screenWidth, screenHeight) ->
            ForgeGui.unimplementedOverlay(new class_2960("minecraft", "player_list")));

    private final class_2960 id;
    final IGuiOverlay overlay;
    NamedGuiOverlay type;

    VanillaGuiOverlay(String id, IGuiOverlay overlay) {
        this.id = new class_2960("minecraft", id);
        this.overlay = overlay;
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
