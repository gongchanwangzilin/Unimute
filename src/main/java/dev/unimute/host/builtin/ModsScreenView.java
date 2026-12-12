package dev.unimute.host.builtin;

import net.minecraft.class_2561;
import net.minecraft.class_332;
import net.minecraft.class_437;

/**
 * 模组屏的屏幕类本体：**预编译进宿主 jar**，点击时只做 {@code new}，运行期零 ASM 依赖。
 *
 * <p>为什么不再运行时生成：生成要 {@code org.objectweb.asm.ClassWriter}，而点击发生在渲染线程——
 * 那里任何一个 {@code NoClassDefFoundError} 都是直接杀客户端。真实事故：
 * {@code mouseClicked event handler → NoClassDefFoundError: org/objectweb/asm/ClassWriter →
 * ModsScreen.bytes}。渲染线程不许有「缺一个类就崩」的路径，所以生成整条退役。
 *
 * <p>这里只做三行转发；「画什么」全在 {@link ModsScreen} 里（普通 Java + 反射）。之所以要一层真实子类，
 * 是因为原版屏幕的 {@code init}/{@code render}/{@code close} 是实例方法，而我们的绘制代码不能反过来
 * 依赖原版类型出现在自己的常量池里——那正是过去要现生成字节的原因。
 */
public final class ModsScreenView extends class_437 {

    public ModsScreenView(class_2561 title) {
        super(title);
    }

    @Override
    protected void method_25426() {
        ModsScreen.initScreen(this);
    }

    /**
     * 键盘：详情区的数字键跳节与翻页由 {@link ModsScreen#keyPressed} 处理，其余按键原样交回原版
     * （{@code ESC} 走 {@link #method_25419}，不在这里）。
     *
     * <p>两个判断之间用按位或而不是 {@code ||}：{@link ModsScreenView} 的字节里不许出现任何跳转指令
     * （这一格是注入落点，转发器一旦有条件分支，注入进去的代码就落在某条分支里），而 {@code ||} 会编译成
     * {@code ifeq/ifne}。按位或不短路，原版那条路对每个按键都走一遍：本屏不挂子控件，原版实现在我们处理的
     * 数字键与 266–269 上一路落到 {@code Element} 的 {@code iconst_0/ireturn}，没有副作用。
     */
    @Override
    public boolean method_25404(int keyCode, int scanCode, int modifiers) {
        return ModsScreen.keyPressed(keyCode) | super.method_25404(keyCode, scanCode, modifiers);
    }

    /**
     * 滚轮：{@code Element#method_25401}（{@code mouseScrolled}，形参 (DDD)Z）转发进 {@link ModsScreen}。
     *
     * <p>与键盘那条同样用按位或：本屏字节里不许出现跳转指令，且 {@code super} 对滚轮没有副作用。
     * 不接这一条，玩家滚不动，界面看起来就是「卡住了」，而日志里什么都没有。
     */
    /**
     * 字符输入：{@code Element#method_25400}（{@code charTyped}，形参 (CI)Z）转发进 {@link ModsScreen}。
     *
     * <p>搜索框是我们自绘的（不用 {@code class_350}，理由见 {@link ModsScreen} 里 {@code filter} 的注释），
     * 所以字符必须由这一条收进来。用按位或保持无分支。
     */
    @Override
    public boolean method_25400(char typed, int modifiers) {
        return ModsScreen.charTyped(typed) | super.method_25400(typed, modifiers);
    }

    /**
     * 点击：{@code Element#method_25402}（{@code mouseClicked}，形参 (DDI)Z）转发进 {@link ModsScreen}。
     *
     * <p>这一条是「搜索框点不动」的直接修法：此前屏幕类根本没有点击转发，玩家点搜索框什么都不会发生，
     * 而界面上那儿写着「(type to filter)」。走得通的路是「点进输入框 → 进入编辑态」，所以这一条必须存在。
     *
     * <p>与键盘/滚轮那条同样用按位或：本屏字节里不许出现跳转指令（这一格是注入落点）。
     */
    @Override
    public boolean method_25402(double mouseX, double mouseY, int button) {
        return ModsScreen.mouseClicked(this, mouseX, mouseY, button) | super.method_25402(mouseX, mouseY, button);
    }

    @Override
    public boolean method_25401(double mouseX, double mouseY, double amount) {
        return ModsScreen.mouseScrolled(mouseX, mouseY, amount) | super.method_25401(mouseX, mouseY, amount);
    }

    @Override
    public void method_25394(class_332 graphics, int mouseX, int mouseY, float delta) {
        super.method_25394(graphics, mouseX, mouseY, delta);
        // 鼠标坐标要传下去：行内被省略的标签靠悬停把全文摊开，没有坐标就没有那条路。
        ModsScreen.render(this, graphics, mouseX, mouseY);
    }

    @Override
    public void method_25419() {
        ModsScreen.close(this);
    }
}
