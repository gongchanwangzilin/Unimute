package net.minecraft;

/**
 * <b>测试专用最小实现，不是产品垫片</b>：只回答「默认状态的行为对象」，运行期由客户端 jar 提供真类。
 *
 * <p>影子桩：与真类同名，测试里看到的成员面不是运行期成员面；任何「运行期会不会 NoSuchMethodError」的结论都不许用跑过这些桩的测试证明。
 *
 * <p>对应上游：{@code net.minecraft.world.level.block.Block}（intermediary {@code class_2248}）。
 * {@code method_9595()} 在真字节码里返回 {@code class_2689}（{@code BlockBehaviour}），不是 {@code class_2680}——
 * 我们的 `canApplyTo` 经由它取属性表，描述符写错会让用例在测试 JVM 里 `NoSuchMethodError`。
 */
public final class class_2248 {

    private final class_2689 behaviour;

    public class_2248(class_2689 behaviour) {
        this.behaviour = behaviour;
    }

    public class_2689 method_9595() {
        return behaviour;
    }
}
