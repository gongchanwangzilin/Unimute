package org.apache.logging.log4j;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Marker 管理器（对标 log4j 1.20.1 制品里被引用的那一条 {@code MarkerManager#getMarker(String)}）。
 *
 * <p><b>是谁被引用</b>：语料普查（{@code handoffs/shim-member-demand.tsv}）里带 Marker 的那一行原样是
 * {@code org/apache/logging/log4j/MarkerManager  getMarker  (Ljava/lang/String;)Lorg/apache/logging/log4j/Marker;}
 * ，两件制品引用（journeymap、touhoulittlemaid）。此前我把这条记成了 {@code Logger#getMarker}——
 * 那是个凭空造的成员（上游 {@code Logger} 根本没有它），已删。
 *
 * <p><b>实现的语义是简化过的，写在这里而不是藏着</b>：同一个名字总是同一个实例（因此模组之间
 * {@code ==} 比较成立），{@link Marker#getName()} 原样回名字。上游的 Marker 还有 parent 层次与
 * {@code isInstance} 族，我们没有那套结构——所以按名字相等判定，而不是按层次包含。
 * 不是同一件事的地方：上游「子 marker 也是父 marker 的实例」，我们这里两个不同名字互不为实例。
 *
 * <p>只声明被真实制品引用的这一条；{@code MarkerManager} 上游其余成员（{@code getMarker(Marker, String)}、
 * {@code exists}、{@code addMarker}…）在被引用之前不声明——按引用频次补是本项目既定规矩。
 */
public final class MarkerManager {

    private static final Map<String, Marker> MARKERS = new ConcurrentHashMap<>();

    private MarkerManager() {
    }

    /**
     * 按名字取 marker：同名恒等（模组拿它做 {@code ==} 或 Map 键都成立）。
     *
     * @param name marker 名（上游要求非空）
     */
    public static Marker getMarker(String name) {
        Objects.requireNonNull(name, "name");
        return MARKERS.computeIfAbsent(name, SimpleMarker::new);
    }

    /** 只有一个名字的 marker；层次与过滤器语义未实现（见类 javadoc）。 */
    private static final class SimpleMarker implements Marker {

        private final String name;

        private SimpleMarker(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String toString() {
            return name;
        }
    }
}
