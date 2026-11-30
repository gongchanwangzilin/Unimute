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

    private static volatile ImmutableList<NamedGuiOverlay> overlays = preRegisterVanillaOverlays();

    /** 模组登记的叠加层（按排好的顺序）。原版那 26 条的绘制体是我们的「未实现」占位，不进这一列。 */
    private static final java.util.List<NamedGuiOverlay> MOD_OVERLAYS = new java.util.concurrent.CopyOnWriteArrayList<>();

    private static volatile boolean initialized;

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

    /** 按上游顺序的全部 overlay：原版 26 条 + {@link #init()} 收到的模组那些。 */
    public static ImmutableList<NamedGuiOverlay> getOverlays() {
        return overlays;
    }

    /** 模组登记的叠加层（按排好的顺序）。装配层只派发这一列——原版那些的绘制体是占位，调它必抛。 */
    public static java.util.List<NamedGuiOverlay> modOverlays() {
        return java.util.List.copyOf(MOD_OVERLAYS);
    }

    /** {@link #init()} 是否已经跑过（只跑一次：重复发登记事件会让模组把同一段叠两次）。 */
    public static boolean initialized() {
        return initialized;
    }

    /** 按 id 找一条；没有返回 {@code null}（上游 {@code @Nullable}）。 */
    public static NamedGuiOverlay findOverlay(class_2960 id) {
        return BY_NAME.get(id);
    }

    /**
     * 发 {@code RegisterGuiOverlaysEvent} 并把模组登记的叠加层按「挂在谁上/下」插进有序表。只跑一次。
     *
     * <p>幂等由 {@link #initialized()} 守：这条事件对模组来说是「登记一次」，重复投递会让同一段被叠两次，
     * 而两次的差别只有画面更亮一点——那种缺陷没人能从日志里看出来。
     *
     * <p>排序规则照上游：{@code registerAbove(id)} 插在该段**之前**，{@code registerBelow(id)} 插在**之后**，
     * {@code registerAboveAll} 追加到末尾，{@code registerBelowAll} 插到开头。锚点不存在或 id 与已有叠加层
     * 重名时不静默丢：逐条记 {@code skipped} 并印在自证行里。
     */
    public static void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        net.minecraftforge.client.event.RegisterGuiOverlaysEvent event =
                new net.minecraftforge.client.event.RegisterGuiOverlaysEvent();
        dev.unimute.host.EventDispatch.post(event);
        java.util.List<net.minecraftforge.client.event.RegisterGuiOverlaysEvent.Registration> registrations =
                event.registrations();
        java.util.List<NamedGuiOverlay> ordered = new java.util.ArrayList<>(overlays);
        java.util.List<String> skipped = new java.util.ArrayList<>();
        for (net.minecraftforge.client.event.RegisterGuiOverlaysEvent.Registration registration
                : registrations) {
            if (BY_NAME.containsKey(registration.id())) {
                skipped.add(registration.name() + "@id-duplicate=" + registration.id());
                continue;
            }
            NamedGuiOverlay named = new NamedGuiOverlay(registration.id(), registration.overlay());
            int anchor = -1;
            for (int index = 0; index < ordered.size(); index++) {
                if (ordered.get(index).id().equals(registration.relativeTo())) {
                    anchor = index;
                    break;
                }
            }
            if (registration.relativeTo() != null && anchor < 0) {
                skipped.add(registration.name() + "@anchor-absent=" + registration.relativeTo());
                continue;
            }
            int at;
            if (registration.relativeTo() == null) {
                at = registration.above() ? ordered.size() : 0;
            } else {
                at = registration.above() ? anchor : anchor + 1;
            }
            ordered.add(at, named);
            BY_NAME.put(named.id(), named);
            MOD_OVERLAYS.add(named);
        }
        overlays = ImmutableList.copyOf(ordered);
        // 自证行：0 也要打。没有这一行时「模组没登记」与「登记事件根本没发」在日志里长得一模一样。
        System.out.println("gui-overlays vanilla=" + (overlays.size() - MOD_OVERLAYS.size())
                + " mod=" + MOD_OVERLAYS.size() + " ordered=" + overlays.size()
                + " skipped=" + skipped.size()
                + (skipped.isEmpty() ? " reasons: none" : " reasons: " + String.join(", ", skipped)));
    }
}
