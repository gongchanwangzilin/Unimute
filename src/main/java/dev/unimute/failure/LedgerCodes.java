package dev.unimute.failure;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 注入台账码：**第三族**——既不进通过率分母，也不进 {@link RefusalTally}。
 *
 * <p>为什么必须是第三族，而不是塞进前两族里近的那个：
 *
 * <ul>
 *   <li>{@link Refusals} 管的是<b>制品级拒绝</b>：一条下来整件制品不加载，它进 tally 的桶，而通过率的
 *       分母就是那些桶。台账码恰恰相反——一件制品可以同时有很多条，制品照常加载。</li>
 *   <li>{@link EventCodes} 管的是<b>记账事件</b>：我们看见了、做了判断，但不是失败（比如忽略一个加载器桩）。
 *       台账码多数是失败：某条注入点没落地、某个处理器找不到。把它记成事件，启动摘要里那句
 *       「我们放弃了什么」就会少掉真正的放弃。</li>
 * </ul>
 *
 * <p>所以第三族的定义是：<b>一条注入计划没按原样执行的原因</b>。它逐条出现在注入台账里，
 * 汇进启动摘要的「本次加载我们放弃了什么」，<b>不参与判决</b>。
 *
 * <p>三条硬规矩，写给下一个新增台账码的人：
 *
 * <ol>
 *   <li>产出侧引用这里的常量，<b>不许写裸字符串</b>：裸串在报表聚合里会被算成「未登记码」，
 *       一条真实的放弃就这么消失在「其它」里；</li>
 *   <li>登记一个码就要有一个产出点，新增产出点就要登记——只有一边的码不是契约，是注释；</li>
 *   <li>比对侧（台账汇总、启动摘要）也只认这里的集合，别在别处再抄一份名单。</li>
 * </ol>
 */
public final class LedgerCodes {

    /** 目标成员解析不出唯一落点（名字+描述符命中多条），这条计划不执行。 */
    public static final String TARGET_MEMBER_AMBIGUOUS = "TARGET_MEMBER_AMBIGUOUS";

    /** 目标成员在宿主里找不到（名字+描述符都不命中），这条计划不执行。 */
    public static final String TARGET_MEMBER_UNRESOLVED = "TARGET_MEMBER_UNRESOLVED";

    /** 覆写归位时命中多条可覆盖的父实现，无法判断打哪一条。 */
    public static final String TARGET_OVERRIDE_AMBIGUOUS = "TARGET_OVERRIDE_AMBIGUOUS";

    /**
     * 多候选选不出唯一，而且**不是**能用上游那条宽松规则处理掉的情形。
     *
     * <p>上游在「裸名 + 多候选 + 无描述符」时取第一条并留痕（我们记
     * {@code MIXIN_TARGET_FIRST_CANDIDATE_CHOSEN}），那条写法**不算歧义**。只有这条规则覆盖不到的残渣
     * 才落到本码：候选都合法、都有描述符、没有一条能被判为唯一。
     *
     * <p>为什么是台账码而不是缺口码：歧义来自模组的声明形态，不是我们没实现什么；它也不该进判决——
     * 一件制品不会因为一处注入点有歧义就整件被拒。按上面的规矩，它逐条进注入台账、进启动摘要的
     * 「本次放弃了什么」，让人知情。
     */
    public static final String INJECT_TARGET_AMBIGUOUS = "INJECT_TARGET_AMBIGUOUS";

    /** 目标类本身不在宿主里，这条计划不执行。 */
    public static final String TARGET_CLASS_ABSENT = "TARGET_CLASS_ABSENT";

    /** 目标由平台（JDK / 运行时）提供，我们不注入它——记一条，免得看起来像漏做。 */
    public static final String TARGET_PROVIDED_BY_PLATFORM = "TARGET_PROVIDED_BY_PLATFORM";

    /** 可选目标缺席（{@code required=false}）：按上游语义继续，留一条痕供玩家知情。 */
    public static final String SKIPPED_OPTIONAL_TARGET = "SKIPPED_OPTIONAL_TARGET";

    /** 处理器方法在混入类里不存在，注入无从落地。 */
    public static final String HANDLER_ABSENT = "HANDLER_ABSENT";

    /** 处理器的 owner 类拿不到（未加载或不在制品里）。 */
    public static final String HANDLER_OWNER_UNAVAILABLE = "HANDLER_OWNER_UNAVAILABLE";

    /** 同一条落点被两条计划写到：后到的这条不覆盖前一条，记一条。 */
    public static final String OVERWRITE_TARGET_ALREADY_REPLACED = "OVERWRITE_TARGET_ALREADY_REPLACED";

    /** 声明的匹配数要求（{@code require}）没达到：实际命中数少于要求。 */
    public static final String INJECTION_REQUIRE_COUNT_UNMET = "INJECTION_REQUIRE_COUNT_UNMET";

    /** {@code @ModifyArg} 一类参数变换在 v1 没实现：落点找到了，改写没有。 */
    public static final String ARG_TRANSFORM_UNIMPLEMENTED = "ARG_TRANSFORM_UNIMPLEMENTED";

    /** {@code @Shadow} 声明的成员在宿主里不存在。 */
    public static final String SHADOW_MEMBER_ABSENT = "SHADOW_MEMBER_ABSENT";

    /** 全部台账码，顺序固定；{@link #all()} 与 {@link #tryOf(String)} 都读这一份。 */
    private static final Map<String, String> DESCRIPTIONS = descriptions();

    private LedgerCodes() {}

    private static Map<String, String> descriptions() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put(TARGET_MEMBER_AMBIGUOUS, "目标成员命中多条，无法判定落点");
        map.put(TARGET_MEMBER_UNRESOLVED, "目标成员在宿主里找不到");
        map.put(TARGET_OVERRIDE_AMBIGUOUS, "覆写归位命中多条父实现");
        map.put(INJECT_TARGET_AMBIGUOUS, "多候选都合法、无一唯一，这条计划不执行");
        map.put(TARGET_CLASS_ABSENT, "目标类不在宿主里");
        map.put(TARGET_PROVIDED_BY_PLATFORM, "目标由平台提供，我们不注入");
        map.put(SKIPPED_OPTIONAL_TARGET, "可选目标缺席，按上游语义跳过");
        map.put(HANDLER_ABSENT, "处理器方法不存在");
        map.put(HANDLER_OWNER_UNAVAILABLE, "处理器 owner 类拿不到");
        map.put(OVERWRITE_TARGET_ALREADY_REPLACED, "同一落点已被另一条计划写过");
        map.put(INJECTION_REQUIRE_COUNT_UNMET, "匹配数没达到 require");
        map.put(ARG_TRANSFORM_UNIMPLEMENTED, "参数变换在 v1 未实现");
        map.put(SHADOW_MEMBER_ABSENT, "@Shadow 声明的成员不存在");
        return Map.copyOf(map);
    }

    /** 全部台账码（不可变，顺序与声明一致）。 */
    public static List<String> all() {
        return List.copyOf(DESCRIPTIONS.keySet());
    }

    /**
     * 这个码是不是**台账码**（既不是制品级拒绝码，也不是记账事件码）。
     *
     * <p>统计与摘要都该问它：台账码出现在 {@link RefusalTally} 的桶里就是记账错了——
     * 一件制品不会因为一条注入点没落地就整件被拒。
     */
    public static boolean isLedgerCode(String code) {
        return code != null && DESCRIPTIONS.containsKey(code);
    }

    /** 该码的一句人话说明；未知码返回空（不猜）。 */
    public static Optional<String> describe(String code) {
        return Optional.ofNullable(code).map(DESCRIPTIONS::get);
    }
}
