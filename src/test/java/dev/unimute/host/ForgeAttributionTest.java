package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.failure.RefusalTally;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 合法 Forge 制品必须被归因为「加载器没有转换器」，而不是「制品坏」或「找不到元数据」。
 *
 * <p>这三条错误的归因会造成完全不同的后果：判成 {@code MOD_DEFECT} 会把我们的能力缺口记到模组作者头上，
 * 判成 {@code MOD_METADATA_MISSING} 会让人以为制品没有元数据而去做无效排查。这里用一份**结构完整的**
 * Forge 元数据（{@code modLoader}、{@code [[mods]]}、{@code [[dependencies.*]]} 都在）钉死正确结论。
 */
class ForgeAttributionTest {

    private static final String FORGE_MODS_TOML = """
            modLoader="javafml"
            loaderVersion="[54,)"
            license="MPL-2.0"

            [[mods]]
            modId="forgeconfigapiport"
            version="21.1.6"
            displayName="Forge Config API Port"

            [[dependencies.forgeconfigapiport]]
            modId="forge"
            type="required"
            versionRange="[54,)"
            ordering="NONE"
            side="BOTH"
            """;

    @Test
    void legalForgeArtifactIsAttributedToTheLoaderThatLacksAConverter(@TempDir Path directory) throws IOException {
        Path host = ModJarBuilder.write(
                directory.resolve("host"),
                "host.jar",
                Map.of(
                        "net/minecraft/client/MinecraftClient.class",
                        ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient")));
        Path forgeArtifact = ModJarBuilder.write(
                directory.resolve("mods"),
                "forgemod-1.0.0.jar",
                forgeEntries());

        LoaderPipeline.Verdict verdict = LoaderPipeline.loadAgainstHostJar(List.of(forgeArtifact), host);

        LoaderPipeline.Verdict.Refused refused =
                assertInstanceOf(LoaderPipeline.Verdict.Refused.class, verdict, () -> "Forge 制品没有转换器，必须拒绝: " + verdict);
        assertEquals(1, refused.refusals().size());
        assertEquals(
                "SOURCE_LOADER_UNSUPPORTED",
                refused.refusals().get(0).code(),
                "合法 Forge 制品应当因加载器缺转换器而被拒绝，并给出这个专码");
        assertEquals(
                FailureKind.LOADER_DEFECT,
                refused.refusals().get(0).kind(),
                "缺的是我们的转换器，归因必须是加载器缺陷，不能记到模组头上");
        assertNotEquals(FailureKind.MOD_DEFECT, refused.refusals().get(0).kind());
        assertNotEquals(
                "MOD_METADATA_MISSING",
                refused.refusals().get(0).code(),
                "制品有完整的 META-INF/mods.toml，说它缺元数据会误导排查方向");
        assertTrue(
                refused.refusals().get(0).detail().contains("META-INF/mods.toml"),
                "拒绝理由必须点明是哪份元数据表明它是 Forge 制品: " + refused.refusals().get(0).detail());

        RefusalTally tally = refused.tally();
        assertEquals(1, tally.count(RefusalTally.Bucket.CAPABILITY_GAP), "该拒绝必须进能力缺口桶");
        assertEquals(0, tally.count(RefusalTally.Bucket.MOD_DEFECT), "不得混进模组缺陷计数");
        assertEquals(0, tally.count(RefusalTally.Bucket.LOADER_DEFECT), "缺口不得并入加载器缺陷计数");
    }

    private static Map<String, byte[]> forgeEntries() {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("META-INF/mods.toml", FORGE_MODS_TOML.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/ForgeConfigPort.class", new byte[] {(byte) 0xCA, (byte) 0xFE});
        return entries;
    }
}
