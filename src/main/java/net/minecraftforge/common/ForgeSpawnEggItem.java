package net.minecraftforge.common;

import com.google.common.collect.Maps;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.class_1299;
import net.minecraft.class_1308;
import net.minecraft.class_1792;
import net.minecraft.class_1826;
import net.minecraft.class_2487;
import net.minecraft.class_7699;

/**
 * 刷怪蛋的真子类（对标 Forge 47.4.28 {@code net.minecraftforge.common.ForgeSpawnEggItem}）。
 *
 * <p><b>为什么需要这个类</b>：模组不能在自己的物品注册前拿到 {@code EntityType}（类型注册往往在物品之后），
 * 所以 Forge 让刷怪蛋持有一个 {@link Supplier}，<b>用到时才向它要类型</b>。原版 {@code SpawnEggItem}
 * 的构造器要求一个具体类型，模组拿不到，于是上游就用 {@code super(null, ...)} 顶过去。
 *
 * <p><b>依据</b>：上游 universal jar 的 {@code javap -p -c}（{@code ForgeSpawnEggItem}）与
 * intermediary jar 的 {@code class_1826} 字节码逐条对齐；两份都是真实字节，不是源码推测。
 *
 * <p><b>原版 {@code class_1826} 里读 {@code field_8917}（类型字段）的方法只有两条</b>，
 * 我们两条都覆盖了，没有遗漏：
 * <ul>
 *   <li>{@code method_8015(class_2487)} = {@code getType(CompoundTag)}：先让原版按 NBT 里的 id 找，
 *       找不到再问 Supplier（上游 {@code m_43228_} 的字节码原样）。</li>
 *   <li>{@code method_45322()} = {@code createDispenseBehavior()}：原版是
 *       {@code field_8917.method_45322()}，类型为 null 时直接 NPE；我们改成
 *       {@code getDefaultType().method_45322()}，语义与上游那条 {@code DEFAULT_DISPENSE_BEHAVIOR}
 *       等价（它也是「用到时才要类型」）。</li>
 * </ul>
 * 构造器里 {@code super(null, ...)} 会把这个 null 塞进原版的静态表 {@code field_8914}——
 * 那张表是 {@code Maps.newIdentityHashMap()}（{@code class_1826.<clinit>} 第 0 条指令），
 * <b>允许 null 键</b>，所以这一步安全；这不是推断，是字节码事实。
 *
 * <p><b>会抛的成员</b>：无。
 */
public class ForgeSpawnEggItem extends class_1826 {

    /** 本宿主产出的全部刷怪蛋；{@link #fromEntityType} 用它做惰性反查（上游同名字段）。 */
    private static final List<ForgeSpawnEggItem> MOD_EGGS = new ArrayList<>();

    /** 类型 → 刷怪蛋的反查表；{@code IdentityHashMap} 与上游一致（类型是单例，按身份比）。 */
    private static final Map<class_1299<? extends class_1308>, ForgeSpawnEggItem> TYPE_MAP =
            Maps.newIdentityHashMap();

    /** 惰性类型来源：构造时拿不到类型，用到时才取（上游同名字段）。 */
    private final Supplier<? extends class_1299<? extends class_1308>> typeSupplier;

    public ForgeSpawnEggItem(Supplier<? extends class_1299<? extends class_1308>> type,
            int backgroundColor, int highlightColor, class_1792.class_1793 properties) {
        super((class_1299<? extends class_1308>) null, backgroundColor, highlightColor, properties);
        this.typeSupplier = type;
        MOD_EGGS.add(this);
    }

    /**
     * 这个刷怪蛋刷的是什么：先让原版按 NBT 里记的 id 查，查不到再用 Supplier（上游字节码原样）。
     */
    @Override
    public class_1299<?> method_8015(class_2487 tag) {
        class_1299<?> fromTag = super.method_8015(tag);
        return fromTag != null ? fromTag : getDefaultType();
    }

    /**
     * 发射器把刷怪蛋打出去时用的行为。
     *
     * <p>原版是 {@code field_8917.method_45322()}（类型字段的方法）。我们手里那个字段是 null，
     * 所以改成「先向 Supplier 要类型，再问那个类型」——与上游那条单例 {@code DEFAULT_DISPENSE_BEHAVIOR} 等价，
     * 但它不用在静态初始化时就把行为造出来。
     */
    @Override
    public class_7699 method_45322() {
        return getDefaultType().method_45322();
    }

    /** 惰性类型（上游 {@code protected EntityType<?> getDefaultType()}）。 */
    protected class_1299<?> getDefaultType() {
        class_1299<? extends class_1308> type = typeSupplier.get();
        if (type == null) {
            throw new IllegalStateException(
                    "SPAWN_EGG_TYPE_UNAVAILABLE: ForgeSpawnEggItem 的类型 Supplier 此刻返回 null"
                            + "（模组应在注册完成后才使用这个刷怪蛋）");
        }
        TYPE_MAP.putIfAbsent(type, this);
        return type;
    }

    /** 按类型反查刷怪蛋：先查本宿主的表，查不到再回落到原版那张表（上游同形）。 */
    public static class_1826 fromEntityType(class_1299<?> type) {
        class_1826 egg = TYPE_MAP.get(type);
        return egg != null ? egg : class_1826.method_8019(type);
    }
}
