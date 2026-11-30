package net.minecraftforge.client.model.data;

import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.class_1087;

/**
 * 把 {@code BakedModel} 的分部件数据挂在 {@link ModelData} 上（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.model.data.MultipartModelData}）。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）：
 * <pre>
 * public static final ModelProperty&lt;MultipartModelData&gt; PROPERTY = new ModelProperty&lt;&gt;();
 * private final Map&lt;BakedModel, ModelData&gt; partData;
 * public ModelData get(BakedModel model) { return partData.get(model); }
 * public static ModelData resolve(ModelData modelData, BakedModel model) {
 *     var multipartData = modelData.get(PROPERTY);
 *     if (multipartData == null) return modelData;
 *     var partData = multipartData.get(model);
 *     return partData != null ? partData : modelData;
 * }
 * </pre>
 *
 * <p><b>全部成员按上游实现</b>：分部件表是 {@code IdentityHashMap}（模型是按实例认的，{@code BakedModel}
 * 不重写 {@code equals}），{@code resolve} 的两级回退都照上游——先「没有分部件数据」回整份，
 * 再「这个部件没有自己的数据」回整份。{@code PROPERTY} 是 {@code ModelProperty} 的实例，语料没直接摸它，
 * 但它是这个类能用的前提（模组要把分部件数据塞进 {@code ModelData} 就得用它当键），所以和其余成员一样是真值。
 *
 * <p>类型用 intermediary 名（{@code class_1087} = {@code BakedModel}）：模组字节码描述符里就是它。
 */
public class MultipartModelData {

    /** 存分部件数据的键。上游就是无参 {@code new ModelProperty<>()}（任何值都接受）。 */
    public static final ModelProperty<MultipartModelData> PROPERTY = new ModelProperty<>();

    private final Map<class_1087, ModelData> partData;

    private MultipartModelData(Map<class_1087, ModelData> partData) {
        this.partData = partData;
    }

    /** 该部件的自有数据；没有返回 {@code null}（上游 {@code @Nullable}）。 */
    public ModelData get(class_1087 model) {
        return partData.get(model);
    }

    /**
     * 从 {@code ModelData} 里取该部件的数据；取不到就原样返回传入的那份。
     *
     * <p>语料在方法体里调用它（{@code body}），所以这里必须是真行为：两级回退少一级，
     * 用到分部件数据的模型会拿到 {@code null} 而不是「整份数据」。
     */
    public static ModelData resolve(ModelData modelData, class_1087 model) {
        MultipartModelData multipartData = modelData.get(PROPERTY);
        if (multipartData == null) {
            return modelData;
        }
        ModelData part = multipartData.get(model);
        return part != null ? part : modelData;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private final Map<class_1087, ModelData> partData = new IdentityHashMap<>();

        public Builder with(class_1087 model, ModelData data) {
            partData.put(model, data);
            return this;
        }

        public MultipartModelData build() {
            return new MultipartModelData(partData);
        }
    }
}
