package dev.unimute.inject.arg;

/**
 * 实参族注解的拒绝码：一条 {@code @Slice} / {@code @ModifyArg} / {@code @ModifyArgs} /
 * {@code @ModifyVariable} 为什么没有被翻成可执行的 {@link ArgPlan}，或者为什么在宿主字节码里定位不到。
 *
 * <p>粒度按"修复动作"切分，而不是压成一枚 {@code UNSUPPORTED}：
 *
 * <ul>
 *   <li>注解写错（缺 {@code method}/缺 {@code at}/元素不认识）要改<b>模组侧注解</b>；</li>
 *   <li>注入点形态不支持（{@code at=HEAD} 用在 {@code @ModifyArg} 上）要扩<b>骨架能力</b>或换注解；</li>
 *   <li>宿主字节码里定位不到（目标方法不存在、slice 端点没匹配、序号越界）要核对<b>宿主版本</b>；</li>
 *   <li>局部变量判别器无法在不猜的前提下落地（没有 LocalVariableTable）要改<b>判别方式</b>（改用
 *       {@code index} 且槽位是方法形参）。</li>
 * </ul>
 *
 * <p>{@code @Slice} 没有"忽略"这一档：它限定注入范围，忽略它的后果不是报错而是<b>选错指令</b>。
 * 因此本包的每条路径要么把 slice 端点区间带进计划（{@link ArgAt} / {@link Slice}），要么在这里给出
 * 一个指名字段与形态的码。
 */
public enum ArgRefusalCode {

    /** class 字节码本身无法解析。 */
    UNREADABLE_CLASS,

    /** 类上没有 {@code @Mixin}，无法确定注入目标类。 */
    MIXIN_ANNOTATION_MISSING,

    /** {@code @Mixin} 没有声明 {@code value}/{@code targets}。 */
    MIXIN_TARGETS_MISSING,

    /** 注解没有给出 {@code method} 选择器。 */
    SELECTOR_MISSING,

    /** 选择器不含方法描述符，例如 {@code tick}。 */
    SELECTOR_WITHOUT_DESCRIPTOR,

    /** 选择器含括号但描述符语法不合法，例如 {@code tick(} 或 {@code tick()}. */
    SELECTOR_MALFORMED,

    /** 注解的 {@code target} 元素（{@code @Desc} 数组选择器）本骨架不承载。 */
    SELECTOR_TARGET_ARRAY_UNSUPPORTED,

    /** 注解上出现未解释的元素（{@code require}/{@code expect}/{@code allow} 等）。 */
    ELEMENT_UNSUPPORTED,

    /** 注解没有给出 {@code at}。 */
    AT_MISSING,

    /** {@code at.value} 不在 {@link dev.unimute.inject.AtKind} 词表内（{@code CONSTANT}/{@code JUMP} 等）。 */
    AT_KIND_UNKNOWN,

    /** {@code at.value} 是已知种类，但该注解不接受这个注入点。 */
    AT_KIND_UNSUPPORTED,

    /** {@code at} 的种类需要 {@code target}，但没给。 */
    AT_TARGET_MISSING,

    /** {@code at} 的种类不需要 {@code target}，却给了。 */
    AT_TARGET_UNEXPECTED,

    /** {@code at.target} 没有方法/字段描述符，只给名字无法在不猜的前提下定位成员。 */
    AT_TARGET_WITHOUT_DESCRIPTOR,

    /** {@code at.target} 的语法无法解析（括号/冒号/类名写法不合法）。 */
    AT_TARGET_MALFORMED,

    /** {@code at} 上出现未解释的元素（{@code by}/{@code args}/{@code opcode} 等）。 */
    AT_ELEMENT_UNSUPPORTED,

    /** {@code at.shift=BY}：按 N 条指令平移会让注入点越过一条以上指令，本骨架只承载 BEFORE/AFTER。 */
    AT_SHIFT_BY_UNSUPPORTED,

    /** {@code @Slice} 上出现未解释的元素。 */
    SLICE_ELEMENT_UNSUPPORTED,

    /** {@code @Slice} 端点的 {@code :ALL} 说明符；端点必须收敛到一条指令。 */
    SLICE_SPECIFIER_UNSUPPORTED,

    /** slice 端点在自己的方法里一条指令都没匹配到。 */
    SLICE_ENDPOINT_UNMATCHED,

    /** slice 端点用了 {@code :ONE} 说明符，但匹配到多条指令。 */
    SLICE_ENDPOINT_NOT_UNIQUE,

    /** slice 的 to 端点排在 from 端点之前，区间大小为负。 */
    SLICE_REVERSED,

    /** {@code @ModifyArg.index} 小于 -1。 */
    ARG_INDEX_NEGATIVE,

    /** 显式 {@code index} 超出被调用方法的形参个数。 */
    ARG_INDEX_OUT_OF_RANGE,

    /** 显式 {@code index} 指向的形参类型与处理器返回类型不一致。 */
    ARG_INDEX_TYPE_MISMATCH,

    /** {@code index=-1} 的自动模式找不到与处理器返回类型相同的形参。 */
    ARG_INDEX_NOT_FOUND,

    /** {@code index=-1} 的自动模式下有多个同类型形参，必须显式给 index。 */
    ARG_INDEX_AMBIGUOUS,

    /** 被注入的调用没有实参，{@code @ModifyArg} 无实参可改。 */
    INVOCATION_HAS_NO_ARGUMENTS,

    /** 处理器方法形状与注解语义不符（参数表/返回类型）。 */
    HANDLER_SHAPE_UNSUPPORTED,

    /** {@code @ModifyVariable.print=true}：这是只打印局部变量表的调试指令，不产生注入。 */
    VARIABLE_PRINT_UNSUPPORTED,

    /** {@code @ModifyVariable.ordinal} 小于 -1。 */
    VARIABLE_ORDINAL_NEGATIVE,

    /** {@code @ModifyVariable.index} 小于 -1。 */
    VARIABLE_INDEX_NEGATIVE,

    /** 目标方法没有 LocalVariableTable，{@code ordinal} 判别器无法落地。 */
    VARIABLE_ORDINAL_WITHOUT_LVT,

    /** 目标方法的 LocalVariableTable 里没有第 ordinal 个同类型变量。 */
    VARIABLE_ORDINAL_NOT_FOUND,

    /** 目标方法没有 LocalVariableTable，非形参槽位的 {@code index} 无法核对类型。 */
    VARIABLE_INDEX_WITHOUT_LVT,

    /** 目标方法的 LocalVariableTable 在给定槽位没有条目。 */
    VARIABLE_INDEX_NOT_FOUND,

    /** 给定槽位的变量类型与处理器捕获类型不一致。 */
    VARIABLE_INDEX_TYPE_MISMATCH,

    /** 非静态方法上的 {@code index=0}，槽位是 {@code this}，不是可捕获的局部变量。 */
    VARIABLE_INDEX_THIS,

    /** 目标方法没有 LocalVariableTable，{@code name} 判别器无法落地。 */
    VARIABLE_NAME_WITHOUT_LVT,

    /** LocalVariableTable 里没有名字命中且类型一致的变量。 */
    VARIABLE_NAME_NOT_FOUND,

    /** 名字命中多个同类型变量。 */
    VARIABLE_NAME_AMBIGUOUS,

    /** 没有判别器时，同类型变量不唯一。 */
    VARIABLE_IMPLICIT_AMBIGUOUS,

    /** 没有判别器且目标方法没有 LocalVariableTable，无法证明捕获哪个变量。 */
    VARIABLE_IMPLICIT_WITHOUT_LVT,

    /** 没有判别器且没有同类型变量。 */
    VARIABLE_IMPLICIT_NOT_FOUND,

    /** 选中的变量在某个注入点不在作用域内（槽位在该处是另一个变量）。 */
    VARIABLE_OUT_OF_SCOPE,

    /**
     * {@code at=CONSTANT} 没有给出常量判别式（{@code args} 一个都没写）。
     *
     * <p>与 {@code @Constant} 宽容的那一侧相反：{@code @At("CONSTANT")} 路径上游传的返回类型是 {@code "V"}，
     * 判别式缺席时直接抛 {@code No constant discriminator could be parsed in @At("CONSTANT") args}
     * （{@code BeforeConstant.java:190-194}）。
     */
    AT_CONSTANT_DISCRIMINATOR_MISSING,

    /** {@code at=CONSTANT} 的 {@code args} 同时写了多个判别式：上游 {@code validateDiscriminator} 是硬失败。 */
    AT_CONSTANT_DISCRIMINATOR_CONFLICT,

    /** {@code args} 里的 {@code expandZeroConditions} 要求把隐式零比较当常量，本层只认显式常量指令。 */
    AT_CONSTANT_ZERO_CONDITION_UNSUPPORTED,

    /**
     * 匹配数不足注解要求的 {@code require}。
     *
     * <p>上游 {@code InjectionInfo.java:466-471}：{@code injectedCallbackCount < requiredCallbackCount} 时抛
     * {@code InjectionError("Critical injection failure: … failed injection check, (%d/%d) succeeded…")}。
     * 缺省 {@code require} 由 mixin 配置的 {@code defaultRequire} 折算（上游缺省 0），所以**没写 require 时
     * 零匹配不失败**——这是与「写了 require=N 却只匹配到 M<N」完全不同的两种结局。
     */
    POINT_REQUIRE_UNMET,

    /**
     * 匹配数与注解断言的 {@code expect} 不符。
     *
     * <p>上游 {@code InjectionInfo.java:461-465} 只在 {@code DEBUG_INJECTORS} 打开时把 expect 当硬断言；
     * 我们沿用 {@code @Redirect} 一侧已经定下的口径：{@code expect > 0} 且不符即拒绝（作者在断言「这里确实有
     * N 处」），{@code expect = 0} 当作许可。
     */
    POINT_EXPECT_MISMATCH,

    /** 注入点查询在方法里一条指令都没匹配到。 */
    POINT_UNMATCHED,

    /** 查询的 {@code ordinal} 超出匹配条数。 */
    POINT_ORDINAL_OUT_OF_RANGE,

    /** 查询的 {@code :ONE} 说明符要求恰好一条匹配，实际不是一条。 */
    POINT_NOT_UNIQUE,

    /** {@code shift=BEFORE/AFTER} 后越过方法指令边界。 */
    POINT_SHIFT_OUT_OF_RANGE,

    /** 宿主字节码里没有这个类。 */
    TARGET_CLASS_ABSENT,

    /** 宿主类存在，但没有这个成员。 */
    TARGET_METHOD_ABSENT
}
