package dev.unimute.inject.arg;

import dev.unimute.inject.AtKind;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * 一条 {@code @Slice}：限定查询搜索范围的指令区间。
 *
 * <p>按 Mixin {@code MethodSlice} 的语义承载：{@code from} 与 {@code to} 是<b>闭区间</b>两端，
 * 缺省分别是 {@code @At("HEAD")} 与 {@code @At("TAIL")}；只给一端时另一端取缺省值，区间朝那一端开口。
 * 端点用 {@link ArgAt} 表示，因此 {@code ordinal}、说明符、{@code shift} 都在原位保留，
 * 不会被折成一个"从第几条开始"的整数而丢掉匹配依据。
 *
 * <p>{@code id} 只对 {@code @Inject} 的多查询有意义；{@code @ModifyArg}/{@code @ModifyArgs}/
 * {@code @ModifyVariable} 只接受一个 slice，Mixin 也把它忽略。本骨架把它原样带在计划里以便溯源，
 * 不据此改变搜索范围。
 *
 * @param id   {@code @Slice.id}，缺省为空串
 * @param from 区间起点
 * @param to   区间终点
 */
public record Slice(String id, ArgAt from, ArgAt to) {

    public Slice {
        id = Objects.requireNonNull(id, "slice.id");
        Objects.requireNonNull(from, "slice.from");
        Objects.requireNonNull(to, "slice.to");
    }

    /** 整方法：{@code from=HEAD}、{@code to=TAIL}，即注解里没有写 slice。 */
    public static Slice whole() {
        return new Slice(
                "",
                new ArgAt(AtKind.HEAD, Optional.empty(), OptionalInt.empty(),
                        ArgAt.Shift.NONE, ArgAt.Specifier.DEFAULT),
                new ArgAt(AtKind.TAIL, Optional.empty(), OptionalInt.empty(),
                        ArgAt.Shift.NONE, ArgAt.Specifier.DEFAULT));
    }

    /** 确定性文本，用于计划描述与测试断言。 */
    public String describe() {
        return "slice[" + (id.isEmpty() ? "" : id + "; ") + from.describe() + " .. " + to.describe() + "]";
    }
}
