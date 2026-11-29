package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.classification.InstanceEvidence;
import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 实例级证据（第一级）沿 {@code NestedModules.collect → LoaderClaims.select} 传到底并真的参与判定。
 *
 * <p>四条覆盖两个方向加两个「不该说话」的方向，缺一条就分不清「判据生效」和「参数被丢了」：
 * ① 实例说 Forge、制品两侧都有代码 → 听实例的；② 只有制品路径的旧入口 → 结论与从前一致、痕迹里不多一行；
 * ③ 实例来路是 UNKNOWN → 等于没有证据，不许拿家族去猜；④ 实例指的家族在制品里没被实质化 → 落回字节证据。
 */
class InstanceEvidencePassThroughTest {

    private static final String FABRIC_ITF = "net/fabricmc/api/ModInitializer";
    private static final String FORGE_MOD = "Lnet/minecraftforge/fml/common/Mod;";

    @Test
    void instanceFamilyDecidesWhenBothSidesCarryCode(@TempDir Path directory) throws Exception {
        NestedModules.Result.Collected collected = collected(NestedModules.collect(
                hybridJar(directory),
                new InstanceEvidence("/instances/forge-47", LoaderClaims.Format.FORGE,
                        InstanceEvidence.Source.LAUNCHER_PROFILE)));

        assertEquals(LoaderClaims.Format.FORGE, collected.entries().get(0).format());
        String note = hybridNote(collected);
        assertTrue(note.contains("format=forge"), () -> "实例说 Forge，就该按 Forge 装: " + note);
        assertTrue(note.contains("decidedBy=instance"), () -> "实例证据参与过就必须留痕: " + note);
    }

    @Test
    void legacyEntryKeepsTheByteEvidenceConclusion(@TempDir Path directory) throws Exception {
        NestedModules.Result.Collected collected = collected(NestedModules.collect(hybridJar(directory)));

        assertEquals(LoaderClaims.Format.FORGE, collected.entries().get(0).format());
        String note = hybridNote(collected);
        assertTrue(!note.contains("decidedBy=instance"), () -> "没有实例证据时痕迹里不许出现 instance: " + note);
    }

    @Test
    void unknownSourceNeverDecides(@TempDir Path directory) throws Exception {
        NestedModules.Result.Collected collected = collected(NestedModules.collect(
                fabricOnlyJar(directory),
                new InstanceEvidence("", LoaderClaims.Format.FORGE, InstanceEvidence.Source.UNKNOWN)));

        assertEquals(LoaderClaims.Format.FABRIC, collected.entries().get(0).format());
    }

    @Test
    void instanceFamilyWithoutCodeFallsBackToByteEvidence(@TempDir Path directory) throws Exception {
        NestedModules.Result.Collected collected = collected(NestedModules.collect(
                fabricOnlyJar(directory),
                new InstanceEvidence("/instances/forge-47", LoaderClaims.Format.FORGE,
                        InstanceEvidence.Source.LAUNCHER_PROFILE)));

        assertEquals(
                LoaderClaims.Format.FABRIC,
                collected.entries().get(0).format(),
                "实例说 Forge 而制品里只有 Fabric 代码时，必须落回字节证据");
    }

    // ---- 取证据 ----

    private static NestedModules.Result.Collected collected(NestedModules.Result result) {
        NestedModules.Result.Collected collected =
                assertInstanceOf(NestedModules.Result.Collected.class, result);
        assertEquals(1, collected.entries().size(), () -> "这个夹具只有一个模组层: " + collected.entries());
        return collected;
    }

    /** 两侧都实质化的夹具必然产出恰好一行 {@code HYBRID_FORMAT_CHOSEN}。 */
    private static String hybridNote(NestedModules.Result.Collected collected) {
        List<String> hybrid = collected.notes().stream()
                .filter(note -> note.startsWith("HYBRID_FORMAT_CHOSEN"))
                .toList();
        assertEquals(1, hybrid.size(), () -> "hybrid 必须有且只有一行痕迹: " + collected.notes());
        return hybrid.get(0);
    }

    // ---- 制品构造 ----

    private static Path hybridJar(Path directory) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(
                "fabric.mod.json",
                """
                {"schemaVersion":1,"id":"dual","version":"1.0.0","entrypoints":{"main":["com.example.DualFabric"]}}
                """
                        .getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/DualFabric.class", implementing("com/example/DualFabric"));
        entries.put("META-INF/mods.toml", toml("dual"));
        entries.put("com/example/DualForge.class", modAnnotated("com/example/DualForge"));
        return ModJarBuilder.write(directory, "hybrid.jar", entries);
    }

    private static Path fabricOnlyJar(Path directory) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(
                "fabric.mod.json",
                """
                {"schemaVersion":1,"id":"fabriconly","version":"1.0.0","entrypoints":{"main":["com.example.Only"]}}
                """
                        .getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/Only.class", implementing("com/example/Only"));
        return ModJarBuilder.write(directory, "fabriconly.jar", entries);
    }

    private static byte[] toml(String modId) {
        return """
                modLoader="javafml"
                loaderVersion="[47,)"

                [[mods]]
                modId="%s"
                version="1.0.0"
                """.formatted(modId)
                .getBytes(StandardCharsets.UTF_8);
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
        // Forge 侧的入口判据要「唯一构造器」：不写构造器时转换器会以
        // FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE 拒绝，那样这个夹具根本走不到格式判定之后。
        org.objectweb.asm.MethodVisitor init =
                writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
