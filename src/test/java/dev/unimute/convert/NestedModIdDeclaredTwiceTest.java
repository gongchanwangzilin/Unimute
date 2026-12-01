package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.forge.ForgeTomlFixtures;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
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
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 同一个制品的同一个 mod id 声明了两遍：<b>来源不同就是判决，同一来源只留观测</b>。
 *
 * <p>口径（主导者 2026-12-01）：同一 id 在**不同来源**出现 ≥2 次 → 整件拒
 * {@code MOD_ID_DECLARED_TWICE}（归模组缺陷，不是两个模组撞车）；**同一来源读两遍** →
 * 只出 {@code NESTED_MOD_ID_COLLIDES} 观测行、不拒绝。
 *
 * <p>两条出口各一条用例，缺一条就等于这条判据只在一个方向上被钉住：只测拒绝，就没证明
 * 「同一份声明读两遍」不会误杀；只测观测，就没证明真撞车会被拒。
 */
class NestedModIdDeclaredTwiceTest {

    @Test
    void twoSourcesDeclaringTheSameIdRefuseTheWholeArtifact(@TempDir Path directory) throws IOException {
        NestedModules.Result result = collect(directory, "same-mod", "same-mod");

        NestedModules.Result.Refused refused =
                assertInstanceOf(NestedModules.Result.Refused.class, result, () -> "两处来源同 id 必须整件拒：" + result);
        LoadRefusal refusal = refused.refusal();
        assertEquals(Refusals.MOD_ID_DECLARED_TWICE, refusal.code(), "码是「同一制品声明了两遍」，不是跨制品的 MOD_ID_DUPLICATE");
        assertTrue(refusal.detail().contains("same-mod"), () -> "理由必须点名 id：" + refusal.detail());
        assertTrue(
                refusal.detail().contains("META-INF/jars/inner.jar") && refusal.detail().contains("outer.jar"),
                () -> "两处来源都要点到，只说「有重复」查不出改哪里：" + refusal.detail());
        assertTrue(
                refusal.subject().contains("outer.jar"),
                () -> "主体必须是那一个制品（归模组缺陷），不是两个模组：" + refusal.subject());
    }

    /**
     * 同一份描述符里把同一个 id 写了两遍：<b>转换器自己先拒了</b>，不落到本层的判决上。
     *
     * <p>这是这条判据「同一来源不算两处」在真实产品里的形态：Forge 的 {@code [[mods]]} 同 id 由
     * {@code ForgeConverter} 按 {@code FORGE_MOD_METADATA_INVALID}（身份不唯一）拒掉，NeoForge 侧同理，
     * Fabric 一个描述符只有一个 id、内嵌路径按 {@code entries} 去重——所以本层永远收不到「同一来源两条」。
     * 用例钉两件事：这种输入**确实被拒**（不是静默压成一条），且拒它的码是转换器那条更精确的码，
     * 不是这里的 {@code MOD_ID_DECLARED_TWICE}——两个码讲的是两件事，混了就分不出「写重了」与「跨来源撞了」。
     */
    @Test
    void oneDescriptorDeclaringTheSameIdTwiceIsRefusedEarlierByTheConverter(@TempDir Path directory) throws IOException {
        String toml = """
                modLoader="javafml"
                loaderVersion="[47,)"
                license="MIT"

                [[mods]]
                modId="same-mod"
                version="1.0.0"

                [[mods]]
                modId="same-mod"
                version="2.0.0"
                """;
        Path jar = ForgeTomlFixtures.withToml("twice-forge-1.0.0.jar", toml)
                .modClass("com.example.SameMod", "same-mod", List.of())
                .write(directory);

        NestedModules.Result result = NestedModules.collect(jar);

        NestedModules.Result.Refused refused = assertInstanceOf(
                NestedModules.Result.Refused.class, result, () -> "同一描述符里写重了必须拒，不许静默压成一条：" + result);
        assertEquals(
                "FORGE_MOD_METADATA_INVALID",
                refused.refusal().code(),
                "同一个描述符内重名归「身份不唯一」，不是本层的 MOD_ID_DECLARED_TWICE（那条讲的是两处来源）");
        assertTrue(refused.refusal().detail().contains("same-mod"), () -> refused.refusal().detail());
    }

    @Test
    void distinctIdsProduceNeitherRefusalNorObservation(@TempDir Path directory) throws IOException {
        NestedModules.Result result = collect(directory, "outer-mod", "inner-mod");

        NestedModules.Result.Collected collected =
                assertInstanceOf(NestedModules.Result.Collected.class, result, result::toString);
        assertFalse(
                collected.notes().stream().anyMatch(note -> note.startsWith("NESTED_MOD_ID_COLLIDES")),
                () -> "没撞就不许多一行，否则真冲突会被噪声淹掉：" + collected.notes());
    }

    private static NestedModules.Result collect(Path directory, String outerId, String innerId) throws IOException {
        Path inner = ModJarBuilder.write(
                Files.createDirectories(directory.resolve("inner")),
                "inner.jar",
                Map.of(
                        "fabric.mod.json", descriptor(innerId, "com.example.Inner"),
                        "com/example/Inner.class", plain("com/example/Inner")));
        Path outer = ModJarBuilder.write(
                Files.createDirectories(directory.resolve("mod")),
                "outer.jar",
                new LinkedHashMap<>(Map.of(
                        "fabric.mod.json", descriptor(outerId, "com.example.Outer"),
                        "com/example/Outer.class", plain("com/example/Outer"),
                        "META-INF/jars/inner.jar", Files.readAllBytes(inner))));
        return NestedModules.collect(outer);
    }

    private static byte[] descriptor(String id, String entrypointClass) {
        return ("{\"schemaVersion\":1,\"id\":\"" + id + "\",\"version\":\"1.0.0\",\"name\":\"" + id
                        + "\",\"entrypoints\":{\"main\":[\"" + entrypointClass + "\"]}}")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] plain(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }
}
