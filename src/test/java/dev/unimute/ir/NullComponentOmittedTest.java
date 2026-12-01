package dev.unimute.ir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 两个可空分量（{@code MixinClass#priority}、{@code InjectionTarget#requiredCount}）的缺席必须写成**键不存在**，
 * 有值时照常写出来；而同一份记录里别的可空分量仍然写 {@code null}。
 *
 * <p>为什么要钉住第三件事（{@code null} 照写）：这两处一度把 {@code @JsonInclude(NON_NULL)} 挂在 record 类上，
 * 于是整条记录的每个空字段都被吞掉——「没写」与「写了但读不出来」在缓存文件里长得一模一样，
 * 而我们现在正是靠那些 {@code null} 在找问题。类级别是个更省事的开关，省掉的是诊断线索。
 *
 * <p>两个方向都要有：只有「为空时不写」的那条用例，会在「有值也不写」时照样绿。
 */
class NullComponentOmittedTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void absentPriorityWritesNoKeyAndDeclaredPriorityWritesAnInteger() throws Exception {
        String absent = MAPPER.writeValueAsString(mixin(null));
        assertFalse(absent.contains("\"priority\""), "priority 没声明时不许出现这个键: " + absent);

        String declared = MAPPER.writeValueAsString(mixin(5));
        assertTrue(declared.contains("\"priority\":5"), "priority 声明了就要写成整数: " + declared);
    }

    @Test
    void absentRequiredCountWritesNoKeyAndZeroStillWritesZero() throws Exception {
        String absent = MAPPER.writeValueAsString(target(null));
        assertFalse(absent.contains("\"requiredCount\""), "requiredCount 没写时不许出现这个键: " + absent);

        // 0 是「不做计数要求」的合法值，不是缺席——两者必须分得开。
        String zero = MAPPER.writeValueAsString(target(0));
        assertTrue(zero.contains("\"requiredCount\":0"), "require=0 必须原样写出来: " + zero);
    }

    @Test
    void otherNullComponentsStillWriteNull() throws Exception {
        String json = MAPPER.writeValueAsString(target(null));
        assertTrue(json.contains("\"slice\":null"),
                "没挂 @JsonInclude 的分量必须照旧写 null：吞掉它会让「没写 slice」与「写了但读不出来」分不开: " + json);
    }

    @Test
    void mixinClassRoundTripsWithNullPriorityAsAbsent() throws Exception {
        String json = MAPPER.writeValueAsString(mixin(null));
        UmIr.MixinClass read = MAPPER.readValue(json, UmIr.MixinClass.class);
        assertEquals(null, read.priority(), "读回来仍然是「没声明」，不是 0 也不是缺省 1000");
    }

    private static UmIr.MixinClass mixin(Integer priority) {
        return new UmIr.MixinClass(
                "com.example.mixin.ExampleMixin",
                "com/example/mixin/ExampleMixin.class",
                UmIr.Side.BOTH,
                List.of(),
                new UmIr.Origin("fabric", "mixins.example.json", "/mixins/0"),
                false,
                List.of(),
                List.of(),
                priority);
    }

    private static UmIr.InjectionTarget target(Integer requiredCount) {
        return new UmIr.InjectionTarget(
                "net/minecraft/class_310",
                "method_1551",
                UmIr.InjectionStrategy.INJECT,
                new UmIr.Origin("fabric", "mixins.example.json", "/mixins/0"),
                null,
                UmIr.MemberNamespace.INTERMEDIARY,
                requiredCount);
    }
}
