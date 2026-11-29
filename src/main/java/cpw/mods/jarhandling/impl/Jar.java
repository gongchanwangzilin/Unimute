package cpw.mods.jarhandling.impl;

import java.security.CodeSigner;
import java.util.jar.Manifest;

/**
 * 上游 {@code securejarhandler} 的 {@code Jar}，按语料引用面声明两个只读成员。
 *
 * <h2>对齐情况</h2>
 *
 * <p>语料里 `modernfix-5.28.9` 引用 {@code getManifest()} 与 {@code getManifestSigners()}。这两个成员
 * <b>没有实现</b>：本宿主不会把 {@code Jar} 实例交给任何模组（模组从 Forge 的 mod 文件信息里取它，
 * 而那条链路不存在），所以也没有可回答的清单或签名者可给。
 *
 * <p>按定好的口径：**答不了的成员抛 {@link UnsupportedOperationException}，不返回假值。**
 * 返回 {@code null} 会让调用方以为「这个 jar 没有清单」，而事实是「我们没这个对象」——两种结论完全不同。
 */
public class Jar {

    /** @throws UnsupportedOperationException 恒抛：本宿主不提供 {@code Jar} 实例 */
    public Manifest getManifest() {
        throw new UnsupportedOperationException(
                "本宿主不提供 securejarhandler 的 Jar 实例：模组的 getManifest() 无处可答，"
                        + "返回 null 会被读成「这个 jar 没有清单」");
    }

    /** @throws UnsupportedOperationException 恒抛：本宿主不提供 {@code Jar} 实例 */
    public CodeSigner[] getManifestSigners() {
        throw new UnsupportedOperationException(
                "本宿主不提供 securejarhandler 的 Jar 实例：签名者无从回答，"
                        + "返回空数组会被读成「这个 jar 未经签名」");
    }
}
