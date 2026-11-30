package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.MappingProfile;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * refmap 的<b>字段条目</b>必须能进表、能解析。
 *
 * <p>背景（真实制品 c2me 0.2.0+alpha.11.18，26 个嵌套模块）：它的 {@code @Accessor} 选择器全是字段名，
 * 而 refmap 里字段条目的值是 {@code field_35125:J}——<b>不以 {@code L} 开头、不带分号</b>。
 * 早先的解析只认方法形态（{@code L<class>;member}），于是字段条目被判「形态不认识」静默丢弃，
 * 同一批条目又被类级重命名判据（「无括号、无分号、不以 L 开头」）误收成类名。结果是一整族选择器
 * 退回命名名，预检报「目标成员解析不到」——看起来像模组写错，其实是我们的映射表读丢了。
 *
 * <p>两条用例各钉一个方向：字段条目必须解析出来（否则整族解析不到）；类映射表不许被字段条目污染
 * （否则 {@code renameClass} 会把一个描述符当成类名还回去）。
 */
class RefMapFieldEntryTest {

    private static final String MIXIN = "com/ishland/c2me/base/mixin/access/IAtomicSimpleRandomDeriver";

    private static RefMap parse(String json) throws Exception {
        return RefMap.parse(
                json.getBytes(StandardCharsets.UTF_8), SrgMapping.shared(), MappingProfile.minecraft1201());
    }

    /** 字段条目（{@code name:descriptor}）必须能解析成 intermediary 字段名 + 描述符。 */
    @Test
    void fieldEntryIsCarriedAndResolves() throws Exception {
        RefMap map = parse("""
                {
                  "mappings": {
                    "%s": {
                      "seed": "field_35125:J",
                      "surfaceHeights": "field_35692:[D",
                      "worker": "field_21505:Lnet/minecraft/class_4698;"
                    }
                  }
                }
                """.formatted(MIXIN));

        assertEquals("field_35125:J", map.resolve(MIXIN, "seed").member(), "基本类型字段");
        assertEquals("field_35692:[D", map.resolve(MIXIN, "surfaceHeights").member(), "数组字段");
        assertEquals("field_21505:Lnet/minecraft/class_4698;", map.resolve(MIXIN, "worker").member(), "引用类型字段");
        assertTrue(map.unreadableValues().isEmpty(), "三种字段形态都必须读得懂");
    }

    /** 字段条目不得进类级重命名表：{@code field_35125:J} 不是类名。 */
    @Test
    void fieldEntryIsNotMistakenForAClassRename() throws Exception {
        RefMap map = parse("""
                {
                  "mappings": {
                    "%s": {
                      "seed": "field_35125:J",
                      "net.minecraft.server.world.ServerChunkManager": "net/minecraft/class_3215"
                    }
                  }
                }
                """.formatted(MIXIN));

        assertTrue(map.hasClassRenames(), "真正的类级条目仍然要进类映射表");
        assertEquals("net.minecraft.class_3215",
                map.renameClass("com.ishland.c2me.base.mixin.access.IAtomicSimpleRandomDeriver",
                        "net.minecraft.server.world.ServerChunkManager"),
                "点分名的类条目要能改名");
        assertEquals("field_35125:J", map.renameClass(
                        "com.ishland.c2me.base.mixin.access.IAtomicSimpleRandomDeriver", "field_35125:J"),
                "字段描述符不是类名，改名表必须原样返回");
    }

    /** 方法条目照旧：{@code L<class>;member} 同时给出声明类。 */
    @Test
    void methodEntryStillCarriesItsOwnerClass() throws Exception {
        RefMap map = parse("""
                {
                  "mappings": {
                    "%s": {
                      "getChunk(IILnet/minecraft/world/chunk/ChunkStatus;Z)Lnet/minecraft/world/chunk/Chunk;":
                        "Lnet/minecraft/class_3215;method_12121(IILnet/minecraft/class_2806;Z)Lnet/minecraft/class_2791;"
                    }
                  }
                }
                """.formatted(MIXIN));

        RefMap.Resolved resolved = map.resolve(MIXIN, "getChunk(IILnet/minecraft/world/chunk/ChunkStatus;Z)Lnet/minecraft/world/chunk/Chunk;");
        assertEquals("method_12121(IILnet/minecraft/class_2806;Z)Lnet/minecraft/class_2791;", resolved.member());
        assertEquals("net.minecraft.class_3215", resolved.ownerClass());
    }

    /**
     * 读不懂的值必须留痕，不许静默丢。
     *
     * <p>这条是「查不到 ≠ 不存在」的守卫：一条读不懂的条目意味着那张表在这一行上是空的，
     * 调用方要能据此记缺口，而不是让选择器悄悄退回命名名、再由预检报成「目标成员不存在」。
     */
    @Test
    void unreadableValueIsRecordedInsteadOfDroppedSilently() throws Exception {
        RefMap map = parse("""
                {
                  "mappings": {
                    "%s": {
                      "mystery": "??? neither class nor member ???"
                    }
                  }
                }
                """.formatted(MIXIN));

        assertEquals(1, map.unreadableValues().size(), "读不懂的条目要记账");
        assertTrue(map.unreadableValues().get(0).contains("mystery"));
        assertNull(map.resolve(MIXIN, "mystery"), "读不懂就是不参与解析，不能编一个映射出来");
        assertFalse(map.mapsToSrgOnly(), "没有 SRG 条目时不许被判成纯 SRG 表");
    }
}
