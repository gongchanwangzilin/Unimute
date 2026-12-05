package net.minecraft;

import java.util.Collection;

/**
 * <b>测试专用最小实现，不是产品垫片</b>：只回答「这个方块状态有哪些属性」，运行期由客户端 jar 提供真类。
 *
 * <p>对应上游：{@code net.minecraft.world.level.block.state.BlockState}（intermediary {@code class_2680}）。
 * {@code method_11659()} = {@code getProperties()}：{@code PartBuilder#canApplyTo} 用它判「这条条件属不属于这个方块」。
 */
public final class class_2680 {

    private final Collection<class_2769<?>> properties;

    public class_2680(Collection<class_2769<?>> properties) {
        this.properties = properties;
    }

    public Collection<class_2769<?>> method_11659() {
        return properties;
    }
}
