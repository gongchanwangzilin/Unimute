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
            "MIXIN_TARGET_MEMBER_MALFORMED",
            "MIXIN_TARGET_SCOPE_UNSUPPORTED",
            "MIXIN_TARGET_CLASS_UNRESOLVED",
            "MIXIN_TARGET_SIGNATURE_MISMATCH",
            "MIXIN_TARGET_MEMBER_AMBIGUOUS",
            "MIXIN_TARGET_NOT_ACCESSIBLE",
            "MIXIN_TARGET_WILDCARD_UNSUPPORTED",
            "MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED",
            "MIXIN_SLICE_UNSUPPORTED",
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
            "MIXIN_DECLARATION_MISSING",
            "EVENT_LISTENER_UNRESOLVED",
            "CLIENT_HOOK_UNRESOLVED",
            "MIXIN_CLASS_BYTES_ABSENT",
            "REGISTRY_VALUE_CLASS_UNSUPPORTED",
            "REGISTRY_SLOT_UNSUPPORTED",
            "REGISTRY_UNMAPPED",
            "EVENT_UNMAPPED",
            "CLIENT_UNMAPPED",
            "MOD_CLASS_UNRESOLVED",
            "METADATA_KEY_UNSUPPORTED",
            "MC_VERSION_UNDECLARED",
            "MULTI_MOD_ARTIFACT_UNSUPPORTED",
            "MIXIN_CONFIG_PARENT_UNSUPPORTED",
            "MIXIN_TARGET_COVERAGE_UNPROVEN",
            "MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN");

    /** 转换侧缺口码族：元数据与制品形态我们还没做到的，与宿主侧缺口分开登记。 */
    private static final Set<String> SOURCE_SIDE_GAPS = Set.of(
            "METADATA_KEY_UNSUPPORTED",
            "MC_VERSION_UNDECLARED",
            "MULTI_MOD_ARTIFACT_UNSUPPORTED",
            "MIXIN_CONFIG_PARENT_UNSUPPORTED");

    /** 宿主侧缺口码族：适配层认不出订阅点/注册形态时用，与插槽解析缺口分开登记。 */
    private static final Set<String> HOST_SIDE_GAPS = Set.of(
            "EVENT_LISTENER_UNRESOLVED",
            "CLIENT_HOOK_UNRESOLVED",
            "MIXIN_CLASS_BYTES_ABSENT",
            "REGISTRY_VALUE_CLASS_UNSUPPORTED",
            "REGISTRY_SLOT_UNSUPPORTED",
            "REGISTRY_UNMAPPED",
            "EVENT_UNMAPPED",
            "CLIENT_UNMAPPED",
            "MOD_CLASS_UNRESOLVED");

    @Test
    void registeredSetMatchesDeclaredCodesExactly() {
        assertEquals(EXPECTED, CapabilityGapCodes.all(), "能力缺口码登记表与独立清单不一致：新增码必须同时登记");
        assertEquals(EXPECTED.size(), CapabilityGapCodes.all().size());
    }

    @Test
    void enumAndRegisteredStringsAgree() {
        Set<String> fromEnum = new TreeSet<>();
        for (CapabilityGapCodes.Code code : CapabilityGapCodes.Code.values()) {
            assertEquals(code.name(), code.code(), "失败码文本由枚举名给出，不允许两套写法");
            fromEnum.add(code.code());
        }
        assertEquals(fromEnum, CapabilityGapCodes.all());
    }

    /** 缺口码只允许三个家族：六个插槽解析码（CLS-005）、来源加载器缺口码（CLS-006）与入口点参数缺口码（CLS-004）。 */
    @Test
    void everyCodeComesFromADeclaredGapFamily() {
        for (String code : CapabilityGapCodes.all()) {
            assertTrue(
                    code.startsWith("MIXIN_TARGET_")
                            || HOST_SIDE_GAPS.contains(code)
                            || SOURCE_SIDE_GAPS.contains(code)
                            || code.equals("SOURCE_LOADER_UNSUPPORTED")
                            || code.equals("ENTRYPOINT_ARGUMENT_UNSUPPORTED")
                            || code.equals("MIXIN_INJECTOR_UNSUPPORTED")
                            || code.equals("MIXIN_REQUIRE_COUNT_UNSUPPORTED")
                            || code.equals("ACCESS_WIDENER_UNSUPPORTED")
                            || code.equals("MIXIN_PLUGIN_UNSUPPORTED")
                            || code.equals("NESTED_JAR_UNSUPPORTED")
                            || code.equals("LANGUAGE_ADAPTER_UNSUPPORTED")
                            || code.equals("ACCESS_TRANSFORMER_UNSUPPORTED")
                            || code.equals("MIXIN_DECLARATION_MISSING")
                            || INJECT_LAYER_GAPS.contains(code)
                            || code.equals("MIXIN_SLICE_UNSUPPORTED")
                            // 我方缺口：类不在索引里、没有完整覆盖作正面证据时不许断言「类不存在」。
                            // 前缀不是 MIXIN_TARGET_*（它是 L4 归因链上产出的码），所以在这里显式登记家族。
                            || code.equals("MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT"),
                    "缺口码必须属于已声明的缺口家族: " + code);
        }
        assertEquals(
                10,
                CapabilityGapCodes.all().stream().filter(code -> code.startsWith("MIXIN_TARGET_")).count(),
                "插槽解析缺口码十个：原六个 + 裸名多候选 + 目标成员不可访问 + 通配多命中 + 选择器正则"
                        + "（MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT 前缀不同，在家族断言里单独登记）");
        assertTrue(CapabilityGapCodes.isCapabilityGap("SOURCE_LOADER_UNSUPPORTED"), "Forge 制品属加载器能力缺口");
        assertTrue(
                CapabilityGapCodes.isCapabilityGap("ENTRYPOINT_ARGUMENT_UNSUPPORTED"),
                "入口点参数类型不在宿主清单内属加载器能力缺口");
    }

    @Test
    void unknownCodesAreNotTreatedAsCapabilityGaps() {
        for (String code : CapabilityGapCodes.all()) {
            assertTrue(CapabilityGapCodes.isCapabilityGap(code));
        }
        assertFalse(CapabilityGapCodes.isCapabilityGap("MIXIN_TARGET_FUTURE_CODE"), "未登记的码不得被吞进缺口桶");
        assertFalse(CapabilityGapCodes.isCapabilityGap(FailureClassifier.CODE_ATTRIBUTION_UNPROVEN));
        assertFalse(CapabilityGapCodes.isCapabilityGap("MIXIN_SLOT_EXCLUSIVE_CONFLICT"));
        assertFalse(CapabilityGapCodes.isCapabilityGap(null));
    }
}
