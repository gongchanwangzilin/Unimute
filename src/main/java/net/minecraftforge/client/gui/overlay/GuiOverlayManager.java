package net.minecraftforge.client.gui.overlay;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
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
 *   <li>上游 {@code getOverlays()} 的返回类型是 guava 的 {@code ImmutableList}，这里返回
 *       {@code Collections.unmodifiableList}——<b>描述符因此不同</b>（{@code ()Ljava/util/List;} vs
 *       {@code ()Lcom/google/common/collect/ImmutableList;}）。原因很具体：本项目的编译期 classpath 只有
 *       MC 的 intermediary jar 与 commons-lang3 / maven-artifact，guava 不在里面。语料从未引用本类
 *       （{@code phase=-}），等编译期 classpath 补上 guava 再把返回类型对齐，不在这里造一个假的
 *       {@code ImmutableList} 子类。</li>
 * </ul>
 */
public final class GuiOverlayManager {

    private static final Map<class_2960, NamedGuiOverlay> BY_NAME = new LinkedHashMap<>();
    private static final List<NamedGuiOverlay> OVERLAYS;

    static {
        List<NamedGuiOverlay> ordered = new ArrayList<>();
        for (VanillaGuiOverlay entry : VanillaGuiOverlay.values()) {
            NamedGuiOverlay named = new NamedGuiOverlay(entry.id(), entry.overlay);
            BY_NAME.put(entry.id(), named);
            ordered.add(named);
            entry.type = named;
        }
        OVERLAYS = Collections.unmodifiableList(ordered);
    }

    private GuiOverlayManager() {}

    /** 按上游顺序的全部 overlay（当前只含原版那些：模组的要靠 {@link #init()} 收）。 */
    public static List<NamedGuiOverlay> getOverlays() {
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
