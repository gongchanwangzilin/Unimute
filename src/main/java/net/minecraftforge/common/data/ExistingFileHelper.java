package net.minecraftforge.common.data;

import java.nio.file.Path;
import java.util.Objects;

/**
 * 数据生成期「这个资源存在吗」的查询器（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.common.data.ExistingFileHelper}）。
 *
 * <p>模组在 {@code GatherDataEvent} 里拿到它、传给 provider，供 provider 在引用别的模组资源时做一致性检查。
 *
 * <p><b>实现范围</b>：只声明类型身份与「没有资源根」的构造器。上游的 {@code exists(...)}、
 * {@code trackingRoot(...)} 等成员需要一套资源包枚举，我们没有那条链；不声明它们，调用得到
 * {@code NoSuchMethodError}，而不是一个恒假的 {@code exists}——恒假会让模组把自己写对的数据判成缺资源。
 */
public final class ExistingFileHelper {

    /** 数据生成器的输出根（可为空：没有输出端时上游也用空）。 */
    private final Path output;

    public ExistingFileHelper(Path output) {
        this.output = Objects.requireNonNull(output, "output");
    }

    /** 输出根：宿主/工具读这一份，不另存一处。 */
    public Path output() {
        return output;
    }
}
