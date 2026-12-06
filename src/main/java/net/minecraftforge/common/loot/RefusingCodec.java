package net.minecraftforge.common.loot;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;

/**
 * 占位用的「拒绝型」{@link Codec}：拿到它不抛，**任何一次序列化/反序列化都抛**并说明我们缺什么。
 *
 * <p><b>为什么不是 {@code null}</b>：模组在 {@code IGlobalLootModifier} 的 {@code dispatch} 上反序列化自己的
 * global loot modifier。常量若是 {@code null}，那一刻炸的是 {@code NullPointerException}——玩家看到「加载器崩了」，
 * 归因指向我们但读不出缺什么；这里抛的是带码、带能力名的一行，玩家与我们都能读。两者都不工作，但一个可读。
 *
 * <p><b>为什么不是「能编过的假 Codec」</b>：假 codec 会让 {@code dispatch} 静默解出一个错的对象，
 * 模组按错的前提继续跑——按本仓口径「语义错了比没有更糟」，宁可当场抛。
 *
 * <p><b>缺的是什么</b>：上游 {@code ForgeRegistries.GLOBAL_LOOT_MODIFIER_SERIALIZERS} 是一个
 * {@code DeferredRegister<IForgeRegistry<Codec<?>>>} 持有者、可 {@code get().getCodec()}；
 * 我们这棵树上它只是裸 {@code class_5321}（{@code ResourceKey}），没有 {@code get()}、没有 {@code getCodec()}。
 * 补齐它属于 {@code registries/**} 那一栏，不在本类能解决的范围。
 *
 * <p>包内可见：它是缺口载体，不是给模组用的公开 API。
 */
final class RefusingCodec<T> implements Codec<T> {

    private final String member;

    RefusingCodec(String member) {
        this.member = member;
    }

    private UnsupportedOperationException refusal(String operation) {
        return new UnsupportedOperationException("SHIM_MEMBER_UNIMPLEMENTED " + this.member + "." + operation
                + ": 缺 IForgeRegistry 实例（ForgeRegistries.GLOBAL_LOOT_MODIFIER_SERIALIZERS 目前是裸 ResourceKey，"
                + "没有 get()/getCodec()），本加载器无法在此编解码 global loot modifier");
    }

    @Override
    public <O> DataResult<O> encode(T input, DynamicOps<O> ops, O prefix) {
        throw refusal("encode");
    }

    @Override
    public <O> DataResult<Pair<T, O>> decode(DynamicOps<O> ops, O input) {
        throw refusal("decode");
    }
}
