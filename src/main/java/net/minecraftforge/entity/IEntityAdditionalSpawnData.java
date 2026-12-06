package net.minecraftforge.entity;

import net.minecraft.class_2540;

/**
 * 实体自己的「客户端也需要知道」的额外数据（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.entity.IEntityAdditionalSpawnData}）。
 *
 * <p><b>上游版本与形状</b>：{@code javap -p -s} 原文——{@code public interface net.minecraftforge.entity.IEntityAdditionalSpawnData}，
 * 两个抽象方法：{@code writeSpawnData(FriendlyByteBuf): V} 与 {@code readSpawnData(FriendlyByteBuf): V}，
 * 描述符 {@code (Lnet/minecraft/network/FriendlyByteBuf;)V}（我们有 {@code class_2540}）。
 *
 * <p><b>为什么必须有</b>：这是<b>模组实现的接口</b>——实体类写成
 * {@code class MyHook extends FishingHook implements IEntityAdditionalSpawnData}。
 * 类型不在，模组的类加载直接失败，而且是整族实体一起挂（它与其子类）。
 *
 * <p><b>实现了</b>：整条公开面（接口无方法体）。
 *
 * <p><b>没实现</b>：无。真正的语义在<b>调用方</b>——上游是实体生成包（spawn packet）的补丁在
 * 序列化时调 {@code writeSpawnData}、客户端读包时调 {@code readSpawnData}。那条补丁面归 L4；
 * 本接口只保证「模组的实现能被链接到」，不假装我们已经会调它。
 */
public interface IEntityAdditionalSpawnData {

    void writeSpawnData(class_2540 buf);

    void readSpawnData(class_2540 buf);
}
