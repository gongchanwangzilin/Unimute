package dev.unimute.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 渲染档（P5 §4）：**一个正交标记 + 三查**，不是第六档装载顺序。
 *
 * <h2>为什么按 mojmap 侧判，不按 intermediary 前缀</h2>
 *
 * <p>实测（{@code libs/maps/mojmap-intermediary-a577a487.tiny}）：mojmap 前缀
 * {@code net/minecraft/client/renderer/**} 有 462 个类、{@code com/mojang/blaze3d/**} 有 128 个，合计 590；
 * 而这 590 个的 intermediary 名里仍有可辨认标记的只有 **18** 个——按 intermediary 前缀判会漏 572 类（97%）。
 * 另外 1.20.1 没有 {@code net/minecraft/client/render/**}（0 个类行），写那个前缀等于零覆盖。
 *
 * <p>所以本类只接受**已经解析成 mojmap 名**的目标类（由调用方用映射表翻好），或者本来就是明文的
 * {@code com/mojang/blaze3d/**}。判据不猜。
 *
 * <h2>为什么是 known-only</h2>
 *
 * <p>Sodium / Iris 这类替换整条渲染管线的模组大量调用不经 {@code RenderSystem}，入口名单对它们基本无效；
 * 对它们只认「管线替换声明」。这份覆盖不全是**我们的选择**，摘要固定要带一行 coverage，缺口页要写明后果。
 *
 * <p><b>「管线替换声明」的实际形态</b>（2026-12 更正）：sodium / iris 的 {@code fabric.mod.json} 里
 * <b>没有</b> {@code provides} 键（实测两件都是 {@code provides=None}），所以这条判据只能靠「自身 id 在
 * 替换者名单里」，靠 {@code provides} 找会恒假。<b>真实制品上的取证只到 sodium</b>：iris 单件因依赖
 * sodium 被拒、iris+sodium 一起时先撞上 {@code LoadOrder.order} 的加载器缺陷，那条路径尚未在真制品上验过。
 */
public final class RenderTier {

    /** mojmap 侧的渲染包前缀（1.20.1 的渲染类在这两个前缀下）。 */
    public static final List<String> RENDER_PREFIXES =
            List.of("net/minecraft/client/renderer/", "com/mojang/blaze3d/");

    /** 线程判定可用的入口方法名（{@code RenderSystem} 上那几个断言/初始化方法）。 */
    public static final List<String> THREAD_ENTRY_MEMBERS = List.of(
            "isOnRenderThread",
            "isOnRenderThreadOrInit",
            "assertOnRenderThread",
            "assertOnRenderThreadOrInit",
            "initRenderThread",
            "initRenderer");

    private RenderTier() {}

    /**
     * 一个单元的渲染事实。
     *
     * @param unitId               单元标识
     * @param targetClassNames     它要注入的目标类（**已解析成 mojmap 名或明文名**）
     * @param threadEntryReferenced 它的字节里是否引用过 {@link #THREAD_ENTRY_MEMBERS} 里的任一个（线程亲和的正证据）
     * @param provides             它声明提供的 id（含替换渲染管线的 modid 时算渲染单元）
     * @param initializerTouching  新增成员是否可能被 {@code <clinit>} 触发（字段带常量初值 / 静态方法）
     * @param landingKeys          它在渲染目标上的落点键（同一键出现两次且优先级相同 = 顺序未定）
     */
    public record Subject(
            String unitId,
            Set<String> targetClassNames,
            boolean threadEntryReferenced,
            Set<String> provides,
            boolean initializerTouching,
            List<String> landingKeys) {

        public Subject {
            targetClassNames = Set.copyOf(new TreeSet<>(targetClassNames));
            provides = Set.copyOf(new TreeSet<>(provides));
            landingKeys = List.copyOf(landingKeys);
        }
    }

    /** 一个渲染单元的判定结果：是不是渲染单元 + 三查结论（每条不成立一行，带码）。 */
    public record Verdict(String unitId, boolean renderTarget, List<String> risks) {
        public Verdict {
            risks = List.copyOf(risks);
        }
    }

    /**
     * 判定一批单元。只对「渲染单元」出三查结论；非渲染单元返回 {@code renderTarget=false} 且零风险行
     * （不给普通单元刷渲染风险，否则摘要会被淹掉，真正的问题反而看不见）。
     *
     * @param units            全部单元
     * @param pipelineReplacing 已知会替换渲染管线的 modid（Sodium / Iris 及同族；由调用方给，不在本类里写死）
     */
    public static List<Verdict> classify(List<Subject> units, Set<String> pipelineReplacing) {
        List<Verdict> verdicts = new ArrayList<>();
        java.util.Map<String, Integer> landing = new java.util.HashMap<>();
        for (Subject each : units) {
            for (String key : each.landingKeys()) {
                landing.merge(key, 1, Integer::sum);
            }
        }
        for (Subject each : units) {
            if (!isRenderUnit(each, pipelineReplacing)) {
                verdicts.add(new Verdict(each.unitId(), false, List.of()));
                continue;
            }
            List<String> risks = new ArrayList<>();
            if (!each.threadEntryReferenced()) {
                risks.add(PlanCodes.RENDER_THREAD_AFFINITY_UNPROVEN + " render=1 unit=" + each.unitId()
                        + " targets=" + each.targetClassNames()
                        + " —— 目标不在渲染线程入口名单里（名单 = RenderSystem 的 "
                        + THREAD_ENTRY_MEMBERS.size() + " 个断言/初始化方法），无法证明只在渲染线程被调用");
            }
            if (each.initializerTouching()) {
                risks.add(PlanCodes.RENDER_INIT_ORDER_UNPROVEN + " render=1 unit=" + each.unitId()
                        + " —— 新增成员可能被 <clinit> 触发，而渲染管线的建立时序我们没有可证明的证据");
            }
            for (String key : each.landingKeys()) {
                if (landing.getOrDefault(key, 0) > 1) {
                    risks.add(PlanCodes.RENDER_HOOK_ORDER_UNDECIDED + " render=1 unit=" + each.unitId()
                            + " landing=" + key + " —— 同一渲染落点有多条注入且未声明优先级，先后无法定序");
                }
            }
            verdicts.add(new Verdict(each.unitId(), true, risks));
        }
        return verdicts;
    }

    /**
     * 渲染单元判据：**自身就是替换渲染管线的那个模组**、或目标落在渲染包前缀、或它声明提供替换者的 id。
     *
     * <p>第一条不能省：{@code provides} 的语义是「我实现了别人的 id」，而 sodium / iris 替换的是**自己**
     * ——它们在 {@code fabric.mod.json} 里根本不写 {@code provides}（实测两件都是 {@code provides=None}）。
     * 只看 {@code provides} 会让这条判据在真实制品上恒假，那时「替换管线的单元也算渲染单元」从未生效过。
     */
    static boolean isRenderUnit(Subject each, Set<String> pipelineReplacing) {
        if (pipelineReplacing.contains(each.unitId())) {
            return true;
        }
        for (String target : each.targetClassNames()) {
            for (String prefix : RENDER_PREFIXES) {
                if (target.startsWith(prefix)) {
                    return true;
                }
            }
        }
        for (String provided : each.provides()) {
            if (pipelineReplacing.contains(provided)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 摘要固定那一行：**必须报真实的规模，不许写死一个数**。
     *
     * <p>格式按批下来的口径：{@code render-entry-list coverage=known-only classes=<实测> entry-members=6 source=<实测来源>}。
     * {@code classes} 是本轮判据实际认得的渲染类数（allowlist 大小），{@code source} 是它的来源；
     * 覆盖不全就写在 coverage=known-only 这一格上，不靠文字补充。
     */
    public static String coverageLine(int allowlistClasses, String source, int renderUnits) {
        return "render-entry-list coverage=known-only classes=" + allowlistClasses
                + " entry-members=" + THREAD_ENTRY_MEMBERS.size()
                + " source=" + source
                + " render-units=" + renderUnits;
    }

    /** 一个类的名字是否落在渲染包前缀（调用方传进来的必须是 mojmap 名或明文名）。 */
    public static boolean isRenderClassName(String className) {
        for (String prefix : RENDER_PREFIXES) {
            if (className.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}
