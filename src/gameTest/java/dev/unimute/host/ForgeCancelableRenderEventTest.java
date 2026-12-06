package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.class_1268;
import net.minecraft.class_1799;
import net.minecraft.class_1921;
import net.minecraft.class_4587;
import net.minecraft.class_4588;
import net.minecraft.class_4597;
import net.minecraftforge.client.event.RenderHandEvent;
import org.junit.jupiter.api.Test;

/**
 * {@code RenderHandEvent} 上真的能取消：这条用例把上游那格注解的效果一路跑到 {@code setCanceled}。
 *
 * <p><b>为什么它在 {@code src/gameTest} 而不是 {@code src/test}</b>：构造它要 {@code class_1268}、
 * {@code class_4587}、{@code class_4597}、{@code class_1799} 四个真原版类型，而 {@code src/test} 的
 * classpath 按约定不带游戏 jar（`build.gradle` 里 {@code gameTest} 那段注释写死了这条边界）。
 * 写进 {@code src/test} 的后果是 CI 上四条 {@code cannot find symbol}/{@code cannot access class_4597}。
 *
 * <p>{@code src/test} 那侧留的是同一件事的另一半（注解在不在），两边合起来才是完整判据：
 * 注解在 + 带上注解就真能取消。只留前者，最省事的通过方式是把 {@code @Cancelable} 广撒一遍。
 */
class ForgeCancelableRenderEventTest {

    @Test
    void renderHandEventAcceptsSetCanceled() {
        RenderHandEvent event = new RenderHandEvent(class_1268.field_5808, new class_4587(),
                new class_4597() {
                    @Override
                    public class_4588 getBuffer(class_1921 renderType) {
                        throw new UnsupportedOperationException(
                                "这条用例只验 setCanceled，不碰绘制；真被要求取缓冲就说明有人接错了线");
                    }
                }, 0, 0.0F, 0.0F, 0.0F, 0.0F, class_1799.field_8037);

        assertTrue(event.isCancelable(), "上游 RenderHandEvent 带 @Cancelable，isCancelable() 必须答真");

        event.setCanceled(true);
        assertTrue(event.isCanceled(), "setCanceled(true) 写入后 isCanceled() 必须是真");
    }
}
