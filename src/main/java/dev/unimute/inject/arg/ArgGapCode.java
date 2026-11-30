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

    /**
     * 选择器是合法的不带描述符形态（{@code tick}、{@code <init>}、{@code Owner.tick}）。
     *
     * <p>上游 {@code MemberInfo.parse} 在没有 {@code (} 也没有 {@code :} 时把描述符留成 {@code null}
     * （{@code MemberInfo.java:871-913}），随后 {@code InjectionInfo.java:601-602} 用
     * {@code Configure.SELECT_MEMBER} 按名字匹配全部重载。我们的 {@link ArgPlan} 只有
     * {@code targetMethod + targetDescriptor} 这一维落点，装不下「名字匹配全部重载」，
     * 所以这类声明现在放弃而不是按名字猜一个重载。
     */
    SELECTOR_WITHOUT_DESCRIPTOR_UNSUPPORTED
}
