package net.minecraft;

/**
 * <b>这是测试专用的空占位，不是实现</b>：只为让反射读描述符不炸；运行期真类由客户端 jar 提供。
 *
 * <p>影子桩：与真类同名，测试里看到的成员面不是运行期成员面；任何「运行期会不会 NoSuchMethodError」的结论都不许用跑过这些桩的测试证明。
 *
 * <p>对应上游类：{@code net.minecraft.nbt.CompoundTag}（intermediary 名 {@code net.minecraft.class_2487}）。
 * 别拿它当垫片去补实现——空类最容易被误当实现。
 *
 * <p><b>为什么必须有它。</b>垫片面判据（{@code net.minecraftforge.common.capabilities.CapabilitySurfaceTest}）
 * 用反射读「名字 + 描述符」，而反射要求形参类型可解析。我们按上游语义把
 * {@code CapabilityProvider#serializeCaps()} 的返回类型与
 * {@code deserializeCaps}/{@code serializeInto}/{@code deserializeFrom} 的形参写成
 * {@code class_2487}（{@code CapabilityProvider.java:108/118/128/138}）——那个类**运行期由客户端 jar 提供**
 * （重写成 intermediary 名），测试 JVM 里一个 MC 类都没有，于是 {@code getDeclaredMethods()} 直接抛
 * {@code NoClassDefFoundError: net/minecraft/class_2487}，同族四条能力面断言一条都跑不到。
 *
 * <p><b>它不是产品面，也不许被当成产品面。</b>只在 test source set 里，不进 dist jar；运行时缺这个类
 * 是「游戏 jar 没接上」，那件事由宿主索引与缺失类的码去报，不靠这里兜。这里只提供一个**可解析的名字**，
 * 让反射能把描述符读出来——形态（字段、父类、成员）故意留空：填了任何东西都会被误读成「我们提供了 MC 类型」。
 */
public final class class_2487 {

    private class_2487() {}
}
