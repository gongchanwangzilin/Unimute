package net.minecraftforge.client.model.generators;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.class_2960;

/**
 * 物品模型构建器（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.model.generators.ItemModelBuilder}）。
 *
 * <p>上游在父类之上加了 {@code override()} 那一簇（物品模型的条件覆盖）。本轮补上
 * {@code override()} 与它的返回类型 {@code OverrideBuilder}：{@code override()} 的字节码是
 * 「新建一个绑定到本构建器的 {@code OverrideBuilder} 并记进 {@code overrides} 列表，返回它」。
 * 返回类型上更细的成员（{@code predicate}/{@code model}/{@code rotation}）在本仓零引用，本批不做——
 * 拿到之后继续往下链得到 {@code NoSuchMethodError}，不是假值。
 */
public class ItemModelBuilder extends ModelBuilder<ItemModelBuilder> {

    public ItemModelBuilder(ModelFile modelFile) {
        super(modelFile);
    }

    /**
     * 上游的构造器形状：{@code (ResourceLocation, ExistingFileHelper)}。
     *
     * <p>模组子类会按这个形状调 {@code super(...)}，所以它必须存在；位置直接当模型位置，
     * 与上游「{@code ModelBuilder} 自己就是它写出位置的那个 {@code ModelFile}」一致。
     */
    public ItemModelBuilder(class_2960 location, net.minecraftforge.common.data.ExistingFileHelper existingFileHelper) {
        this(new ModelFile.UncheckedModelFile(location));
    }

    private final List<OverrideBuilder> overrides = new ArrayList<>();

    /**
     * 开一条条件覆盖（上游 {@code override()}）。
     *
     * <p>字节码：{@code new OverrideBuilder(this)} → 存进 {@code overrides} → {@code areturn}。
     * 我们照做，列表真实持有；真正把覆盖写进 json 的那一步不存在（本仓没有数据生成输出端）。
     */
    public OverrideBuilder override() {
        OverrideBuilder builder = new OverrideBuilder(this);
        overrides.add(builder);
        return builder;
    }

    /** 已经开过的条件覆盖条数（诊断用；不产出任何 json）。 */
    public int overrideCount() {
        return overrides.size();
    }

    /** 上游 {@code ItemModelBuilder$OverrideBuilder} 的类型身份（构造器形状照抄：包内可见、收本构建器）。 */
    public static final class OverrideBuilder {

        private final ItemModelBuilder parent;

        OverrideBuilder(ItemModelBuilder parent) {
            this.parent = Objects.requireNonNull(parent, "parent");
        }

        /** 这条覆盖挂在哪个物品模型上（诊断用）。 */
        public ItemModelBuilder parent() {
            return parent;
        }
    }
}
