package net.minecraft.server;

/**
 * 测试用桩：宿主类，Forge 生命周期事件的构造参数类型。
 *
 * <p>没有它，{@code net.minecraftforge.event.server.ServerStartingEvent} 在测试 classpath 上就构造不出来
 * （它的超类字段是 {@code MinecraftServer}），而事件派发那条路的「事件类取不到」会退回标记串——
 * 用例因此拿到一个 {@code String}，看起来像派发逻辑错了，实际缺的是这一类。
 */
public class MinecraftServer {}
