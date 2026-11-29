package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * {@code fabric.mod.json} 的 {@code provides}：别名供货声明是<b>生效字段</b>，不是缺口台账。
 *
 * <p>来由（用户实测）：fabric-api 写着 {@code provides: ["fabric"]}，createaddition 要的正是
 * {@code fabric}，而我们把它记成「未映射键」，于是同组里装了 fabric-api 还报缺依赖。把它按缺口记，
 * 等于把我们自己的债记到模组头上。
 */
class ProvidesDeclarationTest {

    @Test
    void providesLandsInIdentityWithItsOrigin(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, fabricJson("fabric-api", "0.92.12", "[\"fabric\"]"));

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(SourceJar.open(jar)));

        List<dev.unimute.ir.UmIr.Provided> provides = converted.ir().mod().provides();
        assertEquals(1, provides.size());
        assertEquals("fabric", provides.get(0).modId());
        assertEquals("fabric.mod.json", provides.get(0).origin().path());
        assertTrue(converted.ir().unmappedDeclarations().isEmpty(),
                () -> "provides 是生效字段，不许同时记成未映射声明: " + converted.ir().unmappedDeclarations());
    }

    @Test
    void illegalProvidedIdIsRefusedWithTheOriginalString(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, fabricJson("neomod", "1.0.0", "[\"Fabric API\"]"));

        FabricConverter.Outcome.Refused refused = assertInstanceOf(
                FabricConverter.Outcome.Refused.class, new FabricConverter().convert(SourceJar.open(jar)));

        assertEquals("MOD_METADATA_INVALID", refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("Fabric API"), refused.refusal().detail());
    }

    @Test
    void providingYourOwnIdIsRefusedNotSwallowed(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, fabricJson("selfmod", "1.0.0", "[\"selfmod\"]"));

        FabricConverter.Outcome.Refused refused = assertInstanceOf(
                FabricConverter.Outcome.Refused.class, new FabricConverter().convert(SourceJar.open(jar)));

        assertEquals("MOD_METADATA_INVALID", refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("selfmod"), refused.refusal().detail());
        assertTrue(refused.refusal().detail().contains("自依赖"), refused.refusal().detail());
    }

    @Test
    void descriptorWithoutProvidesHasAnEmptyList(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, """
                { "schemaVersion": 1, "id": "plain", "version": "1.0.0" }
                """);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(SourceJar.open(jar)));

        assertTrue(converted.ir().mod().provides().isEmpty());
    }

    private static Path jar(Path directory, String descriptor) throws Exception {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC,
                "com/example/Probe",
                null,
                "java/lang/Object",
                new String[] {"net/fabricmc/api/ModInitializer"});
        writer.visitEnd();
        return ModJarBuilder.write(
                directory,
                "artifact.jar",
                Map.of(
                        "fabric.mod.json",
                        descriptor.getBytes(StandardCharsets.UTF_8),
                        "com/example/Probe.class",
                        writer.toByteArray()));
    }

    private static String fabricJson(String id, String version, String provides) {
        return """
                { "schemaVersion": 1, "id": "%s", "version": "%s", "provides": %s }
                """.formatted(id, version, provides);
    }
}
