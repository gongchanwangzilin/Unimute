package dev.unimute.preflight.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 冲突：一件制品的类级引用有没有**任何一个**候选版本能同时满足。
 *
 * <p>四条用例各钉一种结局，唯一变量是「引用了哪些类」与「制品自己声明了什么」：
 * 没有冲突、跨版本分裂、声明与符号互相矛盾、以及「各版本缺的是同一批」——最后这一条必须答
 * {@code UNPROVEN}，它是最容易被写成「冲突」的形态，而它其实只是普通缺失。
 */
class ConflictScanTest {

    @TempDir
    Path temp;

    /** 两张表：{@code class_100} 只存在于 1.20.1，{@code class_200} 只存在于 1.21.1。 */
    private VersionTables splitTables() throws IOException {
        Path directory = temp.resolve("tables");
        ObjectNode manifest = TestTables.manifest();
        TestTables.lineage(manifest, "1.20.1", "1.21.1");
        ArrayNode tables = manifest.putArray("tables");
        tables.add(TestTables.tableEntry(directory, "1.20.1",
                List.of(TestTables.Row.type("net/minecraft/class_100")), "net/minecraft/"));
        tables.add(TestTables.tableEntry(directory, "1.21.1",
                List.of(TestTables.Row.type("net/minecraft/class_200")), "net/minecraft/"));
        TestTables.writeManifest(directory, manifest);
        return VersionTables.load(directory);
    }

    private Path jar(String fileName, String... classNames) throws IOException {
        FixtureJars.Spec spec = FixtureJars.spec("com/example/Uses");
        int index = 0;
        for (String className : classNames) {
            spec.multiArray("make" + index, className);
            index++;
        }
        return FixtureJars.jar(temp.resolve("jars"), fileName,
                Map.of("com/example/Uses", spec.bytes()), Map.of());
    }

    @Test
    void bothVersionsAreNeededSoNoSingleVersionCanSatisfyIt() throws IOException {
        Path artifact = jar("spans.jar", "net/minecraft/class_100", "net/minecraft/class_200");

        ConflictScan.Result result = ConflictScan.scan(artifact, splitTables(), List.of(), "intermediary");

        assertEquals(ConflictScan.KIND_SYMBOL_SPAN, result.kind());
        assertTrue(result.satisfying().isEmpty(), "两个版本各缺一个类，谁都不是满足集");
        assertEquals(2, result.witnesses().size());
        assertEquals("net/minecraft/class_100", result.witnesses().get(0).className());
        assertEquals(List.of("1.20.1"), result.witnesses().get(0).presentIn());
        assertEquals(List.of("1.21.1"), result.witnesses().get(0).absentIn());
        assertTrue(result.conflict());
    }

    @Test
    void oneVersionCoversEverythingSoThereIsNoConflict() throws IOException {
        Path artifact = jar("single.jar", "net/minecraft/class_100");

        ConflictScan.Result result = ConflictScan.scan(artifact, splitTables(), List.of(), "intermediary");

        assertEquals(ConflictScan.KIND_NONE, result.kind());
        assertEquals(List.of("1.20.1"), result.satisfying());
        assertTrue(result.witnesses().isEmpty(), "没有判成冲突，就不列见证");
        assertEquals(1, result.spanningClasses(), "class_100 在 1.21.1 缺席，但它不构成冲突：有版本能全装下");
    }

    /**
     * 声明说 1.21.1 能用，符号说只有 1.20.1 装得下——两个证据互相矛盾，这一档要报冲突而不是「判不了」。
     */
    @Test
    void aDeclarationThatContradictsTheSymbolsIsAConflict() throws IOException {
        Path artifact = jar("declared.jar", "net/minecraft/class_100");

        ConflictScan.Result result = ConflictScan.scan(artifact, splitTables(), List.of("1.21.1"), "intermediary");

        assertEquals(ConflictScan.KIND_DECLARED_MISMATCH, result.kind());
        assertEquals(List.of("1.20.1"), result.satisfying());
        assertTrue(result.conflict());
    }

    /**
     * 两个版本都缺同一个类：缺的是同一个符号，不是「各版本分裂」。这是普通缺失，必须答 UNPROVEN——
     * 写成冲突会把「我们这边缺一个符号」说成「制品自相矛盾」。
     */
    @Test
    void missingTheSameClassEverywhereIsNotAConflict() throws IOException {
        Path artifact = jar("ordinary.jar", "net/minecraft/class_999");

        ConflictScan.Result result = ConflictScan.scan(artifact, splitTables(), List.of(), "intermediary");

        assertEquals(ConflictScan.KIND_UNPROVEN, result.kind());
        assertTrue(result.witnesses().isEmpty());
        assertFalse(result.conflict());
        assertEquals(1, result.classesJudged());
    }
}
