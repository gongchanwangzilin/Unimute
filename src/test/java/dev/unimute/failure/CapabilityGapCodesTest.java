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
            // 2026-12-06：查遍全部来源仍然找不到目标的那一档，与「断在某一跳」的 UNRESOLVED 分开。
            "ACCESS_TRANSFORMER_TARGET_ABSENT",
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
            // 2026-12-05：制品带 SRG 名而 SRG 投影表不可用（产出点在 L2b，归我方债）。
            "SRG_PROJECTION_UNAVAILABLE",
            // 2026-12-02：转换期读到没登记过的声明形态（把「我们不认识」从 CLS-006 里分出来）。
            "UNREGISTERED_DECLARATION_FORM",
            // 2026-12-02 第四批：事件面与注册面的四处缺口。
            "EVENT_TYPE_UNSUPPORTED",
            "EVENT_PAYLOAD_UNAVAILABLE",
            "EVENT_DISPATCH_INCOMPLETE",
            "REGISTRY_VALUE_ABSENT",
            // 2026-12-04：宿主装配阶段补静态成员那一路未接（XKX-83）。
            "STATIC_MEMBER_PATCH_UNAVAILABLE",
            "MOD_CLASS_NOT_PROJECTED",
            // 2026-12-12：1.20.1 Forge 线探 net/neoforged 面的逐件记账（convert/ForgeLineGap 产出）。
            "LOADER_FAMILY_AMBIGUOUS",
            // 2026-12-12：不认识的入口点插槽（GapLedger.codeOf 的 entrypoints. 分支）。
            "ENTRYPOINT_SLOT_UNKNOWN",
            // 2026-12-12：P5 成员命名空间与渲染档的观测码（plan/PlanCodes 是它们的唯一产出点清单）。
            "MEMBER_NAMESPACE_UNRESOLVABLE",
            "MEMBER_NAMESPACE_AMBIGUOUS_REFERENCE",
            "RENDER_THREAD_AFFINITY_UNPROVEN",
            "RENDER_INIT_ORDER_UNPROVEN",
            "RENDER_HOOK_ORDER_UNDECIDED");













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

    /**
     * 缺口码必须属于一个已声明的家族，而**家族表只有一份**：{@link CapabilityGapCodes.Family}。
     *
     * <p>这条用例此前自己持有一整套家族清单（插槽族、来源侧、宿主侧、垫片面、参数变换……），于是同一个事实
     * 存在两处：2026-12-05 那次红就是这样——两个 {@code MIXIN_TARGET_*_NOT_PROVEN} 进了枚举，产品侧没人回答
     * 「它属于哪一族」，测试侧的两份清单也各自过期，红在一句看不出关系的话上。
     *
     * <p>现在这条只验结构，不复制数据：每个缺口码都有家、不是缺口的码没有家、家族两两不相交、并集正好等于
     * 缺口码集合。新增一个码时，产品侧的 {@code CapabilityGapCodes} 静态块会先抛（没归族），而不是等这条用例红。
     */
    @Test
    void everyCodeComesFromADeclaredGapFamily() {
        for (String code : CapabilityGapCodes.all()) {
            assertTrue(
                    CapabilityGapCodes.familyOf(code).isPresent(),
                    "缺口码必须属于已声明的缺口家族（家族表在 CapabilityGapCodes.Family）: " + code);
        }
        for (String excluded : CapabilityGapCodes.notCapabilityGaps()) {
            assertTrue(
                    CapabilityGapCodes.familyOf(excluded).isEmpty(),
                    "不是缺口的码不许有缺口家族——那等于给模组的事编一笔债: " + excluded);
        }
        // 前缀与家族必须同向：带 MIXIN_TARGET_ 前缀的缺口码只能在槽位解析族里。
        for (String code : CapabilityGapCodes.codesOf(CapabilityGapCodes.Family.SLOT_RESOLUTION)) {
            assertTrue(
                    code.startsWith("MIXIN_TARGET_") || code.equals("MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT"),
                    "槽位解析族里出现了不属于这一族的码: " + code);
        }
        for (String code : CapabilityGapCodes.all()) {
            if (code.startsWith("MIXIN_TARGET_")) {
                assertEquals(
                        CapabilityGapCodes.Family.SLOT_RESOLUTION,
                        CapabilityGapCodes.familyOf(code).orElseThrow(),
                        "带 MIXIN_TARGET_ 前缀的缺口码必须归槽位解析族: " + code);
            }
        }
        // 家族之间不许有交集，也不许漏：并集正好等于缺口码集合。
        Set<String> union = new TreeSet<>();
        for (CapabilityGapCodes.Family family : CapabilityGapCodes.Family.values()) {
            Set<String> codes = CapabilityGapCodes.codesOf(family);
            assertFalse(codes.isEmpty(), "空的家族只会在有人删码之后留下来: " + family);
            for (String code : codes) {
                assertTrue(union.add(code), "码同时属于两个家族: " + code);
            }
        }
        assertEquals(CapabilityGapCodes.all(), union, "家族并集必须正好等于缺口码集合");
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
        Set<String> hostLevel = CapabilityGapCodes.codesOf(CapabilityGapCodes.Family.HOST_LEVEL);
        for (String code : hostLevel) {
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
            if (hostLevel.contains(code)) {
                continue;
            }
            assertEquals(
                    CapabilityGapCodes.Scope.ARTIFACT,
                    CapabilityGapCodes.scopeOf(code),
                    "点得名的缺口默认是制品级，别让它偷偷变成宿主级：" + code);
        }
    }
}
