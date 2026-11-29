package dev.unimute.host.builtin;

import net.minecraft.class_332;
import net.minecraft.class_4071;

/**
 * 加载层本体：{@code Overlay}（{@code class_4071}）的实现，**预编译进宿主 jar**。
 *
 * <p>原来它由 ASM 在启动期生成——而启动期正是最容易缺类的时候（`asm` 不在宿主加载器的库清单里，
 * 生成的 `NoClassDefFoundError` 会直接把客户端带走）。预编译之后 {@link OverlayBrand} 只做
 * {@code new BrandOverlayView()}，运行期零 ASM 依赖。
 *
 * <p>绘制全在 {@link BrandLoadingOverlay#draw} 里（普通 Java + 反射），本类只转发一行：
 * 这样「画什么」可读可测，而「挂在哪个父类型上」只有一个地方需要正确。
 */
public final class BrandOverlayView extends class_4071 {

    @Override
    public void method_25394(class_332 graphics, int mouseX, int mouseY, float delta) {
        BrandLoadingOverlay.draw(graphics, mouseX, mouseY, delta);
    }
}
