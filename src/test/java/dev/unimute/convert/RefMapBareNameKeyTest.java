package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import dev.unimute.preflight.host.MappingProfile;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * refmap 的<b>裸名键</b>：字段条目常只写名字（{@code "x": "f_40220_:I"}、{@code "wrapped": …}），
 * 而调用方手里的是 {@code name+descriptor}（{@code x:I}、{@code wrapped:Lnet/minecraft/class_5562;}）。
 *
 * <p>逐字匹配在这种情况下永远不中，@Shadow / @Invoker 就停在源码名上，合入阶段再报
 * {@code MERGE_SHADOW_MEMBER_ABSENT}——把我们的换名缺口算到模组头上。真语料里 balm 2 条、
 * modernfix 134 条、create 26 条都走这条。
 *
 * <p>兜底的边界与 {@code resolve} 一致且更严：只认「键就是裸名字」的条目（键自己带描述符时描述符不同
 * 就是另一个成员，逐字匹配已经做过），两侧都带描述符时必须相等，同名多条一律不猜。
 */
class RefMapBareNameKeyTest {

    private static final String MIXIN = "net/example/mixin/SlotAccessor";

    private static RefMap refMap(String json) throws Exception {
        return RefMap.parse(
                json.getBytes(StandardCharsets.UTF_8), SrgMapping.shared(), MappingProfile.minecraft1201());
    }

    @Test
    void bareNameKeyRenamesTheMemberThatCarriesADescriptor() throws Exception {
        RefMap map = refMap("""
                {
                  "mappings": {
                    "%s": {
                      "x": "f_40220_:I",
                      "setWrapped": "method_31727(Lnet/minecraft/class_5562;)V"
                    }
                  }
                }
                """.formatted(MIXIN));

        assertEquals(
                "f_40220_:I",
                map.renameMemberExact(MIXIN, "x:I").orElse(null),
                "键是裸名、请求带描述符：描述符相等就是同一个成员，必须换名");
        assertEquals(
                "method_31727(Lnet/minecraft/class_5562;)V",
                map.renameMemberExact(MIXIN, "setWrapped(Lnet/minecraft/class_5562;)V").orElse(null),
                "方法条目同理");
    }

    @Test
    void bareNameKeyWithAnotherDescriptorIsNotRenamed() throws Exception {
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
                java.util.Optional.empty(),
                map.renameMemberExact(MIXIN, "x:J"),
                "描述符不同就是另一个成员；按名字硬套会把引用指向另一格，比不换名更难查");
    }

    @Test
    void descriptorCarryingKeyStaysExactMatchOnly() throws Exception {
        RefMap map = refMap("""
                {
                  "mappings": {
                    "%s": {
                      "getName()Ljava/lang/String;": "Lnet/minecraft/class_123;method_456()Ljava/lang/String;"
                    }
                  }
                }
                """.formatted(MIXIN));

        assertEquals(
                java.util.Optional.empty(),
                map.renameMemberExact(MIXIN, "getName(I)Ljava/lang/String;"),
                "键自己带了描述符时只认逐字命中——那条既有判据不许因为加了裸名兜底而放宽");
    }

    @Test
    void sameNameEntriesPickTheDescriptorCompatibleOne() throws Exception {
        RefMap map = refMap("""
                {
                  "mappings": {
                    "%s": {
                      "tick:()V": "Lnet/minecraft/class_1;method_1()V",
                      "tick:(I)V": "Lnet/minecraft/class_1;method_2(I)V"
                    }
                  }
                }
                """.formatted(MIXIN));

        RefMap.Resolved resolved = map.resolve(MIXIN, "tick(I)V");
        assertEquals(
                "method_2(I)V",
                resolved == null ? null : resolved.member(),
                "同名多条时选择器自己的描述符是唯一区分依据，相容的那条才用");
        assertNull(map.resolve(MIXIN, "tick"), "不带描述符、又有两条同名候选时不猜");
    }
}
