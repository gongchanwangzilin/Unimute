package net.minecraftforge.client.model;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.function.Function;

/**
 * 面（face）上的附加渲染数据（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.model.ForgeFaceData}）。
 *
 * <p>上游是 {@code record(int color, int blockLight, int skyLight, boolean ambientOcclusion, boolean calculateNormals)}，
 * 五个分量与上游逐字一致；{@link #DEFAULT} 与两个 {@code Codec} 也照搬上游（{@code COLOR} 同时接受整数与十六进制字符串）。
 *
 * <p>实现状态：<b>全部成员按上游实现</b>（record 分量、四参构造、{@code DEFAULT}、{@code COLOR}、{@code CODEC}、
 * 静态 {@code read}）。没有「声明了但抛」的成员——这个类型是纯数据 + 编解码，不依赖任何补丁注入的入口。
 *
 * <p>它被 {@code ItemLayerModel}、{@code BlockElement}、{@code BlockElementFace} 使用；那三处的消费点在本仓还没接入，
 * 所以本类当前只由模组直接构造/读取，不参与我们的模型加载路径。
 */
public record ForgeFaceData(int color, int blockLight, int skyLight, boolean ambientOcclusion, boolean calculateNormals)
{
    public ForgeFaceData(int color, int blockLight, int skyLight, boolean ambientOcclusion)
    {
        this(color, blockLight, skyLight, ambientOcclusion, false);
    }

    public static final ForgeFaceData DEFAULT = new ForgeFaceData(0xFFFFFFFF, 0, 0, true, false);

    public static final Codec<Integer> COLOR = Codec.either(Codec.INT, Codec.STRING).xmap(
            either -> either.map(Function.identity(), str -> (int) Long.parseLong(str, 16)),
            color -> Either.right(Integer.toHexString(color)));

    public static final Codec<ForgeFaceData> CODEC = RecordCodecBuilder.create(builder -> builder.group(
            COLOR.optionalFieldOf("color", 0xFFFFFFFF).forGetter(ForgeFaceData::color),
            Codec.intRange(0, 15).optionalFieldOf("block_light", 0).forGetter(ForgeFaceData::blockLight),
            Codec.intRange(0, 15).optionalFieldOf("sky_light", 0).forGetter(ForgeFaceData::skyLight),
            Codec.BOOL.optionalFieldOf("ambient_occlusion", true).forGetter(ForgeFaceData::ambientOcclusion),
            Codec.BOOL.optionalFieldOf("calculate_normals", false).forGetter(ForgeFaceData::calculateNormals))
            .apply(builder, ForgeFaceData::new));

    public static ForgeFaceData read(JsonElement obj, ForgeFaceData fallback) throws JsonParseException
    {
        if(obj == null)
        {
            return fallback;
        }
        return CODEC.parse(JsonOps.INSTANCE, obj).getOrThrow(false, JsonParseException::new);
    }
}
