package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 两表合成链：{@code mojmap-srg-*.tiny} + {@code srg-intermediary-*.tiny}。
 *
 * <h2>它为什么存在</h2>
 *
 * <p>Forge 制品的 refmap 写的是 {@code L<mojmap 类>;<SRG 成员>}（实测原文：
 * {@code Lnet/minecraft/client/Options;f_92062_:Z}）。TSRG（{@code srg_to_official}）要另外从 MCP 的
 * {@code mcp_config} 取，评测环境与玩家机器上通常没有；这两张 tiny 是随仓带的，本来就在 {@code libs/maps/}。
 *
 * <p>四类用例，每类都问「该放的放了吗、该拒的拒了吗」：
 *
 * <ol>
 *   <li>字段与方法的正常投影（方法描述符里的类名必须翻成 intermediary）；
 *   <li>SRG 名在第二张表里有、但第一张表里不属于这个 mojmap 类 ⇒ 拒（不许跨类猜）；
 *   <li>两个人表都查不到 ⇒ 拒（查不到就是查不到，交给调用方记缺口）；
 *   <li>两张表的命名空间不对 ⇒ 抛（拿错表查会整批查空，而看起来完全正常）。
 * </ol>
 */
class SrgMappingTinyChainTest {

    private static final String MOJMAP_SRG = String.join("\n",
            "tiny\t2\t0\tmojmap\tsrg",
            "c\tnet/minecraft/client/Options\tnet/minecraft/src/C_3401_",
            "\tf\tZ\thideGui\tf_92062_",
            "\tm\t(Lnet/minecraft/world/entity/Entity;)V\ttick\tm_5773_",
            "c\tnet/minecraft/world/entity/Entity\tnet/minecraft/src/C_1193_",
            "\tm\t()V\tkill\tm_6075_");

    private static final String SRG_INTERMEDIARY = String.join("\n",
            "tiny\t2\t0\tsrg\tintermediary",
            "c\tnet/minecraft/src/C_3401_\tnet/minecraft/class_3469",
            "\tf\tZ\tf_92062_\tfield_1842",
            "\tm\t(Lnet/minecraft/src/C_1193_;)V\tm_5773_\tmethod_5773",
            "c\tnet/minecraft/src/C_1193_\tnet/minecraft/class_1297",
            "\tm\t()V\tm_6075_\tmethod_15401");

    @Test
    void fieldAndMethodProjectIntoTheRuntimeNamespace(@TempDir Path directory) throws IOException {
        SrgMapping mapping = chain(directory);

        assertEquals(
                Optional.of("field_1842:Z"),
                mapping.projectMember("net.minecraft.client.Options", "f_92062_:Z"),
                "字段：SRG 名要换成 intermediary 名，描述符后缀原样保留");
        assertEquals(
                Optional.of("method_5773(Lnet/minecraft/class_1297;)V"),
                mapping.projectMember("net.minecraft.client.Options", "m_5773_(Lnet/minecraft/world/entity/Entity;)V"),
                "方法：描述符里的类名也要从 srg 翻到 intermediary，否则索引按 name+descriptor 查不中");
        assertEquals(
                Optional.of("field_1842:Z"),
                mapping.projectMember("net.minecraft.client.Options", "f_92062_F"),
                "MCP 的「SRG + 类型后缀」写法（f_92940_F）要先剥后缀再查");
    }

    @Test
    void srgNameFromAnotherClassIsNotBorrowed(@TempDir Path directory) throws IOException {
        SrgMapping mapping = chain(directory);

        assertEquals(
                Optional.of("method_15401()V"),
                mapping.projectMember("net.minecraft.world.entity.Entity", "m_6075_()V"),
                "正例：这个 SRG 名在第一张表里就属于 Entity");
        assertEquals(
                Optional.empty(),
                mapping.projectMember("net.minecraft.client.Options", "m_6075_()V"),
                "反向：同一个 SRG 名在第二张表里能查到，但第一张表里它属于另一个类，不许跨类借用");
    }

    @Test
    void unknownSrgNameStaysUnknown(@TempDir Path directory) throws IOException {
        SrgMapping mapping = chain(directory);

        assertFalse(
                mapping.projectMember("net.minecraft.client.Options", "f_99999_:Z").isPresent(),
                "两张表都没有这个名字：查不到不等于不存在，返回空让调用方如实记缺口");
        assertFalse(
                mapping.projectMember("net.minecraft.client.NotAClass", "f_92062_:Z").isPresent(),
                "类不在表里同样是查不到，不许按名字单独命中");
    }

    @Test
    void tablesWithWrongNamespacesAreRejected(@TempDir Path directory) throws IOException {
        Path swapped = directory.resolve("swapped.tiny");
        Files.writeString(swapped, String.join("\n",
                "tiny\t2\t0\tmojmap\tintermediary",
                "c\tnet/minecraft/src/C_1193_\tnet/minecraft/class_1297"), StandardCharsets.UTF_8);
        Path mojmapSrg = write(directory, "mojmap-srg-test.tiny", MOJMAP_SRG);

        IOException refused = assertThrows(
                IOException.class,
                () -> SrgMapping.parseTinyChain(mojmapSrg, swapped),
                "把 srg→intermediary 那张当 srg 侧的表喂进来，必须当场拒：查空却看起来正常是最难查的一种坏");
        assertTrue(
                refused.getMessage().contains("命名空间"),
                () -> "拒绝理由要点名命名空间不对，实际: " + refused.getMessage());
        assertTrue(chain(directory).projectMember("net.minecraft.client.Options", "f_92062_:Z").isPresent(),
                "反向自证：同一份夹具在命名空间正确时确实投影得出来");
    }

    private static SrgMapping chain(Path directory) throws IOException {
        Path mojmapSrg = write(directory, "mojmap-srg-test.tiny", MOJMAP_SRG);
        Path srgIntermediary = write(directory, "srg-intermediary-test.tiny", SRG_INTERMEDIARY);
        return SrgMapping.parseTinyChain(mojmapSrg, srgIntermediary);
    }

    private static Path write(Path directory, String name, String content) throws IOException {
        Path file = directory.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

}
