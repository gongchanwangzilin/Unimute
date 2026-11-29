package net.fabricmc.loader.api;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.fabricmc.loader.api.metadata.ModOrigin;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code ModContainer} 面（类型由我们提供）。
 *
 * <p>默认实现按上游：{@link #findPath(String)} 在根路径下找文件，{@link #getRoot()} 取第一个根路径。
 * 两者都用 {@link #getRootPaths()} 得到的那一份，不另立数据源。
 */
public interface ModContainer {

    ModMetadata getMetadata();

    List<Path> getRootPaths();

    default Optional<Path> findPath(String file) {
        // 上游是「在制品的根里找这个条目」。这里只看得到根路径本身，所以只在根就是文件时答得出来；
        // 做不到的情况明确抛，不返回空 Optional——空表示「制品里没有这个文件」，那是另一件事。
        for (Path root : getRootPaths()) {
            if (root != null && root.getFileName() != null && root.getFileName().toString().equals(file)) {
                return Optional.of(root);
            }
        }
        throw new UnsupportedOperationException(
                "制品内部条目查找还没有承载（模组 " + getMetadata().getId() + " 请求了 " + file + "）："
                        + "空 Optional 会被读成「制品里没有这个文件」");
    }

    ModOrigin getOrigin();

    Optional<ModContainer> getContainingMod();

    Collection<ModContainer> getContainedMods();

    default Path getRoot() {
        List<Path> roots = new ArrayList<>(getRootPaths());
        if (roots.isEmpty()) {
            throw new IllegalStateException("模组没有根路径: " + getMetadata().getId());
        }
        return roots.get(0);
    }

    Path getRootPath();

    Path getPath(String file);
}
