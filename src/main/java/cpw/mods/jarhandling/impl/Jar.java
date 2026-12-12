package cpw.mods.jarhandling.impl;

import cpw.mods.jarhandling.SecureJar;
import java.nio.file.Path;
import java.security.CodeSigner;
import java.util.List;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.Manifest;

/**
 * 上游 {@code securejarhandler} 的 {@code Jar}（{@code javap -p} 原文：
 * {@code public class cpw.mods.jarhandling.impl.Jar implements cpw.mods.jarhandling.SecureJar}）。
 *
 * <h2>对齐情况</h2>
 *
 * <p>语料里 {@code modernfix-5.28.9} 引用 {@code getManifest()} 与 {@code getManifestSigners()}。
 * 本宿主<b>不会把 {@code Jar} 实例交给任何模组</b>：模组通常从 Forge 的 mod 文件信息里取它，
 * 而那条链路是个 {@code SecureJar} 视图（由 {@code ModFile#getSecureJar()} 给），不是这个实现类。
 * 所以本类只提供类型与成员面，每个成员都抛 {@link UnsupportedOperationException}。
 *
 * <p>按定好的口径：**答不了的成员抛，不返回假值。** 返回 {@code null} 会让调用方以为「这个 jar 没有清单」，
 * 返回空数组会让它以为「这个 jar 未经签名」——而事实是「我们没这个对象」，三种结论完全不同。
 *
 * <p>实现 {@link SecureJar} 是上游形状的一部分：模组可能把它当 {@code SecureJar} 用
 * （`(SecureJar) jar`），少这一层 {@code implements} 会让那个转换在运行期 {@code ClassCastException}。
 */
public class Jar implements SecureJar {

    private static UnsupportedOperationException noInstance(String member) {
        return new UnsupportedOperationException(
                "本宿主不提供 securejarhandler 的 Jar 实例：模组的 " + member + " 无处可答；"
                        + "返回 null/空值会被读成「这个 jar 确实如此」");
    }

    /** @throws UnsupportedOperationException 恒抛：本宿主不提供 {@code Jar} 实例 */
    public Manifest getManifest() {
        throw noInstance("getManifest()");
    }

    /** @throws UnsupportedOperationException 恒抛：本宿主不提供 {@code Jar} 实例 */
    public CodeSigner[] getManifestSigners() {
        throw noInstance("getManifestSigners()");
    }

    @Override
    public ModuleDataProvider moduleDataProvider() {
        throw noInstance("moduleDataProvider()");
    }

    @Override
    public Path getPrimaryPath() {
        throw noInstance("getPrimaryPath()");
    }

    @Override
    public Status verifyPath(Path path) {
        throw noInstance("verifyPath(...)");
    }

    @Override
    public Status getFileStatus(String path) {
        throw noInstance("getFileStatus(...)");
    }

    @Override
    public Attributes getTrustedManifestEntries(String path) {
        throw noInstance("getTrustedManifestEntries(...)");
    }

    @Override
    public boolean hasSecurityData() {
        throw noInstance("hasSecurityData()");
    }

    @Override
    public Set<String> getPackages() {
        throw noInstance("getPackages()");
    }

    @Override
    public List<Provider> getProviders() {
        throw noInstance("getProviders()");
    }

    @Override
    public String name() {
        throw noInstance("name()");
    }

    @Override
    public Path getPath(String first, String... more) {
        throw noInstance("getPath(...)");
    }

    @Override
    public Path getRootPath() {
        throw noInstance("getRootPath()");
    }
}
