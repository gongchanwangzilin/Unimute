package net.minecraft;

import java.util.Collection;

/**
 * <b>测试专用最小实现，不是产品垫片</b>：只回答「有哪些方块状态属性」，运行期由客户端 jar 提供真类。
 *
 * <p>影子桩：与真类同名，测试里看到的成员面不是运行期成员面；任何「运行期会不会 NoSuchMethodError」的结论都不许用跑过这些桩的测试证明。
 *
 * <p>对应上游：{@code net.minecraft.world.level.block.state.BlockBehaviour}（intermediary {@code class_2689}）。
 * 描述符按真实字节码写：{@code class_2248.method_9595()} 返回的**就是它**（不是 {@code class_2680}），
 * {@code method_11659()} = {@code getProperties()}。上一版把返回类型写成 {@code class_2680}，测试 JVM 里
 * 直接 `NoSuchMethodError` —— 夹具的描述符也要照真字节，不是照「看起来像」。
 */
public final class class_2689 {

    private final Collection<class_2769<?>> properties;

    public class_2689(Collection<class_2769<?>> properties) {
        this.properties = properties;
    }

    public Collection<class_2769<?>> method_11659() {
        return properties;
    }
}
