package net.minecraftforge.common.crafting.conditions;

import com.google.gson.JsonObject;
import net.minecraft.class_2960;

/**
 * 条件类型的序列化器（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名接口；
 * 三个方法 + 一个默认 {@code getJson} 按 {@code javap -p} 抄）。
 *
 * <p>{@link #getJson} 是默认方法：造一个 {@code JsonObject}，写入 {@code "type"} = {@link #getID()}
 * 的字符串，再交给 {@link #write}。这条默认实现是上游给的，模组侧的序列化器直接吃它，
 * 所以它必须真的把类型写进去——省略类型字段会让数据包加载器拿不到该用哪个序列化器。
 */
public interface IConditionSerializer<T extends ICondition> {

    void write(JsonObject json, T value);

    T read(JsonObject json);

    class_2960 getID();

    default JsonObject getJson(T value) {
        JsonObject json = new JsonObject();
        json.addProperty("type", getID().toString());
        write(json, value);
        return json;
    }
}
