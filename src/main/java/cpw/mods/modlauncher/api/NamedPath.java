package cpw.mods.modlauncher.api;

import java.nio.file.Path;

/**
 * 上游 {@code modlauncher} 的 {@code NamedPath}：一条「名字 + 路径」。
 *
 * <h2>对齐情况</h2>
 *
 * <p>语料里它作为 {@code ILaunchPluginService#initializeLaunch} 的第二个形参类型出现
 * （{@code modernfix} 两件制品），没有制品直接构造或调用它的成员。因此这里只保留类型与两个访问器：
 * 声明库里没有的成员会让「接口面」看起来完整、实际不可用。
 *
 * <h2>我们不会把实例交出去</h2>
 *
 * <p>本宿主没有 launch plugin 生命周期，{@code initializeLaunch} 从不被调用，也就没有 {@code NamedPath[]}
 * 被交到模组手上。类型必须存在是因为模组字节码的描述符里带着它。
 *
 * @param name 名字（上游语义：路径的标签，通常是 {@code "mods"} / {@code "libraries"} 这类）
 * @param path 对应的路径
 */
public record NamedPath(String name, Path path) {
}
