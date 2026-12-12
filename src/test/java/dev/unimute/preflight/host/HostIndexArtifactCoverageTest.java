package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 索引 jar 这一路的 coverage：**由产物自报的库清单推，不由入口硬编码**。
 *
 * <p>起因是一段真实读数：sodium 的 58 条 {@code MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT} 全都挂着
 * {@code coverage=INCOMPLETE libs=? source=host-jar provenance=none}，而 {@code fromHostJar} 那一行
 * 把 coverage 写死成 INCOMPLETE——索引 jar 就算把库都并进来了、指纹也对得上，也永远说不了「本版本确实没有这个类」。
 *
 * <p>四条判据，两条正反：自报并全了 → COMPLETE；自报没并全 → INCOMPLETE；旧产物（没有这两格）→ INCOMPLETE；
 * 数不成立 → 写入时就拒。
 */
class HostIndexArtifactCoverageTest {

    @Test
    void anArtifactThatMergedEveryDeclaredLibraryCanClaimComplete(@TempDir Path dir) throws IOException {
        Path indexJar = indexJar(dir.resolve("index.jar"), "com/example/Host");
        HostIndexJarBuilder.writeLibraryInventory(indexJar, 3, 3);

        JarInjectionTargetRegistry registry = registryOf(indexJar, dir.resolve("mod.jar"));

        String line = registry.coverageEvidence("com.example.Host").describe();
        assertTrue(line.contains("coverage=COMPLETE"), "库并全了就必须能声称完整：" + line);
        assertTrue(line.contains("libs=3"), "并进来几条要写在归因行里：" + line);
    }

    @Test
    void anArtifactThatLostALibraryStaysIncomplete(@TempDir Path dir) throws IOException {
        Path indexJar = indexJar(dir.resolve("index.jar"), "com/example/Host");
        HostIndexJarBuilder.writeLibraryInventory(indexJar, 3, 2);

        JarInjectionTargetRegistry registry = registryOf(indexJar, dir.resolve("mod.jar"));

        String line = registry.coverageEvidence("com.example.Host").describe();
        assertTrue(line.contains("coverage=INCOMPLETE"),
                "声明 3 条只并进 2 条：这时说完整就是替「本版本没有这个类」伪造证据：" + line);
        assertTrue(line.contains("libs=2"), "并进来的条数照实印：" + line);
    }

    @Test
    void anArtifactWithoutTheLibraryFieldsIsNotUpgraded(@TempDir Path dir) throws IOException {
        Path indexJar = indexJar(dir.resolve("index.jar"), "com/example/Host");

        JarInjectionTargetRegistry registry = registryOf(indexJar, dir.resolve("mod.jar"));

        String line = registry.coverageEvidence("com.example.Host").describe();
        assertTrue(line.contains("coverage=INCOMPLETE"),
                "旧产物没有库清单两格：不许静默升级成完整（这就是那段真实读数里 libs=? 的来源）：" + line);
        assertTrue(line.contains("libs=?"), "没取到就印 ?，不印 0：" + line);
    }

    @Test
    void theInventoryItselfRefusesANumberThatCannotBeTrue(@TempDir Path dir) throws IOException {
        Path indexJar = indexJar(dir.resolve("index.jar"), "com/example/Host");

        assertThrows(IllegalArgumentException.class,
                () -> HostIndexJarBuilder.writeLibraryInventory(indexJar, 2, 3),
                "并进来的比声明的还多：数不成立就不许写进产物");
        assertEquals(1, HostIndexJarBuilder.provenanceState(indexJar) == HostIndexJarBuilder.ProvenanceState.PRESENT ? 1 : 0,
                "写失败不许把产物留在半改状态");
    }

    @Test
    void theVersionManifestAndTheArtifactMustAgreeBeforeAnyCompleteClaim(@TempDir Path dir) throws IOException {
        Path indexJar = indexJar(dir.resolve("index.jar"), "com/example/Host");
        HostIndexJarBuilder.writeLibraryInventory(indexJar, 3, 3);
        Path modJar = modJar(dir.resolve("mod.jar"));

        JarInjectionTargetRegistry agreeing = withArtifacts(JarInjectionTargetRegistry.fromHostJar(
                indexJar, java.util.Optional.of(new JarInjectionTargetRegistry.LibraryInventory(3, 3))), modJar);
        assertTrue(agreeing.coverageEvidence("com.example.Host").describe().contains("coverage=COMPLETE"),
                "两个证人都说齐才允许 COMPLETE：" + agreeing.coverageEvidence("com.example.Host").describe());

        JarInjectionTargetRegistry disagreeing = withArtifacts(JarInjectionTargetRegistry.fromHostJar(
                indexJar, java.util.Optional.of(new JarInjectionTargetRegistry.LibraryInventory(3, 2))), modJar);
        String line = disagreeing.coverageEvidence("com.example.Host").describe();
        assertTrue(line.contains("coverage=INCOMPLETE"),
                "调用方清单自己就没解析齐（3/2），产物自报 3/3 也不许升级成完整：" + line);
    }

    private static JarInjectionTargetRegistry withArtifacts(
            JarInjectionTargetRegistry base, Path modJar) throws IOException {
        HostClassIndex.ArtifactIndex artifacts = HostClassIndex.ofArtifacts(List.of(
                HostClassIndex.IndexSource.artifact(modJar.getFileName().toString(), modJar)));
        return base.withArtifactClasses(artifacts.index());
    }

    private static JarInjectionTargetRegistry registryOf(Path indexJar, Path modJar) throws IOException {
        // 夹具必须落一个**真实文件**：`HostClassIndex.ofArtifacts` 的判据是「索引源是文件」，
        // 放宽它会把「我们没取到」变成「索引里有」——那是这条闸门存在的原因，所以修的是夹具不是判据。
        if (!Files.isRegularFile(modJar)) {
            modJar(modJar);
        }
        JarInjectionTargetRegistry base = JarInjectionTargetRegistry.fromHostJar(indexJar);
        HostClassIndex.ArtifactIndex artifacts = HostClassIndex.ofArtifacts(List.of(
                HostClassIndex.IndexSource.artifact(modJar.getFileName().toString(), modJar)));
        return base.withArtifactClasses(artifacts.index());
    }

    /** 最小索引 jar：一个类 + 自证齐全的 provenance（生成器指纹取当前这一版，否则消费方按过期拒绝）。 */
    private static Path indexJar(Path path, String className) throws IOException {
        StringBuilder properties = new StringBuilder();
        properties.append("# 宿主类结构索引投影：只含类名、父类、声明方法/字段, 不是可运行宿主 jar\n");
        properties.append("format=").append(HostIndexJarBuilder.INDEX_FORMAT).append('\n');
        properties.append("index.kind=SKELETON\n");
        properties.append("index.methods.with.code=0\n");
        properties.append("source.classes=1\n");
        properties.append("source.interfaces=0\n");
        properties.append("source.classes.with.fields=1\n");
        properties.append("mapped.member.ratio=1.0000\n");
        properties.append("classes.with.zero.mapped.members=0\n");
        properties.append("generator=dev.unimute.preflight.host.HostIndexJarBuilder\n");
        properties.append("generator.class.sha256=").append(HostIndexJarBuilder.generatorFingerprint()).append('\n');
        writeJar(path, className, properties.toString());
        return path;
    }

    private static Path modJar(Path path) throws IOException {
        writeJar(path, "com/example/Mod", null);
        return path;
    }

    private static void writeJar(Path path, String className, String properties) throws IOException {
        Files.createDirectories(path.getParent());
        try (OutputStream raw = Files.newOutputStream(path); ZipOutputStream sink = new ZipOutputStream(raw)) {
            sink.putNextEntry(new ZipEntry(className + ".class"));
            sink.write(classBytes(className));
            sink.closeEntry();
            if (properties != null) {
                sink.putNextEntry(new ZipEntry(HostIndexJarBuilder.PROVENANCE_ENTRY));
                sink.write(properties.getBytes(StandardCharsets.UTF_8));
                sink.closeEntry();
            }
        }
    }

    private static byte[] classBytes(String className) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, className, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PRIVATE, "value", "I", null, null).visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
