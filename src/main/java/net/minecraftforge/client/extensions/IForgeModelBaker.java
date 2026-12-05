package net.minecraftforge.client.extensions;

import java.util.function.Function;
import net.minecraft.class_1058;
import net.minecraft.class_1087;
import net.minecraft.class_2960;
import net.minecraft.class_3665;
import net.minecraft.class_4730;

/**
 * Forge 给 {@code ModelBaker} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.client.extensions.IForgeModelBaker}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_7775}（{@code ModelBaker}）与这里对上。
 * 模组的模型加载器（例如 {@code BakedModelWrapper} 一族、自定义 {@code UnbakedModel} 的烘焙路径）会按
 * {@code (IForgeModelBaker) baker} 收窄后调 {@link #bake}，缺失即是加载期的
 * {@code NoClassDefFoundError}——而且报错点落在原版类的构造链上。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；
 * 类名经 {@code libs/maps} 的 Tiny 表机械翻成 intermediary。
 *
 * <p><b>实现了什么</b>：上游这个接口<b>只有两条抽象声明</b>，没有 {@code default}——实现全在补丁后的
 * {@code ModelBaker} 上。所以这里也**只声明、不实现**：给它编一个默认实现等于替模组决定「烘焙返回什么」，
 * 而返回 {@code null} 的烘焙模型在客户端是空模型，静默少渲染。
 *
 * <p><b>不会抛什么</b>：本接口没有任何带码抛出的成员——它没有方法体。这不算缺口：
 * 与 {@code IForgeBlock#canSustainPlant} 那一类不同，这里缺的不是「我们没实现」，而是「上游本来就把实现放在
 * 接收者类里」，而那一步由 {@code InterfaceInjection} 补 {@code interfaces} 完成。
 */
public interface IForgeModelBaker {

    /**
     * 上游 {@code @Nullable BakedModel bake(ResourceLocation location, ModelState state,
     * Function<Material, TextureAtlasSprite> sprites)}：按模型名与状态烘焙出模型。
     *
     * <p>上游允许返回 {@code null}（表示这个烘焙器不认这个模型），调用方（{@code ModelBakery}）会据此跳过。
     */
    class_1087 bake(class_2960 location, class_3665 state, Function<class_4730, class_1058> sprites);

    /** 上游 {@code Function<Material, TextureAtlasSprite> getModelTextureGetter()}：这个烘焙器用的材质解析器。 */
    Function<class_4730, class_1058> getModelTextureGetter();
}
