package dev.unimute.preflight.host;

import java.util.Objects;

/**
 * 继承链上一个节点对我们意味着什么：<b>三档，不是两档</b>。
 *
 * <h2>为什么必须有这一格</h2>
 *
 * <p>链遍历的每一处「查不到」都被写成了同一句话——「这些类的字节码不在本次输入里」。于是
 * {@code java/lang/Object} 这种<b>JDK 平台类</b>也被算成断点，凡是只继承到 {@code Object} 的成员搜索就产出一条
 * `TARGET_MEMBER_UNRESOLVED`。那条缺口指向的方向最不可操作：用户会以为模组缺东西，实际上是我们的链在
 * 一个本来就不可能出现在宿主 jar 里的类型上断了。
 *
 * <p>平台类不属于宿主清单（索引的 {@code classCount} 也不该包含它们），但它<b>是运行期事实</b>：
 * 可以从跑我们自己的这个 JVM 里读出来。所以「查不到」要分三档：
 *
 * <ul>
 *   <li>{@link Kind#RESOLVED}：索引里有它——继续沿链走；</li>
 *   <li>{@link Kind#PLATFORM_BOUNDARY}：不是我们的清单里的东西，但运行期确实存在（JDK）——<b>走到这里就停，不产缺口</b>。
 *       它是一条真实的继承终点，不是「我们没读到」；</li>
 *   <li>{@link Kind#UNRESOLVED}：该读到却没读到——<b>这才是缺口</b>。</li>
 * </ul>
 *
 * <p><b>平台前缀不等于边界。</b>只有当那个类型在当前 JVM 里真的读得出来才算边界；一个 {@code java.} 开头的
 * 名字读不到，说明我们连平台类都没取到，那仍然是我们的盲区，记成边界就等于把它藏起来。
 */
public final class HostClassBoundary {

    /** 一个链节点相对我们的三档状态。 */
    public enum Kind {
        /** 宿主索引里有这个类型。 */
        RESOLVED,
        /** 平台类型（JDK）：运行期存在，但不是宿主清单的一部分，链在此正常结束。 */
        PLATFORM_BOUNDARY,
        /** 该读到却没读到：链在这里断掉是真实缺口。 */
        UNRESOLVED
    }

    private HostClassBoundary() {}

    /**
     * 判一个类型属于哪一档。
     *
     * @param index    宿主索引
     * @param typeName 内部名（{@code java/lang/Object}）或点分名（{@code java.lang.Object}），两种都收——
     *                 调用方分别来自字节码侧与日志侧，各写一个归一化函数必然有一处忘掉
     */
    public static Kind of(HostClassIndex index, String typeName) {
        Objects.requireNonNull(index, "index");
        Objects.requireNonNull(typeName, "typeName");
        String dotted = typeName.replace('/', '.');
        if (dotted.isBlank()) {
            throw new IllegalArgumentException("类型名为空：空串不是「没有这个类」，是我们算错了归属");
        }
        if (index.facts(dotted).isPresent()) {
            return Kind.RESOLVED;
        }
        if (!PlatformFacts.isPlatformName(dotted)) {
            return Kind.UNRESOLVED;
        }
        return PlatformFacts.type(dotted).isPresent() ? Kind.PLATFORM_BOUNDARY : Kind.UNRESOLVED;
    }
}
