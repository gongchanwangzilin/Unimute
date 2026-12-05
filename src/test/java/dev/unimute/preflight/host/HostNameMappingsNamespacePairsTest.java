package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * 一张表有几列就建几对：3 列表 `official mojmap intermediary` 必须能按 mojmap 名查，也能按 official 名查，
 * 而 2 列表被要求查一个它根本没有的命名空间时，必须报「这一对不存在」而不是把原名原样退回去。
 */
class HostNameMappingsNamespacePairsTest {

    private static final String THREE_COLUMN = "tiny\t2\t0\tofficial\tmojmap\tintermediary\n"
            + "c\ta\tcom/mojang/math/Axis\tnet/minecraft/class_7833\n"
            + "c\tb\tcom/mojang/math/Matrix3f\tnet/minecraft/class_7835\n";

    private static final String TWO_COLUMN = "tiny\t2\t0\tmojmap\tintermediary\n"
            + "c\tcom/mojang/math/Axis\tnet/minecraft/class_7833\n";

    @Test
    void threeColumnTableCanBeQueriedByEachSourceNamespace(@TempDir Path directory) throws IOException {
        HostNameMappings.NamespaceViews views =
                HostNameMappings.fromTinyV2AllPairs(tiny(directory, "three.tiny", THREE_COLUMN));

        assertEquals(List.of("official", "mojmap", "intermediary"), views.namespaces());
        assertEquals(
                "net/minecraft/class_7833",
                views.projectClass("mojmap", "intermediary", "com/mojang/math/Axis").orElseThrow());
        assertEquals("net/minecraft/class_7833", views.projectClass("official", "intermediary", "a").orElseThrow());
        assertEquals("a", views.projectClass("mojmap", "official", "com/mojang/math/Axis").orElseThrow());
        assertEquals(
                "net/minecraft/class_7835",
                views.projectClass("official", "intermediary", "b").orElseThrow());
        assertFalse(
                views.projectClass("mojmap", "intermediary", "com/example/NotInTable").isPresent(),
                "查不到就是查不到，不许退化成原名");
    }

    @Test
    void twoColumnTableRefusesANamespacePairItDoesNotHave(@TempDir Path directory) throws IOException {
        HostNameMappings.NamespaceViews views =
                HostNameMappings.fromTinyV2AllPairs(tiny(directory, "two.tiny", TWO_COLUMN));

        assertEquals(
                "net/minecraft/class_7833",
                views.projectClass("mojmap", "intermediary", "com/mojang/math/Axis").orElseThrow());

        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> views.projectClass("official", "intermediary", "a"));
        assertTrue(thrown.getMessage().contains("NAMESPACE_PAIR_ABSENT"), thrown.getMessage());
    }

    @Test
    void headerWithASingleNamespaceIsRefusedInsteadOfBuildingNoPairs(@TempDir Path directory) throws IOException {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> HostNameMappings.fromTinyV2AllPairs(
                        tiny(directory, "one.tiny", "tiny\t2\t0\tintermediary\nc\ta\n")));

        assertTrue(thrown.getMessage().contains("NAMESPACE_HEADER_THIN"), thrown.getMessage());
    }

    private static Path tiny(Path directory, String name, String text) throws IOException {
        Path file = directory.resolve(name);
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return file;
    }
}
