package dev.unimute.failure;

import java.util.LinkedHashMap;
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

    /** 处理器方法在混入类里不存在，注入无从落地。 */
    public static final String HANDLER_ABSENT = "HANDLER_ABSENT";

    /** 处理器的 owner 类拿不到（未加载或不在制品里）。 */
    public static final String HANDLER_OWNER_UNAVAILABLE = "HANDLER_OWNER_UNAVAILABLE";

    /** 同一条落点被两条计划写到：后到的这条不覆盖前一条，记一条。 */
    public static final String OVERWRITE_TARGET_ALREADY_REPLACED = "OVERWRITE_TARGET_ALREADY_REPLACED";

    /** 声明的匹配数要求（{@code require}）没达到：实际命中数少于要求。 */
    public static final String INJECTION_REQUIRE_COUNT_UNMET = "INJECTION_REQUIRE_COUNT_UNMET";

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

    /**
     * 补丁成员在 donor 里**同名但描述符不一致**（命名空间没投影）。
     *
     * <p>与「donor 里没有这个成员」必须分开：后者是「按名字+描述符确实找不到」（生产端的数据缺失），
     * 前者是「名字在、描述符还是 mojmap 写法」——我们自己没有把描述符投影到 intermediary。
     * 合成一个码的后果是归因永远指向数据缺失，而我们照着「补数据」修也修不好。
     */
    public static final String DONOR_MEMBER_SHAPE_MISMATCH = "DONOR_MEMBER_SHAPE_MISMATCH";

    /**
     * 垫片的 {@code IModInfo} 面上还有成员没实现（{@code getConfig}、{@code getUpdateJSONURL}、
     * {@code getOrdering} 这类我们还没读的项）。
     *
     * <p>它说的是**我们没读**，不是「模组没写」——所以一个个成员逐条抛并带码，而不是回落到
     * {@code Optional.empty()} / 空 {@code Map}：那几个在 {@code mods.toml} 里都是作者写下的真值，
     * 拿它们冒充「作者没写」会让模组按错的分支走，症状落在作者头上。
     */
    public static final String MODINFO_UNIMPLEMENTED = "MODINFO_UNIMPLEMENTED";

    /** 依赖声明的版本范围串读不懂：它指向转换产物里那条范围，不是「没有限制」。 */
    public static final String MODINFO_DEPENDENCY_RANGE_UNREADABLE = "MODINFO_DEPENDENCY_RANGE_UNREADABLE";

    /**
     * 中间表示的 {@code umirVersion} 不在已知集合里（现在认识 1.0.0 与 2.0.0）。
     *
     * <p>它是**能力边界**，不是「文档坏了」：坏文档在取版本那一步就抛（字段缺失/不是字符串），
     * 到这一步说明版本读得出来、只是我们不认。两者若共用一个结局，报表里就分不清「我们没实现那一版」
     * 与「调用方给了坏输入」——前者是债，后者是 bug。
     */
    public static final String UMIR_VERSION_UNSUPPORTED = "UMIR_VERSION_UNSUPPORTED";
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

    // ---- 注解读不成计划：inject/InjectionRejectionCode 的全集 ----
    // 说明只写在 descriptions() 里一处：常量与标签各持一份，改名一次就会静默分叉。
    public static final String UNREADABLE_CLASS = "UNREADABLE_CLASS";
    public static final String MIXIN_ANNOTATION_MISSING = "MIXIN_ANNOTATION_MISSING";
    public static final String MIXIN_TARGETS_MISSING = "MIXIN_TARGETS_MISSING";
    public static final String UNMAPPED_ANNOTATION = "UNMAPPED_ANNOTATION";
    public static final String SELECTOR_MISSING = "SELECTOR_MISSING";
    public static final String SELECTOR_WITHOUT_DESCRIPTOR = "SELECTOR_WITHOUT_DESCRIPTOR";
    public static final String SELECTOR_MALFORMED = "SELECTOR_MALFORMED";
    public static final String AT_MISSING = "AT_MISSING";
    public static final String AT_KIND_UNKNOWN = "AT_KIND_UNKNOWN";
    public static final String AT_CUSTOM_INJECTION_POINT_UNSUPPORTED = "AT_CUSTOM_INJECTION_POINT_UNSUPPORTED";
    public static final String AT_SLICE_SELECTION_UNSUPPORTED = "AT_SLICE_SELECTION_UNSUPPORTED";
    public static final String SLICE_ARRAY_UNSUPPORTED = "SLICE_ARRAY_UNSUPPORTED";
    public static final String AT_KIND_UNSUPPORTED = "AT_KIND_UNSUPPORTED";
    public static final String AT_TARGET_MISSING = "AT_TARGET_MISSING";
    public static final String AT_TARGET_MALFORMED = "AT_TARGET_MALFORMED";
    public static final String AT_TARGET_UNEXPECTED = "AT_TARGET_UNEXPECTED";
    public static final String AT_ELEMENT_UNSUPPORTED = "AT_ELEMENT_UNSUPPORTED";
    public static final String ELEMENT_UNSUPPORTED = "ELEMENT_UNSUPPORTED";
    public static final String ACCESSOR_FIELD_MISSING = "ACCESSOR_FIELD_MISSING";
    public static final String ACCESSOR_SHAPE_UNSUPPORTED = "ACCESSOR_SHAPE_UNSUPPORTED";
    public static final String AT_CONSTANT_DISCRIMINATOR_MISSING = "AT_CONSTANT_DISCRIMINATOR_MISSING";
    public static final String CONSTANT_DISCRIMINATOR_CONFLICT = "CONSTANT_DISCRIMINATOR_CONFLICT";
    public static final String CONSTANT_ZERO_CONDITION_UNSUPPORTED = "CONSTANT_ZERO_CONDITION_UNSUPPORTED";
    public static final String INVOKER_TARGET_NAME_MISSING = "INVOKER_TARGET_NAME_MISSING";
    public static final String GROUP_CONSTRAINT_INVALID = "GROUP_CONSTRAINT_INVALID";
    public static final String SLICE_ELEMENT_UNSUPPORTED = "SLICE_ELEMENT_UNSUPPORTED";
    public static final String TARGET_CLASS_NOT_IN_VERSION = "TARGET_CLASS_NOT_IN_VERSION";
    public static final String TARGET_CLASS_NOT_INDEXED = "TARGET_CLASS_NOT_INDEXED";
    public static final String TARGET_METHOD_ABSENT = "TARGET_METHOD_ABSENT";

    // ---- 计划没落进字节码：inject/injectAt/TransformRejectionCode 的全集（与上一族同名的码不重复声明）----
    public static final String HOST_UNREADABLE = "HOST_UNREADABLE";
    public static final String TARGET_CLASS_MISMATCH = "TARGET_CLASS_MISMATCH";
    public static final String TARGET_METHOD_ABSENT_IN_CLASS = "TARGET_METHOD_ABSENT_IN_CLASS";
    public static final String KIND_UNSUPPORTED = "KIND_UNSUPPORTED";
    public static final String AT_TARGET_ABSENT_IN_METHOD = "AT_TARGET_ABSENT_IN_METHOD";
    public static final String SLICE_ENDPOINT_UNMATCHED = "SLICE_ENDPOINT_UNMATCHED";
    public static final String INJECT_HEAD_IN_CONSTRUCTOR_UNSUPPORTED = "INJECT_HEAD_IN_CONSTRUCTOR_UNSUPPORTED";
    public static final String SLICE_ENDPOINT_NOT_UNIQUE = "SLICE_ENDPOINT_NOT_UNIQUE";
    public static final String SLICE_REVERSED = "SLICE_REVERSED";
    public static final String INJECT_OUTPUT_BYTECODE_INVALID = "INJECT_OUTPUT_BYTECODE_INVALID";

    /**
     * 目标类的<b>原始字节</b>本身就通不过校验器：栈不平衡、执行会落到方法尾外——改之前就是坏的。
     *
     * <p>与 {@link #INJECT_OUTPUT_BYTECODE_INVALID} <b>并列且语义相反</b>，两者不许合成一句：
     * 那一条说「我们的改写把字节写坏了」，责任在我们；这一条说「我们拿到它的时候它已经坏了」，
     * 要改的是制品自己的字节。合成一句的后果是同一句「我们把它改坏了」被用在一个相反的事实上——
     * 玩家会以为是加载器坏了，而实际是制品的问题，且最该修的人（模组作者）永远看不到这条。
     *
     * <p>归因 {@code MOD_DEFECT}。判它是哪一档的正面证据是「改写前对输入做过一次校验、那一次就没过」，
     * 不是「输出校验失败」——后者分不出是谁写坏的。
     */
    public static final String INJECT_INPUT_BYTECODE_INVALID = "INJECT_INPUT_BYTECODE_INVALID";
    public static final String INJECT_HANDLER_PARAMETERS_MISMATCH = "INJECT_HANDLER_PARAMETERS_MISMATCH";
    public static final String INJECT_CAPTURE_SLOT_REWRITTEN = "INJECT_CAPTURE_SLOT_REWRITTEN";
    public static final String INJECT_LOCALS_WITHOUT_LVT = "INJECT_LOCALS_WITHOUT_LVT";
    public static final String INJECT_LOCALS_SIGNATURE_UNMATCHED = "INJECT_LOCALS_SIGNATURE_UNMATCHED";
    public static final String INJECT_LOCALS_EMPTY_FRAME = "INJECT_LOCALS_EMPTY_FRAME";
    public static final String INJECT_LOCALS_PRINT_ONLY = "INJECT_LOCALS_PRINT_ONLY";
    public static final String HANDLER_NOT_STATIC = "HANDLER_NOT_STATIC";
    public static final String HANDLER_NOT_ACCESSIBLE = "HANDLER_NOT_ACCESSIBLE";
    public static final String INJECT_HANDLER_SHAPE_UNSUPPORTED = "INJECT_HANDLER_SHAPE_UNSUPPORTED";
    public static final String FRAME_HIERARCHY_UNRESOLVED = "FRAME_HIERARCHY_UNRESOLVED";
    public static final String CANCELLABLE_RETURN_VALUE_UNSUPPORTED = "CANCELLABLE_RETURN_VALUE_UNSUPPORTED";
    public static final String REDIRECT_AT_KIND_UNSUPPORTED = "REDIRECT_AT_KIND_UNSUPPORTED";
    public static final String INSTANCE_HANDLER_IN_STATIC_TARGET = "INSTANCE_HANDLER_IN_STATIC_TARGET";
    public static final String CONSTANT_HANDLER_SHAPE_UNSUPPORTED = "CONSTANT_HANDLER_SHAPE_UNSUPPORTED";
    public static final String CONSTANT_HANDLER_CAPTURE_MISMATCH = "CONSTANT_HANDLER_CAPTURE_MISMATCH";
    public static final String CONSTANT_INSTANCEOF_HANDLER_UNSUPPORTED = "CONSTANT_INSTANCEOF_HANDLER_UNSUPPORTED";
    public static final String CONSTANT_POINT_UNSUPPORTED = "CONSTANT_POINT_UNSUPPORTED";
    public static final String REDIRECT_INIT_UNSUPPORTED = "REDIRECT_INIT_UNSUPPORTED";
    public static final String REDIRECT_HANDLER_DESCRIPTOR_MISMATCH = "REDIRECT_HANDLER_DESCRIPTOR_MISMATCH";
    public static final String HANDLER_COERCION_UNSUPPORTED = "HANDLER_COERCION_UNSUPPORTED";
    public static final String REDIRECT_REQUIRE_UNMET = "REDIRECT_REQUIRE_UNMET";
    public static final String REDIRECT_EXPECT_MISMATCH = "REDIRECT_EXPECT_MISMATCH";
    public static final String REDIRECT_HANDLER_CAPTURE_MISMATCH = "REDIRECT_HANDLER_CAPTURE_MISMATCH";
    public static final String ARG_POINT_UNMATCHED = "ARG_POINT_UNMATCHED";
    public static final String ARG_HANDLER_NOT_STATIC = "ARG_HANDLER_NOT_STATIC";
    public static final String ARG_INSTANCE_HANDLER_UNIMPLEMENTED = "ARG_INSTANCE_HANDLER_UNIMPLEMENTED";
    public static final String ARG_HANDLER_DESCRIPTOR_MISMATCH = "ARG_HANDLER_DESCRIPTOR_MISMATCH";
    public static final String MERGE_CLASS_TABLE_UNREADABLE = "MERGE_CLASS_TABLE_UNREADABLE";
    public static final String OVERWRITE_HANDLER_SIGNATURE_MISMATCH = "OVERWRITE_HANDLER_SIGNATURE_MISMATCH";
    public static final String OVERWRITE_SHADOW_MEMBER_ABSENT = "OVERWRITE_SHADOW_MEMBER_ABSENT";
    public static final String OVERWRITE_SUPER_CALL_UNSUPPORTED = "OVERWRITE_SUPER_CALL_UNSUPPORTED";
    public static final String MERGE_MIXIN_UNREADABLE = "MERGE_MIXIN_UNREADABLE";
    public static final String MERGE_SHADOW_MEMBER_ABSENT = "MERGE_SHADOW_MEMBER_ABSENT";
    public static final String MERGE_MEMBER_ABSENT = "MERGE_MEMBER_ABSENT";
    public static final String MERGE_SELF_TYPE_REFERENCE = "MERGE_SELF_TYPE_REFERENCE";
    public static final String MERGE_INSTANCE_HANDLER_IN_STATIC_METHOD = "MERGE_INSTANCE_HANDLER_IN_STATIC_METHOD";

    /**
     * 校验器判不了这份改写：它拿到的类表里没有这条方法引用到的类型。
     *
     * <p>与 {@code INJECT_OUTPUT_BYTECODE_INVALID} 分开放：那个码说「我们的改写把字节写坏了」，
     * 这条说「我们没把类型交给校验器」。修复动作不同（改变换 vs 补类表），读的人也不同。
     */
    public static final String INJECTION_OUTPUT_UNVERIFIABLE_TYPE_ABSENT = "INJECTION_OUTPUT_UNVERIFIABLE_TYPE_ABSENT";

    /**
     * 同一落点上两条 {@code @Redirect}，而<b>我们判不出它们的载荷是不是同一份注入</b>。
     *
     * <p><b>它是缺口码，不是拒绝码</b>：这条注入确实没生效（先到的那份照常生效），归我方债——
     * 进 gaps 栏、判决 {@code PARTIALLY_EFFECTIVE}、{@code --strict} 才中止；<b>不进拒绝分母</b>，
     * 也不许记成「模组冲突」。字面量从 {@link CapabilityGapCodes} 取，不在这里再写一份：
     * 同一个码既要按台账打印、又要按缺口统计，两处各持一份迟早分成两个值。
     */
    public static final String MIXIN_LANDING_EQUIVALENCE_UNPROVEN =
            CapabilityGapCodes.Code.MIXIN_LANDING_EQUIVALENCE_UNPROVEN.code();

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
        map.put(HANDLER_ABSENT, "处理器方法不存在");
        map.put(HANDLER_OWNER_UNAVAILABLE, "处理器 owner 类拿不到");
        map.put(OVERWRITE_TARGET_ALREADY_REPLACED, "同一落点已被另一条计划写过");
        map.put(INJECTION_REQUIRE_COUNT_UNMET, "匹配数没达到 require");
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
        map.put(DONOR_MEMBER_SHAPE_MISMATCH, "补丁成员在 donor 里同名但描述符不一致（命名空间未投影）");
        map.put(MODINFO_UNIMPLEMENTED, "垫片的 IModInfo 面还有成员未实现：这是我们没读那一项，不是模组没写");
        map.put(MODINFO_DEPENDENCY_RANGE_UNREADABLE, "依赖的版本范围串读不懂（指向转换产物里那条范围，不是「没有限制」）");
        map.put(UMIR_VERSION_UNSUPPORTED, "这份中间表示的版本我们不认识：不猜它属于哪一版，也不降级到最像的那份 schema");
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

    // 台账码全表：上面两族逐条登记在这里，报表按码聚合时只认这一份。
        map.put(UNREADABLE_CLASS, "混入类的字节我们读不动（ASM 解析失败），这个类里声明的注入一条都没被看见");
        map.put(MIXIN_ANNOTATION_MISSING, "类上没有 @Mixin，注入目标类无从确定，这个类里的声明全部放弃");
        map.put(MIXIN_TARGETS_MISSING, "@Mixin 既没写 value 也没写 targets，不知道要改哪个类");
        map.put(UNMAPPED_ANNOTATION, "出现我们没有解析器的注入注解（类级/字段级/方法级），这条声明不生效");
        map.put(SELECTOR_MISSING, "注入注解没写 method，不知道该注入哪个方法；不推断默认值");
        map.put(SELECTOR_WITHOUT_DESCRIPTOR, "方法选择器只给了名字没给描述符（如 tick）：上游按名字匹配全部重载，我们的落点只有一维，这条不注入");
        map.put(SELECTOR_MALFORMED, "方法选择器的括号写法不合法（如 tick( 或 tick()），读不成名字加描述符");
        map.put(AT_MISSING, "注入注解没写 @At，变换层同样不替它猜 HEAD");
        map.put(AT_KIND_UNKNOWN, "@At 的值既不在注入点词表里也不像类名：多半是模组在自己的 Mixin 插件里注册的注入点，我们不执行模组插件，拿不到它的语义");
        map.put(AT_CUSTOM_INJECTION_POINT_UNSUPPORTED, "@At 直接写了自定义注入点的全限定类名：我们不实例化模组的注入点实现，这条不注入");
        map.put(AT_SLICE_SELECTION_UNSUPPORTED, "@At(slice=名字) 要在多条 @Slice 里按 id 挑一条，我们只承载单条，挑不中就不注入");
        map.put(SLICE_ARRAY_UNSUPPORTED, "注解上的 slice 写成了数组，我们只承载一条，分不清该按哪一段范围搜索");
        map.put(AT_KIND_UNSUPPORTED, "@At 的种类是已知的，但这条注解不接受它：拒绝，而不是挪到另一个注入点乱改");
        map.put(AT_TARGET_MISSING, "@At 的种类需要 target（要匹配的调用或字段），但没给");
        map.put(AT_TARGET_MALFORMED, "@At 的 target 不是 L<owner>;<name><descriptor> 形态，读不出要匹配哪条指令");
        map.put(AT_TARGET_UNEXPECTED, "@At 的种类不需要 target，却给了：两条来源互相矛盾，拒绝而不是替模组挑一条");
        map.put(AT_ELEMENT_UNSUPPORTED, "@At 上出现我们没解释的元素（shift / by / args / slice），这个注入点不按原样执行");
        map.put(ELEMENT_UNSUPPORTED, "注解上出现我们没解释的元素（例如 require 之外的某个写法、ModifyVariable 的 index），这条声明放弃");
        map.put(ACCESSOR_FIELD_MISSING, "@Accessor 既没写字段名，方法名也推不出目标字段");
        map.put(ACCESSOR_SHAPE_UNSUPPORTED, "@Accessor 的方法形状既不是 getter 也不是 setter");
        map.put(AT_CONSTANT_DISCRIMINATOR_MISSING, "@At(“CONSTANT”) 的 args 里一个常量判别式都没写，不知道要匹配哪个常量（上游此处硬失败）");
        map.put(CONSTANT_DISCRIMINATOR_CONFLICT, "@Constant 同时写了多个判别式，上游对此是硬失败，我们也拒绝");
        map.put(CONSTANT_ZERO_CONDITION_UNSUPPORTED, "@Constant(expandZeroConditions) 要求把隐式零比较当常量改写，这一版没实现");
        map.put(INVOKER_TARGET_NAME_MISSING, "@Invoker 既没写目标名，方法名也推不出目标名");
        map.put(GROUP_CONSTRAINT_INVALID, "@Group 的 min/max 写了 0 或其它负值：上游只把 -1 当没声明、其余直接抛，我们在解析期就拒绝");
        map.put(SLICE_ELEMENT_UNSUPPORTED, "@Slice 上出现我们没解释的元素，这段范围按原样给不出来");
        map.put(TARGET_CLASS_NOT_IN_VERSION, "类名翻译之后确认：索引完整，而这个类在 1.20.1 里确实不存在——归模组写错，不是我们没看见");
        map.put(TARGET_CLASS_NOT_INDEXED, "目标类的命名空间我方索引没覆盖，判不了它到底存不存在：记我们没看清，不记到模组头上");
        map.put(TARGET_METHOD_ABSENT, "宿主类存在，但没有这个成员：名字与描述符逐字段核对都不命中");
        map.put(HOST_UNREADABLE, "要改的宿主类字节读不动（ASM 解析失败），这条计划没有落地");
        map.put(TARGET_CLASS_MISMATCH, "计划的目标类与正在变换的类不是同一个，计划没有交给这个变换器执行");
        map.put(TARGET_METHOD_ABSENT_IN_CLASS, "宿主类里没有这个名字加描述符的方法，计划没有落点");
        map.put(KIND_UNSUPPORTED, "计划种类不归这个变换器管（例如把 @Redirect 的计划交给 @Inject 变换器）");
        map.put(AT_TARGET_ABSENT_IN_METHOD, "目标方法里没有匹配的指令（没有这个调用、没有 return，或方法体是空的）");
        map.put(SLICE_ENDPOINT_UNMATCHED, "@Slice 的某个端点在目标方法里一处都没匹配上，这段范围给不出来");
        map.put(INJECT_HEAD_IN_CONSTRUCTOR_UNSUPPORTED, "@Inject(HEAD) 打在构造器上：上游要额外处理 super 调用之前那一小段窗口，我们没实现");
        map.put(SLICE_ENDPOINT_NOT_UNIQUE, "同一个 @Slice 端点在方法里匹配到多处候选，上游取第一条，我们不猜：选哪一条没有依据就拒绝");
        map.put(SLICE_REVERSED, "@Slice 的 from 落在 to 之后，这段范围在方法里不成立");
        map.put(INJECT_OUTPUT_BYTECODE_INVALID, "我们的改写让字节通不过校验器（栈不平衡、执行会落到方法尾外），这条注入被丢弃，类保持原样");
        map.put(INJECT_INPUT_BYTECODE_INVALID, "目标类的原始字节本身就通不过校验器：这条注入不做，类保持原样——"
                + "要改的是制品自己的字节，不是我们的改写");
        map.put(INJECT_HANDLER_PARAMETERS_MISMATCH, "@Inject 处理器的形参与注解声明的形状对不上（cancellable、locals、capture 三个维度）");
        map.put(INJECT_CAPTURE_SLOT_REWRITTEN, "capture 声明要抓的局部变量槽在改写过程中被重写了，抓到的不是原作者要的那个值");
        map.put(INJECT_LOCALS_WITHOUT_LVT, "注解要按名字抓局部变量，而目标类没有 LocalVariableTable：名字与槽位对不上");
        map.put(INJECT_LOCALS_SIGNATURE_UNMATCHED, "按名字找到的局部变量在那一处活跃区间里的类型，与注解声明的不一致");
        map.put(INJECT_LOCALS_EMPTY_FRAME, "注入点的栈映射帧里没有可用的局部变量表，locals 的槽位索引无从解析");
        map.put(INJECT_LOCALS_PRINT_ONLY, "注解要求按 locals 抓变量，而这一版只把读到的结果打印出来、没有真的按它改写字节");
        map.put(HANDLER_NOT_STATIC, "处理器方法必须是 static，而它不是：调用点生成出来会缺少接收者");
        map.put(HANDLER_NOT_ACCESSIBLE, "处理器方法不可从落点访问（private 且不在同一个混入类里，或所在类不公开）");
        map.put(INJECT_HANDLER_SHAPE_UNSUPPORTED, "处理器方法的返回值或参数形状不是这条注解接受的那一种");
        map.put(FRAME_HIERARCHY_UNRESOLVED, "栈映射帧里的类型层级解析不了（类表缺这个类型的父链），判不了两帧是否兼容");
        map.put(CANCELLABLE_RETURN_VALUE_UNSUPPORTED, "cancellable 注入要给 CallbackInfoReturnable 设返回值，而目标方法的返回类型我们这一版装不下");
        map.put(REDIRECT_AT_KIND_UNSUPPORTED, "@Redirect 的注入点种类不在它接受的范围内（只接受调用与字段访问这几类）");
        map.put(INSTANCE_HANDLER_IN_STATIC_TARGET, "目标方法是 static 而处理器是实例方法（或反过来），调用点生成不出来");
        map.put(CONSTANT_HANDLER_SHAPE_UNSUPPORTED, "@ModifyConstant 处理器的参数形状与目标常量的类型不符");
        map.put(CONSTANT_HANDLER_CAPTURE_MISMATCH, "@ModifyConstant 的 capture 声明与实际捕获到的局部变量对不上");
        map.put(CONSTANT_INSTANCEOF_HANDLER_UNSUPPORTED, "expandZeroConditions 下把 INSTANCEOF 当零比较改写的形态我们没实现");
        map.put(CONSTANT_POINT_UNSUPPORTED, "@ModifyConstant 的注入点种类与判别式组合我们没实现，这条常量改写没做");
        map.put(REDIRECT_INIT_UNSUPPORTED, "@Redirect 指向构造器调用：重定向要处理尚未初始化的对象，我们没实现");
        map.put(REDIRECT_HANDLER_DESCRIPTOR_MISMATCH, "@Redirect 处理器的描述符与被重定向的调用或字段访问不符");
        map.put(HANDLER_COERCION_UNSUPPORTED, "处理器返回类型与落点类型之间需要一次装箱或拓宽，这次转换我们没实现");
        map.put(REDIRECT_REQUIRE_UNMET, "@Redirect 声明 require=N，实际落到的处数不足 N");
        map.put(REDIRECT_EXPECT_MISMATCH, "@Redirect 声明 expect=N，实际处数对不上：作者写注解时看到的世界与我们看到的不一样");
        map.put(REDIRECT_HANDLER_CAPTURE_MISMATCH, "@Redirect 的 capture 声明与实际捕获到的局部变量对不上");
        map.put(ARG_POINT_UNMATCHED, "@ModifyArg 一族的 @At 在目标方法里一处都没匹配上，这个参数没有被改写");
        map.put(ARG_HANDLER_NOT_STATIC, "@ModifyArg 一族的处理器必须是 static，而它不是");
        map.put(ARG_INSTANCE_HANDLER_UNIMPLEMENTED, "@ModifyArg 一族的实例处理器（要带 this 的写法）我们没实现");
        map.put(ARG_HANDLER_DESCRIPTOR_MISMATCH, "@ModifyArg 处理器的描述符与目标参数的类型不符");
        map.put(MERGE_CLASS_TABLE_UNREADABLE, "合入 @Shadow 时要查的类表读不动，判不了成员在不在");
        map.put(OVERWRITE_HANDLER_SIGNATURE_MISMATCH, "@Overwrite 处理器的签名与被覆盖的方法不一致（上游要求逐字一致）");
        map.put(OVERWRITE_SHADOW_MEMBER_ABSENT, "@Overwrite 的方法体里引用的 @Shadow 成员在目标类里不存在");
        map.put(OVERWRITE_SUPER_CALL_UNSUPPORTED, "@Overwrite 的方法体里调了父类的同名方法（super.xxx），那种调用我们还原不出来");
        map.put(MERGE_MIXIN_UNREADABLE, "混入类字节读不动，@Shadow 成员一条都合不进去");
        map.put(MERGE_SHADOW_MEMBER_ABSENT, "混入类声明的 @Shadow 成员在目标类与它的父类型里都不存在");
        map.put(MERGE_MEMBER_ABSENT, "混入类自己的方法或字段要合进目标类时找不到落点");
        map.put(MERGE_SELF_TYPE_REFERENCE, "混入成员里出现了指向混入类自身类型的引用，合入之后那个类型在运行期不存在");
        map.put(MERGE_INSTANCE_HANDLER_IN_STATIC_METHOD, "要合入的实例成员落在 static 方法或字段的位置上，形状对不上");

        map.put(INJECTION_OUTPUT_UNVERIFIABLE_TYPE_ABSENT, "校验器拿到的类表里没有这条引用指向的类型：我们没把类型交进去，不是字节被写坏了");
        map.put(MIXIN_LANDING_EQUIVALENCE_UNPROVEN, "同一落点上两条 {@code @Redirect}，而我们的归一化判不出两条载荷是不是同一份注入（载荷里有 invokedynamic / 方法句柄 / 动态常量，真正执行的代码在引导方法引用的方法体里，我们看不到）");
        return Map.copyOf(map);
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
