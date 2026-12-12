package dev.unimute.plan;

import java.util.List;

/**
 * 渲染目标的判据与三查的<b>自报假阴性</b>（P5 渲染单独一档）。
 *
 * <p><b>这一档只出风险行，不出判决</b>：命中渲染包不等于模组有问题，它只说明「我们的证据只能到静态」。
 * 把它并进缺口计数会让 sodium/iris 这类制品永远不可能通过，而那和玩家的期望正相反。
 *
 * <p><b>名单只有一个来源</b>：下面这份包前缀必须与 {@code handoffs/p5-render-entry-list.md} 里实测的
 * 渲染入口名单一致，由 {@code RenderTargetsTest} 断言两者相同。代码里不另抄第二份理由清单。
 */
public final class RenderTargets {

    /** 渲染包的内部名前缀（与 handoff 那份名单逐条对应）。 */
    static final List<String> PREFIXES = List.of(
            "com/mojang/blaze3d/",
            "com/mojang/blaze3d/audio/",
            "com/mojang/blaze3d/platform/",
            "com/mojang/blaze3d/systems/",
            "net/minecraft/client/render/",
            "net/minecraft/client/renderer/");

    /** 线程亲和：静态判据只能看「目标类在渲染包里」，看不到运行期真实线程。 */
    static final String FALSE_NEGATIVE_THREAD = "线程亲和：我们只看到「目标类属于渲染包、调用点上下文」这一层，"
            + "看不到运行期这条注入真的在哪个线程上跑；命中只代表「可能」不是渲染线程，不代表一定不是";

    /** 初始化时序：静态判据看不到资源管理器/缓冲区的建立顺序。 */
    static final String FALSE_NEGATIVE_INIT = "初始化时序：我们看不到显存与资源管理器在本次启动里被建立的先后，"
            + "只知道这个成员属于渲染路径；顺序错了的症状在运行期才出现";

    /** hook 顺序：静态判据看不到多个渲染 hook 的相对执行次序。 */
    static final String FALSE_NEGATIVE_HOOK = "hook 顺序：我们只能看到注入落在哪个成员上，"
            + "看不到同一渲染阶段里多个 hook 的真实相对次序；命中只代表需要留意，不代表已知冲突";

    private RenderTargets() {}

    /** 这个 owner（内部名）是不是渲染包里的类。 */
    public static boolean isRenderTarget(String ownerInternalName) {
        if (ownerInternalName == null || ownerInternalName.isEmpty()) {
            return false;
        }
        for (String prefix : PREFIXES) {
            if (ownerInternalName.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 三查的自报假阴性，按固定顺序：线程亲和 → 初始化时序 → hook 顺序。 */
    public static List<String> falseNegatives() {
        return List.of(FALSE_NEGATIVE_THREAD, FALSE_NEGATIVE_INIT, FALSE_NEGATIVE_HOOK);
    }
}
