package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.MappingProfile;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * refmap 的<b>类级重命名</b>：键是裸类名、值是裸类名，与成员映射长得很像但不是一回事。
 *
 * <p>来由（主实测）：lithium 0.11.4 的 {@code @Mixin} 目标写 yarn 名
 * （{@code net.minecraft.block.ComposterBlock$ComposterInventory}），refmap 里恰好有要到
 * intermediary 的类映射，我们没贴，于是目标停在 yarn 名上，宿主索引报「vanilla 类解析不到」——
 * 看起来像索引缺类，其实是转换层没把映射贴上去。
 */
class RefMapClassRenameTest {

    private static final String MIXIN = "me/jellysquid/mods/lithium/mixin/alloc/composter/ComposterMixin$ComposterBlockComposterInventoryMixin";

    @Test
    void bareClassNameEntryRenamesTheTargetClass() throws Exception {
        RefMap refMap = RefMap.parse(json("""
                {
                  "mappings": {
                    "%s": {
                      "net.minecraft.block.ComposterBlock$ComposterInventory": "net/minecraft/class_3962$class_3963"
                    }
                  }
                }
                """.formatted(MIXIN)), SrgMapping.shared(), MappingProfile.minecraft1201());

        assertTrue(refMap.hasClassRenames(), "裸类名条目必须被认成类映射，不是被丢掉");
        assertEquals(
                "net.minecraft.class_3962$class_3963",
                refMap.renameClass(MIXIN.replace('/', '.'), "net.minecraft.block.ComposterBlock$ComposterInventory"));
    }

    @Test
    void memberEntryIsNotMistakenForAClassMapping() throws Exception {
        RefMap refMap = RefMap.parse(json("""
                {
                  "mappings": {
                    "%s": {
                      "maybeLoad": "Lnet/minecraft/class_3962;method_5494()V"
                    }
                  }
                }
                """.formatted(MIXIN)), SrgMapping.shared(), MappingProfile.minecraft1201());

        assertFalse(refMap.hasClassRenames(), "成员条目的值是 L<class>;member，不是类映射");
        assertEquals(
                "net.minecraft.block.ComposterBlock",
                refMap.renameClass(MIXIN.replace('/', '.'), "net.minecraft.block.ComposterBlock"),
                "没命中类映射时目标类名必须原样返回，不许猜一个名字");
    }

    @Test
    void dottedMixinKeyInTheRefmapIsAlsoAccepted() throws Exception {
        // refmap 的键两种写法在真实制品里都出现过（内部名 me/foo/Bar 与点分 me.foo.Bar）。
        // 判据是明确的：类名只有一种身份，点与斜杠是同一个名字的两种书写，两边都归一化后比较——
        // 这不是容错，而是「同一个名字」的定义。两种写法各有一条用例钉住。
        RefMap refMap = RefMap.parse(json("""
                {
                  "mappings": {
                    "me.jellysquid.mods.lithium.mixin.alloc.composter.ComposterMixin$ComposterBlockComposterInventoryMixin": {
                      "net.minecraft.block.ComposterBlock$ComposterInventory": "net/minecraft/class_3962$class_3963"
                    }
                  }
                }
                """), SrgMapping.shared(), MappingProfile.minecraft1201());

        assertTrue(refMap.hasClassRenames());
        assertEquals(
                "net.minecraft.class_3962$class_3963",
                refMap.renameClass(MIXIN.replace('/', '.'), "net.minecraft.block.ComposterBlock$ComposterInventory"));
    }

    @Test
    void unknownMixinHasNoRenames() throws Exception {
        RefMap refMap = RefMap.parse(json("""
                {
                  "mappings": {
                    "%s": {
                      "net.minecraft.block.ComposterBlock": "net/minecraft/class_3962"
                    }
                  }
                }
                """.formatted(MIXIN)), SrgMapping.shared(), MappingProfile.minecraft1201());

        assertEquals(
                "net.minecraft.other.Thing",
                refMap.renameClass("me/other/Mixin", "net.minecraft.other.Thing"));
    }

    @Test
    void emptyTableNeitherRenamesNorResolves() {
        RefMap refMap = RefMap.empty();
        assertFalse(refMap.hasClassRenames(), "空表没有任何类映射");
        assertEquals("net.minecraft.other.Thing", refMap.renameClass("me/other/Mixin", "net.minecraft.other.Thing"));
        assertNull(refMap.resolve("me/other/Mixin", "method_1234()V"), "空表查不到成员，必须是查不到而不是猜");
    }

    private static byte[] json(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
