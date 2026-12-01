package net.minecraftforge.common.crafting;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.class_1856;
import net.minecraft.class_1792;
import net.minecraft.class_1799;
import net.minecraft.class_1802;
import net.minecraft.class_2487;
import net.minecraft.class_2522;
import net.minecraft.class_2540;
import net.minecraft.class_2960;
import net.minecraftforge.common.crafting.conditions.ICondition;
import net.minecraftforge.common.crafting.conditions.IConditionSerializer;
import net.minecraftforge.registries.ForgeRegistries;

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
 * <p><b>解析向成员（第二批，`604e879de` 之后）</b>：{@code getItem(String,boolean)}、{@code getNBT(JsonElement)}、
 * {@code getItemStack(JsonObject,boolean)} 与三参版、{@code getIngredient(ResourceLocation,FriendlyByteBuf)}。
 * 依赖的原版入口按 {@code javap -p -s} + tiny 表核对过：{@code class_2522.method_10718}（TagParser）、
 * {@code class_1799.method_7915}（of）、{@code CompoundTag} 的 {@code method_10566/10545/10580/10551/10582/10569}。
 *
 * <p><b>仍不声明（各缺一样东西）</b>：
 * {@code getIngredient(JsonElement,boolean)} 的数组分支要 {@code CompoundIngredient}（我们还没有这个类，
 * 缺了它数组里的自定义原料会被悄悄丢掉），{@code write(FriendlyByteBuf, Ingredient)} 要
 * {@code Ingredient#getSerializer()}——那是 Forge 给原版类加的 patch 成员，我们的编译视图里没有。
 * 两件的需求都写在 {@code handoffs/UNIM-80-forgehooks-seam-requests.md}。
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

    /**
     * 按 id 从网络字节还原自定义原料（上游 {@code getIngredient(ResourceLocation, FriendlyByteBuf)}）。
     * 没登记过的 id 抛 {@code IllegalArgumentException}，消息原文 {@code "Can not deserialize unknown Ingredient type: "}。
     */
    public static class_1856 getIngredient(class_2960 type, class_2540 buffer) {
        IIngredientSerializer<?> serializer = INGREDIENTS_BY_ID.get(type);
        if (serializer == null) {
            throw new IllegalArgumentException("Can not deserialize unknown Ingredient type: " + type);
        }
        return serializer.parse(buffer);
    }

    /**
     * 按注册名取物品（上游 {@code getItem(String, boolean)}）。
     * 查的是 {@link ForgeRegistries#ITEMS}；名字不在表里抛 {@code JsonSyntaxException}（{@code "Unknown item '<name>'"}"），
     * {@code allowEmpty} 且取到空气时抛 {@code "Invalid item: <name>"}。
     *
     * <p>{@code ForgeRegistries.ITEMS} 在我们这里是 {@code IForgeRegistry<Object>}，取出来要显式收窄成
     * {@code class_1792}——不是 {@code Item} 的一律按「名字不在表里」拒，不许 {@code (Item)} 硬转。
     */
    public static class_1792 getItem(String name, boolean allowEmpty) {
        class_2960 key = new class_2960(name);
        Object value = ForgeRegistries.ITEMS.getValue(key);
        if (!(value instanceof class_1792 item)) {
            throw new JsonSyntaxException("Unknown item '" + name + "'");
        }
        if (allowEmpty && item == class_1802.field_8162) {
            throw new JsonSyntaxException("Invalid item: " + name);
        }
        return item;
    }

    /**
     * 把 JSON 里的 NBT 解析成 {@code CompoundTag}（上游 {@code getNBT(JsonElement)}）：
     * 对象形态走「先序列化成字符串再 {@code TagParser.parseTag}」，其余形态当字符串读。
     * 解析失败抛 {@code JsonSyntaxException("Invalid NBT Entry: …")}——不吞、不返回空 tag，
     * 空 tag 会让「带了 NBT 的配方」静默变成「没带 NBT」。
     */
    public static class_2487 getNBT(JsonElement json) {
        try {
            if (json.isJsonObject()) {
                return class_2522.method_10718(json.toString());
            }
            return class_2522.method_10718(json.getAsString());
        } catch (CommandSyntaxException e) {
            throw new JsonSyntaxException("Invalid NBT Entry: " + e);
        }
    }

    /** 上游 {@code getItemStack(JsonObject, boolean)}：转调三参版，第三参固定 {@code false}（字节码如此）。 */
    public static class_1799 getItemStack(JsonObject json, boolean readNbt) {
        return getItemStack(json, readNbt, false);
    }

    /**
     * 从 JSON 造 {@code ItemStack}（上游三参版）。带 {@code nbt} 且要求读 NBT 时：
     * 先把 {@code ForgeCaps} 摘出来、剩下的包进 {@code tag}，再连同 {@code id}/{@code Count} 组成整份 NBT 走
     * {@code ItemStack.of(CompoundTag)}；否则直接 {@code new ItemStack(item, count)}。
     *
     * <p>{@code count} 缺省 1（上游 {@code GsonHelper.getAsInt(json, "count", 1)}）。
     * 这两条路径**不能合并**：走 NBT 那条会经过物品的 {@code Item#verifyTagAfterLoad} 一类的装配，
     * 直接 new 出来再塞 tag 会少那一步。
     */
    public static class_1799 getItemStack(JsonObject json, boolean readNbt, boolean allowEmpty) {
        String itemName = requireString(json, "item");
        class_1792 item = getItem(itemName, allowEmpty);
        int count = json.has("count") ? json.get("count").getAsInt() : 1;
        if (readNbt && json.has("nbt")) {
            class_2487 tag = getNBT(json.get("nbt"));
            class_2487 outer = new class_2487();
            if (tag.method_10545("ForgeCaps")) {
                outer.method_10566("ForgeCaps", tag.method_10580("ForgeCaps"));
                tag.method_10551("ForgeCaps");
            }
            outer.method_10566("tag", tag);
            outer.method_10582("id", itemName);
            outer.method_10569("Count", count);
            return class_1799.method_7915(outer);
        }
        return new class_1799(item, count);
    }

    private static String requireString(JsonObject json, String key) {
        JsonElement element = json.get(key);
        if (element == null || !element.isJsonPrimitive()) {
            throw new JsonSyntaxException("Missing or non-string \"" + key + "\" in " + json);
        }
        return element.getAsString();
    }
}
