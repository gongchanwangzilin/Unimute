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
 * 而我们没有那条链路。也就是说 3 件制品的这两处调用在本宿主上拿不到实例，这是**我方债**。
 *
 * <p>记账落在「启动入口」那一条上，<b>不另立本类型自己的码</b>：这些制品是按 Forge 的 bootstrap 形态交过来的，
 * 而启动入口必须是我们的——选中 Forge {@code BootstrapLauncher} / Fabric {@code KnotClient} 一律按
 * {@code BOOT_LOADER_PROFILE_REFUSED}（{@code dev.unimute.boot.BootCode}）拒绝并停止，那时本接口的调用点
 * 根本不会被走到。所以这里只提供类型、不返回假实例：给一个「能跑但没有行为」的 {@code SecureJar}
 * 会让模组按假前提去读根路径，炸点离根因十万八千里。
 */
public interface SecureJar {

    /** 该 jar 在磁盘上的根路径（上游语义：jar 的 {@code Path} 本身，不是解压目录）。 */
    Path getRootPath();

    /** 该 jar 的模块数据提供者。 */
    ModuleDataProvider moduleDataProvider();

    /**
     * 上游 {@code SecureJar.Status}：签名校验状态，四个取值按上游顺序抄
     * （{@code forgespi} 的 {@code IModFile#setSecurityStatus} 用这个类型，缺了它那个签名就声明不出来）。
     *
     * <p>本宿主不做签名校验，所以这个枚举只有取值、没有「谁在什么时候给文件定级」的语义；
     * 任何实现方要调用它，必须能说清依据，不许随手填 {@link #VERIFIED}。
     */
    enum Status {
        NONE,
        INVALID,
        UNVERIFIED,
        VERIFIED
    }

    /** 上游 {@code SecureJar.ModuleDataProvider}：这里只实现语料引用的 {@link #uri()}。 */
    interface ModuleDataProvider {

        /** 模块内容的定位 URI（上游对未命名模块返回 jar 的 {@code jar:file:…} URI）。 */
        URI uri();
    }
}
