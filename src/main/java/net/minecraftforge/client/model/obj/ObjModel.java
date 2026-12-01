package net.minecraftforge.client.model.obj;

import java.util.Collection;
import java.util.Objects;
import java.util.function.Function;
import net.minecraft.class_1058;
import net.minecraft.class_1087;
import net.minecraft.class_1100;
import net.minecraft.class_2960;
import net.minecraft.class_3665;
import net.minecraft.class_4730;
import net.minecraft.class_7775;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.model.obj.ObjModel}（上游原文：
 * {@code public class ObjModel extends SimpleUnbakedGeometry<ObjModel>}，另含嵌套
 * {@code record ModelSettings}、{@code ModelObject}、{@code ModelGroup}、{@code ModelMesh}）。
 *
 * <p>一个从 {@code .obj} 文件读出来的模型：位置、纹理坐标、法线、顶点色，材质库支持
 * {@code ResourceLocation} 纹理（非标准扩展）。模组通过 {@code forge:obj} 模型加载器（见
 * {@link net.minecraftforge.client.model.generators.loaders.ObjModelBuilder}）引用它，一般不自己 new。
 *
 * <p><b>已实现</b>：
 * <ul>
 *   <li>类身份与上游的有效层级：上游的父类 {@code SimpleUnbakedGeometry} 是 Forge 类型、本仓没有，
 *       所以直接实现它实现的 {@link class_1100}（{@code UnbakedModel}）——模组字节码里
 *       {@code ObjModel} 被当成 {@code UnbakedModel} 传的地方（模型加载器回填、依赖收集）因此能通过校验。</li>
 *   <li>六个公开字段，类型与上游一致：{@code automaticCulling}/{@code shadeQuads}/{@code flipV}/
 *       {@code emissiveAmbient}（{@code boolean}）、{@code mtlOverride}（{@code String}，可为 null）、
 *       {@code modelLocation}（{@code class_2960}）；以及 {@link ModelSettings} 记录本身
 *       （六个分量与上游同名同型，模组可以构造它）。</li>
 * </ul>
 *
 * <p><b>未实现（抛 {@link UnsupportedOperationException} 或干脆不声明，逐条写明原因）</b>：
 * <ul>
 *   <li>{@code parse(ObjTokenizer, ModelSettings)}：解析要 {@code ObjTokenizer}、{@code ObjMaterialLibrary}、
 *       {@code ObjLoader}（同一 {@code obj} 包里）与 {@code QuadBakingVertexConsumer}、{@code IModelBuilder}，
 *       这些类型本仓都还不存在，方法连签名都声明不出来——所以是缺席（调用得到
 *       {@code NoSuchMethodError}），不是返回假模型。</li>
 *   <li>三个 {@link class_1100} 方法：上游的实现体在 {@code SimpleUnbakedGeometry} 里（依赖收集走
 *       {@code ModelObject#getTextures}、烘焙走 {@code QuadBakingVertexConsumer#getQuad}），
 *       那两个类型本仓没有，所以这里抛并写明。</li>
 *   <li>{@code bakeRenderable(IGeometryBakingContext)}、{@code ModelObject}/{@code ModelGroup}/
 *       {@code ModelMesh}：其方法的参数类型（{@code IGeometryBakingContext}、{@code ModelBaker}、
 *       {@code Material}、{@code CompositeRenderable.PartBuilder}、{@code IModelBuilder}）都不在本仓，
 *       一并不声明。</li>
 * </ul>
 *
 * <p>没有公开构造器：上游的构造器是 {@code private ObjModel(ModelSettings)}，唯一的产出路径是
 * {@code parse}。这次交付里那条路径缺席，所以本类只作为类型与配置值的载体存在——不会有一个
 * 「字段全是默认值」的实例流到运行期。
 */
public class ObjModel implements class_1100 {

    public final boolean automaticCulling;
    public final boolean shadeQuads;
    public final boolean flipV;
    public final boolean emissiveAmbient;

    /** 覆盖 OBJ 里 {@code mtllib} 的材质库位置；没覆盖时为 {@code null}（上游同样是可空）。 */
    public final String mtlOverride;

    public final class_2960 modelLocation;

    private ObjModel(ModelSettings settings) {
        ModelSettings source = Objects.requireNonNull(settings, "settings");
        this.modelLocation = Objects.requireNonNull(source.modelLocation(), "modelLocation");
        this.automaticCulling = source.automaticCulling();
        this.shadeQuads = source.shadeQuads();
        this.flipV = source.flipV();
        this.emissiveAmbient = source.emissiveAmbient();
        this.mtlOverride = source.mtlOverride();
    }

    /**
     * 模型依赖（上游 {@code SimpleUnbakedGeometry} 实现：材质库纹理 + 未解析的子模型）。
     *
     * @throws UnsupportedOperationException 没有解析产物，说不清依赖是什么；返回空集会让
     *         加载器把「我们没解析」当成「它没有依赖」
     */
    @Override
    public Collection<class_2960> method_4755() {
        throw new UnsupportedOperationException(
                "ObjModel.getDependencies()：上游由 SimpleUnbakedGeometry 与 ModelObject#getTextures 回答，"
                        + "本仓没有这两个类型的实现，也没有 parse 产物；返回空集等于声称「没有依赖」。"
                        + " modelLocation=" + modelLocation);
    }

    /**
     * 解析父模型（上游 {@code SimpleUnbakedGeometry} 默认实现为空操作——因为 OBJ 的子模型是内联的）。
     *
     * @throws UnsupportedOperationException 本类没有解析产物可回填；静默空操作会让「没解析」看起来像
     *         「解析过且没有父模型」
     */
    @Override
    public void method_45785(Function<class_2960, class_1100> resolver) {
        throw new UnsupportedOperationException(
                "ObjModel.resolveParents()：上游把每个 ModelObject 的父模型回填进来，"
                        + "本类没有解析产物（parse 缺席），空操作会让调用方以为回填已完成。"
                        + " modelLocation=" + modelLocation);
    }

    /**
     * 烘焙成 {@link class_1087}（{@code BakedModel}）。
     *
     * @throws UnsupportedOperationException 上游把每个 mesh 的面经 {@code QuadBakingVertexConsumer}
     *         变成 quad 再交给 {@code IModelBuilder}，这两个类型本仓没有
     */
    @Override
    public class_1087 method_4753(class_7775 baker,
            Function<class_4730, class_1058> spriteGetter, class_3665 modelTransform, class_2960 target) {
        throw new UnsupportedOperationException(
                "ObjModel.bake()：上游经 QuadBakingVertexConsumer + IModelBuilder 逐面烘焙，"
                        + "本仓没有这两个类型，也没有解析产物；返回 null 会让加载器把它当成烘焙成功但空白。"
                        + " modelLocation=" + target);
    }

    /** 一份 OBJ 模型的配置：位置 + 四个开关 + 可选的材质库覆盖。上游就是这一个 record。 */
    public record ModelSettings(class_2960 modelLocation, boolean automaticCulling, boolean shadeQuads,
            boolean flipV, boolean emissiveAmbient, String mtlOverride) {
    }
}
