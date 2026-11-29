package dev.unimute.ir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 两个优先级字段必须原样留在中间表示里，两个都写了也不例外。
 *
 * <p>只验「值不丢」，不验「谁先应用」：排序与冲突归消费方 inject 层（按其 byMixin 表），
 * 这里不重复它那份判据。字段加了但写不出去或读不回来，等于没加，而那种错在报表上
 * 看起来是「优先级一直是 1000」——没人会去查序列化。
 */
class MixinConfigPriorityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void twoConfigsWithDifferentPrioritiesKeepBothValuesVerbatim() throws Exception {
        UmIr.MixinConfig early = config("mixins.early.json", 1500, 2000);
        UmIr.MixinConfig late = config("mixins.late.json", 500, 1000);

        assertEquals(1500, early.priority(), "配置级优先级必须原样保留");
        assertEquals(2000, early.mixinPriority(), "配置内缺省优先级必须原样保留");
        assertEquals(500, late.priority());
        assertEquals(1000, late.mixinPriority());
        assertTrue(
                early.priority() != late.priority() && early.mixinPriority() != late.mixinPriority(),
                "两个字段各自独立，折成一个数就会让「配置要求 A、类要求 B」这种组合失去区分");

        String json = MAPPER.writeValueAsString(early);
        assertTrue(json.contains("\"priority\":1500"), "priority 必须真的写出: " + json);
        assertTrue(json.contains("\"mixinPriority\":2000"), "mixinPriority 必须真的写出: " + json);

        UmIr.MixinConfig restored = MAPPER.readValue(json, UmIr.MixinConfig.class);
        assertEquals(1500, restored.priority(), "读回来的 priority 必须还是 1500");
        assertEquals(2000, restored.mixinPriority(), "读回来的 mixinPriority 必须还是 2000");
        assertEquals(early, restored, "整条记录往返之后必须逐字段相等");
    }

    @Test
    void legacyConstructorsCarryTheUpstreamDefault() {
        UmIr.MixinConfig bare = new UmIr.MixinConfig(
                "a.json", "a.json", "pkg", true, List.of(), List.of(), origin());
        assertEquals(UmIr.MixinConfig.DEFAULT_PRIORITY, bare.priority(), "没写优先级时的缺省是上游 DEFAULT_PRIORITY");
        assertEquals(UmIr.MixinConfig.DEFAULT_PRIORITY, bare.mixinPriority(), "缺省值同 priority");
        assertEquals(1000, UmIr.MixinConfig.DEFAULT_PRIORITY, "上游 MixinEnvironment.DEFAULT_PRIORITY 是 1000");

        UmIr.MixinConfig withCount = new UmIr.MixinConfig(
                "a.json", "a.json", "pkg", true, 0, List.of(), List.of(), origin());
        assertEquals(0, withCount.requiredCount(), "0 是独立语义，不许被归一成 1");
        assertEquals(1000, withCount.priority(), "带 requiredCount 的便捷构造也要给缺省优先级");
        assertEquals(1000, withCount.mixinPriority());
    }

    @Test
    void negativePriorityIsRefusedBecauseUpstreamUsesItToMeanUseTheDefault() {
        IllegalArgumentException onPriority = assertThrows(
                IllegalArgumentException.class,
                () -> config("a.json", -1, 1000));
        assertTrue(
                onPriority.getMessage().contains("mixin.priority") && onPriority.getMessage().contains("不得为负"),
                "负数是上游「未声明」的表示，该由转换器折掉，到了中间表示要明确拒绝: " + onPriority.getMessage());

        IllegalArgumentException onMixinPriority = assertThrows(
                IllegalArgumentException.class,
                () -> config("a.json", 1000, -1));
        assertTrue(
                onMixinPriority.getMessage().contains("mixin.mixinPriority")
                        && onMixinPriority.getMessage().contains("不得为负"),
                "同上: " + onMixinPriority.getMessage());
    }

    private static UmIr.MixinConfig config(String entry, int priority, int mixinPriority) {
        return new UmIr.MixinConfig(
                entry,
                entry,
                "com.example.mixins",
                true,
                1,
                List.of(),
                List.of(),
                origin(),
                priority,
                mixinPriority);
    }

    private static UmIr.Origin origin() {
        return new UmIr.Origin("FABRIC", "mixins.example.json", "mixins[0]");
    }
}
