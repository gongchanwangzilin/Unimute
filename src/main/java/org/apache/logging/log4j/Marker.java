package org.apache.logging.log4j;

import java.io.Serializable;

/**
 * 上游 log4j2 2.19.0 的 {@code org.apache.logging.log4j.Marker}（interface，{@code extends Serializable}）。
 *
 * <p>存在的理由只有一个：{@code LogBuilder#withMarker(Marker)} 的签名要声明得出来。上游这个接口成员很多
 * （{@code addParents}/{@code getParents}/{@code hasParents}/{@code isInstanceOf}…），
 * 这里只声明**上游同样有、且语义不需要我们解释**的最小子集；少声明的成员在模组侧是
 * {@code NoSuchMethodError}（响亮），多声明一个我们答不了的成员才是假值。
 *
 * <p>本宿主不产出本接口的实例：我们没有 marker 体系（模组从 log4j 拿 marker），所以谁要 marker
 * 只能从真 log4j 拿——真库在场时那才是同一份类型。
 */
public interface Marker extends Serializable {

    /** marker 名（上游语义：非空、小写优先）。 */
    String getName();
}
