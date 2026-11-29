package com.electronwill.nightconfig.core;

/**
 * nightconfig 的上游类型 {@code com.electronwill.nightconfig.core.UnmodifiableConfig}（上游 3.6.7），
 * 由我们自己提供——因为 {@code net.minecraftforge.fml.config.IConfigSpec} 的父接口就是它，
 * 而 Forge 的 API 面带着它，模组字节码的描述符里也就带着它。
 *
 * <p><b>范围（有意最小）</b>：只声明类型，不声明方法。我们还没有 TOML 读取能力，
 * 造一套「看着像 nightconfig」的方法签名会让读它的模组拿到空表或假值，那是假数据；
 * 缺方法时模组拿到的是 {@code NoSuchMethodError}，报错位置就在它自己调用的那一行。
 *
 * <p>已实现成员：无（只有类型本身）。这是债，记在 L5 的配置能力缺口里。
 */
public interface UnmodifiableConfig {
}
