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


    /** 目标类本身不在宿主里，这条计划不执行。 */
    public static final String TARGET_CLASS_ABSENT = "TARGET_CLASS_ABSENT";

    /** 目标由平台（JDK / 运行时）提供，我们不注入它——记一条，免得看起来像漏做。 */
    public static final String TARGET_PROVIDED_BY_PLATFORM = "TARGET_PROVIDED_BY_PLATFORM";

    /** 可选目标缺席（{@code required=false}）：按上游语义继续，留一条痕供玩家知情。 */
    public static final String SKIPPED_OPTIONAL_TARGET = "SKIPPED_OPTIONAL_TARGET";

    /**
     * 注入点/参数选择器解析出来了，但那个写法的处理我们还没实现：声明没生效。
     *
     * <p>来源是 {@code ArgParseResult.Accepted.gaps()}——它现在**零消费方**，于是那批「模组加载了、
     * 但声明的参数没有生效」在启动摘要里一个字都不出现，正是我们禁止的「静默少做」。
     * 它是台账码：一条注入点没按原样执行，制品照常加载，不参与判决。
     */
    public static final String ARG_SELECTOR_UNIMPLEMENTED = "ARG_SELECTOR_UNIMPLEMENTED";

    /** 处理器方法在混入类里不存在，注入无从落地。 */
    public static final String HANDLER_ABSENT = "HANDLER_ABSENT";

    /** 处理器的 owner 类拿不到（未加载或不在制品里）。 */
    public static final String HANDLER_OWNER_UNAVAILABLE = "HANDLER_OWNER_UNAVAILABLE";

    /** 同一条落点被两条计划写到：后到的这条不覆盖前一条，记一条。 */
    public static final String OVERWRITE_TARGET_ALREADY_REPLACED = "OVERWRITE_TARGET_ALREADY_REPLACED";

    /** 声明的匹配数要求（{@code require}）没达到：实际命中数少于要求。 */
    public static final String INJECTION_REQUIRE_COUNT_UNMET = "INJECTION_REQUIRE_COUNT_UNMET";

    /**
     * 注入点一处都没匹配，而模组没有声明 {@code require}（上游缺省 0 = 宽容放行）。
     *
     * <p>按上游语义这是**合法结局**，不是失败：它照样要进台账并与「匹配上了」分开计数——否则一处注入
     * 静默没落地，报表里既不在「生效」也不在「拒绝」，只在「其它」。
     */
    public static final String INJECTION_ZERO_MATCH_TOLERATED = "INJECTION_ZERO_MATCH_TOLERATED";

    /**
     * {@code @ModifyArg} 一类参数变换在 v1 没实现：落点找到了，改写没有。
     *
     * <p>值从 {@link CapabilityGapCodes} 取，不在这里再写一份字面量：同一个码既要按台账打印、
     * 又要按缺口统计，两处各持一份字符串迟早分成两个值，那时报表会把它算成「未登记码」。
     */
    public static final String ARG_TRANSFORM_UNIMPLEMENTED =
            CapabilityGapCodes.Code.ARG_TRANSFORM_UNIMPLEMENTED.code();

    /** {@code @Shadow} 声明的成员在宿主里不存在。 */
    public static final String SHADOW_MEMBER_ABSENT = "SHADOW_MEMBER_ABSENT";

    public static final String INJECT_LANDING_CONFLICT = "INJECT_LANDING_CONFLICT";
    public static final String MEMBER_PROJECTION_UNAVAILABLE = "MEMBER_PROJECTION_UNAVAILABLE";
    public static final String HOST_BYTES_INDEX_SKELETON = "HOST_BYTES_INDEX_SKELETON";
    public static final String INJECT_PLAN_UNRESOLVED_AT_ARBITRATION = "INJECT_PLAN_UNRESOLVED_AT_ARBITRATION";
    public static final String INJECTION_CLASS_ROLLED_BACK = "INJECTION_CLASS_ROLLED_BACK";
    public static final String INJECTION_ALLOW_COUNT_EXCEEDED = "INJECTION_ALLOW_COUNT_EXCEEDED";
    public static final String INJECTION_EXPECT_COUNT_MISMATCH = "INJECTION_EXPECT_COUNT_MISMATCH";
    public static final String CLIENT_RENDER_TYPE_PATCH_ABSENT = "CLIENT_RENDER_TYPE_PATCH_ABSENT";
    public static final String ARG_SELECTOR_SHAPE_UNIMPLEMENTED = "ARG_SELECTOR_SHAPE_UNIMPLEMENTED";
    public static final String ARG_SELECTOR_WITHOUT_DESCRIPTOR = "ARG_SELECTOR_WITHOUT_DESCRIPTOR";
    public static final String ARG_AT_TARGET_SHAPE_UNIMPLEMENTED = "ARG_AT_TARGET_SHAPE_UNIMPLEMENTED";
    public static final String ARG_AT_TARGET_WITHOUT_DESCRIPTOR = "ARG_AT_TARGET_WITHOUT_DESCRIPTOR";
    public static final String SELECTOR_SHAPE_UNIMPLEMENTED = "SELECTOR_SHAPE_UNIMPLEMENTED";
    public static final String ACCESSOR_FIELD_ABSENT = "ACCESSOR_FIELD_ABSENT";
    public static final String ACCESSOR_FIELD_DESCRIPTOR_MISMATCH = "ACCESSOR_FIELD_DESCRIPTOR_MISMATCH";
    public static final String ACCESSOR_STATIC_MISMATCH = "ACCESSOR_STATIC_MISMATCH";
    public static final String GENERATED_MEMBER_SKIPPED = "GENERATED_MEMBER_SKIPPED";
    public static final String INVOKER_METHOD_ABSENT = "INVOKER_METHOD_ABSENT";
    public static final String INVOKER_METHOD_DESCRIPTOR_MISMATCH = "INVOKER_METHOD_DESCRIPTOR_MISMATCH";
    public static final String INVOKER_STATIC_MISMATCH = "INVOKER_STATIC_MISMATCH";
    public static final String INVOKER_TARGET_ABSTRACT = "INVOKER_TARGET_ABSTRACT";
    public static final String INVOKER_FACTORY_SHAPE_UNSUPPORTED = "INVOKER_FACTORY_SHAPE_UNSUPPORTED";
    public static final String GENERATED_MEMBER_EXISTS = "GENERATED_MEMBER_EXISTS";
    public static final String GROUP_MIN_UNMET = "GROUP_MIN_UNMET";
    public static final String GROUP_MAX_EXCEEDED = "GROUP_MAX_EXCEEDED";

    /** 全部台账码，顺序固定；{@link #all()} 与 {@link #tryOf(String)} 都读这一份。 */
    private static final Map<String, String> DESCRIPTIONS = descriptions();

    private LedgerCodes() {}

    private static Map<String, String> descriptions() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put(TARGET_MEMBER_AMBIGUOUS, "目标成员命中多条，无法判定落点");
        map.put(TARGET_MEMBER_UNRESOLVED, "目标成员在宿主里找不到");
        map.put(TARGET_OVERRIDE_AMBIGUOUS, "覆写归位命中多条父实现");
        map.put(TARGET_CLASS_ABSENT, "目标类不在宿主里");
        map.put(TARGET_PROVIDED_BY_PLATFORM, "目标由平台提供，我们不注入");
        map.put(SKIPPED_OPTIONAL_TARGET, "可选目标缺席，按上游语义跳过");
        map.put(ARG_SELECTOR_UNIMPLEMENTED, "参数选择器写法未实现，这条声明没生效");
        map.put(HANDLER_ABSENT, "处理器方法不存在");
        map.put(HANDLER_OWNER_UNAVAILABLE, "处理器 owner 类拿不到");
        map.put(OVERWRITE_TARGET_ALREADY_REPLACED, "同一落点已被另一条计划写过");
        map.put(INJECTION_REQUIRE_COUNT_UNMET, "匹配数没达到 require");
        map.put(INJECTION_ZERO_MATCH_TOLERATED, "注入点一处都没匹配，而模组没有声明 require（上游缺省 0）：按上游语义放行，"
                + "但这个注入点确实没有生效");
        map.put(ARG_TRANSFORM_UNIMPLEMENTED, "参数变换在 v1 未实现");
        map.put(SHADOW_MEMBER_ABSENT, "@Shadow 声明的成员不存在");
        map.put(INJECT_LANDING_CONFLICT, "两条 {@code @Redirect} 落在**同一个落点**上（身份键全同）");
        map.put(MEMBER_PROJECTION_UNAVAILABLE, "成员选择器是 SRG 名，而成员级投影没给出宿主命名空间里的对照");
        map.put(HOST_BYTES_INDEX_SKELETON, "目标类的字节是「索引骨架」：只保签名与成员表，方法没有 Code 属性");
        map.put(INJECT_PLAN_UNRESOLVED_AT_ARBITRATION, "走到落点仲裁时，这条计划还没有目标描述符");
        map.put(INJECTION_CLASS_ROLLED_BACK, "这一条本来已经写出字节，但同一个类里另一条注入的要求没满足，整类回退，字节被丢弃");
        map.put(INJECTION_ALLOW_COUNT_EXCEEDED, "注解用 {@code allow} 允许的匹配处数被超过（上游 javadoc：「至多这么多处注入点」）");
        map.put(INJECTION_EXPECT_COUNT_MISMATCH, "注解用 {@code expect} 断言的匹配处数对不上（上游 javadoc：「断言此处应当有几次匹配」）");
        map.put(CLIENT_RENDER_TYPE_PATCH_ABSENT, "Forge 补丁形态的静态成员没能追加到原版类上");
        map.put(ARG_SELECTOR_SHAPE_UNIMPLEMENTED, "实参族注解的选择器是合法形态（带量词或正则，{@code name*}、{@code /pattern/}），");
        map.put(ARG_SELECTOR_WITHOUT_DESCRIPTOR, "实参族注解的选择器是合法的不带描述符形态（{@code tick}、{@code <init>}、{@code Owne");
        map.put(ARG_AT_TARGET_SHAPE_UNIMPLEMENTED, "实参族注解的 {@code @At(target=…)} 是合法形态（带量词或正则，{@code name*}、{@co");
        map.put(ARG_AT_TARGET_WITHOUT_DESCRIPTOR, "实参族注解的 {@code @At(target=…)} 是合法的不带描述符形态（{@code mix}、{@code ");
        map.put(SELECTOR_SHAPE_UNIMPLEMENTED, "选择器是合法的量词/正则形态（{@code name*}、{@code name+}、{@code *}、{@code ");
        map.put(ACCESSOR_FIELD_ABSENT, "{@code @Accessor} 的目标类自己没有声明这个字段（上游只在目标类自身的成员表里找）");
        map.put(ACCESSOR_FIELD_DESCRIPTOR_MISMATCH, "{@code @Accessor} 的目标字段名字在、描述符不同；定位口径是名字 + 描述符，不按名字单独匹配");
        map.put(ACCESSOR_STATIC_MISMATCH, "{@code @Accessor} 的处理器是 static，而目标字段是实例字段（上游 {@code checkMod");
        map.put(GENERATED_MEMBER_SKIPPED, "生成式成员的桥方法没有写入：目标类已经声明了同名同描述符的方法，接口已被既有成员满足");
        map.put(INVOKER_METHOD_ABSENT, "{@code @Invoker} 的目标类自己没有声明这个目标方法");
        map.put(INVOKER_METHOD_DESCRIPTOR_MISMATCH, "{@code @Invoker} 的目标方法名字在、描述符不同；转发要求描述符逐字一致");
        map.put(INVOKER_STATIC_MISMATCH, "{@code @Invoker} 的处理器是 static，而目标方法是实例方法（上游 {@code checkModi");
        map.put(INVOKER_TARGET_ABSTRACT, "{@code @Invoker} 的目标方法是 abstract：目标类自己不提供可调用的落点");
        map.put(INVOKER_FACTORY_SHAPE_UNSUPPORTED, "{@code @Invoker} 指向构造器，但处理器不是 static，或返回值不是目标类类型");
        map.put(GENERATED_MEMBER_EXISTS, "要生成的桥方法与目标类既有成员同名同描述符：不覆盖既有成员");
        map.put(GROUP_MIN_UNMET, "{@code @Group} 要求组内至少落成 N 处，实际不足（上游 {@code InjectorGroupInfo");
        map.put(GROUP_MAX_EXCEEDED, "{@code @Group} 允许组内至多落成 N 处，实际超出（上游同方法的 {@code total > max} ");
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
