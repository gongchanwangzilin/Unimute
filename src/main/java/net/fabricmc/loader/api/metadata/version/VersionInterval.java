package net.fabricmc.loader.api.metadata.version;

import java.util.Collection;
import java.util.List;
import net.fabricmc.loader.api.Version;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code VersionInterval}：一段版本区间（端点 + 开闭）。
 *
 * <p>只提供形状与 {@link #INFINITE} 常量：区间运算（{@code and}/{@code or}/{@code not}）抛
 * {@link UnsupportedOperationException}——宿主的区间求值器在 {@code dev.unimute.depend}，
 * 这里再写一份就等于两套判据。
 */
public interface VersionInterval {

    VersionInterval INFINITE = new VersionInterval() {
        @Override
        public boolean isSemantic() {
            return false;
        }

        @Override
        public Version getMin() {
            return null;
        }

        @Override
        public boolean isMinInclusive() {
            return true;
        }

        @Override
        public Version getMax() {
            return null;
        }

        @Override
        public boolean isMaxInclusive() {
            return true;
        }
    };

    boolean isSemantic();

    Version getMin();

    boolean isMinInclusive();

    Version getMax();

    boolean isMaxInclusive();

    default VersionInterval and(VersionInterval other) {
        throw new UnsupportedOperationException("区间运算还没有投影成上游形状，宿主用自己的求值器");
    }

    default List<VersionInterval> or(Collection<VersionInterval> others) {
        throw new UnsupportedOperationException("区间运算还没有投影成上游形状，宿主用自己的求值器");
    }

    default List<VersionInterval> not() {
        throw new UnsupportedOperationException("区间运算还没有投影成上游形状，宿主用自己的求值器");
    }

    static VersionInterval and(VersionInterval a, VersionInterval b) {
        throw new UnsupportedOperationException("区间运算还没有投影成上游形状，宿主用自己的求值器");
    }

    static List<VersionInterval> and(Collection<VersionInterval> a, Collection<VersionInterval> b) {
        throw new UnsupportedOperationException("区间运算还没有投影成上游形状，宿主用自己的求值器");
    }

    static List<VersionInterval> or(Collection<VersionInterval> a, VersionInterval b) {
        throw new UnsupportedOperationException("区间运算还没有投影成上游形状，宿主用自己的求值器");
    }

    static List<VersionInterval> not(VersionInterval interval) {
        throw new UnsupportedOperationException("区间运算还没有投影成上游形状，宿主用自己的求值器");
    }

    static List<VersionInterval> not(Collection<VersionInterval> intervals) {
        throw new UnsupportedOperationException("区间运算还没有投影成上游形状，宿主用自己的求值器");
    }
}
