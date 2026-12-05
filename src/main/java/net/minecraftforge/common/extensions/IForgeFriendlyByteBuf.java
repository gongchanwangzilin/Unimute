package net.minecraftforge.common.extensions;

import com.google.common.base.Preconditions;
import java.util.Objects;
import net.minecraft.class_2487;
import net.minecraft.class_2540;
import net.minecraft.class_2960;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.registries.ForgeRegistry;
import net.minecraftforge.registries.IForgeRegistry;
import net.minecraftforge.registries.RegistryManager;

/**
 * Forge 给 {@code FriendlyByteBuf} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeFriendlyByteBuf}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_2540}（{@code FriendlyByteBuf}）与这里对上。
 * 模组的网络包在写「一个注册项」时用的是 {@code writeRegistryId(registry, entry)} 这类方法：它们写的是
 * <b>注册表 id</b>而不是注册名，比原版 {@code writeResourceLocation} 省字节，而且读写两侧必须用同一套。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；
 * 类名/成员名经 {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并以「按 {@code class_2540} 真实类型编译一遍」为准
 * ——{@code writeBoolean}/{@code readBoolean} 是 netty {@code ByteBuf} 上的库方法，不经映射表改名。
 *
 * <p><b>两条路径的差别照上游</b>：{@code …Unsafe} 只写 id、不校验（读侧查不到就给注册表的默认值）；
 * 不带 {@code Unsafe} 的那两条先写注册表名再写 id，并且对 null 与「不在表里」显式抛。
 * 这个差别不是风格：{@code Unsafe} 的契约就是「调用方保证两侧一致」，丢掉它会让模组拿到错的条目。
 *
 * <p><b>会抛的成员</b>：{@link #writeRegistryId} 对 null 注册表/条目抛 {@code NullPointerException}、
 * 对「条目不在注册表里」抛 {@code IllegalArgumentException}（上游 {@code Objects.requireNonNull} 与
 * {@code Preconditions.checkArgument} 的原样）；{@link #readRegistryIdSafe} 对类型不符抛
 * {@code IllegalArgumentException}。这些都是上游语义，不是我们的占位。
 */
public interface IForgeFriendlyByteBuf {

    /** 上游 {@code private FriendlyByteBuf self()}：{@code (FriendlyByteBuf)this}。 */
    @SuppressWarnings("unchecked")
    private class_2540 self() {
        return (class_2540) (Object) this;
    }

    /**
     * 只写条目的注册表 id，不校验它还在不在表里。读侧拿不到该 id 时会回落到注册表的默认值。
     */
    default <T> void writeRegistryIdUnsafe(IForgeRegistry<T> registry, T entry) {
        ForgeRegistry<T> forgeRegistry = (ForgeRegistry<T>) registry;
        int id = forgeRegistry.getID(entry);
        self().method_10804(id);
    }

    /** 同上，但按注册名找 id。 */
    default void writeRegistryIdUnsafe(IForgeRegistry<?> registry, class_2960 entryKey) {
        ForgeRegistry<?> forgeRegistry = (ForgeRegistry<?>) registry;
        int id = forgeRegistry.getID(entryKey);
        self().method_10804(id);
    }

    /** 读一个注册表 id 并换成条目；id 不在表里则取注册表默认值。 */
    default <T> T readRegistryIdUnsafe(IForgeRegistry<T> registry) {
        ForgeRegistry<T> forgeRegistry = (ForgeRegistry<T>) registry;
        int id = self().method_10816();
        return forgeRegistry.getValue(id);
    }

    /**
     * 先写注册表名再写条目 id——两侧可以各自解析注册表，不必共享同一张表的顺序。
     *
     * <p>上游在这里做完整校验（null 与「条目不在表里」都显式抛），所以它是<b>首选</b>形态。
     */
    default <T> void writeRegistryId(IForgeRegistry<T> registry, T entry) {
        Objects.requireNonNull(registry, "Cannot write a null registry key!");
        Objects.requireNonNull(entry, "Cannot write a null registry entry!");
        class_2960 name = registry.getRegistryName();
        Preconditions.checkArgument(registry.containsValue(entry), "Cannot find %s in %s",
                registry.getKey(entry) != null ? registry.getKey(entry) : entry, name);
        ForgeRegistry<T> reg = (ForgeRegistry<T>) registry;
        self().method_10812(name);
        self().method_10804(reg.getID(entry));
    }

    /**
     * 先读注册表名、再读 id，按名字找到注册表后取值。
     *
     * <p>读到的值类型取决于写入方：上游要求调用方自己保证，类型敏感的场合用 {@link #readRegistryIdSafe}。
     */
    default <T> T readRegistryId() {
        class_2960 location = self().method_10810();
        ForgeRegistry<T> registry = RegistryManager.ACTIVE.getRegistry(location);
        return registry.getValue(self().method_10816());
    }

    /** 同上，但校验读到的值的类型与调用方声明的一致，不符就抛。 */
    default <T> T readRegistryIdSafe(Class<? super T> registrySuperType) {
        T value = readRegistryId();
        if (!registrySuperType.isAssignableFrom(value.getClass())) {
            throw new IllegalArgumentException(
                    "Attempted to read an registryValue of the wrong type from the Buffer!");
        }
        return value;
    }

    /**
     * 写一个流体栈：空栈只写一个 {@code false}，非空写 {@code true} 再写栈本体。
     *
     * <p>这个「先布尔再内容」的形态与原版 {@code ItemStack} 的包格式对齐（上游注释原文），
     * 读侧 {@link #readFluidStack()} 必须与它成对使用。
     */
    default void writeFluidStack(FluidStack stack) {
        if (stack.isEmpty()) {
            self().writeBoolean(false);
        } else {
            self().writeBoolean(true);
            stack.writeToPacket(self());
        }
    }

    /** 读一个流体栈：布尔为 {@code false} 就是 {@code FluidStack.EMPTY}。 */
    default FluidStack readFluidStack() {
        return !self().readBoolean() ? FluidStack.EMPTY : FluidStack.readFromPacket(self());
    }
}
