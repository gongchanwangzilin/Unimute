package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.MappingProfile;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * refmap 的<b>值形态</b>：这一类此前被当成「读不懂」，于是整条映射静默丢掉。
 *
 * <p>三种形态都是真字节里有的，判据只能按形态认，不能按「见没见过」认：
 *
 * <ul>
 *   <li>{@code L<class>;member(...)}：方法条目（带声明类）——一直认；</li>
 *   <li>{@code member(...)}：@Accessor/@Invoker 表里<b>没有声明类</b>的方法条目
 *       （lithium {@code setWrapped -> method_31727(Lnet/minecraft/class_5562;)V}）——
 *       此前落进 unreadable，选择器停在源码名上，预检报「成员不存在」；</li>
 *   <li>{@code (…)Ret}：只有描述符的构造器别名（modernfix 6 条、Steam_Rails 4 条），键值同一个串，
 *       事实是「这个构造器存在、不改名」——identity，不是缺口。</li>
 * </ul>
 */
class RefMapMemberValueFormsTest {

    private static final String MIXIN = "me/example/mixin/AccessorMixin";

    private static RefMap refMap(String json) throws Exception {
        return RefMap.parse(
                json.getBytes(StandardCharsets.UTF_8), SrgMapping.shared(), MappingProfile.minecraft1201());
    }

    @Test
    void memberValueWithoutOwnerClassIsMappedNotDropped() throws Exception {
        RefMap map = refMap("""
                {
                  "mappings": {
                    "%s": {
                      "setWrapped": "method_31727(Lnet/minecraft/class_5562;)V",
                      "wrapped": "field_27228:Lnet/minecraft/class_5562;"
                    }
                  }
                }
                """.formatted(MIXIN));

        RefMap.Resolved resolved = map.resolve(MIXIN, "setWrapped");
        assertEquals(
                "method_31727(Lnet/minecraft/class_5562;)V",
                resolved == null ? null : resolved.member(),
                "没有 L<class>; 前缀的成员值同样是映射，必须读得懂；读不懂的后果是选择器停在源码名上");
        assertEquals(
                List.of(),
                map.unreadableValues(),
                () -> "这两种形态都是合法 refmap 值，不许记成「我们读不懂」: " + map.unreadableValues());
    }

    @Test
    void descriptorOnlyKeyIsAConstructorIdentityNotAGap() throws Exception {
        RefMap map = refMap("""
                {
                  "mappings": {
                    "%s": {
                      "(Ljava/util/Map;)Lnet/minecraft/example/AttributeSupplier;":
                          "(Ljava/util/Map;)Lnet/minecraft/example/AttributeSupplier;"
                    }
                  }
                }
                """.formatted(MIXIN));

        RefMap.Resolved resolved = map.resolve(MIXIN, "<init>(Ljava/util/Map;)Lnet/minecraft/example/AttributeSupplier;");
        assertEquals(
                "<init>(Ljava/util/Map;)Lnet/minecraft/example/AttributeSupplier;",
                resolved == null ? null : resolved.member(),
                "构造器别名要说的是「这个构造器存在」，选择器应当查得到自己，而不是被当成一句读不懂的原文");
        assertEquals(List.of(), map.unreadableValues(), "identity 是成功的一档，不是缺口");
    }

    @Test
    void genuinelyBrokenValueIsStillRecorded() throws Exception {
        RefMap map = refMap("""
                {
                  "mappings": {
                    "%s": {
                      "mystery": "???"
                    }
                  }
                }
                """.formatted(MIXIN));

        assertEquals(1, map.unreadableValues().size(), "形态确实坏掉的值仍要逐条记账，不许为了清零而放宽判据");
        assertTrue(map.unreadableValues().get(0).contains("mystery"), () -> map.unreadableValues().toString());
    }

    @Test
    void srgMemberWithoutOwnerIsDeferredNotRecordedAsDebt() throws Exception {
        RefMap map = refMap("""
                {
                  "mappings": {
                    "%s": {
                      "x": "f_40220_:I"
                    }
                  }
                }
                """.formatted(MIXIN));

        assertEquals(
                List.of(),
                map.unprojectedSrg(),
                "值里没写声明类时 SRG 投影缺的是输入（owner 在 @Mixin 目标类上），"
                        + "这一步记债等于给正常制品记一条永不清零的账；带 owner 的投影在转换器里做");
    }
}
