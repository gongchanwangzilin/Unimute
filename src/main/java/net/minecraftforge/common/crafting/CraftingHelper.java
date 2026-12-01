package net.minecraftforge.common.crafting;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.class_1856;
import net.minecraft.class_2960;
import net.minecraftforge.common.crafting.conditions.ICondition;
import net.minecraftforge.common.crafting.conditions.IConditionSerializer;

/**
 * 配方条件与自定义原料序列化器的注册中心（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.crafting.CraftingHelper}）。
 *
 * <p><b>语义依据是 {@code javap -p -c} 的字节码</b>，不是印象：
 * <ul>
 *   <li>{@code register(IConditionSerializer)}：id 已存在就抛 {@code IllegalStateException}
 *       （消息原文 {@code "Duplicate recipe condition serializer: " + id}），否则放进表并<b>返回入参本身</b>——
 *       模组把返回值直接存进静态字段，返回 {@code null} 会让它在那里 NPE。</li>
 *   <li>{@code register(ResourceLocation, IIngredientSerializer)}：id 与序列化器任一侧已存在都抛
 *       （{@code "Duplicate recipe ingredient serializer: …"}）。上游用 Guava {@code BiMap} 兼做双向查表；
 *       这里用两张 {@code LinkedHashMap}，行为等价且不引 Guava 依赖。</li>
 *   <li>{@code getID(IIngredientSerializer)}：反向查表，查不到给 {@code null}（上游 {@code BiMap.inverse().get} 同形）。</li>
 *   <li>{@code serialize(T)}：按 {@code condition.getID()} 找序列化器，找不到抛
 *       {@code JsonSyntaxException("Unknown condition type: " + id)}——<b>不允许静默返回空对象</b>，
 *       那会生成一个没有 {@code type} 的条件，读它的数据包加载器只能猜。</li>
 *   <li>{@code processConditions(JsonObject, key, ctx)}：键不存在 = 通过（没有条件就等于都满足）；
 *       键存在就把数组交给下面那个重载。</li>
 *   <li>{@code processConditions(JsonArray, ctx)}：<b>全部条件都成立才算通过</b>，遇到第一个不成立即返回。</li>
 * </ul>
 *
 * <p><b>未声明（缺原版解析入口）</b>：{@code getIngredient(JsonElement,boolean)}、
 * {@code getIngredient(ResourceLocation,FriendlyByteBuf)}、{@code getItemStack(JsonObject,boolean)}、
 * {@code getItem(String,boolean)}、{@code getNBT(JsonElement)}、{@code write(FriendlyByteBuf,T)}。
 * 它们要把 JSON/网络字节还原成 {@code Ingredient}/{@code ItemStack}，依赖原版类的解析入口；
 * 我们当前的编译视图里还没核过那些入口，声明了只能返回空对象——
 * <b>空原料会让配方静默变成「什么都匹配」或「什么都不匹配」</b>，比缺方法贵得多。
 *
 * <p>成员边界的依据：{@code handoffs/UNIM-80-forgehooks-seam-requests.md}。
 */
public final class CraftingHelper {

    private static final Map<class_2960, IConditionSerializer<?>> CONDITIONS = new LinkedHashMap<>();
    private static final Map<class_2960, IIngredientSerializer<?>> INGREDIENTS_BY_ID = new LinkedHashMap<>();
    private static final Map<IIngredientSerializer<?>, class_2960> INGREDIENT_IDS = new LinkedHashMap<>();

    private CraftingHelper() {
    }

    /** 登记一个条件序列化器，返回入参本身（上游同形）。 */
    public static IConditionSerializer<?> register(IConditionSerializer<?> serializer) {
        class_2960 id = serializer.getID();
        if (CONDITIONS.containsKey(id)) {
            throw new IllegalStateException("Duplicate recipe condition serializer: " + id);
        }
        CONDITIONS.put(id, serializer);
        return serializer;
    }

    /** 登记一个自定义原料序列化器；id 与序列化器本身都不许重复。 */
    public static <T extends class_1856> IIngredientSerializer<T> register(
            class_2960 id, IIngredientSerializer<T> serializer) {
        if (INGREDIENTS_BY_ID.containsKey(id)) {
            throw new IllegalStateException("Duplicate recipe ingredient serializer: " + id);
        }
        if (INGREDIENT_IDS.containsKey(serializer)) {
            throw new IllegalStateException(
                    "Duplicate recipe ingredient serializer: " + id + " " + serializer);
        }
        INGREDIENTS_BY_ID.put(id, serializer);
        INGREDIENT_IDS.put(serializer, id);
        return serializer;
    }

    /** 反向查这个序列化器登记的 id；没登记过给 {@code null}（上游同形）。 */
    public static class_2960 getID(IIngredientSerializer<?> serializer) {
        return INGREDIENT_IDS.get(serializer);
    }

    /** 把一个条件写成 JSON；类型没登记就直接抛，不产出没有 {@code type} 的对象。 */
    public static <T extends ICondition> JsonObject serialize(T condition) {
        @SuppressWarnings("unchecked")
        IConditionSerializer<T> serializer = (IConditionSerializer<T>) CONDITIONS.get(condition.getID());
        if (serializer == null) {
            throw new JsonSyntaxException("Unknown condition type: " + condition.getID());
        }
        return serializer.getJson(condition);
    }

    /** 把若干条件写成 JSON 数组；空数组合法（等于「没有条件」）。 */
    public static JsonArray serialize(ICondition... conditions) {
        JsonArray array = new JsonArray();
        for (ICondition condition : conditions) {
            array.add(serialize(condition));
        }
        return array;
    }

    /** 从 JSON 还原一个条件；{@code type} 没登记就抛 {@code JsonSyntaxException}。 */
    public static ICondition getCondition(JsonObject json) {
        JsonElement typeElement = json.get("type");
        if (typeElement == null || !typeElement.isJsonPrimitive()) {
            throw new JsonSyntaxException("Missing or non-string condition type in " + json);
        }
        class_2960 type = new class_2960(typeElement.getAsString());
        IConditionSerializer<?> serializer = CONDITIONS.get(type);
        if (serializer == null) {
            throw new JsonSyntaxException("Unknown condition type: " + type);
        }
        return serializer.read(json);
    }

    /**
     * 某个 JSON 对象上挂的条件成不成立。
     * <b>键不存在 = 成立</b>（没有条件可违反）；键存在则整个数组必须都成立。
     * 这是「这个条目该不该注册」的唯一判据，别处不许再写一份。
     */
    public static boolean processConditions(JsonObject json, String key, ICondition.IContext context) {
        if (!json.has(key)) {
            return true;
        }
        JsonElement element = json.get(key);
        if (!element.isJsonArray()) {
            throw new JsonSyntaxException("Expected condition array at \"" + key + "\", got " + element);
        }
        return processConditions(element.getAsJsonArray(), context);
    }

    /** 条件数组：全部成立才成立，遇到第一个不成立的就返回 {@code false}（上游同序）。 */
    public static boolean processConditions(JsonArray conditions, ICondition.IContext context) {
        for (JsonElement element : conditions) {
            if (!getCondition(element.getAsJsonObject()).test(context)) {
                return false;
            }
        }
        return true;
    }
}
