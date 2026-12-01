package net.minecraftforge.client;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.class_1792;
import net.minecraft.class_1799;
import net.minecraft.class_327;
import net.minecraft.class_332;
import net.minecraftforge.client.event.RegisterItemDecorationsEvent;
import net.minecraftforge.common.MinecraftForge;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.ItemDecoratorHandler}（上游 {@code @ApiStatus.Internal}；
 * 本仓没有 {@code org.jetbrains.annotations} 依赖，注解省略，类注释代替）。
 *
 * <p>把「物品格子上的额外绘制」按 {@code Item} 分好组，由物品渲染路径在画完耐久条与数量之后调用。
 * 类型名按 intermediary 写：{@code Item} = {@code class_1792}、{@code ItemStack} = {@code class_1799}、
 * {@code GuiGraphics} = {@code class_332}、{@code Font} = {@code class_327}
 * （{@code libs/maps/mojmap-intermediary-a577a487.tiny}，逐条用 {@code javap} 在
 * {@code libs/minecraft-1.20.1-intermediary.jar} 上复核过）。
 *
 * <p><b>已实现</b>（成员名、描述符、构造器可见性对齐上游 47.4.28）：
 * <ul>
 *   <li>{@code of(ItemStack)}：按 {@code stack.getItem()}（{@code class_1799#method_7909()}，描述符
 *       {@code ()Lnet/minecraft/class_1792;}）查表；查不到给空实例。这条是渲染路径每次都走的。</li>
 *   <li>{@code render(GuiGraphics, Font, ItemStack, int, int)}：先重置渲染状态，再逐条调用装饰器；
 *       装饰器返回 {@code true} 表示它改过状态，于是再重置一次——与上游逐行一致。</li>
 *   <li>{@code init()}：构造 {@code RegisterItemDecorationsEvent}，派发，然后把收集到的
 *       {@code Item → List<IItemDecorator>} 固化成查找表。</li>
 * </ul>
 *
 * <p><b>{@code init()} 的派发通道是一处已知差异，必须说清</b>：上游走
 * {@code ModLoader.get().postEventWrapContainerInModOrder(event)}（按模组依赖顺序逐模组派发，带容器包装）。
 * 我们的 {@code ModLoader} 垫片没有这个入口（{@code src/main/java/net/minecraftforge/fml/ModLoader.java}
 * 只声明了 {@code get()} 与 {@code isLoadingStateValid()}），而 {@code ForgeEventBus} 的注释写明
 * {@code FMLJavaModLoadingContext#getModEventBus()} 与 {@code MinecraftForge.EVENT_BUS} 拿到的是<b>同一个</b>
 * 实例——所以这里走 {@code MinecraftForge.EVENT_BUS.post(event)}：事件真的到达每一条用
 * {@code getModEventBus().addListener(...)} 登记的监听器，收集到的映射是真的。差异只在<b>顺序</b>：
 * 我们的总线按 {@code EventPriority} 派发，没有「按模组依赖顺序包装」这一层。
 * 不写成 {@code throw}：事件能真实送达，拒绝派发会让所有物品装饰静默消失。
 *
 * <p><b>未实现</b>：无。上游 47.4.28 的成员到此为止。
 */
public final class ItemDecoratorHandler {

    private final List<IItemDecorator> itemDecorators;

    private static Map<class_1792, ItemDecoratorHandler> DECORATOR_LOOKUP = Map.of();

    private static final ItemDecoratorHandler EMPTY = new ItemDecoratorHandler();

    private ItemDecoratorHandler() {
        this.itemDecorators = List.of();
    }

    private ItemDecoratorHandler(List<IItemDecorator> itemDecorators) {
        this.itemDecorators = List.copyOf(itemDecorators);
    }

    /** 派发 {@code RegisterItemDecorationsEvent} 并重建查找表；复用旧表会漏掉这一轮新登记的装饰。 */
    public static void init() {
        Map<class_1792, List<IItemDecorator>> decorators = new HashMap<>();
        MinecraftForge.EVENT_BUS.post(new RegisterItemDecorationsEvent(decorators));
        Map<class_1792, ItemDecoratorHandler> lookup = new HashMap<>();
        decorators.forEach((item, itemDecoratorList) -> lookup.put(item, new ItemDecoratorHandler(itemDecoratorList)));
        DECORATOR_LOOKUP = Map.copyOf(lookup);
    }

    /** 上游：{@code DECORATOR_LOOKUP.getOrDefault(stack.getItem(), EMPTY)}。 */
    public static ItemDecoratorHandler of(class_1799 stack) {
        return DECORATOR_LOOKUP.getOrDefault(stack.method_7909(), EMPTY);
    }

    /** 上游：重置渲染状态 → 逐条绘制 → 装饰器报告改过状态就再重置一次。 */
    public void render(class_332 guiGraphics, class_327 font, class_1799 stack, int xOffset, int yOffset) {
        resetRenderState();
        for (IItemDecorator itemDecorator : itemDecorators) {
            if (itemDecorator.render(guiGraphics, font, stack, xOffset, yOffset)) {
                resetRenderState();
            }
        }
    }

    /** 上游：{@code RenderSystem.enableDepthTest/enableBlend/defaultBlendFunc} 三条，均在 MC 客户端 jar 内（非重映射包名）。 */
    private void resetRenderState() {
        RenderSystem.enableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
    }
}
