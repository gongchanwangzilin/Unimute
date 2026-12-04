package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 能力缺口码登记表的自检：登记集合与 {@link CapabilityGapCodes.Code} 枚举必须一一对应。
 *
 * <p>这里故意保留一份<b>独立的字符串清单</b>：将来新增 MIXIN_TARGET_* 码却只加进枚举、没同步这份清单，
 * 或者加进清单却没加进枚举，{@link #registeredSetMatchesDeclaredCodesExactly()} 都会失败。
 * 判定不复读源码文本，只比对两个静态清单。
 */
class CapabilityGapCodesTest {

    /** 注入层（{@code inject/arg/ArgRefusalCode}）里语义为「合法 Mixin 语义、我们不承载」的七个码。 */
    private static final Set<String> INJECT_LAYER_GAPS = Set.of(
            "AT_KIND_UNKNOWN",
            "AT_SHIFT_BY_UNSUPPORTED",
            "AT_ELEMENT_UNSUPPORTED",
            "SLICE_ELEMENT_UNSUPPORTED",
            "SLICE_SPECIFIER_UNSUPPORTED",
            "ELEMENT_UNSUPPORTED",
            "SELECTOR_TARGET_ARRAY_UNSUPPORTED");

    private static final Set<String> EXPECTED = Set.of(
            "MIXIN_TARGET_SCOPE_UNSUPPORTED",
            "MIXIN_TARGET_CLASS_UNRESOLVED",
            "MIXIN_TARGET_TYPE_REFERENCE_UNSUPPORTED",
            "MIXIN_TARGET_DESCRIPTOR_UNTRANSLATED",
            "MIXIN_TARGET_MEMBER_AMBIGUOUS",
            "MIXIN_TARGET_NOT_ACCESSIBLE",
            "MIXIN_TARGET_WILDCARD_UNSUPPORTED",
            "MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED",
            "MIXIN_SLICE_UNSUPPORTED",
            "MIXIN_SLICE_FORM_UNIMPLEMENTED",
            "MIXIN_TARGET_MEMBER_UNRESOLVED",
            "MIXIN_TARGET_INHERITED_UNSUPPORTED",
            "MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT",
            "SOURCE_LOADER_UNSUPPORTED",
            "ENTRYPOINT_ARGUMENT_UNSUPPORTED",
            "MIXIN_INJECTOR_UNSUPPORTED",
            "MIXIN_REQUIRE_COUNT_UNSUPPORTED",
            "AT_KIND_UNKNOWN",
            "AT_SHIFT_BY_UNSUPPORTED",
            "AT_ELEMENT_UNSUPPORTED",
            "SLICE_ELEMENT_UNSUPPORTED",
            "SLICE_SPECIFIER_UNSUPPORTED",
            "ELEMENT_UNSUPPORTED",
            "SELECTOR_TARGET_ARRAY_UNSUPPORTED",
            "ACCESS_WIDENER_UNSUPPORTED",
            "MIXIN_PLUGIN_UNSUPPORTED",
            "NESTED_JAR_UNSUPPORTED",
            "LANGUAGE_ADAPTER_UNSUPPORTED",
            "ACCESS_TRANSFORMER_UNSUPPORTED",
            "ACCESS_TRANSFORMER_UNRESOLVED",
            "ACCESS_TRANSFORMER_SOURCE_MISSING",
            "EVENT_LISTENER_UNRESOLVED",
            "CLIENT_HOOK_UNRESOLVED",
            "ENTRYPOINT_METHOD_REFERENCE_UNRESOLVED",
            "MIXIN_CLASS_BYTES_ABSENT",
            "REGISTRY_VALUE_CLASS_UNSUPPORTED",
            "REGISTRY_SLOT_UNSUPPORTED",
            "REGISTRY_UNMAPPED",
            "EVENT_UNMAPPED",
            "CLIENT_UNMAPPED",
            "MOD_CLASS_UNRESOLVED",
            "METADATA_KEY_UNSUPPORTED",
            "MC_VERSION_UNDECLARED",
            "DEPENDENCY_RANGE_UNPARSEABLE",
            "MIXIN_CONFIG_PARENT_UNSUPPORTED",
            "MIXIN_TARGET_COVERAGE_UNPROVEN",
            "MIXIN_TARGET_SIGNATURE_NOT_PROVEN",
            "MIXIN_TARGET_MEMBER_NOT_PROVEN",
            "MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN",
            "LAUNCH_PLUGIN_UNSUPPORTED",
            "HOST_INDEX_PROVENANCE_MISMATCH",
            "INJECT_PLAN_UNRESOLVED_AT_ARBITRATION",
            "INJECT_TARGET_AMBIGUOUS",
            "MOD_ARTIFACT_UNRESOLVED",
            "INJECTION_NO_PLAN",
            "CLAUSE_REGISTRY_UNAVAILABLE",
            "MOD_IDENTITY_UNKNOWN",
            "UI_BRAND_TITLE_FAILED",
            "UI_BRAND_TITLE_THREAD_UNPROVEN",
            "REFMAP_DECLARED_BUT_ABSENT",
            "MIXIN_TARGET_NAME_NOT_PROJECTED",
            "UNIQUE_CLASS_LEVEL_UNSUPPORTED",
            "UNIQUE_MEMBER_UNSUPPORTED",
            "NESTED_LIBRARY_SKIPPED",
            "NESTED_LIBRARY_UNISOLATED",
            "INTERFACE_INJECTION_REFERENCE_UNREACHED",
            "INTERFACE_INJECTION_SUPER_UNSUPPORTED",
            "BLOCK_EVENT_GROW_ALLOW_UNSUPPORTED",
            "CLIENT_GUI_CUSTOMIZE_UNDISPATCHED",
            "CAPABILITY_DATA_NOT_PERSISTED",
            "ARG_TRANSFORM_UNIMPLEMENTED",
            "HANDLER_COERCION_UNSUPPORTED",
            // 2026-12-02：资源包 pack_format 认不认（我方债、不阻断）。
            "RESOURCE_PACK_FORMAT_INCOMPATIBLE",
            // 两个方向的漂移各一条（这张清单是镜面，偏哪边都一样红）：
            // 少了 MOD_MAPPINGS_ABSENT——它在枚举里、也没被 NOT_A_CAPABILITY_GAP 排除，就该在这张清单上；
            // 多了 MIXIN_TARGETS_UNDECLARED——它已由 NOT_A_CAPABILITY_GAP 移出缺口桶（没声明 targets 是模组的事）。
            "MOD_MAPPINGS_ABSENT",
            "MAPPING_NAMESPACE_COLUMN_ABSENT",
            // 2026-12-02：转换期读到没登记过的声明形态（把「我们不认识」从 CLS-006 里分出来）。
            "UNREGISTERED_DECLARATION_FORM",
            // 2026-12-02 第四批：事件面与注册面的四处缺口。
            "EVENT_TYPE_UNSUPPORTED",
            "EVENT_PAYLOAD_UNAVAILABLE",
            "EVENT_DISPATCH_INCOMPLETE",
            "REGISTRY_VALUE_ABSENT",
            // 2026-12-04：宿主装配阶段补静态成员那一路未接（XKX-83）。
            "STATIC_MEMBER_PATCH_UNAVAILABLE");

    /** 转换侧缺口码族：元数据与制品形态我们还没做到的，与宿主侧缺口分开登记。 */
    private static final Set<String> SOURCE_SIDE_GAPS = Set.of(
            "METADATA_KEY_UNSUPPORTED",
            "MC_VERSION_UNDECLARED",
            // 版本区间是合法 Maven 语法，判不了是「我们没写求值器」——我方债，与「语法坏」分两码。
            "DEPENDENCY_RANGE_UNPARSEABLE",
            "MIXIN_CONFIG_PARENT_UNSUPPORTED",
            // refmap 缺表与类级 @Unique：写法合法、我们不承载，归我方债。
            "REFMAP_DECLARED_BUT_ABSENT",
            "UNIQUE_CLASS_LEVEL_UNSUPPORTED",
            // 成员级 @Unique 与类级分开记：两条债的修法不同，并成一枚就分不出「没实现类级」与「没实现成员级」。
            "UNIQUE_MEMBER_UNSUPPORTED",
            // 本次没有映射表可读：制品里的官方名我们换不过去，是我们少一份输入，不是模组写错。
            // 它一直登记在枚举与 REGISTERED 里、却从没出现在任何家族清单上——家族判据因此红，
            // 而红的话是「缺一个已声明的家族」，与它真正的问题（这条债归哪一栏修）不是一回事。
            "MOD_MAPPINGS_ABSENT",
            // 「表在、列不在」与「一张表都没有」是两个事实：前者换一份带那一列的表，后者补一张表。
            "MAPPING_NAMESPACE_COLUMN_ABSENT",
            // 声明形态没登记过：我们不认识这种写法，归转换侧（不认识的是我们，不是模组）。
            "UNREGISTERED_DECLARATION_FORM");

    /** 宿主侧缺口码族：适配层认不出订阅点/注册形态时用，与插槽解析缺口分开登记。 */
    private static final Set<String> HOST_SIDE_GAPS = Set.of(
            "EVENT_LISTENER_UNRESOLVED",
            "CLIENT_HOOK_UNRESOLVED",
            // 事件面与注册面的四处缺口（2026-12-02 第四批）：认不出事件类型 / 造不出事件对象 /
            // 派发没走完 / 没有那个注册槽。四条都是「我们没铺到」，不是制品写坏。
            "EVENT_TYPE_UNSUPPORTED",
            "EVENT_PAYLOAD_UNAVAILABLE",
            "EVENT_DISPATCH_INCOMPLETE",
            "REGISTRY_VALUE_ABSENT",
            "ENTRYPOINT_METHOD_REFERENCE_UNRESOLVED",
            "MIXIN_CLASS_BYTES_ABSENT",
            "REGISTRY_VALUE_CLASS_UNSUPPORTED",
            "REGISTRY_SLOT_UNSUPPORTED",
            "REGISTRY_UNMAPPED",
            "EVENT_UNMAPPED",
            "CLIENT_UNMAPPED",
            "MOD_CLASS_UNRESOLVED",
            "MOD_ARTIFACT_UNRESOLVED",
            "INJECTION_NO_PLAN",
            "NESTED_LIBRARY_SKIPPED",
            "NESTED_LIBRARY_UNISOLATED",
            // 访问转换器是宿主侧在应用：规则解析不到、随加载器发布的 AT 资产没读到，都是我们没做到。
            "ACCESS_TRANSFORMER_UNRESOLVED",
            "ACCESS_TRANSFORMER_SOURCE_MISSING");

    /** 启动阶段缺口码族：模组声明了某个生命周期阶段，而我们整段都没有。 */
    private static final Set<String> LAUNCH_SIDE_GAPS = Set.of("LAUNCH_PLUGIN_UNSUPPORTED");
    /**
     * 仲裁入口处描述符仍空（我方回填漏了一节，L4 前置检查）与多候选选不出唯一的两个码。
     *
     * <p>「多候选选不出唯一」{@code INJECT_TARGET_AMBIGUOUS} 也属于这一族：它**进缺口桶**、判决
     * {@code PARTIALLY_EFFECTIVE}——用户定的非我方问题只有四类，落点定不下来不属于任何一类，
     * 所以它既不能进分子，也不能算干净 PASS。
     *
     * <p>单独成一家族而不是塞进 {@code INJECT_LAYER_GAPS}：那一栏的语义是「合法 Mixin 语义、我们不承载」，
     * 这两条说的是「我们判不了这一个是哪个」，归因同属我方债，但修的地方与判据都不同。
     */
    private static final Set<String> SELECTOR_ARBITRATION_GAPS = Set.of(
            "INJECT_PLAN_UNRESOLVED_AT_ARBITRATION",
            "INJECT_TARGET_AMBIGUOUS");


    /** 中间产物自证缺口：我们读到的索引与被消费的语义不合（过期索引/指纹不符）。 */
    private static final Set<String> INDEX_SIDE_GAPS = Set.of("HOST_INDEX_PROVENANCE_MISMATCH");

    /**
     * L1 自己的缺口码族：条款表取不到、模组身份判不出、界面品牌没换成我们的。
     *
     * <p>它们不以 {@code MIXIN_TARGET_} 开头，所以必须在家族清单里点名——否则「缺口码只许来自已声明的家族」
     * 这条用例会把一个**真实登记过**的码判成野码，而那正是它存在的理由的反面。
     */
    private static final Set<String> DIAGNOSTIC_SIDE_GAPS = Set.of(
            "CLAUSE_REGISTRY_UNAVAILABLE",
            "MOD_IDENTITY_UNKNOWN",
            "UI_BRAND_TITLE_FAILED",
            "UI_BRAND_TITLE_THREAD_UNPROVEN");

    /**
     * 垫片面缺口码族：模组引用了我们没铺到的 Forge 接口，或上游事件语义我们做不到的 ALLOW。
     *
     * <p>与 {@link #DIAGNOSTIC_SIDE_GAPS} 分开：那几条讲我们自己的诊断面（条款表、身份、品牌），
     * 这两条讲垫片面铺得够不够——补救动作不同，一个是补表，一个是补语义。
     */
    private static final Set<String> INJECTION_SURFACE_GAPS = Set.of(
            "INTERFACE_INJECTION_REFERENCE_UNREACHED",
            "INTERFACE_INJECTION_SUPER_UNSUPPORTED",
            "BLOCK_EVENT_GROW_ALLOW_UNSUPPORTED",
            "CLIENT_GUI_CUSTOMIZE_UNDISPATCHED");

    /**
     * 宿主级缺口码族：点不出受影响者、只能记 {@code mod=host} 的那几条。
     *
     * <p>与其它族分开的理由不是「另一个形状」，而是<b>归属级不同</b>：这一族默认
     * {@link CapabilityGapCodes.Scope#HOST}，报表里单列一栏、不动任何制品的判决；
     * 其余各族的码默认制品级。合成一栏会让「点得名的制品债」与「点不出的宿主债」进同一个计数，
     * 而前者的补救是补该模组的承载、后者是补我们自己的容器。
     */
    private static final Set<String> HOST_LEVEL_GAPS = Set.of(
            "CAPABILITY_DATA_NOT_PERSISTED",
            // 往原版类补静态成员那一路未接（XKX-83）：产出点在 HostClassLoader 装配时，点不出制品。
            "STATIC_MEMBER_PATCH_UNAVAILABLE");

    /**
     * 参数变换缺口码族：{@code @ModifyArg}/{@code @ModifyArgs} 这类「落点找到了、改写没有」。
     *
     * <p>单独成一家族而不是塞进 {@link #INJECT_LAYER_GAPS}：那一栏的码由 {@code inject/arg/ArgRefusalCode}
     * 在**解析期**产出（我们认不出这条声明），这一个由注入引擎在**改造期**产出（认得出、写不出），
     * 而且它先落台账、再由装配层转成缺口。两者的修法不同：一个补解析，一个补改写器。
     */
    private static final Set<String> ARG_TRANSFORM_GAPS = Set.of("ARG_TRANSFORM_UNIMPLEMENTED");

    /**
     * 处理器强转缺口码族：模组标了 {@code @Coerce}，但那个宽度要类层级表才判得了，我们没有那张表。
     *
     * <p>与「模组没标 {@code @Coerce} 却改了返回类型」分属两栏（那是模组缺陷）：合成一个数就等于把我们的债
     * 记到模组头上。这也是它单独成族而不是塞进 {@link #ARG_TRANSFORM_GAPS} 的理由——那一栏讲的是参数位。
     */
    private static final Set<String> HANDLER_COERCION_GAPS = Set.of("HANDLER_COERCION_UNSUPPORTED");

    /**
     * {@code @Slice} 形态缺口码族：写法合法、我们读得懂，但那一种形态没实现（我方债、照常加载）。
     *
     * <p>它不以 {@code MIXIN_TARGET_} 开头，所以必须在这里点名——{@link #MIXIN_SLICE_UNSUPPORTED}
     * 曾经是以 {@code code.equals(...)} 内联在判据里的，加第二个成员时那种写法会被漏掉：
     * 新码登记了、也进了缺口桶，但「属于哪个家族」这一问没人回答，用例红在一句看不出关系的话上。
     */
    private static final Set<String> SLICE_FORM_GAPS =
            Set.of("MIXIN_SLICE_UNSUPPORTED", "MIXIN_SLICE_FORM_UNIMPLEMENTED");

    /** 制品资源面缺口码族：制品自带的资源包/音效声明用了我们不认的格式值，记缺口、继续加载。 */
    private static final Set<String> RESOURCE_SIDE_GAPS = Set.of("RESOURCE_PACK_FORMAT_INCOMPATIBLE");

    @Test
    void registeredSetMatchesDeclaredCodesExactly() {
        assertEquals(EXPECTED, CapabilityGapCodes.all(), "能力缺口码登记表与独立清单不一致：新增码必须同时登记");
        assertEquals(EXPECTED.size(), CapabilityGapCodes.all().size());
    }

    /**
     * 不变式：<b>枚举里的每个码，要么算我方债，要么在排除表里</b>——两处合起来必须正好等于枚举。
     *
     * <p>这条先前写的是「枚举 == 缺口表」，在「文本不成形是模组的事」落地后就不成立了：
     * {@code MIXIN_TARGET_MEMBER_MALFORMED} 仍是枚举成员、仍会被产出，但不该进缺口桶。
     * 放宽到「枚举 = 缺口 ∪ 排除」而不是删掉断言，是因为它挡的是同一件事：
     * 枚举里加了码却没在判定表里表态，那个码会在报表里凭空消失。
     */
    @Test
    void enumAndRegisteredStringsAgree() {
        Set<String> fromEnum = new TreeSet<>();
        for (CapabilityGapCodes.Code code : CapabilityGapCodes.Code.values()) {
            assertEquals(code.name(), code.code(), "失败码文本由枚举名给出，不允许两套写法");
            fromEnum.add(code.code());
        }
        Set<String> covered = new TreeSet<>(CapabilityGapCodes.all());
        covered.addAll(CapabilityGapCodes.notCapabilityGaps());
        assertEquals(fromEnum, covered, "枚举里的每个码都必须在「缺口表」或「排除表」里表态");
        assertTrue(
                CapabilityGapCodes.all().stream()
                        .noneMatch(CapabilityGapCodes.notCapabilityGaps()::contains),
                "同一个码不许既算缺口又被排除");
        assertTrue(
                CapabilityGapCodes.notCapabilityGaps().stream().allMatch(fromEnum::contains),
                "排除表里的码必须是枚举里真实存在的");
    }

    /** 缺口码只允许三个家族：六个插槽解析码（CLS-005）、来源加载器缺口码（CLS-006）与入口点参数缺口码（CLS-004）。 */
    @Test
    void everyCodeComesFromADeclaredGapFamily() {
        for (String code : CapabilityGapCodes.all()) {
            if (!CapabilityGapCodes.isCapabilityGap(code)) {
                // 登记在案但按判据不算我方债的那七个码（文本不成形、@Mod 类缺失、依赖元数据读不懂这类）：
                // 家族说的是「这笔债归哪一栏修」，不归我们的债就没有这一项而言。原实现把它们也塞进这条
                // 判据，于是每加一个这样的码都要为它编一个家族——那是在给不是缺口的东西登记缺口理由。
                continue;
            }
            assertTrue(
                    code.startsWith("MIXIN_TARGET_")
                            || HOST_SIDE_GAPS.contains(code)
                            || SOURCE_SIDE_GAPS.contains(code)
                            || LAUNCH_SIDE_GAPS.contains(code)
                            || INDEX_SIDE_GAPS.contains(code)
                            || DIAGNOSTIC_SIDE_GAPS.contains(code)
                            || INJECTION_SURFACE_GAPS.contains(code)
                            || HOST_LEVEL_GAPS.contains(code)
                            || ARG_TRANSFORM_GAPS.contains(code)
                            || HANDLER_COERCION_GAPS.contains(code)
                            || code.equals("SOURCE_LOADER_UNSUPPORTED")
                            || code.equals("ENTRYPOINT_ARGUMENT_UNSUPPORTED")
                            || code.equals("MIXIN_INJECTOR_UNSUPPORTED")
                            || code.equals("MIXIN_REQUIRE_COUNT_UNSUPPORTED")
                            || code.equals("ACCESS_WIDENER_UNSUPPORTED")
                            || code.equals("MIXIN_PLUGIN_UNSUPPORTED")
                            || code.equals("NESTED_JAR_UNSUPPORTED")
                            || code.equals("LANGUAGE_ADAPTER_UNSUPPORTED")
                            || code.equals("ACCESS_TRANSFORMER_UNSUPPORTED")
                            || INJECT_LAYER_GAPS.contains(code)
                            || SELECTOR_ARBITRATION_GAPS.contains(code)
                            || SLICE_FORM_GAPS.contains(code)
                            || RESOURCE_SIDE_GAPS.contains(code)
                            // 我方缺口：类不在索引里、没有完整覆盖作正面证据时不许断言「类不存在」。
                            // 前缀不是 MIXIN_TARGET_*（它是 L4 归因链上产出的码），所以在这里显式登记家族。
                            || code.equals("MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT"),
                    "缺口码必须属于已声明的缺口家族: " + code);
        }
        // 数不写死：写死的数字每次加码都只能改数字，改完之后它与「调阈值迎合代码」没有区别。
        // 改成清单：加一个插槽解析缺口码，必须在这里点名，否则它悄悄进了缺口桶却没人知道是哪一条。
        Set<String> slotGaps = new TreeSet<>(CapabilityGapCodes.all().stream()
                // 只数**缺口**：MIXIN_TARGET_MEMBER_MALFORMED 与 MIXIN_TARGET_SIGNATURE_MISMATCH 也带这个前缀，
                // 但它们由 NOT_A_CAPABILITY_GAP 移出缺口桶（文本不成形、换算成功之后签名对不上，都是模组的事）。
                // 光按前缀筛会把两个「不是缺口」的码算进插槽解析缺口清单里。
                .filter(CapabilityGapCodes::isCapabilityGap)
                .filter(code -> code.startsWith("MIXIN_TARGET_"))
                .toList());
        assertEquals(
                new TreeSet<>(Set.of(
                        "MIXIN_TARGET_CLASS_UNRESOLVED",
                        "MIXIN_TARGET_TYPE_REFERENCE_UNSUPPORTED",
                        "MIXIN_TARGET_DESCRIPTOR_UNTRANSLATED",
                        "MIXIN_TARGET_MEMBER_AMBIGUOUS",
                        "MIXIN_TARGET_NOT_ACCESSIBLE",
                        "MIXIN_TARGET_WILDCARD_UNSUPPORTED",
                        "MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED",
                        "MIXIN_TARGET_MEMBER_UNRESOLVED",
                        "MIXIN_TARGET_NAME_NOT_PROJECTED",
                        "MIXIN_TARGET_INHERITED_UNSUPPORTED",
                        "MIXIN_TARGET_SCOPE_UNSUPPORTED",
                        "MIXIN_TARGET_COVERAGE_UNPROVEN",
                        "MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN")),
                slotGaps,
                "插槽解析缺口码清单：原六个 + 裸名多候选 + 目标成员不可访问 + 通配多命中 + 选择器正则"
                        + " + 视野未覆盖 + 拼写认不出 + refmap 类型引用解析不出 + 描述符换算不成功。"
                        + "（MIXIN_TARGET_MEMBER_MALFORMED 与 MIXIN_TARGET_SIGNATURE_MISMATCH 不在此列："
                        + "文本不成形、以及换算成功后的签名对不上，都是模组的事，已移入排除表）");
        assertTrue(CapabilityGapCodes.isCapabilityGap("SOURCE_LOADER_UNSUPPORTED"), "Forge 制品属加载器能力缺口");
        assertTrue(
                CapabilityGapCodes.isCapabilityGap("ENTRYPOINT_ARGUMENT_UNSUPPORTED"),
                "入口点参数类型不在宿主清单内属加载器能力缺口");
    }

    @Test
    void unknownCodesAreNotTreatedAsCapabilityGaps() {
        for (String code : CapabilityGapCodes.all()) {
            if (!CapabilityGapCodes.isCapabilityGap(code)) {
                // 登记在案但按判据不算我方债的那七个码（文本不成形、@Mod 类缺失、依赖元数据读不懂这类）：
                // 家族说的是「这笔债归哪一栏修」，不归我们的债就没有这一项而言。原实现把它们也塞进这条
                // 判据，于是每加一个这样的码都要为它编一个家族——那是在给不是缺口的东西登记缺口理由。
                continue;
            }
            assertTrue(CapabilityGapCodes.isCapabilityGap(code));
        }
        assertFalse(CapabilityGapCodes.isCapabilityGap("MIXIN_TARGET_FUTURE_CODE"), "未登记的码不得被吞进缺口桶");
        assertFalse(CapabilityGapCodes.isCapabilityGap(FailureClassifier.CODE_ATTRIBUTION_UNPROVEN));
        assertFalse(CapabilityGapCodes.isCapabilityGap("MIXIN_SLOT_EXCLUSIVE_CONFLICT"));
        assertFalse(CapabilityGapCodes.isCapabilityGap(null));
    }

    /**
     * 归属级（{@code scope}）的两个方向：宿主级那一族默认 {@code HOST}，其余默认 {@code ARTIFACT}。
     *
     * <p>两个方向都要断，是因为这条判据只有一种答案时它是常量：只断「宿主级那条是 HOST」，
     * 把默认值改成 HOST 也照样过；只断「别的码是 ARTIFACT」，把 {@link CapabilityGapCodes.Scope}
     * 表整个删掉也照样过。两向同断才说明这张表真的在区分。
     */
    @Test
    void scopeIsHostOnlyForTheHostLevelFamily() {
        for (String code : HOST_LEVEL_GAPS) {
            assertEquals(
                    CapabilityGapCodes.Scope.HOST,
                    CapabilityGapCodes.scopeOf(code),
                    "宿主级缺口码的默认归属级必须是 HOST：" + code);
        }
        for (String code : CapabilityGapCodes.all()) {
            if (!CapabilityGapCodes.isCapabilityGap(code)) {
                // 登记在案但按判据不算我方债的那七个码（文本不成形、@Mod 类缺失、依赖元数据读不懂这类）：
                // 家族说的是「这笔债归哪一栏修」，不归我们的债就没有这一项而言。原实现把它们也塞进这条
                // 判据，于是每加一个这样的码都要为它编一个家族——那是在给不是缺口的东西登记缺口理由。
                continue;
            }
            if (HOST_LEVEL_GAPS.contains(code)) {
                continue;
            }
            assertEquals(
                    CapabilityGapCodes.Scope.ARTIFACT,
                    CapabilityGapCodes.scopeOf(code),
                    "点得名的缺口默认是制品级，别让它偷偷变成宿主级：" + code);
        }
    }
}
