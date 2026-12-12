package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 装载单元层：一个制品展开成 N 个可独立装载的单元，每份描述符声明各成一个。
 *
 * <p>正反两面都在这里：单声明制品出一个单元、多声明制品出多个单元且每个说得出来源描述符；
 * 同一个 modId 两个<b>实质化</b>版本显式拒绝；侧别不同只留痕不拒绝；桩声明不得否决真声明。
 *
 * <p>最后一条用例钉的是「单声明制品行为与今天逐字节一致」的结构前提：单元层<b>不往</b>
 * {@link UmIr.Mod} 里加任何字段——制品声明面的 JSON 字段集合与今天完全相同，单元是 Mod 之外的一层。
 */
class LoadUnitExpansionTest {

    private static final String FABRIC_JSON = "fabric.mod.json";
    private static final String MODS_TOML = "META-INF/mods.toml";
    private static final String NEOFORGE_TOML = "META-INF/neoforge.mods.toml";
    private static final String FABRIC_ITF = "net/fabricmc/api/ModInitializer";
    private static final String FORGE_MOD = "Lnet/minecraftforge/fml/common/Mod;";

    @Test
    void singleDeclarationArtifactIsOneExclusiveUnit(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, entries(
                FABRIC_JSON, fabricJson("singlemod", "1.0.0", "\"main\": [\"com.example.Probe\"]"),
                "com/example/Probe.class", implementing("com/example/Probe")));

        LoadUnits.Expanded expanded = expanded(jar);

        assertEquals(1, expanded.units().size(), () -> "单声明制品必须只出一个单元: " + expanded.units());
        UmIr.LoadUnit unit = expanded.units().get(0);
        assertEquals("FABRIC", unit.loader());
        assertEquals("singlemod", unit.modId());
        assertEquals("1.0.0", unit.version());
        assertEquals(UmIr.Side.BOTH, unit.side());
        assertEquals(FABRIC_JSON, unit.descriptor());
        assertEquals("/", unit.pointer());
        assertEquals("fabric.mod.json#/", unit.unitId());
        assertTrue(unit.substantiated(), "入口点类在制品里，这份声明是被实质化的");
        assertEquals(UmIr.UnitSharing.EXCLUSIVE, unit.sharing(), "只有一个单元时没有任何人共享这份字节");
    }

    /**
     * 三份描述符、同一个 modId（yacl 的真实形态）：展开成三个单元，每个说得出来源描述符与归属加载器。
     *
     * <p>三份声明版本相同、侧别相同，所以这里不构成冲突——它们共享同一份制品字节。
     */
    @Test
    void everyDeclarationBecomesItsOwnUnit(@TempDir Path directory) throws Exception {
        String id = "yet_another_config_lib_v3";
        Path jar = jar(directory, entries(
                FABRIC_JSON, fabricJson(id, "3.6.6+1.20.1-fabric", "\"main\": [\"com.example.Probe\"]"),
                "com/example/Probe.class", implementing("com/example/Probe"),
                MODS_TOML, modsToml(id, "3.6.6+1.20.1-fabric"),
                NEOFORGE_TOML, neoforgeToml(id, "3.6.6+1.20.1-fabric")));

        LoadUnits.Expanded expanded = expanded(jar);

        assertEquals(3, expanded.units().size(), () -> "三份声明必须各成一个单元: " + expanded.units());
        Set<String> descriptors = new TreeSet<>();
        Set<String> loaders = new TreeSet<>();
        for (UmIr.LoadUnit unit : expanded.units()) {
            assertEquals(id, unit.modId());
            descriptors.add(unit.descriptor());
            loaders.add(unit.loader());
            assertEquals(UmIr.UnitSharing.SHARED, unit.sharing(), "多单元制品共享同一份字节");
        }
        assertEquals(Set.of(FABRIC_JSON, MODS_TOML, NEOFORGE_TOML), descriptors);
        assertEquals(Set.of("FABRIC", "FORGE", "NEOFORGE"), loaders, "归属加载器按来源格式作答");
        // 未实质化的两份照样展开，但标记为桩：下游据此不把它当成可装载的一份。
        assertEquals(
                1,
                expanded.units().stream().filter(UmIr.LoadUnit::substantiated).count(),
                () -> "只有 fabric 侧被代码实质化: " + expanded.units());
    }

    /**
     * 同一个 modId、两份<b>都被实质化</b>的声明写了两个版本：显式拒绝，两份原文都列出来。
     *
     * <p>静默选一份就是替制品做一个它自己都没做的决定；合成一个不存在的版本号更糟。
     */
    @Test
    void twoVersionsUnderOneIdAreRefusedWithBothOriginals(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, entries(
                FABRIC_JSON, fabricJson("dualmod", "1.0.0", "\"main\": [\"com.example.Probe\"]"),
                "com/example/Probe.class", implementing("com/example/Probe"),
                MODS_TOML, modsToml("dualmod", "2.0.0"),
                "com/example/ForgeMod.class", modAnnotated("com/example/ForgeMod")));

        LoadUnits.Refused refused = assertInstanceOf(LoadUnits.Refused.class, LoadUnits.expand(SourceJar.open(jar)));

        assertEquals("MOD_ID_DECLARED_TWICE", refused.refusal().code());
        String detail = refused.refusal().detail();
        assertTrue(detail.contains("dualmod"), detail);
        assertTrue(detail.contains("1.0.0"), () -> "两份原文都要列出来: " + detail);
        assertTrue(detail.contains("2.0.0"), () -> "两份原文都要列出来: " + detail);
        assertTrue(detail.contains(FABRIC_JSON) && detail.contains(MODS_TOML), () -> "要点名两份来源: " + detail);
        assertTrue(refused.units().isEmpty(), "拒绝时不给单元清单");
    }

    /**
     * 同一个 modId、版本相同、侧别不同（BadOptimizations 的真实形态）：不拒绝。
     *
     * <p>侧别是逐单元的，两个单元各带各的侧别，谁也没被丢掉；拿侧别拒绝会把一件正常制品判死。
     * 但这件事必须留一行说明——「没拿它做判决」与「它比过了、一致」在下游是两个前提。
     */
    @Test
    void sideDivergenceKeepsEachSideAndIsNotRefused(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, entries(
                FABRIC_JSON, """
                        {
                          "schemaVersion": 1,
                          "id": "clientmod",
                          "version": "3.0.1",
                          "environment": "client",
                          "entrypoints": { "main": ["com.example.Probe"] }
                        }
                        """,
                "com/example/Probe.class", implementing("com/example/Probe"),
                MODS_TOML, modsToml("clientmod", "3.0.1"),
                "com/example/ForgeMod.class", modAnnotated("com/example/ForgeMod")));

        LoadUnits.Expanded expanded = expanded(jar);

        assertEquals(2, expanded.units().size(), () -> "侧别不同不合并、也不丢: " + expanded.units());
        Map<String, UmIr.Side> sides = new LinkedHashMap<>();
        for (UmIr.LoadUnit unit : expanded.units()) {
            sides.put(unit.loader(), unit.side());
        }
        assertEquals(UmIr.Side.CLIENT, sides.get("FABRIC"));
        assertEquals(UmIr.Side.BOTH, sides.get("FORGE"), "Forge 1.20.1 没写 clientSideOnly 时缺省是两侧");
        assertTrue(
                expanded.notes().stream().anyMatch(note -> note.contains("侧别不同")),
                () -> "侧别不一致必须留一行: " + expanded.notes());
    }

    /** 一份 toml 的多个 {@code [[mods]]} 节各成一个单元（embeddium 的真实形态：同 jar 声明两个模组）。 */
    @Test
    void multiModsTomlSectionsExpandPerSection(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, entries(
                MODS_TOML, """
                        modLoader="javafml"
                        loaderVersion="[47,)"

                        [[mods]]
                        modId="embeddium"
                        version="0.3.31"

                        [[mods]]
                        modId="rubidium"
                        version="0.3.31"
                        """,
                "com/example/ForgeMod.class", modAnnotated("com/example/ForgeMod")));

        LoadUnits.Expanded expanded = expanded(jar);

        assertEquals(2, expanded.units().size(), () -> "两节就是两个单元: " + expanded.units());
        Set<String> pointers = new TreeSet<>();
        Set<String> ids = new TreeSet<>();
        for (UmIr.LoadUnit unit : expanded.units()) {
            pointers.add(unit.pointer());
            ids.add(unit.modId());
        }
        assertEquals(Set.of("/mods/0", "/mods/1"), pointers, "节指针必须能分清是哪一节");
        assertEquals(Set.of("embeddium", "rubidium"), ids);
    }

    /**
     * 桩声明不得否决真声明（journeymap 的真实形态：Fabric 侧那份是给装错加载器的玩家看的报错桩）。
     *
     * <p>这里把桩的版本写成与真声明<b>不同</b>的值且用同一个 modId，用来钉住「未实质化的声明不参与
     * 版本一致性比较」——拿桩去否定真声明就是误杀；同时钉住「桩照样展开成一个单元」，
     * 因为它确实是一份声明，只是不可装载。
     */
    @Test
    void stubDeclarationDoesNotVetoTheRealOne(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, entries(
                FABRIC_JSON, fabricJson("journeymap", "not a fabric mod", "\"preLaunch\": [\"com.example.Stub\"]"),
                // 桩类在制品里、也引用了 net/fabricmc 类型：判据是「preLaunch 单入口」而不是「有没有类」。
                "com/example/Stub.class", implementing("com/example/Stub"),
                MODS_TOML, modsToml("journeymap", "1.20.1-6.0.8"),
                "com/example/Journeymap.class", modAnnotated("com/example/Journeymap")));

        LoadUnits.Expanded expanded = expanded(jar);

        assertEquals(2, expanded.units().size(), () -> "桩也照样展开，标记为未实质化: " + expanded.units());
        List<UmIr.LoadUnit> stubs =
                expanded.units().stream().filter(unit -> !unit.substantiated()).toList();
        assertEquals(1, stubs.size(), () -> "只有 Fabric 那份是桩: " + expanded.units());
        assertEquals("not a fabric mod", stubs.get(0).version(), "桩的版本原文要留着，不许被改写或丢弃");
        assertTrue(
                expanded.notes().stream().anyMatch(note -> note.contains("桩形态")),
                () -> "桩不参与比较这件事必须留一行: " + expanded.notes());
    }

    /**
     * 单元层不往制品声明里加任何字段：单声明制品的 {@link UmIr.Mod} 序列化后<b>顶层字段集合</b>
     * 与本轮之前完全相同，单元在它之外。
     *
     * <p>这是「单声明制品行为与今天逐字节一致」的结构证据：新增的只有 {@code LoadUnit} 这一层，
     * {@code Artifact} 与 {@code Mod} 一个字段都没动，所以制品声明面的字节不可能变。
     */
    @Test
    void unitLayerAddsNoFieldToTheArtifactDeclaration(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, entries(
                FABRIC_JSON, fabricJson("singlemode", "1.0.0", "\"main\": [\"com.example.Probe\"]"),
                "com/example/Probe.class", implementing("com/example/Probe")));

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(SourceJar.open(jar)));
        JsonNode tree = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(converted.ir()));

        Set<String> fields = new TreeSet<>();
        tree.fieldNames().forEachRemaining(fields::add);
        assertEquals(
                new TreeSet<>(List.of(
                        "umirVersion",
                        "sourceLoader",
                        "side",
                        "artifact",
                        "mod",
                        "entrypoints",
                        "mixins",
                        "dependencies",
                        "unmappedDeclarations",
                        "carriedDeclarations")),
                fields,
                () -> "制品声明的字段集合不许被单元层改动: " + fields);

        // 展开出来的唯一单元就是同一个 Mod 的同一份声明，逐项对得上——单元层只是重述它，不改它。
        LoadUnits.Expanded expanded = expanded(jar);
        assertEquals(1, expanded.units().size());
        UmIr.LoadUnit unit = expanded.units().get(0);
        assertEquals(converted.ir().mod().id(), unit.modId());
        assertEquals(converted.ir().mod().version(), unit.version());
        assertEquals(0, converted.ir().mod().provides().size());
        assertFalse(tree.toString().contains("unitId"), "单元标识属于单元层，不属于制品声明");
    }

    // ---- 夹具 ----

    private static LoadUnits.Expanded expanded(Path jar) throws Exception {
        return assertInstanceOf(LoadUnits.Expanded.class, LoadUnits.expand(SourceJar.open(jar)));
    }

    private static Path jar(Path directory, Map<String, byte[]> entries) throws Exception {
        return ModJarBuilder.write(directory, "artifact.jar", entries);
    }

    private static Map<String, byte[]> entries(Object... pairs) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            Object value = pairs[index + 1];
            entries.put(
                    (String) pairs[index],
                    value instanceof String text ? text.getBytes(StandardCharsets.UTF_8) : (byte[]) value);
        }
        return entries;
    }

    private static String fabricJson(String id, String version, String entrypoints) {
        return """
                {
                  "schemaVersion": 1,
                  "id": "%s",
                  "version": "%s",
                  "entrypoints": { %s }
                }
                """.formatted(id, version, entrypoints);
    }

    private static String modsToml(String modId, String version) {
        return """
                modLoader="javafml"
                loaderVersion="[47,)"

                [[mods]]
                modId="%s"
                version="%s"
                """.formatted(modId, version);
    }

    private static String neoforgeToml(String modId, String version) {
        return """
                modLoader="javafml"
                loaderVersion="[1,)"

                [[mods]]
                modId="%s"
                version="%s"
                """.formatted(modId, version);
    }

    private static byte[] implementing(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", new String[] {FABRIC_ITF});
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] modAnnotated(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        writer.visitAnnotation(FORGE_MOD, true).visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
