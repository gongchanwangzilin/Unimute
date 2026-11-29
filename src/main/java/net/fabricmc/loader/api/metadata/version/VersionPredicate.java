package net.fabricmc.loader.api.metadata.version;

import java.util.Collection;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code VersionPredicate}：一条版本约束（{@code >=1.20 " <1.21"} 这类）。
 *
 * <p>只提供形状：宿主的依赖求值走 {@code dev.unimute.depend} 那条自己实现的区间求值器，
 * 没有把它投影成上游形状的谓词对象。因此 {@link #parse(String)} 抛
 * {@link UnsupportedOperationException}——**不做半吊子解析**：解析出半个区间会让模组的版本判断
 * 按错数据分支，比直接抛更难查。
 */
public interface VersionPredicate {

    Collection<PredicateTerm> getTerms();

    VersionInterval getInterval();

    static VersionPredicate parse(String predicate) throws VersionParsingException {
        throw new UnsupportedOperationException(
                "版本谓词还没有投影成上游形状（契约: " + predicate + "），宿主用自己的区间求值器");
    }

    static Collection<VersionPredicate> parse(Collection<String> predicates) throws VersionParsingException {
        throw new UnsupportedOperationException(
                "版本谓词还没有投影成上游形状（" + predicates.size() + " 条），宿主用自己的区间求值器");
    }

    /** 谓词里的一项（{@code >}、{@code <=}、{@code ~} 之类）与它的操作数。 */
    interface PredicateTerm {

        String getOperator();

        Version getVersion();
    }
}
