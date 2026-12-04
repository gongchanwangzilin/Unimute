package net.minecraft;

/**
 * 测试作用域的 MC 类型占位：{@code net.minecraft.class_2350}，即原版 {@code Direction} 的 intermediary 名。
 *
 * <p><b>为什么必须有它。</b>垫片面判据（{@code net.minecraftforge.common.capabilities.CapabilitySurfaceTest}）
 * 用反射读「名字 + 描述符」，而反射要求形参类型可解析。我们的 Forge 垫片按上游语义把方向形参写成
 * {@code class_2350}（{@code ICapabilityProvider.java:21}、{@code CapabilityProvider.java:147}）——
 * 那个类**运行期由客户端 jar 提供**（重写成 intermediary 名），测试 JVM 里一个 MC 类都没有，
 * 于是 {@code getDeclaredMethods()} 直接抛 {@code NoClassDefFoundError: net/minecraft/class_2350}，
 * 四条能力面断言一条都跑不到。
 *
 * <p><b>它不是产品面，也不许被当成产品面。</b>只在 test source set 里，不进 dist jar；运行时缺这个类
 * 是「游戏 jar 没接上」，那件事由宿主索引与缺失类的码去报，不靠这里兜。这里只提供一个**可解析的名字**，
 * 让反射能把描述符读出来——形态（字段、父类、成员）故意留空：填了任何东西都会被误读成「我们提供了 MC 类型」。
 */
public final class class_2350 {

    private class_2350() {}
}
