package dev.unimute.host;

import dev.unimute.inject.TypeAssignability;
import dev.unimute.preflight.host.HostClassIndex;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import java.util.Objects;

/**
 * 类型层级端口在宿主侧的实现：把 L3 索引的三态答案<b>原样</b>转给注入层。
 *
 * <p>为什么不在这里自己算层级：{@code HostClassIndex#assignable} 是「能不能赋值」这个问题的唯一数据来源，
 * 两边各算一次会得到两个答案，而「能不能赋值」只该有一个。这一层只做三态的一一对应，不做任何判据。
 *
 * <p>三态必须一一对应、不许折：{@code UNKNOWN} 既不是 YES 也不是 NO——它是我方债（我们没数据），
 * 折成 YES 会在运行期抛 {@code ClassCastException}，折成 NO 会把我们的视野缺口记到模组头上。
 */
final class HostTypeAssignability implements TypeAssignability {

    private final HostClassIndex index;

    private HostTypeAssignability(HostClassIndex index) {
        this.index = Objects.requireNonNull(index, "index");
    }

    /** 用本次加载真正在用的那份索引接线；要求索引必须存在，没有索引就不是「没数据」而是装配错了。 */
    static TypeAssignability of(JarInjectionTargetRegistry registry) {
        Objects.requireNonNull(registry, "registry");
        return new HostTypeAssignability(registry.index());
    }

    /** 用一份裸索引接线（评测 harness 只拿得到索引时）。 */
    static TypeAssignability of(HostClassIndex index) {
        return new HostTypeAssignability(index);
    }

    @Override
    public Answer assignable(String from, String to) {
        return switch (index.assignable(from, to)) {
            case YES -> Answer.YES;
            case NO -> Answer.NO;
            case UNKNOWN -> Answer.UNKNOWN;
        };
    }
}
