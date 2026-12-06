package net.minecraftforge.common.extensions;

import net.minecraft.class_1309;
import net.minecraft.class_1792;
import net.minecraft.class_1799;
import net.minecraft.class_2487;
import net.minecraft.class_3956;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;

/**
 * Forge 给 {@code ItemStack} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeItemStack}）。
 *
 * <p>模组的 {@code stack.getBurnTime(type)} 就是打在这个接口的 {@code default} 上——请求类是
 * {@code ItemStack}，方法来自这里。所以「原版类没有那个方法」不等于「模组会链接失败」：
 * 只要接口在、且 L5 在加载期把接口补进 {@code ItemStack} 的 {@code interfaces} 表，调用就能解析。
 *
 * <p><b>已实现（{@code javap -p -c} 原文）</b>：{@link #getBurnTime(class_3956)} =
 * {@code self().getItem().getBurnTime(self(), recipeType)}——**转调物品自己的实现**，不在这里算燃料。
 * 物品那一侧的默认值见 {@link IForgeItem#getBurnTime}（−1 = 没有自定义值）。
 *
 * <p><b>未声明</b>：上游还有 {@code onItemUseFirst}、{@code getCapability}（经由
 * {@code CapabilityProvider} 超类）等成员。{@code getCapability} 属于 capabilities 整链，
 * 按计划单独一批做：**在没有真实状态容器之前返回 {@code LazyOptional.empty()} 会让模组以为
 * 「这个物品没有该能力」然后静默少功能**，所以那一批要么给出真容器，要么带码抛。
 */
public interface IForgeItemStack extends ICapabilitySerializable<class_2487> {

    /** 上游 {@code default ItemStack self()}。 */
    @SuppressWarnings("unchecked")
    default class_1799 self() {
        return (class_1799) (Object) this;
    }

    /**
     * 这个物品栈的燃烧时间，转调物品自己的 {@link IForgeItem#getBurnTime}。
     *
     * <p>{@code getItem()} 返回的是 {@code class_1792}，在 Forge 世界里它实现了 {@link IForgeItem}。
     * 我们这边不往原版类里塞成员，所以这里先按接口收窄再调——**收窄失败会抛
     * {@code ClassCastException}（响亮），而不是被默认值悄悄吞掉**。
     */
    default int getBurnTime(class_3956<?> recipeType) {
        class_1799 stack = self();
        class_1792 item = stack.method_7909();
        return ((IForgeItem) (Object) item).getBurnTime(stack, recipeType);
    }

    /**
     * 手上这个物品栈能不能破掉 {@code shield} 那一面盾。
     *
     * <p>上游 47.4.28 字节码：{@code self().getItem().canDisableShield(self(), shield, entity, attacker)}
     * ——**转调物品自己的实现**，与 {@link #getBurnTime} 同一个形状（先按接口收窄再调，
     * 收窄失败抛 {@code ClassCastException}，不会被默认值吞掉）。
     */
    default boolean canDisableShield(class_1799 shield, class_1309 entity, class_1309 attacker) {
        class_1799 stack = self();
        class_1792 item = stack.method_7909();
        return ((IForgeItem) (Object) item).canDisableShield(stack, shield, entity, attacker);
    }

    /**
     * 把整个物品栈写成 NBT（上游 {@code javap -p -c} 原文：{@code new CompoundTag()} →
     * {@code self().save(tag)} → {@code return tag}，{@code method_7953} 就是 {@code ItemStack#save(CompoundTag)}（SRG 名 {@code m_41739_}，intermediary 是 {@code method_7953}））。
     *
     * <p><b>这是 {@code default}，不是抽象声明</b>：上游写成默认方法，所有实现类（运行期是原版
     * {@code ItemStack}）都不必自己实现它；写成抽象会让每个实现类编译不过。
     *
     * <p>返回类型是 {@code CompoundTag}：父接口 {@code INBTSerializable<T>} 的 {@code T serializeNBT()}
     * 擦除后是 {@code Tag}，javac 会为本方法生成一条 {@code ()Lclass_2520;} 的桥接方法，
     * 所以模组按哪一种描述符调用都能解析。
     */
    default class_2487 serializeNBT() {
        class_2487 tag = new class_2487();
        self().method_7953(tag);
        return tag;
    }
}
