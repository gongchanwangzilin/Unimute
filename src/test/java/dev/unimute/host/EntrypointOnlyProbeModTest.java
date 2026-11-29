package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.FabricConverter;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 第十三轮 S5 探针的制品形态：1.20.1 纯 Fabric、**只有一个 {@code main} 入口点、没有 Mixin** 的模组。
 *
 * <p>与 {@code LoaderPipelineTest} 里的样本不同，这里的样本不声明任何注入，因此它检验的是流水线的另一半：
 * 「没有 Mixin 的模组不是靠空计划蒙混过关，而是带着 INIT 入口点进入 PLANNED」。
 *
 * <p>三项事实被分别锁住，防止任何一项被别的改动悄悄抹掉：
 * <ol>
 *   <li>制品身份：IR 里的 {@code artifact.sha256} 等于磁盘上那份 jar 的 SHA-256，说明书里记录的 SHA 与
 *       被转换的字节是同一份；</li>
 *   <li>入口点：IR 把 {@code entrypoints.main} 承载为 {@link UmIr.Slot#INIT} 的
 *       {@code onInitialize()V}，类条目指向制品内真实存在的 class；</li>
 *   <li>判决：同一份 jar 两次装配都到达 PLANNED，模组标识固定，且静态计划的插槽集合为空——
 *       没有注入就没有插槽，这不是被拒绝，也不是被跳过。</li>
 * </ol>
 */
class EntrypointOnlyProbeModTest {

    private static final String MOD_ID = "s5probe";
    private static final String ENTRY_CLASS = "com.example.mod.ExampleMod";
    private static final String ENTRY_CLASS_ENTRY = "com/example/mod/ExampleMod.class";

    /** 与 {@code ~/.capy/work/s5-probe/} 里现场构建的探针制品同形：只有 main 入口点，没有 mixins 段。 */
    private static final String PROBE_METADATA = """
            {
              "schemaVersion": 1,
              "id": "s5probe",
              "version": "0.1.0",
              "name": "Unimute S5 Probe",
              "environment": "*",
              "entrypoints": {
                "main": ["com.example.mod.ExampleMod"]
              },
              "depends": {
                "fabricloader": ">=0.14.0",
                "minecraft": "1.20.1"
              }
            }
            """;

    @Test
    void theProbeShapeIsConvertedIntoTheInitSlotWithTheArtifactHashOfTheSameBytes(@TempDir Path directory)
            throws IOException {
        Path jar = probeJar(directory);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));
        UmIr.Mod ir = converted.ir();

        assertEquals(UmIr.Slot.INIT, ir.entrypoints().get(0).slot(), "main 入口点是 INIT 插槽");
        assertEquals(1, ir.entrypoints().size(), "制品只有 main 入口点，IR 不得凭空多出入口点");
        UmIr.Entrypoint entrypoint = ir.entrypoints().get(0);
        assertEquals(ENTRY_CLASS, entrypoint.className());
        assertEquals("onInitialize", entrypoint.methodName());
        assertEquals("()V", entrypoint.descriptor());
        assertEquals("net.fabricmc.api.ModInitializer", entrypoint.sourceInterface());
        assertEquals(ENTRY_CLASS_ENTRY, entrypoint.classEntry());
        assertEquals("fabric.mod.json", entrypoint.origin().path());
        assertEquals("/entrypoints/main/0", entrypoint.origin().pointer());

        assertTrue(ir.mixins().isEmpty(), "没有 mixins 段就没有 Mixin 配置，不能凭空造一份");
        assertEquals(List.of(), ir.unmappedDeclarations(), "探针声明的元数据必须全部落在 v1 能力集内");
        assertEquals(
                List.of("fabricloader", "minecraft"),
                ir.dependencies().stream().map(UmIr.Dependency::modId).toList(),
                "依赖按 modId 排序，且都是 REQUIRED");
        assertTrue(ir.dependencies().stream().allMatch(dep -> dep.kind() == UmIr.DependencyKind.REQUIRED));

        assertEquals(jar.getFileName().toString(), ir.artifact().fileName());
        assertEquals(Files.size(jar), ir.artifact().sizeBytes());
        assertEquals(sha256Of(jar), ir.artifact().sha256(), "IR 记录的 SHA-256 必须是被转换的那份字节的 SHA-256");
    }

    @Test
    void theSameProbeJarReachesPlannedTwiceWithNoInjectionSlots(@TempDir Path directory) throws IOException {
        Path jar = probeJar(directory);
        Path host = ModJarBuilder.write(directory.resolve("host"), "host.jar", Map.of());

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class, LoaderPipeline.loadAgainstHostJar(List.of(jar), host));

        assertEquals(List.of(MOD_ID), planned.modIds());
        assertTrue(planned.plan().bySlot().isEmpty(), "没有 Mixin 声明就没有注入插槽；计划为空不等于被拒绝");
        assertEquals(
                LoaderPipeline.loadAgainstHostJar(List.of(jar), host),
                planned,
                "同一份探针制品两次装配必须给出同一个计划");
    }

    private static Path probeJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", PROBE_METADATA.getBytes(StandardCharsets.UTF_8));
        entries.put(ENTRY_CLASS_ENTRY, ModJarBuilder.classBytes(ENTRY_CLASS));
        return ModJarBuilder.write(directory.resolve("mods"), "s5probe-0.1.0.jar", entries);
    }

    private static String sha256Of(Path file) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException missing) {
            throw new AssertionError("JDK 必须提供 SHA-256", missing);
        }
    }
}
