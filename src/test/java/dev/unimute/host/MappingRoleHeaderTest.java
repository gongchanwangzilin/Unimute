package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 角色判据按表头列数取，不按格位钉死：**源 = 命名空间列表的第一个、目标 = 最后一个**。
 *
 * <p>真机事故（M1 第四轮）：三列表 {@code tiny 2 0 official mojmap intermediary} 的第 4/5 格是
 * {@code official}/{@code mojmap}，按格位读就得到「源 official → 目标 mojmap」，判成认不出的角色并带码拒；
 * 于是装配期无条件解析时抛 {@code INTERNAL_DEFECT}——**零模组也一样崩**，而真正的错是我们读错了列。
 *
 * <p>三个方向都钉：三列表角色正确且真能查出名字、两列表角色照旧、坏表头带码拒并把实际表头贴出来。
 */
class MappingRoleHeaderTest {

    private static final String OFFICIAL_CLASS = "acs";
    private static final String INTERMEDIARY_CLASS = "net/minecraft/class_2966";

    @Test
    void threeColumnHeaderIsReadAsOfficialToIntermediary(@TempDir Path directory) throws IOException {
        Path table = table(directory, "official.tiny", "tiny\t2\t0\tofficial\tmojmap\tintermediary",
                List.of("c\t" + OFFICIAL_CLASS + "\tnet/minecraft/Foo\t" + INTERMEDIARY_CLASS));

        ModByteProjection.TableFile read = ModByteProjection.requireHeader(table);

        assertEquals(ModByteProjection.Role.PROJECTION, read.role(),
                "三列表的源是 official、目标是 intermediary ⇒ 投影表；按格位读会读成 mojmap 并拒绝");
        assertEquals(INTERMEDIARY_CLASS, read.table().classNameOrSame(OFFICIAL_CLASS),
                "角色对了才查得到名字：official 列 acs ⇒ intermediary class_2966");
    }

    @Test
    void twoColumnHeaderKeepsItsRole(@TempDir Path directory) throws IOException {
        Path table = table(directory, "mojmap.tiny", "tiny\t2\t0\tmojmap\tintermediary",
                List.of("c\tnet/minecraft/Foo\t" + INTERMEDIARY_CLASS));

        ModByteProjection.TableFile read = ModByteProjection.requireHeader(table);

        assertEquals(ModByteProjection.Role.PROJECTION, read.role(),
                "两列表的源是 mojmap、目标是 intermediary ⇒ 投影表（这条口径不许因为三列表上线而变）");
        assertEquals(INTERMEDIARY_CLASS, read.table().classNameOrSame("net/minecraft/Foo"));
    }

    @Test
    void malformedHeadersAreRefusedWithTheActualHeader(@TempDir Path directory) throws IOException {
        Path duplicate = table(directory, "dup.tiny", "tiny\t2\t0\tofficial\tofficial", List.of());
        Path single = table(directory, "single.tiny", "tiny\t2\t0\tofficial", List.of());

        for (Path broken : List.of(duplicate, single)) {
            ModClassLoader.HostFailureException refused = assertThrows(ModClassLoader.HostFailureException.class,
                    () -> ModByteProjection.requireHeader(broken),
                    "说不清自己描述哪两个命名空间的表必须拒，不许静默挑一个: " + broken.getFileName());
            String message = refused.getMessage();
            assertTrue(message.contains(ModByteProjection.MOD_MAPPINGS_ABSENT),
                    "拒绝要带码（按码聚合只能看得见码）: " + message);
            assertTrue(message.contains(broken.getFileName().toString()),
                    "诊断要点名是哪一份表: " + message);
            assertTrue(message.contains("表头"), "诊断要把表头这一事实说出来，否则读的人核不动: " + message);
        }
    }

    private static Path table(Path directory, String name, String header, List<String> rows) throws IOException {
        Files.createDirectories(directory);
        StringBuilder text = new StringBuilder(header).append('\n');
        for (String row : rows) {
            text.append(row).append('\n');
        }
        Path file = directory.resolve(name);
        Files.writeString(file, text.toString(), StandardCharsets.UTF_8);
        return file;
    }
}
