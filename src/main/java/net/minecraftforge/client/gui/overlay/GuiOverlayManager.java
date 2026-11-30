package net.minecraftforge.client.gui.overlay;

import com.google.common.collect.ImmutableList;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.class_2960;

/**
 * HUD 叠加层的登记表（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.gui.overlay.GuiOverlayManager}）。
 *
 * <p>上游：先预登记 {@link VanillaGuiOverlay}，再发 {@code RegisterGuiOverlaysEvent} 收模组的 overlay，
 * 按「插入顺序 + 模组的 before/after 排序」排成一张表，最后回填每个原版常量的 {@code type}。
 *
 * <p><b>已实现（真值）</b>：原版那 26 条按上游顺序预登记，{@link #getOverlays()} 与
 * {@link #findOverlay} 都查这张表——所以模组用 {@code VanillaGuiOverlay.CROSSHAIR.id()} 找得到一条真实的
 * {@link NamedGuiOverlay}，{@code type()} 也有值（上游也是注册完成后回填的）。
 *
 * <p><b>未实现</b>：
 * <ul>
 *   <li>{@link #init()} 抛带码异常：它要 {@code RegisterGuiOverlaysEvent}（本仓 {@code client/event/**} 目前没有
 *       这个类，归属 L5）与 {@code ModLoader#postEventWrapContainerInModOrder}。我们也没有调用它的启动点。</li>
 * </ul>
 *
 * <p><b>{@code getOverlays()} 的返回类型已对齐上游</b>：{@code ImmutableList<NamedGuiOverlay>}
 * （描述符 {@code ()Lcom/google/common/collect/ImmutableList;}）。guava 是 1.20.1 自带的库
 * （{@code 1.20.1-47.4.28.json} 的 libraries 段：{@code com.google.guava:guava:31.1-jre}），运行期本来就在
 * classpath 上，所以这不是「为了签名好看而拉一个新依赖」。
 */
public final class GuiOverlayManager {

    private static final Map<class_2960, NamedGuiOverlay> BY_NAME = new LinkedHashMap<>();
    private static final ImmutableList<NamedGuiOverlay> OVERLAYS = preRegisterVanillaOverlays();

    private static ImmutableList<NamedGuiOverlay> preRegisterVanillaOverlays() {
        ImmutableList.Builder<NamedGuiOverlay> ordered = ImmutableList.builder();
        for (VanillaGuiOverlay entry : VanillaGuiOverlay.values()) {
            NamedGuiOverlay named = new NamedGuiOverlay(entry.id(), entry.overlay);
            BY_NAME.put(entry.id(), named);
            ordered.add(named);
            entry.type = named;
        }
        return ordered.build();
    }

    private GuiOverlayManager() {}

    /** 按上游顺序的全部 overlay（当前只含原版那些：模组的要靠 {@link #init()} 收）。 */
    public static ImmutableList<NamedGuiOverlay> getOverlays() {
        return OVERLAYS;
    }

    /** 按 id 找一条；没有返回 {@code null}（上游 {@code @Nullable}）。 */
    public static NamedGuiOverlay findOverlay(class_2960 id) {
        return BY_NAME.get(id);
    }

    /**
     * 上游在这里发 {@code RegisterGuiOverlaysEvent} 并排定模组的 overlay。
     *
     * @throws UnsupportedOperationException 我们没有这条事件（{@code client/event/**} 缺 {@code RegisterGuiOverlaysEvent}），
     *                                       也没有调用它的启动点
     */
    public static void init() {
        throw new UnsupportedOperationException(
                "CLIENT_HUD_UNIMPLEMENTED: GuiOverlayManager#init —— 需要 RegisterGuiOverlaysEvent 与 "
                        + "ModLoader#postEventWrapContainerInModOrder，两者都不在本仓；模组的 overlay 目前不会进表"
                        + "（原版 26 条已预登记，见 getOverlays()）");
    }
}
