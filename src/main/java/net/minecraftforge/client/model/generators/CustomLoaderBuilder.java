package net.minecraftforge.client.model.generators;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import com.google.gson.JsonObject;
import net.minecraft.class_2960;
import net.minecraftforge.common.data.ExistingFileHelper;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.model.generators.CustomLoaderBuilder}（上游原文：
 * {@code public abstract class CustomLoaderBuilder<T extends ModelBuilder<T>>}，四个字段
 * {@code loaderId}/{@code parent}/{@code existingFileHelper}/{@code visibility}，三个方法
 * {@code visibility}/{@code end}/{@code toJson}）。
 *
 * <p><b>为什么它在本次交付里</b>：本条不在派活清单的五个文件里，但
 * {@code loaders/ObjModelBuilder} 与 {@code loaders/SeparateTransformsModelBuilder} 的**父类**就是它
 * （上游两个类都写 {@code extends CustomLoaderBuilder<T>}），而本仓此前没有这个类。缺了它，
 * 两个 builder 只能写成无父类的并列类，模组字节码里
 * {@code BlockModelBuilder.customLoader(BiFunction)} 的 lambda 体返回类型是
 * {@code Lnet/minecraftforge/client/model/generators/CustomLoaderBuilder;}（Steam Rails
 * {@code BoilerGeneratorImpl}、车万女仆 {@code ItemModelGenerator} 的实际调用点），
 * 返回值不是它的子类型 → 校验期 {@code VerifyError}。所以按上游原样补这一个前置类。
 *
 * <p><b>已实现</b>：构造器、{@code visibility(String, boolean)}、{@code end()}、{@code toJson(JsonObject)}
 * ——全部是纯数据累积，不写文件、不碰资源，因此可以逐行照上游实现。
 *
 * <p><b>未实现</b>：无。上游这一类本身就是「收参数 + 序列化」。
 */
public abstract class CustomLoaderBuilder<T extends ModelBuilder<T>> {

    protected final class_2960 loaderId;

    protected final T parent;

    protected final ExistingFileHelper existingFileHelper;

    /** 部件名 → 是否显示。上游 {@code LinkedHashMap}，保持登记顺序。 */
    protected final Map<String, Boolean> visibility = new LinkedHashMap<>();

    protected CustomLoaderBuilder(class_2960 loaderId, T parent, ExistingFileHelper existingFileHelper) {
        this.loaderId = Objects.requireNonNull(loaderId, "loaderId");
        this.parent = Objects.requireNonNull(parent, "parent");
        this.existingFileHelper = Objects.requireNonNull(existingFileHelper, "existingFileHelper");
    }

    /** 声明某个部件在最终模型里是否可见（上游 {@code Preconditions.checkNotNull(partName)}）。 */
    public CustomLoaderBuilder<T> visibility(String partName, boolean show) {
        this.visibility.put(Objects.requireNonNull(partName, "partName"), show);
        return this;
    }

    /** 回到父构建器——这条链的终点。 */
    public T end() {
        return parent;
    }

    /** 写入 {@code "loader": "<id>"} 与（非空时的）{@code "visibility": {...}}；子类先调它再写自己的键。 */
    public JsonObject toJson(JsonObject json) {
        json.addProperty("loader", loaderId.toString());

        if (!visibility.isEmpty()) {
            JsonObject visibilityObj = new JsonObject();
            for (Map.Entry<String, Boolean> entry : visibility.entrySet()) {
                visibilityObj.addProperty(entry.getKey(), entry.getValue());
            }
            json.add("visibility", visibilityObj);
        }

        return json;
    }
}
