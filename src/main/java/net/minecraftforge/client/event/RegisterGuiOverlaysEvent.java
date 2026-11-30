package net.minecraftforge.client.event;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.class_2960;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 登记 HUD 叠加层（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.event.RegisterGuiOverlaysEvent}）。
 *
 * <p>语料里 {@code registerAbove} 13 次——模组把自己的 HUD 段挂到原版某一段的上面。
 *
 * <p><b>已实现</b>：四个登记入口都真的记进一张有序表，并保留「挂在哪一段的上/下」这条相对位置；
 * 同一个标识符重复登记立刻拒绝（叠加层按 id 定位，重名会让「挂在它上面」指向不确定的那一个）。
 *
 * <p><b>未实现</b>：把这张表交给 HUD 装配（{@code ForgeGui} 那一层还没有消费点）。
 * 位置关系记下来了，装配接上时直接按它排序，不另建一份顺序表——同一件事只许有一个实现。
 */
public class RegisterGuiOverlaysEvent extends Event implements IModBusEvent {

    /**
     * 一条登记：叠加层本体 + 它相对哪一段（{@code null} 表示「最上面/最下面」）。
     *
     * @param above {@code true} 表示挂在 {@code relativeTo} 之上，{@code false} 表示之下
     */
    public record Registration(class_2960 id, String name, IGuiOverlay overlay, boolean above, class_2960 relativeTo) {}

    private final List<Registration> registrations = new ArrayList<>();

    public RegisterGuiOverlaysEvent() {}

    /** 挂到所有叠加层之下。 */
    public void registerBelowAll(String name, IGuiOverlay overlay) {
        add(name, overlay, false, null);
    }

    /** 挂到指定段之下。 */
    public void registerBelow(class_2960 relativeTo, String name, IGuiOverlay overlay) {
        add(name, overlay, false, Objects.requireNonNull(relativeTo, "相对的那一段"));
    }

    /** 挂到指定段之上。 */
    public void registerAbove(class_2960 relativeTo, String name, IGuiOverlay overlay) {
        add(name, overlay, true, Objects.requireNonNull(relativeTo, "相对的那一段"));
    }

    /** 挂到所有叠加层之上。 */
    public void registerAboveAll(String name, IGuiOverlay overlay) {
        add(name, overlay, true, null);
    }

    private void add(String name, IGuiOverlay overlay, boolean above, class_2960 relativeTo) {
        Objects.requireNonNull(name, "叠加层名字");
        Objects.requireNonNull(overlay, "叠加层绘制体");
        // 上游的 id 是 "modid:name" 里的 name 部分配上模组自己的命名空间；我们在这里只做重名检查，
        // 命名空间由装配点带上（它才知道此刻是哪个模组）——名字重名已经足够早地抓住真正的冲突。
        for (Registration existing : registrations) {
            if (existing.name().equals(name)) {
                throw new IllegalStateException("CLIENT_OVERLAY_DUPLICATE: 叠加层名字 " + name
                        + " 已经登记过；重名会让「挂在它上面」指向不确定的那一个");
            }
        }
        // id 由名字造（上游 {@code new NamedGuiOverlay(new ResourceLocation(name), overlay)}）。
        // 此前这里传的是 relativeTo —— 于是 id 等于「它挂在谁旁边」，relativeTo 为 null 时 id 直接是 null，
        // 装配层按 id 查表永远查不到，而登记本身看起来是成功的。
        registrations.add(new Registration(new class_2960(name), name, overlay, above, relativeTo));
    }

    /** 本次登记的全部叠加层（按登记顺序；装配点用它排序）。 */
    public List<Registration> registrations() {
        return List.copyOf(registrations);
    }
}
