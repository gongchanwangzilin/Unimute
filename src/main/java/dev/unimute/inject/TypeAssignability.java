package dev.unimute.inject;

/**
 * 类型层级查询端口：只回答一个问题——{@code from} 能不能赋给 {@code to}。
 *
 * <p>为什么是一个端口而不是自己造表：注入层判 {@code @Coerce} 的宽度需要类型层级，而层级数据只有宿主索引
 * （L3 的 {@code HostClassIndex#assignable}）有。两边各判一次会得到两个答案，而"能不能赋值"只该有一个。
 *
 * <p>三档的语义必须分开，{@link Answer#UNKNOWN} 既不是 YES 也不是 NO：
 * <ul>
 *   <li>{@link Answer#YES}——确知可赋值，宽返回放行并补 {@code CHECKCAST}；</li>
 *   <li>{@link Answer#NO}——确知不可赋值，上游在同一个位置也会拒绝，归模组缺陷；</li>
 *   <li>{@link Answer#UNKNOWN}——我们没数据（索引里查不到、链断在索引外），归我方债。
 *       把 UNKNOWN 当 YES 会发出可能抛 {@code ClassCastException} 的强转；当 NO 会把我们的视野缺口
 *       记到模组头上。</li>
 * </ul>
 */
public interface TypeAssignability {

    /** 三档答案。 */
    enum Answer {
        YES,
        NO,
        UNKNOWN
    }

    /**
     * {@code from} 能否赋给 {@code to}（内部名，斜杠写法）。
     *
     * <p>方向：判的是「目标类型能不能赋给处理器声明的类型」——处理器声明宽、目标要窄时，目标那一侧要能赋给宽的那侧。
     */
    Answer assignable(String from, String to);

    /** 没有层级数据时的端口：一律 {@link Answer#UNKNOWN}，即"我们不知道"，不是"不可能"。 */
    TypeAssignability NONE = (from, to) -> Answer.UNKNOWN;
}
