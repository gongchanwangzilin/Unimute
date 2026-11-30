package net.minecraftforge.client.textures;

import com.google.common.collect.ImmutableMap;
import net.minecraft.class_2960;

/**
 * {@link ITextureAtlasSpriteLoader} 的登记表（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.textures.TextureAtlasSpriteLoaderManager}）。
 *
 * <p>上游：{@code LOADERS} 是一个 {@code ImmutableMap}，由 {@code init()} 在发完
 * {@code RegisterTextureAtlasSpriteLoadersEvent} 之后一次性灌满；{@code get(name)} 是对它的查表。
 *
 * <p><b>一处刻意的更宽，写在这里免得后人以为是抄错</b>：上游 {@code LOADERS} 在 {@code init()} 之前是
 * {@code null}，那时 {@code get(...)} 会 NPE。这里的初值是空表——{@code get} 在注册前返回 {@code null}，
 * 正是它 {@code @Nullable} 声明所表达的意思。把「还没注册」变成一次 NPE 不是上游的语义，只是它的偶然形态。
 *
 * <p><b>{@code init()} 未实现（抛带码异常）</b>：它要 {@code RegisterTextureAtlasSpriteLoadersEvent}
 * （本仓 {@code client/event/**} 没有这个类，归 L5）与 {@code ModLoader#postEventWrapContainerInModOrder}。
 * 后果要说清：**模组在 {@code init()} 之前登记的自定义加载器进不了表**，而
 * {@link ForgeTextureMetadata} 在 {@code .mcmeta} 里查到查不到那个名字时按上游口径抛
 * {@code JsonSyntaxException}——所以这条缺口不会静默。
 */
public final class TextureAtlasSpriteLoaderManager {

    private static volatile ImmutableMap<class_2960, ITextureAtlasSpriteLoader> loaders = ImmutableMap.of();

    private TextureAtlasSpriteLoaderManager() {}

    /** 按名字找加载器，没注册过返回 {@code null}（上游 {@code @Nullable}）。 */
    public static ITextureAtlasSpriteLoader get(class_2960 name) {
        return loaders.get(name);
    }

    /**
     * 上游在这里发 {@code RegisterTextureAtlasSpriteLoadersEvent} 并一次性灌满登记表。
     *
     * @throws UnsupportedOperationException 我们没有这条事件，也没有调用它的启动点
     */
    public static void init() {
        throw new UnsupportedOperationException(
                "CLIENT_EXTENSION_UNIMPLEMENTED: TextureAtlasSpriteLoaderManager#init —— 需要 "
                        + "RegisterTextureAtlasSpriteLoadersEvent 与 ModLoader#postEventWrapContainerInModOrder，"
                        + "两者都不在本仓；模组的自定义精灵加载器目前进不了登记表");
    }
}
