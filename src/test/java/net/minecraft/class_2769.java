package net.minecraft;

import java.util.Collection;

/**
 * <b>测试专用最小实现，不是产品垫片</b>：只提供方块状态条件序列化真正用到的那三个方法
 * （名字、值名、可能的取值），运行期由客户端 jar 提供真类。
 *
 * <p>影子桩：与真类同名，测试里看到的成员面不是运行期成员面；任何「运行期会不会 NoSuchMethodError」的结论都不许用跑过这些桩的测试证明。
 *
 * <p>对应上游：{@code net.minecraft.world.level.block.state.properties.Property}（intermediary
 * {@code class_2769}）。**它是 class，不是 interface**：真字节码里有构造器 `(String, Class)`，
 * 我们的产品代码因此用 `invokevirtual` 调它；占位写成 interface 会让测试 JVM 抛
 * `IncompatibleClassChangeError: Found interface … but class was expected` —— 形态错比缺类更难认。
 *
 * <p>方法签名按真实字节码写：{@code method_11899()} = {@code getName()}、{@code method_11901(T)} =
 * {@code getName(T)}、{@code method_11898()} = {@code getPossibleValues()}。
 */
public abstract class class_2769<T extends Comparable<T>> {

    public abstract String method_11899();

    public abstract String method_11901(T value);

    public abstract Collection<T> method_11898();
}
