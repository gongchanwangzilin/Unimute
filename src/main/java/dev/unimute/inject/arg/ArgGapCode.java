package dev.unimute.inject.arg;

/**
 * 实参族注解里「形态合法、我们没承载」的缺口码，与 {@link ArgRefusalCode} 分处两张表。
 *
 * <p>两张表的结局相反，混成一张就要靠理由措辞去区分归因，而措辞会漂：
 *
 * <ul>
 *   <li>{@link ArgRefusalCode}：<b>这条注解没有被翻成计划</b>，整类不承载，归因在模组侧或需要宿主版本核对；</li>
 *   <li>本表：<b>我们没实现这种形态</b>，该声明放弃、其余声明照常加载，归因在我们这边（AGENTS.md
 *       「缺口是债，不是通过」）。</li>
 * </ul>
 *
 * <p>形态是否合法由 {@link dev.unimute.preflight.selector.SelectorShapes} 唯一裁定，本表只回答「合法的形态
 * 我们承载不了，为什么」。所以这里的每一枚码都意味着<b>判据对了、能力没到</b>，修复动作是扩骨架，
 * 不是让模组改注解。
 */
public enum ArgGapCode {

    /**
     * 选择器带量词或正则：{@code name*}、{@code name+}、裸 {@code *}、{@code /pattern/}。
     *
     * <p>上游把它们当合法选择器吃下来（{@code MemberInfo.java:912-925} 解析末尾量词，
     * {@code TargetSelector.java:398-404} 把 {@code /…/} 交给正则匹配器），本骨架只解释精确选择器。
     */
    SELECTOR_SHAPE_UNIMPLEMENTED,
    /** 裸名展开后目标类里连同名方法都没有：这是模组写错了名字，不是我们的缺口。 */
    TARGET_METHOD_ABSENT,
    /** 裸名展开时目标类的成员表取不到（类本身在我们眼里不存在）：归类表那一层。 */
    TARGET_CLASS_ABSENT,

    /**
     * 目标类名所在的命名空间我们没覆盖：索引里查不到这个类，<b>不能</b>据此说模组写错了。
     *
     * <p>与 {@link #TARGET_CLASS_ABSENT} 必须分开：那个是「该命名空间的索引完整，确实没有这个类」（归模组），
     * 这个是「我们没取到」（归我方债）。合成一个码就是拿不完整的视野去判模组有罪——本项目最贵的一类错。
     * 台账码映射到已登记的 {@code MIXIN_TARGET_COVERAGE_UNPROVEN}，但本条码本身作为独立事实留在理由里。
     */
    TARGET_NOT_INDEXED,

    /**
     * 选择器是合法的不带描述符形态（{@code tick}、{@code <init>}、{@code Owner.tick}）。
     *
     * <p>上游 {@code MemberInfo.parse} 在没有 {@code (} 也没有 {@code :} 时把描述符留成 {@code null}
     * （{@code MemberInfo.java:871-913}），随后 {@code InjectionInfo.java:601-602} 用
     * {@code Configure.SELECT_MEMBER} 按名字匹配全部重载。我们的 {@link ArgPlan} 只有
     * {@code targetMethod + targetDescriptor} 这一维落点，装不下「名字匹配全部重载」，
     * 所以这类声明现在放弃而不是按名字猜一个重载。
     */
    SELECTOR_WITHOUT_DESCRIPTOR_UNSUPPORTED,

    /**
     * {@code @At(target=…)} 用了量词或正则：{@code name*}、{@code name+}、{@code /pattern/}。
     *
     * <p>上游把 {@code at.target} 当成员选择器解析（{@code TargetSelector.java:394-404} 分派
     * {@code MemberMatcher}/{@code MemberInfo}），量词合法；本骨架这一维只装得下名字+描述符。
     */
    AT_TARGET_SHAPE_UNIMPLEMENTED,

    /**
     * {@code @At(target=…)} 是合法的不带描述符形态（{@code mix}、{@code Sink.mix}）。
     *
     * <p>上游 {@code BeforeInvoke.java:170} 把 {@code getDesc() == null} 的选择器当正常输入，随后退到
     * permissive 二次搜索；我们装不下「按名字匹配全部候选」，所以这条声明放弃而不是猜一个成员。
     */
    AT_TARGET_WITHOUT_DESCRIPTOR_UNSUPPORTED,

    /**
     * {@code @At(desc = @Desc(...))}：上游 0.8.5 的正式元素，我们把注入点收窄不到那个成员。
     *
     * <p>{@code At.java:48}（真实 {@code mixin-0.8.5.jar} 的 {@code org.spongepowered.asm.mixin.injection.At}）
     * 声明 {@code Desc desc() default @Desc("")}，{@code Desc} 带 owner/value/ret/args/min/max。它描述的是
     * 被调/被取的那个成员，丢掉这个约束会把落点放大到同族全部指令上——所以这条声明放弃，其余声明照常加载。
     */
    AT_ELEMENT_UNSUPPORTED
}
