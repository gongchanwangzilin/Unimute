package net.fabricmc.loader.api.metadata;

import java.nio.file.Path;
import java.util.List;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code ModOrigin}：模组从哪儿来。
 *
 * <p>上游有三种来源：直接路径、嵌套在别的模组里、未知。我们目前只有「直接路径」这一种
 * （嵌套制品还没有承载），所以父模组相关的两个成员在实现里抛，而不是返回空串——
 * 空串会被读成「有父模组但名字为空」。
 */
public interface ModOrigin {

    Kind getKind();

    List<Path> getPaths();

    String getParentModId();

    String getParentSubLocation();

    /** 来源类别，名字与上游一致。 */
    enum Kind {
        PATH,
        NESTED,
        UNKNOWN
    }
}
