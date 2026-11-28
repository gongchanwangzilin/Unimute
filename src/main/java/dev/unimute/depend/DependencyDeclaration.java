package dev.unimute.depend;

import dev.unimute.ir.UmIr;
import java.util.Comparator;
import java.util.Objects;

/**
 * 与来源加载器无关的依赖声明：被依赖方标识 + 依赖性质 + 版本范围原串 + 溯源。
 *
 * <p>v1 只做无损搬运：{@code versionRange} 逐字符保留来源字符串，不做区间求解、合并或替代；
 * 来源未给出版本范围时为 {@code null}（UMIR schema 允许可空，且“没给”本身就是可审计的事实）。
 *
 * <p>排序键固定为 {@code modId → kind}，与遍历顺序无关（CLS-008）。
 */
public record DependencyDeclaration(
        String modId, UmIr.DependencyKind kind, String versionRange, UmIr.Origin origin) {

    /** UMIR 规定的依赖排序键：先 modId，再 kind。 */
    public static final Comparator<DependencyDeclaration> ORDER =
            Comparator.comparing(DependencyDeclaration::modId).thenComparing(declaration -> declaration.kind().name());

    public DependencyDeclaration {
        if (modId == null || modId.isBlank()) {
            throw new IllegalArgumentException("dependency.modId 不得为空");
        }
        Objects.requireNonNull(kind, "dependency.kind 不得为空");
        Objects.requireNonNull(origin, "dependency.origin 不得为空（CLS-007：派生元素必须可溯源）");
    }

    /** 转成 UMIR 的依赖条目；版本范围原样搬运，包括 {@code null}。 */
    public UmIr.Dependency toIrDependency() {
        return new UmIr.Dependency(modId, kind, versionRange, origin);
    }
}
