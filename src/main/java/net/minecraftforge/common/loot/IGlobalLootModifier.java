package net.minecraftforge.common.loot;

import com.mojang.serialization.Codec;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.class_1799;
import net.minecraft.class_47;
import net.minecraft.class_5341;

/**
 * global loot modifier 的契约接口（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.loot.IGlobalLootModifier}）。
 *
 * <p>模组实现它（通常继承 {@link LootModifier}）并注册到 JSON 的 {@code forge:loot_modifiers/global_loot_modifiers}，
 * 我们的战利品生成在产出掉落物之后逐个调用 {@link #apply(ObjectArrayList, class_47)}。
 *
 * <p><b>谁读它</b>：模组自己的实现类 + 我们（若有朝一日接上战利品派发）。仓内没有直接调用点是预期形态。
 *
 * <p><b>两个常量是缺口，不是实现</b>：上游用
 * {@code ExtraCodecs.m_184415_(() -> ForgeRegistries.GLOBAL_LOOT_MODIFIER_SERIALIZERS.get().getCodec()).dispatch(...)}
 * 及一段 {@code Codec.PASSTHROUGH.flatXmap} 造出它们，两处都依赖一个**可取的注册表实例**；
 * 本仓 {@code ForgeRegistries.GLOBAL_LOOT_MODIFIER_SERIALIZERS} 只是裸 {@code ResourceKey}，
 * 取不到 {@code IForgeRegistry}，所以这里指向 {@link RefusingCodec}：
 * **拿常量不抛，一旦真的去编解码就抛 {@code UnsupportedOperationException}，消息带 {@code SHIM_MEMBER_UNIMPLEMENTED}
 * 与缺的能力名**。这是登记在册的缺口，不是被实现掉的成员——不要把它当成可用 codec 消费。
 *
 * <p>登记缺口编号：loot/IGlobalLootModifier 两个 Codec 常量（待 {@code registries/**} 提供注册表句柄后转 A）。
 */
public interface IGlobalLootModifier {

    Codec<IGlobalLootModifier> DIRECT_CODEC = new RefusingCodec<>("IGlobalLootModifier.DIRECT_CODEC");

    Codec<class_5341[]> LOOT_CONDITIONS_CODEC = new RefusingCodec<>("IGlobalLootModifier.LOOT_CONDITIONS_CODEC");

    /**
     * 对已生成的掉落物做修改。条件判定由实现自己负责（{@link LootModifier} 已代为处理）。
     */
    ObjectArrayList<class_1799> apply(ObjectArrayList<class_1799> generatedLoot, class_47 context);

    /**
     * 该实现注册时使用的 codec。
     */
    Codec<? extends IGlobalLootModifier> codec();
}
