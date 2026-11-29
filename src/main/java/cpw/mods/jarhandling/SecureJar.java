package cpw.mods.jarhandling;

import java.net.URI;
import java.nio.file.Path;

/**
 * 上游 {@code securejarhandler}（Forge 1.20.1 附带的那一版）的 {@code SecureJar} 的只读查询面。
 *
 * <h2>为什么由我们自己实现</h2>
 *
 * <p>唯一主导原则：Forge 的 {@code securejarhandler} / {@code bootstraplauncher} jar <b>不进运行期
 * classpath</b>，但它们定义的类型必须存在，因为模组字节码的描述符里带着它们。语料里有 3 件制品引用本类
 * （{@code Patchouli-1.20.1-85-FORGE}、{@code architectury-9.2.14-forge} 调 {@code getRootPath()}，
 * {@code PuzzlesLib-v8.1.36-1.20.1-Forge} 调 {@code moduleDataProvider().uri()}）。
 *
 * <h2>对齐情况</h2>
 *
 * <p>上游 {@code SecureJar} 是接口。这里只实现语料真正引用的两项：{@link #getRootPath()} 与
 * {@link #moduleDataProvider()}，以及嵌套的 {@link ModuleDataProvider#uri()}。上游接口还有的成员
 * （模块描述符、包查找、签名者等）<b>没有</b>在本类型里声明——模组类若实现本接口，少声明的方法只意味着
 * 我们不会调到它；多声明一个我们答不了的成员则会变成运行期 {@code AbstractMethodError}。
 *
 * <h2>我们答不了什么</h2>
 *
 * <p>宿主目前<b>不会</b>把本接口的实例交给任何模组：模组通常从 Forge 的 mod 文件信息里取得 {@code SecureJar}，
 * 而我们没有那条链路。也就是说 3 件制品的这两处调用在本宿主上拿不到实例，这是**我方债**，在启动摘要里以
 * {@code DEBT … LAUNCH_PLUGIN_UNSUPPORTED} 一族如实记账，不返回假值去糊弄。
 */
public interface SecureJar {

    /** 该 jar 在磁盘上的根路径（上游语义：jar 的 {@code Path} 本身，不是解压目录）。 */
    Path getRootPath();

    /** 该 jar 的模块数据提供者。 */
    ModuleDataProvider moduleDataProvider();

    /** 上游 {@code SecureJar.ModuleDataProvider}：这里只实现语料引用的 {@link #uri()}。 */
    interface ModuleDataProvider {

        /** 模块内容的定位 URI（上游对未命名模块返回 jar 的 {@code jar:file:…} URI）。 */
        URI uri();
    }
}
