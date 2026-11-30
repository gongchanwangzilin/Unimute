package net.minecraftforge.client.model.generators;

import com.google.common.base.Preconditions;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraftforge.common.data.ExistingFileHelper;
import net.minecraft.class_2960;

/**
 * 自定义模型加载器的 JSON 构造器基类（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.model.generators.CustomLoaderBuilder}）。
 *
 * <p>模组 datagen 里写 {@code ModelBuilder#customLoader((parent, efh) -> new MyLoader(...))}，落地产出的是
 * {@code "loader": "<id>"} 加上可选的 {@code "visibility"} 段。这两个行为与上游逐字一致。
 *
 * <p>实现状态：<b>全部成员按上游实现</b>（四个字段、构造器、{@code visibility}、{@code end}、{@code toJson}）。
 *
 * <p>依赖说明：{@code existingFileHelper} 只作为上游签名里的形参存在，本类不调用它；因此
 * {@code ExistingFileHelper} 目前是垫片而不影响本类的行为。
 */
public abstract class CustomLoaderBuilder<T extends ModelBuilder<T>>
{
    protected final class_2960 loaderId;
    protected final T parent;
    protected final ExistingFileHelper existingFileHelper;
    protected final Map<String, Boolean> visibility = new LinkedHashMap<>();

    protected CustomLoaderBuilder(class_2960 loaderId, T parent, ExistingFileHelper existingFileHelper)
    {
        this.loaderId = loaderId;
        this.parent = parent;
        this.existingFileHelper = existingFileHelper;
    }

    public CustomLoaderBuilder<T> visibility(String partName, boolean show)
    {
        Preconditions.checkNotNull(partName, "partName must not be null");
        this.visibility.put(partName, show);
        return this;
    }

    public T end()
    {
        return parent;
    }

    public JsonObject toJson(JsonObject json)
    {
        json.addProperty("loader", loaderId.toString());

        if (visibility.size() > 0)
        {
            JsonObject visibilityObj = new JsonObject();

            for(Map.Entry<String, Boolean> entry : visibility.entrySet())
            {
                visibilityObj.addProperty(entry.getKey(), entry.getValue());
            }

            json.add("visibility", visibilityObj);
        }

        return json;
    }
}
