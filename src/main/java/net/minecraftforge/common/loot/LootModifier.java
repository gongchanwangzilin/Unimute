package net.minecraftforge.common.loot;

import java.util.function.Predicate;

import com.mojang.datafixers.Products;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.class_1799;
import net.minecraft.class_217;
import net.minecraft.class_47;
import net.minecraft.class_5341;

/**
 * global loot modifier 的基类（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.loot.LootModifier}）。
 *
 * <p>它替子类做完「按条件列表判定是否生效」这一步：{@link #apply(ObjectArrayList, class_47)} 是 {@code final}，
 * 条件全为真才调子类的 {@link #doApply(ObjectArrayList, class_47)}，否则原样返回掉落物——与上游逐条一致。
 *
 * <p><b>谁读它</b>：模组的 loot modifier 实现类继承它、实现 {@code doApply} 并用 {@link #codecStart} 拼 codec。
 *
 * <p><b>语义对齐点</b>：
 * <ul>
 *   <li>条件合取走 {@code class_217.method_924}（上游 {@code LootItemConditions.andConditions}），构造期算一次，不在每次 apply 里重算；</li>
 *   <li>{@code apply} 是 {@code final}：上游就是 {@code final}，条件判定不许被子类绕过；</li>
 *   <li>{@link #codecStart} 用 {@link IGlobalLootModifier#LOOT_CONDITIONS_CODEC} 读 {@code conditions} 字段——
 *       那个常量目前是 {@link RefusingCodec}，**子类在静态初始化里调 {@code codecStart} 会当场抛**
 *       带 {@code SHIM_MEMBER_UNIMPLEMENTED} 的一行（缺口已登记，见 {@link IGlobalLootModifier}），
 *       不是返回一个空条件 codec 让它静默解出「零条件」。</li>
 * </ul>
 */
public abstract class LootModifier implements IGlobalLootModifier {

    protected final class_5341[] conditions;

    private final Predicate<class_47> combinedConditions;

    protected static <T extends LootModifier> Products.P1<RecordCodecBuilder.Mu<T>, class_5341[]> codecStart(
            RecordCodecBuilder.Instance<T> instance) {
        return instance.group(LOOT_CONDITIONS_CODEC.fieldOf("conditions").forGetter(lm -> lm.conditions));
    }

    protected LootModifier(class_5341[] conditionsIn) {
        this.conditions = conditionsIn;
        this.combinedConditions = class_217.method_924(conditionsIn);
    }

    @Override
    public final ObjectArrayList<class_1799> apply(ObjectArrayList<class_1799> generatedLoot, class_47 context) {
        return this.combinedConditions.test(context) ? this.doApply(generatedLoot, context) : generatedLoot;
    }

    /**
     * 条件全部为真时修改掉落物。
     */
    protected abstract ObjectArrayList<class_1799> doApply(ObjectArrayList<class_1799> generatedLoot,
            class_47 context);
}
