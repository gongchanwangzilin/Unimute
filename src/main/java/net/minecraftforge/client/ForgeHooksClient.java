package net.minecraftforge.client;

import java.util.Map;
import java.util.Set;
import net.minecraft.class_1087;
import net.minecraft.class_1088;
import net.minecraft.class_1092;
import net.minecraft.class_2960;
import net.minecraft.class_332;
import net.minecraft.class_437;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.common.MinecraftForge;

/**
 * Forge 客户端钩子（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.ForgeHooksClient}，上游源码
 * {@code MCForge-1.20.1/src/main/java/net/minecraftforge/client/ForgeHooksClient.java}）。
 *
 * <p>为什么由我们提供：模组的字节码里直接带着这个类型名——一类是 {@code @Mixin(ForgeHooksClient.class)}
 * 打进这些钩子点（journeymap、modernfix），一类是调用静态成员。上游 jar 不进运行期 classpath，
 * 所以这些成员必须由宿主作答。
 *
 * <p><b>已实现（逐条对上游行号）</b>：
 * <ul>
 *   <li>{@code onRegisterAdditionalModels}:960 —— 把 id 集合交给
 *       {@link ModelEvent.RegisterAdditional} 并 {@code post} 到 {@link MinecraftForge#EVENT_BUS}。</li>
 *   <li>{@code onModifyBakingResult}:470 —— {@code post} {@link ModelEvent.ModifyBakingResult}，
 *       原样交出调用方那张可写 map（不复制：复制会让模组的替换静默丢掉）。</li>
 *   <li>{@code onModelBake}:475 —— {@code post} {@link ModelEvent.BakingCompleted}。
 *       派发时把 {@code ModelManager}/{@code models}/{@code ModelBakery} 原样带进事件（见 {@code ModelEvent}）。</li>
 * </ul>
 *
 * <p><b>未实现、因此抛 {@link UnsupportedOperationException}</b>：
 * {@code drawScreen}:413 —— 上游先跑 {@code ScreenEvent.Render.Pre/Post} 再决定是否
 * {@code screen.renderWithTooltip(...)}；我们的客户端还没有屏幕渲染管线与这两个事件类型。
 * 抛而不是空转：空转会让「模组挂的渲染事件一次都没触发」表现成画面少东西，却没有任何一行证据。
 * 这段能力缺口已登记进本轮报告，等待 L5 的屏幕事件面落地后改真实现。
 */
public final class ForgeHooksClient {

    private ForgeHooksClient() {
    }

    /** 上游:960：把模组想追加的模型 id 交给 {@code ModelEvent.RegisterAdditional}。 */
    public static void onRegisterAdditionalModels(Set<class_2960> additionalModels) {
        MinecraftForge.EVENT_BUS.post(new ModelEvent.RegisterAdditional(additionalModels));
    }

    /** 上游:470：烘焙结果可改的时刻（模组在这里替换自己的模型）。 */
    public static void onModifyBakingResult(
            Map<class_2960, class_1087> models, class_1088 modelBakery) {
        MinecraftForge.EVENT_BUS.post(new ModelEvent.ModifyBakingResult(models, modelBakery));
    }

    /**
     * 上游:475：烘焙完成，把三个入参原样带进事件。
     *
     * <p>此前这里只是 {@code post(new BakingCompleted())}——事件没有访问器，三个入参收到后丢掉。
     * 现在 {@code BakingCompleted} 有了上游那三个字段，这里就必须真把值交出去：
     * 否则模组订阅了、拿到了事件，{@code getModels()} 却答不出来。
     */
    public static void onModelBake(
            class_1092 modelManager, Map<class_2960, class_1087> models, class_1088 modelBakery) {
        MinecraftForge.EVENT_BUS.post(new ModelEvent.BakingCompleted(modelManager, models, modelBakery));
    }

    /** 上游:413：每帧画屏幕。未实现——详见类注释（缺 {@code ScreenEvent.Render} 与渲染管线）。 */
    public static void drawScreen(
            class_437 screen, class_332 guiGraphics, int mouseX, int mouseY, float partialTick) {
        throw new UnsupportedOperationException(
                "unimute 垫片未实现 net.minecraftforge.client.ForgeHooksClient#drawScreen(Screen, GuiGraphics, int, int, float)："
                        + "上游要先派发 ScreenEvent.Render.Pre/Post 再按返回值决定是否 screen.renderWithTooltip(...)，"
                        + "而我们的客户端还没有屏幕渲染管线与这两个事件类型。这是加载器的能力缺口（我方债），不是模组写错；"
                        + "看到本异常说明有代码直接调了这个钩子");
    }
}
