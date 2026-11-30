package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.MappingProfile;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * refmap 的成员名映射：模组源码里写的成员名要换成运行命名空间的名字。
 *
 * <p>判据只有一条——<b>键逐字命中</b>。同名不同描述符是两个不同的成员，按名字兜底会把
 * 引用悄悄指向另一格，那种错误在运行期表现为「注入落在别的方法上」，比注入失败更难发现。
 */
class RefMapMemberNameTest {

    private static final String MIXIN = "com/example/mixin/ExampleMixin";

    private static RefMap refMap(String json) throws Exception {
        return RefMap.parse(
                json.getBytes(StandardCharsets.UTF_8), SrgMapping.shared(), MappingProfile.minecraft1201());
    }

    @Test
    void exactMemberKeyIsRenamedToTheRunningName() throws Exception {
        RefMap map = refMap("""
                {
                  "mappings": {
                    "%s": {
                      "getName()Ljava/lang/String;": "Lnet/minecraft/class_123;method_456()Ljava/lang/String;",
                      "level": "Lnet/minecraft/class_123;field_789:I"
                    }
                  }
                }
                """.formatted(MIXIN));

        assertEquals(
                List.of("field_789:I", "method_456()Ljava/lang/String;"),
                map.renameMembersExact(MIXIN, List.of("getName()Ljava/lang/String;", "level")));
    }

    @Test
    void sameNameWithAnotherDescriptorIsNotRenamed() throws Exception {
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
                List.of("getName(I)Ljava/lang/String;"),
                map.renameMembersExact(MIXIN, List.of("getName(I)Ljava/lang/String;")),
                "描述符不同就是另一个成员，不许按名字兜底");
    }

    @Test
    void memberOfAnotherMixinClassIsNotRenamed() throws Exception {
        RefMap map = refMap("""
                {
                  "mappings": {
                    "com/example/mixin/OtherMixin": {
                      "level": "Lnet/minecraft/class_123;field_789:I"
                    }
                  }
                }
                """.formatted(MIXIN));

        assertEquals(
                List.of("level"),
                map.renameMembersExact(MIXIN, List.of("level")),
                "refmap 的键是混合类，别的类的表不管这个成员");
    }

    @Test
    void renamedMembersStaySortedAndDeduplicated() throws Exception {
        RefMap map = refMap("""
                {
                  "mappings": {
                    "%s": {
                      "a": "Lnet/minecraft/class_1;field_1:I",
                      "b": "Lnet/minecraft/class_1;field_1:I",
                      "c": "Lnet/minecraft/class_1;field_2:I"
                    }
                  }
                }
                """.formatted(MIXIN));

        List<String> renamed = map.renameMembersExact(MIXIN, List.of("c", "a", "b"));

        assertEquals(List.of("field_1:I", "field_2:I"), renamed);
        assertTrue(renamed.size() < 3, "两条原始键落到同一个成员时必须去重");
    }
}
