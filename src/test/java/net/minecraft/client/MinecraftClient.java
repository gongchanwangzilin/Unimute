package net.minecraft.client;

/**
 * 测试用桩：宿主类，Mixin 注入目标。
 *
 * <p>影子桩：与真类同名，测试里看到的成员面不是运行期成员面；任何「运行期会不会 NoSuchMethodError」的结论都不许用跑过这些桩的测试证明。
 */
public class MinecraftClient {
    public void tick() {}
}
