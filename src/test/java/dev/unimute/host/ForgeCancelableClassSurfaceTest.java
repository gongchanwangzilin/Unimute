package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import org.junit.jupiter.api.Test;

/**
 * 类级 {@code @Cancelable} 面：该带的一格真的带上了，该抛的还在抛。
 *
 * <p><b>为什么 {@link RenderHandEvent} 这条必须存在</b>：上游 {@code forge-1.20.1-47.4.28-universal.jar}
 * 里该类的类级 {@code RuntimeVisibleAnnotations} 有 {@code Lnet/minecraftforge/eventbus/api/Cancelable;}
 * （{@code javap -v} 原文），而我们此前这一格是空的。空的后果不是「少一条能力」而是<b>崩在渲染循环里</b>：
 * 模组在第一人称想不画自己的手，调 {@code setCanceled(true)}，撞上 {@link Event#setCanceled} 的
 * {@code isCancelable()} 判据抛 {@code UnsupportedOperationException}，一帧一次。
 *
 * <p><b>为什么不在这里 new 一个 {@code RenderHandEvent} 去调 {@code setCanceled}</b>：MC 的
 * intermediary 类型是 {@code compileOnly}（见 {@code build.gradle} 的 {@code atViewJarFile} 那几行），
 * 测试源集看不见 {@code class_1268}/{@code class_4587}/{@code class_4597}，写出来就是编译错。
 * 所以这两件事分开钉：<b>「哪个类带注解」用反射钉在本类上</b>，<b>「带了注解就真能取消」用本地探针类
 * 把机制跑通</b>（同一个 {@code Event#setCanceled} 判据，同一条代码路径）。
 *
 * <p><b>为什么还需要反向那两条</b>：只钉「能取消」，最省事的通过方式是把 {@code @Cancelable}
 * 广撒到所有事件类上——那会让本该死的事件在我们这里静默生效，与本轮同族的
 * {@code FluidActionResult.FAILURE} 返回 {@code null} 是同一类错：看着能跑，结论反了。
 */
class ForgeCancelableClassSurfaceTest {

    @Test
    void renderHandEventCarriesClassLevelCancelable() {
        assertTrue(RenderHandEvent.class.isAnnotationPresent(Cancelable.class),
                "上游 RenderHandEvent 的类级注解面里有 @Cancelable；缺了它，第一人称里 setCanceled(true) 会抛");
    }

    /**
     * 同一个缺陷的第二处：上游 {@code RenderTooltipEvent$Pre} 带 {@code @Cancelable}。
     *
     * <p>另外两格按上游原样钉住：{@code $Color} 在 47.4.28 里存在但不带这个注解；
     * {@code $Post} <b>上游 47.4.28 根本没有</b>（jar 里 {@code RenderTooltipEvent} 的
     * {@code InnerClasses} 只有 {@code Pre}、{@code Color}、{@code GatherComponents}，
     * {@code javap -v} 原文）。我们的 {@code Post} 是多出来的一个类，模组引用不到它，
     * 但多出来的面会让人以为上游也有——这一条把它标成「不可取消」至少不会再多一格假的取消语义。
     */
    @Test
    void renderTooltipPreIsCancelableButPostAndColorAreNot() {
        assertTrue(RenderTooltipEvent.Pre.class.isAnnotationPresent(Cancelable.class),
                "上游 RenderTooltipEvent$Pre 的类级注解面里有 @Cancelable");

        assertFalse(RenderTooltipEvent.Post.class.isAnnotationPresent(Cancelable.class),
                "上游 47.4.28 没有 RenderTooltipEvent$Post；我们多出来的这个类更不该带 @Cancelable");

        assertFalse(RenderTooltipEvent.Color.class.isAnnotationPresent(Cancelable.class),
                "上游 RenderTooltipEvent$Color 不带 @Cancelable");
    }

    /** 带 {@code @Cancelable} 的事件必须能真的取消：走的就是 {@link Event#setCanceled} 那条判据。 */
    @Cancelable
    private static final class CancelableProbe extends Event {
    }

    @Test
    void cancelableEventAcceptsSetCanceled() {
        CancelableProbe probe = new CancelableProbe();

        assertTrue(probe.isCancelable(), "isCancelable() 要跟着类级注解回答真");

        probe.setCanceled(true);
        assertTrue(probe.isCanceled(), "setCanceled(true) 写入后 isCanceled() 必须是真");
    }

    @Test
    void bareEventIsStillRefused() {
        Event bare = new Event();

        UnsupportedOperationException thrown =
                assertThrows(UnsupportedOperationException.class, () -> bare.setCanceled(true));

        assertTrue(thrown.getMessage().contains("not cancelable"),
                "不可取消的事件必须原样抛上游那句，报文里要带 not cancelable，实际是：" + thrown.getMessage());
    }
}
