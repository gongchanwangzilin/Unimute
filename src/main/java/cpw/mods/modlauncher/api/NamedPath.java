package cpw.mods.modlauncher.api;

import java.nio.file.Path;

/**
 * 上游 {@code modlauncher} 的 {@code NamedPath}：一条「名字 + 路径集」。
 *
 * <h2>对齐情况（{@code javap -p} 原文）</h2>
 *
 * <pre>
 * public final class cpw.mods.modlauncher.api.NamedPath extends java.lang.Record {
 *   public cpw.mods.modlauncher.api.NamedPath(java.lang.String, java.nio.file.Path...);
 *   public java.lang.String name();
 *   public java.nio.file.Path[] paths();
 * }
 * </pre>
 *
 * <p><b>之前这里是 {@code record NamedPath(String name, Path path)}——形态不对</b>：上游第二个分量是
 * {@code Path...}（访问器 {@code paths()}，返回 {@code Path[]}）。模组写的是
 * {@code specialPaths[0].paths()}，在我们这份声明上会 {@code NoSuchMethodError}，
 * 而错误文本指向模组。已按上游改成数组分量。
 *
 * <p>我们不会把实例交出去：本宿主没有 launch plugin 生命周期，{@code initializeLaunch} 从不被调用，
 * 也就没有 {@code NamedPath[]} 交到模组手上。类型必须存在是因为模组字节码的描述符里带着它。
 *
 * @param name  名字（上游语义：路径集的标签，通常是 {@code "mods"} / {@code "libraries"} 这类）
 * @param paths 对应的路径集
 */
public record NamedPath(String name, Path[] paths) {

    public NamedPath {
        paths = paths.clone();
    }

    @Override
    public Path[] paths() {
        return paths.clone();
    }
}
