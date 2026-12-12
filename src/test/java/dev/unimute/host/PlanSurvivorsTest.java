package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import dev.unimute.host.LoaderPipeline;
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

    /**
     * 归一在装载层面的**可观测作用**：两份声明点名同一个类时，交给下游的单元只剩一个。
     *
     * <p>这条是「归一不是空转」的证据：`PlanUniqueness` 的 `owners` 真的被装载路径消费了——
     * 被合并的单元不再出现在 `Stage.Converted#units()` 里，台账里有一行 `MERGE_UNIT_CLASSES before=2 after=1`。
     */
    @Test
    void mergedUnitIsNotHandedToTheLoadPath(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path dual = dualDeclarationMod(directory.resolve("mods"));

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Stage stage = pipeline.convert(LoaderPipeline.ordered(List.of(dual)));

        LoaderPipeline.Stage.Converted converted =
                assertInstanceOf(LoaderPipeline.Stage.Converted.class, stage, () -> "转换必须成功: " + stage);
        assertEquals(1, converted.units().size(),
                () -> "两份声明点名同一个类：归一只留一个单元交给装载路径: " + converted.units());
        assertTrue(
                pipeline.formatNotes().stream().anyMatch(note -> note.startsWith("MERGE_UNIT_CLASSES")
                        && note.contains("before=2") && note.contains("after=1")),
                () -> "台账要能算出省了几份: " + pipeline.formatNotes());
    }

    /** 守卫正例：内嵌模块 `外层!/内层` 的制品名能通过（它的外层在本次输入里）。 */
    @Test
    void nestedModuleInsideAnInputArtifactPassesTheGuard(@TempDir Path directory) throws IOException {
        Path outer = directory.resolve("outer.jar");
        LoaderPipeline.requireSurvivorsWithinArtifacts(
                List.of(umIr("outer.jar!/META-INF/jars/inner.jar", "innermod")),
                List.of(outer),
                List.of("innermod"));
    }

    /** 守卫反例：同一个 modId 两个幸存者必须被抓住（唯一性没做完）。 */
    @Test
    void duplicateModIdAmongSurvivorsIsRefusedByTheGuard(@TempDir Path directory) throws IOException {
        Path outer = directory.resolve("outer.jar");
        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> LoaderPipeline.requireSurvivorsWithinArtifacts(
                        List.of(umIr("outer.jar", "sameid"), umIr("outer.jar", "sameid")),
                        List.of(outer),
                        List.of("sameid")));
        assertTrue(failure.getMessage().contains("同一个 modId 出现了两次"), failure.getMessage());
    }

    /** 计划期存活集合里出现不属于本次输入的制品：同样必须被抓住。 */
    @Test
    void survivorFromAnArtifactThatWasNotAnInputIsRefusedByTheGuard(@TempDir Path directory) throws IOException {
        Path outer = directory.resolve("outer.jar");
        IllegalStateException failure = assertThrows(
                IllegalStateException.class,
                () -> LoaderPipeline.requireSurvivorsWithinArtifacts(
                        List.of(umIr("somebody-else.jar", "xmod")), List.of(outer), List.of("xmod")));
        assertTrue(failure.getMessage().contains("不属于本次输入的制品"), failure.getMessage());
    }

    /** 一份最小 UMIR 模组：只为了让守卫拿到「制品名 + modId」两样东西。 */
    private static UmIr.Mod umIr(String artifactFileName, String modId) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                new UmIr.Artifact(artifactFileName, "0".repeat(64), 1L),
                new UmIr.Identity(modId, "1.0.0", null),
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }

    /** 两份描述符点名**同一个类**、同一个 modId：A3 的归一必须把它合成一个单元。 */
    private static Path dualDeclarationMod(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", ("""
                {
                  "schemaVersion": 1,
                  "id": "dualmod",
                  "version": "1.0.0",
                  "entrypoints": { "main": ["com.example.Dual"] },
                  "depends": { "minecraft": "1.20.1" }
                }
                """).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        entries.put("META-INF/mods.toml", ("""
                modLoader="javafml"
                loaderVersion="[47,)"

                [[mods]]
                modId="dualmod"
                version="1.0.0"
                """).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        entries.put("com/example/Dual.class", dualClass("com/example/Dual"));
        return ModJarBuilder.write(directory, "dual.jar", entries);
    }

    /** 同一个类既是 Fabric 入口点（实现了 ModInitializer）又是 Forge 的 @Mod 类。 */
    private static byte[] dualClass(String internalName) {
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(0);
        writer.visit(
                org.objectweb.asm.Opcodes.V17,
                org.objectweb.asm.Opcodes.ACC_PUBLIC,
                internalName,
                null,
                "java/lang/Object",
                new String[] {"net/fabricmc/api/ModInitializer"});
        writer.visitAnnotation("Lnet/minecraftforge/fml/common/Mod;", true).visitEnd();
        // 一个 public 无参构造器：Forge 侧只在这种形态（或带 FMLJavaModLoadingContext 的那个）下判得出唯一实例来源，
        // 缺了它 Forge 转换器会按 FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE 拒绝——那时本用例验的就不是归一并了。
        org.objectweb.asm.MethodVisitor init =
                writer.visitMethod(org.objectweb.asm.Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(org.objectweb.asm.Opcodes.ALOAD, 0);
        init.visitMethodInsn(
                org.objectweb.asm.Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(org.objectweb.asm.Opcodes.RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();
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
