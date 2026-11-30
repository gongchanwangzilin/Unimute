package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.MappingProfile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * refmap 里的 SRG 条目要逐条走投影：投出来的变成官方名，投不出来的逐条点名。
 *
 * <p>这条用例守的是「一批假缺口」的形态：接入投影之前，Forge 制品的 refmap 整表落 SRG，
 * 转换层只能记一条「这类表我们不认」然后跳过，于是一件正常模组掉一整个注入目标的落点。
 * 现在要求两种结局都能区分，而且**分摊到每条**——「3 条在表里查不到」与「整张表我们都不认」
 * 是两种不同的债，报表要能分开数。
 */
class RefMapSrgProjectionTest {

    private static final String TABLE = String.join(
            "\n",
            "tsrg2 left right",
            "net/minecraft/world/entity/Entity net/minecraft/world/entity/Entity",
            "\tm_20191_ ()Lnet/minecraft/world/phys/AABB; getBoundingBox",
            "\tf_19804_ isClientSide");

    @Test
    void projectableEntriesBecomeOfficialNames(@TempDir Path directory) throws Exception {
        SrgMapping mapping = SrgMapping.parse(table(directory));
        RefMap map = RefMap.parse(refmap("m_20191_"), Optional.of(mapping), MappingProfile.minecraft1201());

        RefMap.Resolved resolved = map.resolve("com/example/mixin/EntityMixin", "getBoundingBox");
        assertEquals("getBoundingBox()Lnet/minecraft/world/phys/AABB;", resolved.member(),
                () -> "SRG 成员要投影成官方名，实际: " + resolved.member());
        assertTrue(map.unprojectedSrg().isEmpty(), () -> "能投影的不许记成缺口: " + map.unprojectedSrg());
        assertTrue(map.mapsToSrgOnly(), "按原文统计：这张表本身确实整表落在 SRG");
    }

    @Test
    void unprojectableEntriesAreListedOneByOne(@TempDir Path directory) throws Exception {
        SrgMapping mapping = SrgMapping.parse(table(directory));
        RefMap map = RefMap.parse(refmap("m_999999_"), Optional.of(mapping), MappingProfile.minecraft1201());

        assertTrue(map.unprojectedSrg().size() == 1, () -> "投不出来的那条要单独列出: " + map.unprojectedSrg());
        String listed = map.unprojectedSrg().get(0);
        assertTrue(listed.contains("m_999999_()Lnet/minecraft/world/phys/AABB;"), listed);
        assertTrue(listed.contains("net.minecraft.world.entity.Entity"), listed);
    }

    @Test
    void withoutAMappingTableNothingIsInvented(@TempDir Path directory) throws Exception {
        RefMap map = RefMap.parse(
                refmap("m_20191_"), Optional.empty(), MappingProfile.minecraft1201());

        RefMap.Resolved resolved = map.resolve("com/example/mixin/EntityMixin", "getBoundingBox");
        assertEquals("m_20191_()Lnet/minecraft/world/phys/AABB;", resolved.member(),
                "没有映射表时原样保留 SRG：猜一个官方名比留着更糟");
        assertTrue(
                map.unprojectedSrg().contains("net.minecraft.world.entity.Entity m_20191_()Lnet/minecraft/world/phys/AABB;"),
                () -> "没有表时这条也要记成「我们投影不了」: " + map.unprojectedSrg());
    }

    private static Path table(Path directory) throws Exception {
        Path file = directory.resolve("srg_to_official.tsrg");
        Files.writeString(file, TABLE, StandardCharsets.UTF_8);
        return file;
    }

    private static byte[] refmap(String srgMember) {
        String json = """
                {"mappings": {
                   "com/example/mixin/EntityMixin": {
                     "getBoundingBox": "Lnet/minecraft/world/entity/Entity;%s()Lnet/minecraft/world/phys/AABB;"
                   }
                 }}
                """.formatted(srgMember);
        return json.getBytes(StandardCharsets.UTF_8);
    }
}
