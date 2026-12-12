package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 计划期唯一性的出口守卫：**存活集合与本次输入的制品清单一一对应**。
 *
 * <p>这条断言补的是债页 B 栏那一格：{@code Verdict.Planned.survivors()} 是计划期的唯一性出口，
 * 而在它之前全仓没有一条断言——顺序与成员只经 {@code modIds()} / {@code mods()} 出去，唯一性本身没人验。
 * 这里正面钉三件事：每个幸存者都来自本次输入、modId 不重复、一个制品一个幸存者。
 *
 * <p>另有一条反向钉住「台账不许混进语义通道」：{@code SAME_BYTES} / {@code REGISTRATION} 是观测，
 * 它们只能出现在启动摘要那一栏，不许出现在 {@code unmappedDebts()}（那个通道说的是「制品声明我们没承载」）。
 */
class PlanSurvivorsTest {

    private static final String MINECRAFT_ENTRY = "net/minecraft/client/MinecraftClient.class";

    @Test
    void survivorsCorrespondOneToOneWithTheInputArtifacts(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        // 两件**没有 mixin**的制品：本用例只验计划期的成员对应关系，不验注入落点（两件都 OVERWRITE 同一处
        // 会先撞 MIXIN_SLOT_EXCLUSIVE_CONFLICT，那是另一条判据的事）。
        Path firstCopy = plainMod(directory.resolve("mods/first"), "a-first.jar", "examplemod");
        Path secondCopy = plainMod(directory.resolve("mods/second"), "b-second.jar", "othermod");

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Verdict verdict = pipeline.load(
                List.of(firstCopy, secondCopy), JarInjectionTargetRegistry.fromHostJar(host));

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class, verdict, () -> "两件正常制品必须进计划: " + verdict);
        // 记录的成员名是 mods()：它就是计划期的存活集合（债页 B 栏说的 survivors 指这一栏）。
        List<String> survivorArtifacts = planned.mods().stream()
                .map(mod -> mod.artifact().fileName())
                .toList();
        assertEquals(
                Set.of("a-first.jar", "b-second.jar"),
                new TreeSet<>(survivorArtifacts),
                () -> "存活集合必须与输入制品一一对应: " + survivorArtifacts);
        List<String> ids = planned.mods().stream().map(mod -> mod.mod().id()).toList();
        assertEquals(new TreeSet<>(ids).size(), ids.size(), () -> "存活集合里同一个 modId 不许出现两次: " + ids);
        assertEquals(new TreeSet<>(planned.modIds()), new TreeSet<>(ids), "modIds 与存活集合说的必须是同一批");
    }

    @Test
    void uniquenessLedgerNeverEntersTheDeclarationChannel(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path first = plainMod(directory.resolve("mods/first"), "a-first.jar", "examplemod");

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Verdict verdict = pipeline.load(
                List.of(first), JarInjectionTargetRegistry.fromHostJar(host));

        assertInstanceOf(LoaderPipeline.Verdict.Planned.class, verdict, () -> "单件正常制品必须进计划: " + verdict);
        assertTrue(
                pipeline.unmappedDebts().stream().noneMatch(debt -> debt.contains("SAME_BYTES")
                        || debt.contains("REGISTRATION id=")),
                () -> "计划期台账是观测，不许混进「我们没承载的声明」那一栏: " + pipeline.unmappedDebts());
    }

    /**
     * 一件没有 mixin 的 Fabric 制品：入口点类实现 {@code ModInitializer}（有了它描述符才算被实质化），
     * 没有任何注入声明——这样计划期的成员只剩「哪些模组活着」，正是本用例要看的东西。
     */
    private static Path plainMod(Path directory, String fileName, String modId) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", ("""
                {
                  "schemaVersion": 1,
                  "id": "%s",
                  "version": "1.0.0",
                  "entrypoints": { "main": ["com.example.%s.Entry"] },
                  "depends": { "minecraft": "1.20.1" }
                }
                """.formatted(modId, modId)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        entries.put("com/example/" + modId + "/Entry.class", entryClass("com/example/" + modId + "/Entry"));
        return ModJarBuilder.write(directory, fileName, entries);
    }

    /** 一个实现了 {@code net.fabricmc.api.ModInitializer} 的空类：入口点类的存在就是实质化证据。 */
    private static byte[] entryClass(String internalName) {
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(0);
        writer.visit(
                org.objectweb.asm.Opcodes.V17,
                org.objectweb.asm.Opcodes.ACC_PUBLIC,
                internalName,
                null,
                "java/lang/Object",
                new String[] {"net/fabricmc/api/ModInitializer"});
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 最小宿主 jar：一条 MC 类，索引覆盖不完整——本用例只关心计划期的成员，不关心注入落点。 */
    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(MINECRAFT_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }
}
