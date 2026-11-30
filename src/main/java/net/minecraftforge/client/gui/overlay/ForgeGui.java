package net.minecraftforge.client.gui.overlay;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.class_1316;
import net.minecraft.class_1657;
import net.minecraft.class_2960;
import net.minecraft.class_310;
import net.minecraft.class_329;
import net.minecraft.class_332;
import net.minecraft.class_757;

/**
 * 能画 HUD 叠加层的 {@code Gui} 包装（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.gui.overlay.ForgeGui}）。
 *
 * <p>上游是个 700 多行的类：{@code Gui#render} 的覆写先发 {@code RenderGuiEvent.Pre}，然后把原版每个 HUD 元素
 * 拆成 {@link VanillaGuiOverlay} 里的一条 overlay 逐条派发，并在其中发 {@code RenderGuiOverlayEvent} 与
 * {@code CustomizeGuiOverlayEvent}。我们这边这三条事件、以及「按 id 排好序的 overlay 派发」都不存在
 * （{@code GuiOverlayManager.init()} 没有调用点），所以**绘制那一族只能是诚实的失败**：
 * 一律 {@link #unimplemented} 留痕一次并抛带码异常，而不是画一个看起来像 HUD 的假界面。
 *
 * <p><b>真值的部分（语料真的碰过的）</b>：
 * <ul>
 *   <li>构造器 {@code (Minecraft)}：上游 {@code super(mc, mc.m_91291_())}，我们同样把 ItemRenderer 交上去；</li>
 *   <li>{@code getMinecraft()}：上游返回 {@code Gui.minecraft}。那个字段在原版 {@code class_329} 里是
 *       {@code private final field_2035}（真客户端 jar 原文），子类读不到，所以这里存同一份引用再返回——
 *       <b>是同一个对象</b>，不是另造一份；</li>
 *   <li>{@code leftHeight}/{@code rightHeight}：上游就是字段默认 39、由 {@code render} 每帧重置；模组在方法体里
 *       读它们（各 1 次），所以必须是真字段；</li>
 *   <li>{@code setupOverlayRenderState(Z,Z)}：上游七步全是 {@code RenderSystem} 的现成调用，逐条照抄；</li>
 *   <li>{@code shouldDrawSurvivalElements()}：上游 {@code mc.gameMode.canHurtPlayer() && mc.getCameraEntity()
 *       instanceof Player}，同样是现成调用。</li>
 * </ul>
 *
 * <p>{@code Gui#render} 的覆写（{@code method_1753}）是唯一的例外：它留一次痕后调 {@code super}，
 * 即「原版 HUD 照画，但没有 Forge 的叠加层」。理由：玩家看到一个正常的原版 HUD，比看到一个异常好；
 * 而这条路径与上游的差别恰好只有「没有叠加层」，差别本身在这条痕里说清楚。
 */
public class ForgeGui extends class_329 {

    private static final Set<String> REPORTED = ConcurrentHashMap.newKeySet();

    /** 调试屏上「你在看什么」文字的出现距离（上游默认 20.0）。 */
    public static double rayTraceDistance = 20.0D;

    public int leftHeight = 39;
    public int rightHeight = 39;

    private final class_310 minecraft;

    public ForgeGui(class_310 mc) {
        super(mc, mc.method_1480());
        this.minecraft = mc;
    }

    public class_310 getMinecraft() {
        return minecraft;
    }

    /** 上游：开/关混合与深度测试，然后 {@code setShaderColor(1,1,1,1)} + {@code setShader(position_color)}。 */
    public void setupOverlayRenderState(boolean blend, boolean depthTest) {
        if (blend) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
        } else {
            RenderSystem.disableBlend();
        }
        if (depthTest) {
            RenderSystem.enableDepthTest();
        } else {
            RenderSystem.disableDepthTest();
        }
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.setShader(class_757::method_34540);
    }

    /** 上游：{@code mc.gameMode.canHurtPlayer() && mc.getCameraEntity() instanceof Player}。 */
    public boolean shouldDrawSurvivalElements() {
        return minecraft.field_1761.method_2908() && minecraft.method_1560() instanceof class_1657;
    }

    /** 上游 {@code m_280421_}：开 {@code RenderGuiEvent.Pre}，然后逐条派发 overlay。我们只画原版那一份。 */
    @Override
    public void method_1753(class_332 guiGraphics, float partialTick) {
        note("method_1753(render)",
                "CLIENT_HUD_OVERLAYS_ABSENT: ForgeGui#render —— 本宿主画原版 HUD（super），不下发 "
                        + "RenderGuiEvent/RenderGuiOverlayEvent，也不派发 IGuiOverlay");
        super.method_1753(guiGraphics, partialTick);
    }

    /** 上游 {@code m_280379_}：传送门紫幕叠加。 */
    protected void method_1746(class_332 guiGraphics, float strength) {
        unimplemented("method_1746(renderPortalOverlay)");
    }

    /** 上游 {@code m_280069_}：坐骑跳跃条。 */
    public void method_1752(class_1316 rideable, class_332 guiGraphics, int x) {
        unimplemented("method_1752(renderJumpMeter)");
    }

    /** 上游 {@code m_93091_}：断开连接时清 HUD 状态。 */
    public void method_1745() {
        unimplemented("method_1745(onDisconnected)");
    }

    protected void renderSpyglassOverlay(class_332 guiGraphics) {
        unimplemented("renderSpyglassOverlay");
    }

    protected void renderHelmet(float partialTick, class_332 guiGraphics) {
        unimplemented("renderHelmet");
    }

    protected void renderFrostbite(class_332 guiGraphics) {
        unimplemented("renderFrostbite");
    }

    protected void renderBossHealth(class_332 guiGraphics) {
        unimplemented("renderBossHealth");
    }

    public void renderHealth(int width, int height, class_332 guiGraphics) {
        unimplemented("renderHealth");
    }

    protected void renderArmor(class_332 guiGraphics, int width, int height) {
        unimplemented("renderArmor");
    }

    public void renderFood(int width, int height, class_332 guiGraphics) {
        unimplemented("renderFood");
    }

    protected void renderAir(int width, int height, class_332 guiGraphics) {
        unimplemented("renderAir");
    }

    protected void renderHealthMount(int width, int height, class_332 guiGraphics) {
        unimplemented("renderHealthMount");
    }

    protected void renderExperience(int x, class_332 guiGraphics) {
        unimplemented("renderExperience");
    }

    protected void renderSleepFade(int width, int height, class_332 guiGraphics) {
        unimplemented("renderSleepFade");
    }

    protected void renderHUDText(int width, int height, class_332 guiGraphics) {
        unimplemented("renderHUDText");
    }

    protected void renderFPSGraph(class_332 guiGraphics) {
        unimplemented("renderFPSGraph");
    }

    protected void renderRecordOverlay(int width, int height, float partialTick, class_332 guiGraphics) {
        unimplemented("renderRecordOverlay");
    }

    protected void renderTitle(int width, int height, float partialTick, class_332 guiGraphics) {
        unimplemented("renderTitle");
    }

    protected void renderSubtitles(class_332 guiGraphics) {
        unimplemented("renderSubtitles");
    }

    protected void renderChat(int width, int height, class_332 guiGraphics) {
        unimplemented("renderChat");
    }

    protected void renderPlayerList(int width, int height, class_332 guiGraphics) {
        unimplemented("renderPlayerList");
    }

    /** 某条 overlay 被真的派发到了：本宿主没有这条绘制路径，响亮失败（同一 id 只留痕一次）。 */
    static void unimplementedOverlay(class_2960 id) {
        throw fail("overlay@" + id,
                "CLIENT_HUD_UNIMPLEMENTED: IGuiOverlay@" + id + " —— 本宿主没有 HUD 派发路径"
                        + "（GuiOverlayManager.init 无调用点、无 RenderGuiOverlayEvent），这条原版叠加层无法绘制");
    }

    private static void unimplemented(String member) {
        throw fail(member, "CLIENT_HUD_UNIMPLEMENTED: ForgeGui#" + member
                + " —— 上游是 Forge 重绘的原版 HUD（含 RenderGuiOverlayEvent 派发），本宿主没有绘制路径");
    }

    private static UnsupportedOperationException fail(String member, String message) {
        note(member, message);
        return new UnsupportedOperationException(message);
    }

    private static void note(String member, String message) {
        if (REPORTED.add("ForgeGui#" + member)) {
            System.out.println(message);
        }
    }
}
