package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 侧别声明的转换：{@code fabric.mod.json#environment} 与 NeoForge {@code @Mod.dist} 都必须落成
 * {@link UmIr.Side}，而不是被当成“v1 没有的表达”拒绝。
 *
 * <p>这两条是渲染组 4/4 的真实死因：Sodium / Iris 这类客户端模组一律声明 {@code environment="client"}，
 * 声明侧别在客户端模组里是常态。因此这里两侧都钉住“单侧声明可转换、缺省落成 BOTH、无法判定的取值仍拒绝”。
 */
class SideDeclarationTest {

    private static final String MOD_CLASS = "com.example.neoforge.NeoExampleMod";

    // ------------------------------------------------------------ Fabric environment

    @Test
    void fabricEnvironmentClientBecomesAClientSideDeclaration(@TempDir Path directory) throws IOException {
        Path jar = fabricMod(directory, "environment-client.jar", """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "environment": "client",
                  "entrypoints": { "main": ["com.example.mod.ExampleMod"] }
                }
                """);

        UmIr.Mod ir = convertedFabric(jar);

        assertEquals(UmIr.Side.CLIENT, ir.side());
        assertTrue(ir.unmappedDeclarations().isEmpty(), "environment=client 现在有承载字段，不得再记为未映射");
    }

    @Test
    void fabricEnvironmentServerBecomesAServerSideDeclaration(@TempDir Path directory) throws IOException {
        Path jar = fabricMod(directory, "environment-server.jar", """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "environment": "server",
                  "entrypoints": { "main": ["com.example.mod.ExampleMod"] }
                }
                """);

        assertEquals(UmIr.Side.SERVER, convertedFabric(jar).side());
    }

    @Test
    void fabricEnvironmentAsteriskAndAbsenceBothMeanBothSides(@TempDir Path directory) throws IOException {
        Path asterisk = fabricMod(directory, "environment-asterisk.jar", """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "environment": "*",
                  "entrypoints": { "main": ["com.example.mod.ExampleMod"] }
                }
                """);
        Path absent = fabricMod(directory, "environment-absent.jar", """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "entrypoints": { "main": ["com.example.mod.ExampleMod"] }
                }
                """);

        assertEquals(UmIr.Side.BOTH, convertedFabric(asterisk).side(), "\"*\" 是 Fabric 的缺省侧别");
        assertEquals(UmIr.Side.BOTH, convertedFabric(absent).side(), "没有侧别声明时缺省两侧");
    }

    @Test
    void fabricEnvironmentOutsideTheThreeDefinedValuesIsStillRefused(@TempDir Path directory) throws IOException {
        Path jar = fabricMod(directory, "environment-both.jar", """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "environment": "both",
                  "entrypoints": { "main": ["com.example.mod.ExampleMod"] }
                }
                """);

        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));

        assertEquals("UNMAPPED_DECLARATIONS", refused.refusal().code());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind());
        assertTrue(
                refused.refusal().detail().contains("environment=\"both\""),
                "拒绝理由必须点名那个无法判定的取值: " + refused.refusal().detail());
    }

    // ------------------------------------------------------------ NeoForge @Mod.dist

    @Test
    void neoForgeModDistClientBecomesAClientSideDeclaration(@TempDir Path directory) throws IOException {
        UmIr.Mod ir = convertedNeoForge(directory, "neoforge-dist-client.jar", List.of("CLIENT"));

        assertEquals(UmIr.Side.CLIENT, ir.side());
        assertEquals(1, ir.entrypoints().size(), "单侧声明的 @Mod 类仍是唯一入口点，不因侧别被丢弃");
    }

    @Test
    void neoForgeModDistDedicatedServerBecomesAServerSideDeclaration(@TempDir Path directory) throws IOException {
        assertEquals(UmIr.Side.SERVER, convertedNeoForge(directory, "neoforge-dist-server.jar", List.of("DEDICATED_SERVER"))
                .side());
    }

    @Test
    void neoForgeModDistBothAndAbsentDistBothMeanBothSides(@TempDir Path directory) throws IOException {
        assertEquals(UmIr.Side.BOTH, convertedNeoForge(directory, "neoforge-dist-both.jar", List.of("BOTH")).side());
        assertEquals(UmIr.Side.BOTH, convertedNeoForge(directory, "neoforge-dist-absent.jar", List.of()).side());
    }

    // ------------------------------------------------------------ 样本构造与取值

    private static Path fabricMod(Path directory, String fileName, String metadata) throws IOException {
        return FabricFixtures.mod(fileName, metadata)
                .classEntry("com.example.mod.ExampleMod")
                .write(directory);
    }

    private static UmIr.Mod convertedNeoForge(Path directory, String fileName, List<String> distSides)
            throws IOException {
        Path jar = ModJarBuilder.neoForge(fileName, ModJarBuilder.NEOFORGE_METADATA)
                .modClass(
                        MOD_CLASS,
                        "neomod",
                        List.of(new ModJarBuilder.ConstructorSpec(true, "()V")),
                        distSides)
                .write(directory);
        NeoForgeConverter.Outcome.Converted converted = assertInstanceOf(
                NeoForgeConverter.Outcome.Converted.class, new NeoForgeConverter().convert(jar));
        assertEquals(Files.size(jar), converted.ir().artifact().sizeBytes());
        return converted.ir();
    }

    private static UmIr.Mod convertedFabric(Path jar) throws IOException {
        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));
        return converted.ir();
    }
}
