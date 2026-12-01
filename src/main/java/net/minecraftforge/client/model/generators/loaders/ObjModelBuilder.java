package net.minecraftforge.client.model.generators.loaders;

import java.util.Objects;
import com.google.gson.JsonObject;
import net.minecraft.class_2960;
import net.minecraft.class_3264;
import net.minecraftforge.client.model.generators.CustomLoaderBuilder;
import net.minecraftforge.client.model.generators.ModelBuilder;
import net.minecraftforge.common.data.ExistingFileHelper;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.model.generators.loaders.ObjModelBuilder}
 * （上游原文：{@code public class ObjModelBuilder<T extends ModelBuilder<T>> extends CustomLoaderBuilder<T>}，
 * loader id 是 {@code forge:obj}）。
 *
 * <p>模组用它给一个模型声明「这份几何体来自 OBJ 文件」：数据生成期只写
 * {@code "loader": "forge:obj", "model": "<loc>"} 及其余开关，OBJ 本身由运行期加载器读。
 *
 * <p>真实引用点：Steam Rails {@code BoilerGeneratorImpl} 调
 * {@code ObjModelBuilder.begin(...)}、{@code modelLocation(ResourceLocation)}、{@code flipV(boolean)}、
 * {@code end()}（javap 出来的描述符与下面逐条一致，{@code begin} 走
 * {@code BlockModelBuilder.customLoader(BiFunction)}）。
 *
 * <p><b>已实现</b>：{@code begin}、{@code modelLocation}、{@code automaticCulling}、{@code shadeQuads}、
 * {@code flipV}、{@code emissiveAmbient}、{@code overrideMaterialLibrary}、{@code toJson(JsonObject)}
 * ——全是纯数据面（记录参数 + 序列化成 json），不读文件、不建模型，因此可以逐行照上游实现，
 * 包括「{@code modelLocation}/{@code mtlOverride} 必须已存在」这两条校验（走我们自己的
 * {@link ExistingFileHelper#exists(class_2960, class_3264)}）。
 *
 * <p><b>未实现</b>：无。
 */
public class ObjModelBuilder<T extends ModelBuilder<T>> extends CustomLoaderBuilder<T> {

    /** 上游 {@code begin(T, ExistingFileHelper)}：链的起点。 */
    public static <T extends ModelBuilder<T>> ObjModelBuilder<T> begin(T parent, ExistingFileHelper existingFileHelper) {
        return new ObjModelBuilder<>(parent, existingFileHelper);
    }

    private class_2960 modelLocation;
    private Boolean automaticCulling;
    private Boolean shadeQuads;
    private Boolean flipV;
    private Boolean emissiveAmbient;
    private class_2960 mtlOverride;

    protected ObjModelBuilder(T parent, ExistingFileHelper existingFileHelper) {
        super(new class_2960("forge:obj"), parent, existingFileHelper);
    }

    /** OBJ 文件位置；必须已经在某个已知资源包里存在，否则上游就直接拒绝。 */
    public ObjModelBuilder<T> modelLocation(class_2960 modelLocation) {
        class_2960 location = Objects.requireNonNull(modelLocation, "modelLocation must not be null");
        if (!existingFileHelper.exists(location, class_3264.field_14190)) {
            throw new IllegalArgumentException(
                    "OBJ Model " + location + " does not exist in any known resource pack");
        }
        this.modelLocation = location;
        return this;
    }

    public ObjModelBuilder<T> automaticCulling(boolean automaticCulling) {
        this.automaticCulling = automaticCulling;
        return this;
    }

    public ObjModelBuilder<T> shadeQuads(boolean shadeQuads) {
        this.shadeQuads = shadeQuads;
        return this;
    }

    public ObjModelBuilder<T> flipV(boolean flipV) {
        this.flipV = flipV;
        return this;
    }

    public ObjModelBuilder<T> emissiveAmbient(boolean ambientEmissive) {
        this.emissiveAmbient = ambientEmissive;
        return this;
    }

    /** 覆盖 OBJ 里 {@code mtllib} 指向的材质库；同样要求该位置已存在。 */
    public ObjModelBuilder<T> overrideMaterialLibrary(class_2960 mtlOverride) {
        class_2960 location = Objects.requireNonNull(mtlOverride, "mtlOverride must not be null");
        if (!existingFileHelper.exists(location, class_3264.field_14190)) {
            throw new IllegalArgumentException(
                    "OBJ Model " + location + " does not exist in any known resource pack");
        }
        this.mtlOverride = location;
        return this;
    }

    /** 上游先 {@code super.toJson(json)}（写 loader 与 visibility），再写自己的键；{@code model} 必填。 */
    @Override
    public JsonObject toJson(JsonObject json) {
        JsonObject out = super.toJson(json);

        if (modelLocation == null) {
            throw new IllegalStateException(
                    "ObjModelBuilder 没有 modelLocation 就 toJson()：上游在这一步 Preconditions 必填，"
                            + "写出一份没有 \"model\" 的 forge:obj 模型会让运行期解析器拿到空几何体");
        }
        out.addProperty("model", modelLocation.toString());

        if (automaticCulling != null) {
            out.addProperty("automatic_culling", automaticCulling);
        }

        if (shadeQuads != null) {
            out.addProperty("shade_quads", shadeQuads);
        }

        if (flipV != null) {
            out.addProperty("flip_v", flipV);
        }

        if (emissiveAmbient != null) {
            out.addProperty("emissive_ambient", emissiveAmbient);
        }

        if (mtlOverride != null) {
            out.addProperty("mtl_override", mtlOverride.toString());
        }

        return out;
    }
}
