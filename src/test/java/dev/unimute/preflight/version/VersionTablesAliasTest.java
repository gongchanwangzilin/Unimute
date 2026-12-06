package dev.unimute.preflight.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code aliases} 是 manifest 里唯一一个不含判定数据的根键：它只回答「旧名字问你哪一张表」。
 *
 * <p>两条用例各钉一头：放行之后旧名必须真的查到那张表、而且查到的还是同一个版本（不是多出一个版本）；
 * 放行的同时根键白名单不许被顺手关掉——否则这次改动等于把「不认识的键一律拒」整条去掉。
 */
class VersionTablesAliasTest {

    @TempDir
    Path temp;

    private void writeAliasTables(Path directory, String canonical, String alias) throws IOException {
        ObjectNode manifest = TestTables.manifest();
        TestTables.lineage(manifest, canonical);
        manifest.putArray("tables").add(TestTables.tableEntry(directory, canonical,
                List.of(TestTables.Row.type("net/minecraft/class_310")), "net/minecraft/"));
        manifest.putObject("aliases").putArray(canonical).add(alias);
        TestTables.writeManifest(directory, manifest);
    }

    @Test
    void oldNameResolvesToTheSameTableWithoutBecomingAVersion() throws IOException {
        Path directory = temp.resolve("tables");
        writeAliasTables(directory, "26.1", "1.22");
        VersionTables tables = VersionTables.load(directory);

        SymbolTable byAlias = tables.table("1.22", "intermediary").table();
        SymbolTable byName = tables.table("26.1", "intermediary").table();
        assertEquals("26.1", byAlias.identity().version(), "旧名查到的是规范名那张表");
        assertEquals(byName.identity().sha256(), byAlias.identity().sha256(), "两张必须是同一份字节");
        assertTrue(tables.hasTable("1.22", "intermediary"));
        assertTrue(tables.hasVersion("1.22"));
        assertEquals(List.of("26.1"), tables.lineage(), "别名不进 lineage：它是同一个版本，不是第二个版本");
        assertEquals(List.of("26.1"), tables.versions());
    }

    @Test
    void unknownRootKeyIsStillRejected() throws IOException {
        Path directory = temp.resolve("tables");
        writeAliasTables(directory, "26.1", "1.22");
        ObjectNode manifest = (ObjectNode) new ObjectMapper()
                .readTree(Files.readString(directory.resolve("manifest.json")));
        manifest.putArray("alias").add("1.22");
        TestTables.writeManifest(directory, manifest);

        TableRejected rejected = assertThrows(TableRejected.class, () -> VersionTables.load(directory));
        assertTrue(rejected.getMessage().contains("不认识的头键"), rejected.getMessage());
        assertTrue(rejected.getMessage().contains("alias"), "报告里要写出是哪个键：" + rejected.getMessage());
    }

    @Test
    void aliasThatIsAlsoARealVersionIsRejected() throws IOException {
        Path directory = temp.resolve("tables");
        ObjectNode manifest = TestTables.manifest();
        TestTables.lineage(manifest, "1.21.11", "26.1");
        manifest.putArray("tables")
                .add(TestTables.tableEntry(directory, "1.21.11",
                        List.of(TestTables.Row.type("net/minecraft/class_310")), "net/minecraft/"))
                .add(TestTables.tableEntry(directory, "26.1",
                        List.of(TestTables.Row.type("net/minecraft/class_320")), "net/minecraft/"));
        manifest.putObject("aliases").putArray("26.1").add("1.21.11");
        TestTables.writeManifest(directory, manifest);

        TableRejected rejected = assertThrows(TableRejected.class, () -> VersionTables.load(directory));
        assertTrue(rejected.getMessage().contains("两个名字都能查表"), rejected.getMessage());
    }
}
