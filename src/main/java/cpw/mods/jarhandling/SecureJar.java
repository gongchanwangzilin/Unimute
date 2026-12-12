package cpw.mods.jarhandling;

import java.io.InputStream;
import java.lang.module.ModuleDescriptor;
import java.net.URI;
import java.nio.file.Path;
import java.security.CodeSigner;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.Manifest;

/**
 * 上游 {@code securejarhandler}（Forge 1.20.1 附带的那一版）的 {@code SecureJar}。
 *
 * <h2>为什么由我们自己实现</h2>
 *
 * <p>唯一主导原则：Forge 的 {@code securejarhandler} / {@code bootstraplauncher} jar <b>不进运行期
 * classpath</b>，但它们定义的类型必须存在，因为模组字节码的描述符里带着它们。语料里有 3 件制品引用本类
 * （{@code Patchouli-1.20.1-85-FORGE}、{@code architectury-9.2.14-forge} 调 {@code getRootPath()}，
 * {@code PuzzlesLib-v8.1.36-1.20.1-Forge} 调 {@code moduleDataProvider().uri()}）。
 *
 * <h2>公开面（上游 {@code javap -p -s} 原文，18 个成员）</h2>
 *
 * <p>本接口按上游顺序声明：{@code moduleDataProvider}、{@code getPrimaryPath}、{@code getManifestSigners}、
 * {@code verifyPath}、{@code getFileStatus}、{@code getTrustedManifestEntries}、{@code hasSecurityData}、
 * 六个静态 {@code from(...)}、{@code getPackages}、{@code getProviders}、{@code name}、{@code getPath}、
 * {@code getRootPath}。嵌套 {@link Status}、{@link Provider}、{@link ModuleDataProvider} 同形。
 *
 * <p><b>静态 {@code from(...)} 六个重载不在这里声明</b>：它们要 {@code cpw.mods.jarhandling.JarMetadata}
 * 与「从一个路径集装配一个 jar」的实现，而本宿主不装配 jar（制品是宿主按台账直接打开的）。
 * 少声明的后果是调用方得到 {@code NoSuchMethodError}（明确），多声明一个只能抛的实现没有收益。
 *
 * <h2>实例由 {@code net.minecraftforge.fml.loading.moddiscovery.ModFile#getSecureJar()} 交出</h2>
 *
 * <p>它给的是那个真实 jar 的视图：根路径就是 jar、模块 URI 是 jar 文件系统的根目录 URI、
 * 包集合与 provider 列表都从真实条目读。签名类成员（{@link #getManifestSigners()}、
 * {@link #verifyPath(Path)}、{@link #getFileStatus(String)}、{@link #getTrustedManifestEntries(String)}、
 * {@link #hasSecurityData()}）在我们这里一律抛：本宿主不做签名校验，答 {@code null}/{@code false}
 * 会被读成「验证过、没有签名问题」。
 */
public interface SecureJar {

    /** 该 jar 的模块数据提供者。 */
    ModuleDataProvider moduleDataProvider();

    /** 主路径（上游语义：这个 jar 在磁盘上的那一份）。 */
    Path getPrimaryPath();

    /**
     * 清单签名者。
     *
     * @throws UnsupportedOperationException 实现方恒抛：本宿主不校验签名
     */
    CodeSigner[] getManifestSigners();

    /**
     * 校验一个路径的签名状态。
     *
     * @throws UnsupportedOperationException 实现方恒抛：本宿主不校验签名
     */
    Status verifyPath(Path path);

    /**
     * 某个条目的签名状态。
     *
     * @throws UnsupportedOperationException 实现方恒抛：本宿主不校验签名
     */
    Status getFileStatus(String path);

    /**
     * 清单里被信任的条目。
     *
     * @throws UnsupportedOperationException 实现方恒抛：本宿主不校验签名
     */
    Attributes getTrustedManifestEntries(String path);

    /**
     * 该 jar 是否带签名数据。
     *
     * @throws UnsupportedOperationException 实现方恒抛：本宿主不校验签名，没看过就没有答案
     */
    boolean hasSecurityData();

    /** 包名集合（上游 {@code javap -p -s}: {@code ()Ljava/util/Set;}）。 */
    Set<String> getPackages();

    /** 该 jar 提供的服务实现（{@code META-INF/services} 那一层）。 */
    List<Provider> getProviders();

    /** 模块名（上游：自动模块名或 {@code module-info} 里的名字）。 */
    String name();

    /** jar 内部路径；第一段 + 若干后续段。 */
    Path getPath(String first, String... more);

    /** 该 jar 在磁盘上的根路径（上游语义：jar 的 {@code Path} 本身，不是解压目录）。 */
    Path getRootPath();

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

    /** 上游的服务提供者记录（{@code javap -p}: {@code record Provider(String serviceName, List<String> providers)}）。 */
    record Provider(String serviceName, List<String> providers) {
        public Provider {
            providers = List.copyOf(providers);
        }
    }

    /** 上游 {@code SecureJar.ModuleDataProvider}（7 个成员，顺序照抄）。 */
    interface ModuleDataProvider {

        /** 模块名。 */
        String name();

        /** 模块描述符（自动模块也会有：名字与包列表由 jar 内容推出）。 */
        ModuleDescriptor descriptor();

        /** 模块内容的定位 URI（上游对未命名模块返回 jar 的 {@code jar:file:…} URI）。 */
        URI uri();

        /** 在模块里找一个文件。 */
        Optional<URI> findFile(String path);

        /** 打开模块里的一个条目。 */
        Optional<InputStream> open(String path);

        /** 模块的清单；上游在没有清单时返回 {@code null}。 */
        Manifest getManifest();

        /**
         * 校验条目并返回签名者。
         *
         * @throws UnsupportedOperationException 实现方恒抛：本宿主不校验签名
         */
        CodeSigner[] verifyAndGetSigners(String name, byte[] bytes);
    }
}
