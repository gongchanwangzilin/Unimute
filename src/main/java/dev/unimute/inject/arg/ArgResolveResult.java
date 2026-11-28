package dev.unimute.inject.arg;

import java.util.List;
import java.util.Objects;

/**
 * 把一条 {@link ArgPlan} 落到宿主字节码上的结果：要么携带全部注入点，要么携带全部拒绝记录。
 *
 * <p>一条计划可能落到多条指令上（{@code @At} 没有 {@code ordinal} 时 Mixin 会改写每一条匹配），
 * 因此成功侧是 {@link ArgPoint} 的列表而不是单点。列表为空不是成功：没有匹配就是
 * {@link ArgRefusalCode#POINT_UNMATCHED}。
 */
public sealed interface ArgResolveResult {

    /** 计划的注入点全部定位成功。 */
    record Resolved(ArgPlan plan, List<ArgPoint> points) implements ArgResolveResult {
        public Resolved {
            Objects.requireNonNull(plan, "argResolveResult.plan");
            points = List.copyOf(Objects.requireNonNull(points, "argResolveResult.points"));
            if (points.isEmpty()) {
                throw new IllegalArgumentException("Resolved 必须至少携带一个注入点");
            }
        }
    }

    /** 计划无法在给定宿主字节码上定位；不携带任何注入点。 */
    record Refused(ArgPlan plan, List<ArgRefusal> refusals) implements ArgResolveResult {
        public Refused {
            Objects.requireNonNull(plan, "argResolveResult.plan");
            refusals = List.copyOf(Objects.requireNonNull(refusals, "argResolveResult.refusals"));
            if (refusals.isEmpty()) {
                throw new IllegalArgumentException("Refused 必须至少携带一条拒绝");
            }
        }
    }
}
