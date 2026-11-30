package net.minecraftforge.client.textures;

import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import java.io.IOException;
import java.util.Optional;
import net.minecraft.class_2960;
import net.minecraft.class_3270;
import net.minecraft.class_3298;
import net.minecraft.class_3518;

/**
 * 纹理元数据（{@code .mcmeta}）里的 {@code "forge"} 段（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.textures.ForgeTextureMetadata}）。
 *
 * <p>上游原文逐条照抄：{@code EMPTY = new ForgeTextureMetadata(null)}、
 * {@code forResource(resource)} = {@code resource.getMetadata().getSection(SERIALIZER)}，取不到就是 {@code EMPTY}；
 * 段里有 {@code "loader"} 就按名字去 {@link TextureAtlasSpriteLoaderManager#get} 查，
 * **查不到抛 {@code JsonSyntaxException}**（上游原话：一个写错的 loader 名是制品缺陷，不许静默当成没有）。
 *
 * <p>点名核对过的名字：{@code Resource#metadata()} = {@code class_3298.method_14481}，
 * {@code ResourceMetadata#getSection(serializer)} = {@code class_7368.method_43041}，
 * {@code MetadataSectionSerializer} = {@code class_3270}（两参：{@code getMetadataSectionName}/{@code fromJson}），
 * {@code GsonHelper.getAsString} = {@code class_3518.method_15265}。
 */
public final class ForgeTextureMetadata {

    public static final ForgeTextureMetadata EMPTY = new ForgeTextureMetadata(null);

    public static final class_3270<ForgeTextureMetadata> SERIALIZER = new Serializer();

    public static ForgeTextureMetadata forResource(class_3298 resource) throws IOException {
        Optional<ForgeTextureMetadata> metadata = resource.method_14481().method_43041(SERIALIZER);
        return metadata.isEmpty() ? EMPTY : metadata.get();
    }

    private final ITextureAtlasSpriteLoader loader;

    public ForgeTextureMetadata(ITextureAtlasSpriteLoader loader) {
        this.loader = loader;
    }

    /** 上游 {@code @Nullable}：这个纹理没有指定自定义加载器。 */
    public ITextureAtlasSpriteLoader getLoader() {
        return loader;
    }

    private static final class Serializer implements class_3270<ForgeTextureMetadata> {

        @Override
        public String method_14420() {
            return "forge";
        }

        @Override
        public ForgeTextureMetadata method_14421(JsonObject json) {
            if (!json.has("loader")) {
                return new ForgeTextureMetadata(null);
            }
            class_2960 loaderName = new class_2960(class_3518.method_15265(json, "loader"));
            ITextureAtlasSpriteLoader loader = TextureAtlasSpriteLoaderManager.get(loaderName);
            if (loader == null) {
                throw new JsonSyntaxException("Unknown TextureAtlasSpriteLoader " + loaderName);
            }
            return new ForgeTextureMetadata(loader);
        }
    }
}
