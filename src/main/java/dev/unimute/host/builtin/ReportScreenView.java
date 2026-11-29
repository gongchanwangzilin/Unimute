package dev.unimute.host.builtin;

import net.minecraft.class_2561;
import net.minecraft.class_332;
import net.minecraft.class_437;

/**
 * 「本次加载放弃了什么」那一屏的屏幕类本体：**预编译进宿主 jar**，打开时只做 {@code new}，
 * 运行期零 ASM 依赖。理由与 {@link ModsScreenView} 相同：渲染线程上不许有「缺一个类就崩」的路径。
 *
 * <p>页码不在字节码里了（原来每页生成一个类，只为把页号写成常量）：改成 {@link LoadReportScreen#page()}
 * 读当前页，翻页只换这个值再重开，屏幕类只有一个。
 */
public final class ReportScreenView extends class_437 {

    public ReportScreenView(class_2561 title) {
        super(title);
    }

    @Override
    protected void method_25426() {
        LoadReportScreen.initScreen(this, LoadReportScreen.page());
    }

    @Override
    public void method_25394(class_332 graphics, int mouseX, int mouseY, float delta) {
        super.method_25394(graphics, mouseX, mouseY, delta);
        LoadReportScreen.render(this, graphics, LoadReportScreen.page());
    }

    @Override
    public void method_25419() {
        LoadReportScreen.close(this);
    }
}
