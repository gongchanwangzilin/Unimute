package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 跨制品重名：两个制品声明同一个模组 id 时，必须显式拒绝 + 停止，并把「哪个制品和谁撞了」写在一行里。
 *
 * <p>这条是用户写死的冲突类口径，唯一禁止的结局就是「先到者胜 / 跳过后者 / 记降级台账继续跑」。
 * 判定点只能在本层：只有它在转换阶段同时拿着全部制品。
 */
class DuplicateModIdTest {

    @Test
    void twoArtifactsDeclaringTheSameModIdAreRefused(@TempDir Path directory) throws IOException {
        Path alpha = jar(directory, "alpha.jar", "twins");
        Path beta = jar(directory, "beta.jar", "twins");

        LoaderPipeline.Stage stage = new LoaderPipeline()
                .convert(LoaderPipeline.ordered(List.of(alpha, beta)));

        LoaderPipeline.Stage.Refused refused = assertInstanceOf(LoaderPipeline.Stage.Refused.class, stage,
                "同一个 mod id 由两个制品声明时必须拒绝，不许放行后让运行期去撞");
        assertEquals(1, refused.refusals().size(), "重名只该产生一条记录: " + refused.refusals());
        LoadRefusal refusal = refused.refusals().get(0);
        assertEquals("MOD_ID_DUPLICATE", refusal.code());
        assertEquals(FailureKind.MOD_CONFLICT, refusal.kind(), "两个制品单独都能装载，同场才撞名");
        assertTrue(refusal.detail().contains("twins"), refusal.detail());
        assertTrue(refusal.detail().contains("alpha.jar"), "必须点名第一个制品: " + refusal.detail());
        assertTrue(refusal.detail().contains("beta.jar"), "必须点名第二个制品: " + refusal.detail());
    }

    /** 不同 id 的两个制品照旧全部放行——重名判定不能变成误杀。 */
    @Test
    void distinctModIdsStillPass(@TempDir Path directory) throws IOException {
        Path alpha = jar(directory, "alpha.jar", "alpha");
        Path beta = jar(directory, "beta.jar", "beta");

        LoaderPipeline.Stage stage = new LoaderPipeline()
                .convert(LoaderPipeline.ordered(List.of(alpha, beta)));

        LoaderPipeline.Stage.Converted converted = assertInstanceOf(
                LoaderPipeline.Stage.Converted.class, stage, "不同的 id 不构成冲突: " + stage);
        assertEquals(2, converted.mods().size());
    }

    private static Path jar(Path directory, String fileName, String modId) throws IOException {
        Path jar = directory.resolve(fileName);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write(("{\"schemaVersion\":1,\"id\":\"" + modId + "\",\"version\":\"1.0.0\"}")
                    .getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return jar;
    }
}
