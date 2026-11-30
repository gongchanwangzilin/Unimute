package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.classification.InstanceEvidence;
import dev.unimute.preflight.host.MappingProfile;
import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 实例级证据（第一级）沿 {@code NestedModules.collect → LoaderClaims.select} 传到底并真的参与判定。
 *
 * <p>四条覆盖两个方向加两个「不该说话」的方向，缺一条就分不清「判据生效」和「参数被丢了」：
 * ① 实例说 Forge、制品两侧都有代码 → 听实例的（{@code by=launcher}）；
 * ② 只有制品路径的旧入口 → 不由实例定；
 * ③ 实例来路是 UNKNOWN → 等于没有证据，不许拿家族去猜；
 * ④ 实例指的家族在制品里没被实质化 → 落回字节证据，并留一条「实例与制品矛盾」的痕迹。
 *
 * <p>断言只看产品自己给出的判决（{@code Chosen.by()} 与 {@code format()}），不解析人话文案：
 * 文案改一个字不该让这条用例红，而「实例这一级到底有没有说话」必须红得出来。
 */
class InstanceEvidencePassThroughTest {

    private static final String FABRIC_ITF = "net/fabricmc/api/ModInitializer";
    private static final String FORGE_MOD = "Lnet/minecraftforge/fml/common/Mod;";

    @Test
    void instanceFamilyDecidesWhenBothSidesCarryCode(@TempDir Path directory) throws Exception {
        Path jarPath = hybridJar(directory);
        InstanceEvidence forge = new InstanceEvidence(
                "/instances/forge-47", Optional.of(LoaderClaims.Format.FORGE),
                InstanceEvidence.Source.LAUNCHER_PROFILE);

        LoaderClaims.Chosen chosen = chosen(select(jarPath, forge));
        assertEquals(LoaderClaims.Format.FORGE, chosen.format(),
                () -> "实例说 Forge，就该按 Forge 装: " + chosen.notes());
        assertEquals(LoaderClaims.By.LAUNCHER, chosen.by(), () -> "判决必须记成「实例定的」: " + chosen.basis());

        NestedModules.Result.Collected collected =
                collected(NestedModules.collect(jarPath, MappingProfile.minecraft1201(), forge));
        assertEquals(LoaderClaims.Format.FORGE, collected.entries().get(0).format(),
                () -> "实例证据没传到装配入口: " + collected.notes());
    }

    @Test
    void legacyEntryKeepsTheByteEvidenceConclusion(@TempDir Path directory) throws Exception {
        Path jarPath = hybridJar(directory);

        LoaderClaims.Chosen chosen = chosen(select(jarPath));
        assertNotEquals(LoaderClaims.By.LAUNCHER, chosen.by(),
                () -> "没有实例证据时不该由实例定: " + chosen.basis());

        NestedModules.Result.Collected collected = collected(NestedModules.collect(jarPath));
        assertEquals(chosen.format(), collected.entries().get(0).format(),
                () -> "不带实例证据的装配入口结论必须与判定入口一致: " + collected.notes());
    }

    @Test
    void unknownSourceNeverDecides(@TempDir Path directory) throws Exception {
        InstanceEvidence unknown = new InstanceEvidence(
                "", Optional.of(LoaderClaims.Format.FORGE), InstanceEvidence.Source.UNKNOWN);

        LoaderClaims.Chosen chosen = chosen(select(fabricOnlyJar(directory), unknown));
        assertEquals(LoaderClaims.Format.FABRIC, chosen.format(),
                () -> "UNKNOWN 来路等于没有证据: " + chosen.basis());
        assertNotEquals(LoaderClaims.By.LAUNCHER, chosen.by(),
                () -> "判不出来时不许按家族猜: " + chosen.basis());
    }

    @Test
    void instanceFamilyWithoutCodeFallsBackToByteEvidence(@TempDir Path directory) throws Exception {
        InstanceEvidence forge = new InstanceEvidence(
                "/instances/forge-47", Optional.of(LoaderClaims.Format.FORGE),
                InstanceEvidence.Source.LAUNCHER_PROFILE);

        LoaderClaims.Chosen chosen = chosen(select(fabricOnlyJar(directory), forge));
        assertEquals(LoaderClaims.Format.FABRIC, chosen.format(),
                "实例说 Forge 而制品里只有 Fabric 代码时，必须落回字节证据");
        assertNotEquals(LoaderClaims.By.LAUNCHER, chosen.by(),
                () -> "制品没做的声明不许被实例补出来: " + chosen.basis());
        assertTrue(chosen.notes().stream().anyMatch(note -> note.startsWith(LoaderClaims.CODE_LAUNCHER_CONTRADICTS)),
                () -> "矛盾必须留痕: " + chosen.notes());
    }

    // ---- 取证据 ----

    private static LoaderClaims.Selection select(Path jarPath) throws Exception {
        return LoaderClaims.select(SourceJar.open(jarPath));
    }

    private static LoaderClaims.Selection select(Path jarPath, InstanceEvidence evidence) throws Exception {
        return LoaderClaims.select(SourceJar.open(jarPath), evidence);
    }

    private static LoaderClaims.Chosen chosen(LoaderClaims.Selection selection) {
        return assertInstanceOf(LoaderClaims.Chosen.class, selection);
    }

    private static NestedModules.Result.Collected collected(NestedModules.Result result) {
        NestedModules.Result.Collected collected =
                assertInstanceOf(NestedModules.Result.Collected.class, result);
        assertEquals(1, collected.entries().size(), () -> "这个夹具只有一个模组层: " + collected.entries());
        return collected;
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
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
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
