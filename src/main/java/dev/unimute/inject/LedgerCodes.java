package dev.unimute.inject;

/**
 * 注入台账里的一行属于哪一类结局的码表。
 *
 * <p>这张表是第三族：既不是制品级拒绝码（{@code dev.unimute.failure.Refusals}，它的计数是
 * 「有几件制品没进运行期」），也不是记账事件码（{@code dev.unimute.failure.EventCodes}）。
 * 台账码回答的是「某一条注入落点为什么没落地」，一件制品上可以同时出现很多条，把它并进通过率的
 * 分母会把「一个注入点没匹配」算成「整件制品被拒」。
 *
 * <p>产出点全部在 {@link InjectionEngine}。登记与产出分处两地时，裸字符串在报表里会被算成
 * 「未登记码」，一条真实拒绝就这样消失在「其它」栏里，所以这里全部引用常量，不许再写裸串。
 */
public final class LedgerCodes {

    /** 目标类在宿主、参评集制品与平台类里都不存在。 */
    public static final String TARGET_CLASS_ABSENT = "TARGET_CLASS_ABSENT";

    /** 目标类由平台（JDK）提供，不属于本加载器可注入的范围。 */
    public static final String TARGET_PROVIDED_BY_PLATFORM = "TARGET_PROVIDED_BY_PLATFORM";

    /** {@code @Pseudo} 声明目标可以不存在，而目标确实在任何来源里都没有。 */
    public static final String SKIPPED_OPTIONAL_TARGET = "SKIPPED_OPTIONAL_TARGET";

    /** 目标成员在请求的类与它的父类型里都找不到。 */
    public static final String TARGET_MEMBER_UNRESOLVED = "TARGET_MEMBER_UNRESOLVED";

    /** 目标成员在不同父类型里有多份声明，名字与描述符都相同，无法判定打哪一份。 */
    public static final String TARGET_MEMBER_AMBIGUOUS = "TARGET_MEMBER_AMBIGUOUS";

    /** 覆写归位时在多条父链上找到多份可覆写声明。 */
    public static final String TARGET_OVERRIDE_AMBIGUOUS = "TARGET_OVERRIDE_AMBIGUOUS";

    /** {@code @Shadow} 声明的成员在目标类里不存在（上游对此是硬失败，不许宽容）。 */
    public static final String SHADOW_MEMBER_ABSENT = "SHADOW_MEMBER_ABSENT";

    /** {@code @Overwrite} 的目标已经被另一条 {@code @Overwrite} 替换过。 */
    public static final String OVERWRITE_TARGET_ALREADY_REPLACED = "OVERWRITE_TARGET_ALREADY_REPLACED";

    /** 处理器方法在 mixin 类里找不到（名字、描述符或 static 形状不符）。 */
    public static final String HANDLER_ABSENT = "HANDLER_ABSENT";

    /** 处理器方法所在的类既不在宿主表也不在模组表里，无法生成调用点的 owner。 */
    public static final String HANDLER_OWNER_UNAVAILABLE = "HANDLER_OWNER_UNAVAILABLE";

    /** 注解上的 {@code require} 要求至少 N 处匹配，实际落到的处数不足。 */
    public static final String INJECTION_REQUIRE_COUNT_UNMET = "INJECTION_REQUIRE_COUNT_UNMET";

    /** 参数族变换（{@code @ModifyArg} 一类）的落点解析出来了，但字节码改写还没有实现。 */
    public static final String ARG_TRANSFORM_UNIMPLEMENTED = "ARG_TRANSFORM_UNIMPLEMENTED";

    private LedgerCodes() {
    }
}
