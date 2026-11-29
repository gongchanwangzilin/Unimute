package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 缺口台账条目的自检：码必须登记、文本不得空、聚合不许吞条目。
 *
 * <p>这三条合起来守的是同一个不变量——降级通过时，「哪条声明被放过了」必须可数、可解释。
 * 台账条目的构造是唯一的入口，所以校验放在这里，而不是散在各个转换器里。
 */
class CapabilityGapTest {

    private static final CapabilityGap SAMPLE = new CapabilityGap(
            "MIXIN_INJECTOR_UNSUPPORTED",
            "Lcom/llamalad7/mixinextras/injector/WrapOperation;",
            "example.mixins.json#/mixins/0",
            "v1 只做五类原版注解，MixinExtras 注入族的落点语义未实现");

    @Test
    void registeredCodeIsAcceptedAndCarriesItsEvidence() {
        assertEquals("MIXIN_INJECTOR_UNSUPPORTED", SAMPLE.code());
        assertTrue(SAMPLE.reason().contains("五类原版注解"), "理由必须带上具体原因，而不是「不支持」");
        assertTrue(SAMPLE.toString().contains("example.mixins.json"), "台账行要能一眼看出声明在哪");
    }

    @Test
    void unregisteredCodeIsRefusedAtConstruction() {
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> new CapabilityGap("SOMETHING_WE_MADE_UP", "x", "y", "这条码没有登记，不能进台账"));
        assertTrue(error.getMessage().contains("SOMETHING_WE_MADE_UP"), error.getMessage());
    }

    @Test
    void blankFieldsAreRefused() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new CapabilityGap("MIXIN_PLUGIN_UNSUPPORTED", " ", "a.mixins.json#/plugin", "空白声明等于没有台账"));
        assertThrows(
                IllegalArgumentException.class,
                () -> new CapabilityGap("MIXIN_PLUGIN_UNSUPPORTED", "plugin", "", "空白位置等于没有台账"));
    }

    @Test
    void vagueReasonsAreRefused() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new CapabilityGap("MIXIN_PLUGIN_UNSUPPORTED", "plugin", "a.mixins.json#/plugin", "不支持"));
    }

    @Test
    void countsAreGroupedByCodeWithoutDroppingEntries() {
        CapabilityGap second = new CapabilityGap(
                "MIXIN_INJECTOR_UNSUPPORTED",
                "Lcom/llamalad7/mixinextras/injector/ModifyExpressionValue;",
                "example.mixins.json#/mixins/1",
                "同上：MixinExtras 注入族不可承载");
        CapabilityGap other = new CapabilityGap(
                "ACCESS_TRANSFORMER_UNSUPPORTED",
                "[[accessTransformers]]",
                "META-INF/mods.toml#/accessTransformers",
                "v1 不消费访问转换器，访问面无法与模组预期对齐");

        Map<String, Integer> counts = CapabilityGap.countByCode(List.of(SAMPLE, second, other));

        assertEquals(Map.of("MIXIN_INJECTOR_UNSUPPORTED", 2, "ACCESS_TRANSFORMER_UNSUPPORTED", 1), counts);
        assertEquals(3, counts.values().stream().mapToInt(Integer::intValue).sum(), "聚合不许吞条目");
    }
}
