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

    /**
     * 能当区间端点的 {@code @At} 种类——<b>端点词表只有这一份</b>，解析（能不能写下这条计划）与定位
     * （能不能收敛到一条指令）都读它，两处各存一份名单才会出现「解析收下了、定位时又不认」。
     *
     * <p>{@code CONSTANT} 端点要靠 {@code args} 判别式才落得到一条常量指令：带判别式时能承载（实参族与
     * {@code InstructionRange} 都是），不带时端点定不下来——那一档由解析器报「端点种类在这里定不下来」，
     * 退回「缺判别值」会让读日志的人以为补个 args 就够，而端点这一路根本没有别的槽位可补。
     */
    private static final java.util.Set<dev.unimute.inject.AtKind> ENDPOINT_KINDS = java.util.Set.of(
            dev.unimute.inject.AtKind.HEAD, dev.unimute.inject.AtKind.RETURN, dev.unimute.inject.AtKind.TAIL,
            dev.unimute.inject.AtKind.INVOKE, dev.unimute.inject.AtKind.FIELD, dev.unimute.inject.AtKind.NEW,
            dev.unimute.inject.AtKind.CONSTANT);

    /**
     * 这个区间里有没有我们<b>还没解释</b>的端点种类。
     *
     * <p>为真时调用方必须<b>拒绝这条计划</b>：把"不认这个端点"当成"没有区间"，等于把注入范围从一段
     * 悄悄放大到整个方法——真实误伤里最难查的一种。
     */
    public boolean hasUnrecognized() {
        return !ENDPOINT_KINDS.contains(from.kind()) || !ENDPOINT_KINDS.contains(to.kind());
    }

    /** 说清是哪个端点、哪种 {@code @At}、我们认哪些种类；只在本对象 {@link #hasUnrecognized()} 时有意义。 */
    public String describeUnrecognized() {
        String fromKind = ENDPOINT_KINDS.contains(from.kind()) ? "" : "from=" + from.kind() + " ";
        String toKind = ENDPOINT_KINDS.contains(to.kind()) ? "" : "to=" + to.kind() + " ";
        return "slice 端点是本骨架还没解释的 @At 种类：" + fromKind + toKind
                + "（可用种类为 " + ENDPOINT_KINDS + "）；不把「不认」当成「没有区间」";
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
