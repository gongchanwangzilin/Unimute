package net.minecraft;

/**
 * <b>测试专用最小实现，不是产品垫片</b>：只回答「默认状态的属性表」，运行期由客户端 jar 提供真类。
 *
 * <p>对应上游：{@code net.minecraft.world.level.block.Block}（intermediary {@code class_2248}）。
 * {@code method_9595()} = {@code defaultBlockState()}：{@code PartBuilder#canApplyTo} 经由它取属性表。
 */
public final class class_2248 {

    private final class_2680 defaultState;

    public class_2248(class_2680 defaultState) {
        this.defaultState = defaultState;
    }

    public class_2680 method_9595() {
        return defaultState;
    }
}
