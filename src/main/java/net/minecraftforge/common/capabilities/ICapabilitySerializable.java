package net.minecraftforge.common.capabilities;

import net.minecraft.class_2520;
import net.minecraftforge.common.util.INBTSerializable;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.capabilities.ICapabilitySerializable}。
 *
 * <p>上游是「能力提供者 + NBT 可序列化」两个父接口的纯组合，自己不加成员——所以这里也只有组合，
 * 不额外声明任何方法：多声明一个，实现类就会被要求实现一个上游从未要求的方法。
 */
public interface ICapabilitySerializable<T extends class_2520>
        extends ICapabilityProvider, INBTSerializable<T> {
}
