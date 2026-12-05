package net.minecraft;

/**
 * <b>测试专用最小实现，不是产品垫片</b>：只保存 id 文本并原样打印，运行期由客户端 jar 提供真类。
 *
 * <p>对应上游：{@code net.minecraft.resources.ResourceLocation}（intermediary {@code class_2960}）。
 * 模型的 {@code "model"} 值就是从它来的（{@code ModelFile#getLocation()}），所以这里必须有
 * {@code toString()} 的真行为：空占位会让每一条模型名断言都变成「断言了一个空串」。
 */
public final class class_2960 {

    private final String id;

    public class_2960(String id) {
        this.id = id;
    }

    @Override
    public String toString() {
        return id;
    }
}
