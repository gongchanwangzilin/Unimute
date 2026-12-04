package net.minecraftforge.common.crafting;

import com.google.gson.JsonObject;
import net.minecraft.class_1856;
import net.minecraft.class_2540;

/**
 * 自定义配方的原料（{@code Ingredient} 子类）的序列化器（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28}
 * 里同名接口，三个成员按 {@code javap -p} 抄）。
 *
 * <p>方法次序有意义：{@code parse(FriendlyByteBuf)}（网络）、{@code parse(JsonObject)}（数据包）、
 * {@code write(FriendlyByteBuf, T)}。上游没有默认实现，所以这里也不给——
 * 给默认实现就等于允许一个「读到空原料」的序列化器编译通过，那会让配方在运行期静默变成空表。
 */
public interface IIngredientSerializer<T extends class_1856> {

    T parse(class_2540 buffer);

    T parse(JsonObject json);

    void write(class_2540 buffer, T ingredient);
}
