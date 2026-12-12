package dev.unimute.plan;

/**
 * P5 的七个诊断码（成员命名空间四条 + 渲染档三条）。
 *
 * <p><b>字面量只有一份</b>：七条都在码表里登记（拒绝码进 {@code failure/Refusals}，缺口码进
 * {@code failure/CapabilityGapCodes}），本类只做**别名**并把「唯一产出点」写在这张清单上。
 * 两处各写一份同值字面量会被 SC009 判红，而且报表按码聚合时会对不上。
 */
public final class PlanCodes {

    private PlanCodes() {}

    /**
     * 改写后仍有人按原名引用被改的成员。
     *
     * <p>产出点：{@code host/MemberNamespace#rewrite}（唯一）。
     */
    public static final String MEMBER_NAMESPACE_REFERENCE_STALE = dev.unimute.failure.Refusals.MEMBER_NAMESPACE_REFERENCE_STALE;

    /**
     * 计划里说要改的成员声明，在改写后的 owner 字节里找不到新名。
     *
     * <p>产出点：{@code host/MemberNamespace#rewrite}（唯一，同一次遍历的第二条判据）。
     */
    public static final String MEMBER_NAMESPACE_DECLARATION_ABSENT = dev.unimute.failure.Refusals.MEMBER_NAMESPACE_DECLARATION_ABSENT;

    /**
     * 命中「不许改名」的四类（覆写 / 接口实现 / {@code <init>}·{@code <clinit>} / {@code @Shadow} 目标）。
     *
     * <p>产出点：{@code plan/MemberNamespacePlan#decide}（逐条风险行，不拒）。
     */
    public static final String MEMBER_NAMESPACE_UNRESOLVABLE = dev.unimute.failure.CapabilityGapCodes.Code.MEMBER_NAMESPACE_UNRESOLVABLE.code();

    /**
     * 指向被改成员 owner、但键不在改名集合里的引用：判不出来是「改名之外」还是「我们漏了」。
     *
     * <p>产出点：{@code host/MemberNamespace#rewrite}（逐条风险行）。
     */
    public static final String MEMBER_NAMESPACE_AMBIGUOUS_REFERENCE = dev.unimute.failure.CapabilityGapCodes.Code.MEMBER_NAMESPACE_AMBIGUOUS_REFERENCE.code();

    /**
     * 目标方法不在渲染线程入口名单里，无法证明只在渲染线程被调用。
     *
     * <p>产出点：{@code plan/RenderTier#classify}（三查之①）。
     */
    public static final String RENDER_THREAD_AFFINITY_UNPROVEN = dev.unimute.failure.CapabilityGapCodes.Code.RENDER_THREAD_AFFINITY_UNPROVEN.code();

    /**
     * 新成员可能在渲染管线建立之前被静态初始化触发，时序无法证明。
     *
     * <p>产出点：{@code plan/RenderTier#classify}（三查之②）。
     */
    public static final String RENDER_INIT_ORDER_UNPROVEN = dev.unimute.failure.CapabilityGapCodes.Code.RENDER_INIT_ORDER_UNPROVEN.code();

    /**
     * 同一渲染落点上有多条注入且没有声明优先级，先后无法定序。
     *
     * <p>产出点：{@code plan/RenderTier#classify}（三查之③）。
     */
    public static final String RENDER_HOOK_ORDER_UNDECIDED = dev.unimute.failure.CapabilityGapCodes.Code.RENDER_HOOK_ORDER_UNDECIDED.code();
}
