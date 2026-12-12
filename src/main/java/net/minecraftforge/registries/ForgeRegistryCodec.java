package net.minecraftforge.registries;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;
import net.minecraft.class_2960;

/**
 * 注册表的编解码器（对标 Forge 1.20.1-47.4.28 的 {@code ForgeRegistry.RegistryCodec}，
 * 上游源码见 {@code MCForge-1.20.1/.../registries/ForgeRegistry.java} 的私有内部类）。
 *
 * <p>上游语义逐条照搬，判据只有一份（{@link ForgeRegistry} 与 {@link StandaloneForgeRegistry} 共用）：
 * <ul>
 *   <li>{@code DynamicOps#compressMaps()} 为真时编成数字 id、反解按 id 回查；</li>
 *   <li>否则编成注册名串（走原版 {@code ResourceLocation.CODEC}，intermediary {@code class_2960.field_25139}），
 *       反解按名字回查；</li>
 *   <li>查不到是 {@code DataResult.error}，消息与上游同句式：
 *       {@code "Unknown registry key in <表名>: <键>"} / {@code "Unknown registry id in <表名>: <n>"} /
 *       {@code "Unknown registry element in <表名>: <值>"}。</li>
 * </ul>
 *
 * <p><b>与上游的唯一差异</b>：id 那一档的数值是<b>我们这次运行内</b>分配的（见 {@link ForgeRegistry} 类文档），
 * 不与上游 {@code IdMappingEvent} 的数值一致。所以「用 compressMaps 编出来的字节流与 Forge 逐字节相同」这条
 * 不成立；「同一次运行内编出去再解回来得到同一个值」成立。写在明面上，因为模组若把 id 持久化就会碰到这条。
 */
final class ForgeRegistryCodec<T> implements Codec<T> {

    private final String registryName;
    private final IForgeRegistry<T> registry;
    private final IntFunction<T> byId;
    private final ToIntFunction<T> idOf;

    ForgeRegistryCodec(String registryName, IForgeRegistry<T> registry, IntFunction<T> byId, ToIntFunction<T> idOf) {
        this.registryName = registryName;
        this.registry = registry;
        this.byId = byId;
        this.idOf = idOf;
    }

    @Override
    public <O> DataResult<Pair<T, O>> decode(DynamicOps<O> ops, O input) {
        if (ops.compressMaps()) {
            return ops.getNumberValue(input).flatMap(number -> {
                T value = this.byId.apply(number.intValue());
                return value == null
                        ? DataResult.error(() -> "Unknown registry id in " + this.registryName + ": " + number)
                        : DataResult.success(Pair.of(value, ops.empty()));
            });
        }
        return class_2960.field_25139.decode(ops, input)
                .flatMap(pair -> this.registry.containsKey(pair.getFirst())
                        ? DataResult.success(pair.mapFirst(this.registry::getValue))
                        : DataResult.error(() -> "Unknown registry key in " + this.registryName + ": "
                                + pair.getFirst()));
    }

    @Override
    public <O> DataResult<O> encode(T input, DynamicOps<O> ops, O prefix) {
        class_2960 key = this.registry.getKey(input);
        if (key == null) {
            return DataResult.error(() -> "Unknown registry element in " + this.registryName + ": " + input);
        }
        O toMerge = ops.compressMaps() ? ops.createInt(this.idOf.applyAsInt(input)) : ops.createString(key.toString());
        return ops.mergeToPrimitive(prefix, toMerge);
    }

    @Override
    public String toString() {
        return "ForgeRegistryCodec[" + this.registryName + "]";
    }
}
