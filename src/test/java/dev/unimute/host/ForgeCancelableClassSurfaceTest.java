package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.class_1268;
import net.minecraft.class_4587;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import org.junit.jupiter.api.Test;

/**
 * 类级 {@code @Cancelable} 面的两条用例：一条证明该带上的一格真的带上了，一条证明该抛的还在抛。
 *
 * <p><b>为什么 {@link RenderHandEvent} 这条必须存在</b>：上游 {@code forge-1.20.1-47.4.28-universal.jar}
 * 里该类的 {@code RuntimeVisibleAnnotations} 有 {@code Lnet/minecraftforge/eventbus/api/Cancelable;}，
 * 而我们此前这一格是空的。空的后果不是「少一条能力」而是<b>崩在渲染循环里</b>：
 * 模组在第一人称想不画自己的手，调 {@code setCanceled(true)}，撞上 {@link Event#setCanceled} 的
 * {@code isCancelable()} 判据抛 {@code UnsupportedOperationException}，一帧一次。
 *
 * <p><b>为什么还需要第二条</b>：只钉「能取消」这一条，最省事的通过方式是把 {@code @Cancelable}
 * 广撒到所有事件类上——那会让本该死的事件在我们这里静默生效，与 {@code FluidActionResult.FAILURE}
 * 返回 {@code null} 是同一类错：看着能跑，结论反了。所以反向那条一起钉。
 */
class ForgeCancelableClassSurfaceTest {

    @Test
    void renderHandEventCarriesClassLevelCancelable() {
        assertTrue(RenderHandEvent.class.isAnnotationPresent(Cancelable.class),
                "上游 RenderHandEvent 的类级注解面里有 @Cancelable；我们缺了它，第一人称里 setCanceled(true) 会抛");
    }

    @Test
    void renderHandEventAcceptsSetCanceled() {
        RenderHandEvent event = new RenderHandEvent(class_1268.values()[0], new class_4587(),
                renderType -> null, 0, 0.0F, 0.0F, 0.0F, 0.0F, null);

        assertTrue(event.isCancelable(), "实例上的 isCancelable() 要跟着类级注解回答真");

        event.setCanceled(true);
        assertTrue(event.isCanceled(), "setCanceled(true) 写入后 isCanceled() 必须是真");
    }

    /**
     * 同一个缺陷的第二处：上游 {@code RenderTooltipEvent$Pre} 带 {@code @Cancelable}，
     * 同族的 {@code $Post}/{@code $Color} <b>不带</b>。这一条把「哪几个嵌套类可取消」一起钉死，
     * 免得下次补齐时顺手把 {@code Post} 也标成可取消。
     */
    @Test
    void renderTooltipPreIsCancelableButPostAndColorAreNot() {
        assertTrue(RenderTooltipEvent.Pre.class.isAnnotationPresent(Cancelable.class),
                "上游 RenderTooltipEvent$Pre 的类级注解面里有 @Cancelable");

        assertFalse(RenderTooltipEvent.Post.class.isAnnotationPresent(Cancelable.class),
                "上游 RenderTooltipEvent$Post 不带 @Cancelable，多标一格等于放行一个本不该被取消的事件");

        assertFalse(RenderTooltipEvent.Color.class.isAnnotationPresent(Cancelable.class),
                "上游 RenderTooltipEvent$Color 不带 @Cancelable");
    }

    @Test
    void bareEventIsStillRefused() {
        Event bare = new Event();

        UnsupportedOperationException thrown =
                assertThrows(UnsupportedOperationException.class, () -> bare.setCanceled(true));

        assertEquals(true, thrown.getMessage().contains("not cancelable"),
                "不可取消的事件必须原样抛上游那句，报文里要带 not cancelable，实际是：" + thrown.getMessage());
    }
}
