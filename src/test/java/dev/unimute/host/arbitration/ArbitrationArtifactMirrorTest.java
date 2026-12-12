package dev.unimute.host.arbitration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 两个入口对同一件制品必须给出同一结论：产品只走 {@link ArbitrationArtifact#fromIr}，
 * 其余用例走 {@link ArbitrationArtifact#ofFile}（测试专用镜像）。
 *
 * <p>为什么要这条：镜像入口一旦与产品入口分叉，用例验的就不是运行期走的那条路——两边都绿，
 * 产品照旧错。这里逐字段比，最后再比整件记录，不比「看起来一样」。
 */
class ArbitrationArtifactMirrorTest {

    @TempDir
    Path temp;

    @Test
    void mirrorAndProductEntryAgreeOnTheSameInput() throws IOException {
        Path jar = temp.resolve("sodium.jar");
        Files.writeString(jar, "sodium-bytes", StandardCharsets.UTF_8);
        String sha = DisabledMods.sha256Of(jar);

        UmIr.Mod ir = mod("FABRIC", "sodium.jar", sha, "sodium", "0.5.13");
        ArbitrationArtifact product =
                ArbitrationArtifact.fromIr(List.of(ir), Map.of("sodium.jar", jar)).get(0);
        ArbitrationArtifact mirror = ArbitrationArtifact.ofFile(
                "sodium.jar", sha, Optional.of(jar), List.of("sodium"), "0.5.13");

        assertEquals(product.fileName(), mirror.fileName());
        assertEquals(product.sha256(), mirror.sha256());
        assertFalse(product.nested(), "顶层条目不带 !/ 分隔，不是嵌套件");
        assertEquals(product.nested(), mirror.nested());
        assertEquals(product.file(), mirror.file());
        assertEquals(product.members().size(), mirror.members().size(), "成员数必须一致");
        for (int index = 0; index < product.members().size(); index++) {
            ArbitrationArtifact.Member fromProduct = product.members().get(index);
            ArbitrationArtifact.Member fromMirror = mirror.members().get(index);
            assertEquals(fromProduct.modId(), fromMirror.modId());
            assertEquals(fromProduct.version(), fromMirror.version());
            assertEquals(fromProduct.requires(), fromMirror.requires());
            assertEquals(fromProduct.breaks(), fromMirror.breaks());
        }
        assertEquals(product, mirror, "两个入口在同一输入上必须建出同一件制品");
    }

    @Test
    void nestedFlagComesFromTheFileNameOnBothEntries() throws IOException {
        String inner = "outer.jar!/META-INF/jars/inner.jar";
        Path jar = temp.resolve("inner.jar");
        Files.writeString(jar, "inner-bytes", StandardCharsets.UTF_8);
        String sha = DisabledMods.sha256Of(jar);

        UmIr.Mod ir = mod("FABRIC", inner, sha, "inner", "1.0.0");
        ArbitrationArtifact product = ArbitrationArtifact.fromIr(List.of(ir), Map.of(inner, jar)).get(0);
        ArbitrationArtifact mirror = ArbitrationArtifact.ofFile(
                inner, sha, Optional.of(jar), List.of("inner"), "1.0.0");

        assertTrue(product.nested(), "带 !/ 的条目是嵌套件，两边都得认出来");
        assertEquals(product, mirror, "嵌套标记不许只在一侧生效");
    }

    private static UmIr.Mod mod(String loader, String fileName, String sha, String modId, String version) {
        return new UmIr.Mod(
                UmIr.VERSION,
                loader,
                UmIr.Side.BOTH,
                new UmIr.Artifact(fileName, sha, 12L),
                new UmIr.Identity(modId, version, null),
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }
}
