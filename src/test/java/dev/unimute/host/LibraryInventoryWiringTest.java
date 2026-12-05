package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.HostClassIndex;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 归因行里那一格库条数（{@code libs=}）与由它算出的 {@code coverage=}：三态都必须能指着说清。
 *
 * <p>为什么这条判据值钱：归因门槛「{@code coverage=INCOMPLETE} 时不许把责任归给模组」是拿这一格当输入的。
 * 之前装配点手里有清单、调的却是不带 {@code LibraryInventory} 的重载，于是**取到了也印问号**——
 * 门槛就踩在一个假值上，两栏的数不能拿来比大小。
 *
 * <p>两个方向都钉（只钉一边的判据通常是从没触发过的那个方向）：
 * <ul>
 *   <li>清单在手：行里是**真实件数**，且 {@code coverage} 由它推（声明=解析 ⇒ 完整）；</li>
 *   <li>清单缺席：仍是 {@code ?}，{@code coverage} 落 {@code INCOMPLETE}——「没取到」不许印成 0，
 *       也不许被读成「全在索引里」。</li>
 * </ul>
 */
class LibraryInventoryWiringTest {

    private static final String HOST_CLASS = "net/minecraft/client/MinecraftClient";

    /** 清单在手：件数是真值，coverage 由「声明几条 / 解析几条」推。 */
    @Test
    void aManifestInHandFillsTheRealLibraryCountAndDrivesCoverage(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory);
        Path tiny = tiny(directory);
        // 库与制品的字节都取 test classpath 上真实存在的类：`classBytes` 只接受能被加载的类型，
        // 编一个不存在的类名只会在夹具里抛「测试类不在类路径上」，而不是验到索引那一格。
        Path library = ModJarBuilder.write(
                directory.resolve("libs"), "probe-lib.jar",
                Map.of("dev/unimute/host/LoaderMain.class",
                        ModJarBuilder.classBytes("dev.unimute.host.LoaderMain")));
        Path artifact = ModJarBuilder.write(
                directory.resolve("mods"), "probe.jar",
                Map.of("dev/unimute/testsupport/ModJarBuilder.class",
                        ModJarBuilder.classBytes("dev.unimute.testsupport.ModJarBuilder")));

        // 4 参重载 = 「调用方直接递来一整份 jar 清单」：声明数 = 解析数 = 这一份的条数。
        JarInjectionTargetRegistry registry =
                LoaderMain.intermediaryIndex(host, tiny, List.of(library), line -> {});
        HostClassIndex.ArtifactIndex artifacts = HostClassIndex.ofArtifacts(
                List.of(HostClassIndex.IndexSource.artifact("probe.jar", artifact)));
        JarInjectionTargetRegistry withArtifacts = registry.withArtifactClasses(artifacts.index());

        String evidence = withArtifacts.attributionEvidence("net.minecraft.client.main.Main");

        assertTrue(evidence.contains("libs=1"),
                "清单在手时必须印真实件数，不是问号: " + evidence);
        assertTrue(evidence.contains("coverage=COMPLETE"),
                "声明=解析 ⇒ coverage 由清单推成完整（这才是「我们凭什么说宿主里没有这个类」的凭据）: " + evidence);
        assertEquals(1, withArtifacts.libraryInventory().orElseThrow().declared(),
                "清单那一格必须真的装进注册表: " + evidence);
    }

    /** 清单缺席：仍是问号，coverage 落 INCOMPLETE——「没取到」不许印成 0。 */
    @Test
    void withoutAManifestTheCountStaysUnknownAndCoverageStaysIncomplete(@TempDir Path directory)
            throws IOException {
        Path host = hostJar(directory);
        Path tiny = tiny(directory);

        JarInjectionTargetRegistry registry = LoaderMain.intermediaryIndex(
                host, tiny, List.of(), java.util.Optional.empty(), line -> {}, null);

        String evidence = registry.attributionEvidence("net.minecraft.client.main.Main");

        assertTrue(evidence.contains("libs=?"),
                "没拿到清单时只许印问号，不许印 0（0 是「清单说这一版没有库」）: " + evidence);
        assertTrue(evidence.contains("coverage=INCOMPLETE"),
                "算不出清单就谈不上完整: " + evidence);
        assertFalse(evidence.contains("libs=0"), "问号与 0 是两个相反的事实: " + evidence);
        assertTrue(registry.libraryInventory().isEmpty(), "没有清单时那一格必须是空，不是 (0,0): " + evidence);
    }

    // ------------------------------------------------------------ 夹具

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST_CLASS + ".class", ModJarBuilder.classBytes(HOST_CLASS));
        return ModJarBuilder.write(directory.resolve("host"), "host.jar", entries);
    }

    private static Path tiny(Path directory) throws IOException {
        Path table = directory.resolve("mappings.tiny");
        Files.writeString(
                table,
                "tiny\t2\t0\tofficial\tintermediary\n"
                        + "c\t" + HOST_CLASS + "\tnet/minecraft/client/class_310\n",
                StandardCharsets.UTF_8);
        return table;
    }
}
