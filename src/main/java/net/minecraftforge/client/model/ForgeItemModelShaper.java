package net.minecraftforge.client.model;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.class_1087;
import net.minecraft.class_1091;
import net.minecraft.class_1092;
import net.minecraft.class_1792;
import net.minecraft.class_763;

/**
 * Forge 的物品模型登记（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.model.ForgeItemModelShaper}，上游源码 66 行）。
 *
 * <p>上游继承原版 {@code ItemModelShaper}，把「物品 → 模型位置 / 已烘焙模型」两张表按
 * {@code Holder.Reference<Item>} 存（因为 Forge 的注册表是有 holder 层的）。我们的注册表句柄
 * （{@code net.minecraftforge.registries.IForgeRegistry}）还没有 holder 层，所以这里**按 Item 身份存**
 * （{@code ConcurrentHashMap}，键即物品实例）：查询语义相同（同一个物品拿同一份模型），差别只在
 * 「同一物品换了注册名」这种我们目前不产生的形态上。这个差别写在这里，不假装是上游实现。
 *
 * <p><b>已实现（逐条对上游行号）</b>：{@code <init>}:31、{@code getItemModel}:38、
 * {@code register}:44、{@code rebuildCache}:51。三个覆写目标按 intermediary 名书写
 * （{@code method_3304}/{@code method_3309}/{@code method_3310}）：模组字节里的 SRG 名
 * （{@code m_109394_} 等）由转换层的 srg→intermediary 表换过来，垫片里不出现 SRG 名。
 *
 * <p><b>未实现</b>：{@code getLocation(ItemStack)} —— 缺少时上游返回
 * {@code ModelBakery.MISSING_MODEL_LOCATION}，这个静态字段的 intermediary 名我们还没核对过；
 * 没核过的名字不写进垫片，模组调它会得到 {@code NoSuchMethodError}，不是编出来的假值。
 */
public class ForgeItemModelShaper extends class_763 {

    private final Map<class_1792, class_1091> locations = new ConcurrentHashMap<>();

    private final Map<class_1792, class_1087> models = new ConcurrentHashMap<>();

    public ForgeItemModelShaper(class_1092 manager) {
        super(manager);
    }

    /** 上游:38 {@code getItemModel(Item)}：未登记的物品返回 {@code null}（与上游一致）。 */
    @Override
    public class_1087 method_3304(class_1792 item) {
        return models.get(item);
    }

    /** 上游:44 {@code register(Item, ModelResourceLocation)}：记位置，并按当前 ModelManager 取模型。 */
    @Override
    public void method_3309(class_1792 item, class_1091 location) {
        Objects.requireNonNull(item, "item");
        Objects.requireNonNull(location, "location");
        locations.put(item, location);
        models.put(item, method_3303().method_4742(location));
    }

    /** 上游:51 {@code rebuildCache()}：资源重载后用新的 ModelManager 重新取一遍模型。 */
    @Override
    public void method_3310() {
        class_1092 manager = method_3303();
        for (Map.Entry<class_1792, class_1091> entry : locations.entrySet()) {
            models.put(entry.getKey(), manager.method_4742(entry.getValue()));
        }
    }
}
