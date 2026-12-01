package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 同一制品里两处声明同一个 mod id：不许静默丢一份。
 *
 * <p>上层装配按 id 去重，第二条会被丢掉——而丢掉这件事此前一行都不留。玩家看到的是「一份装上了」，
 * 报表上看不出我们做过选择，模组作者那边也没有任何信号。这条用例钉两件事：撞了必须有一行带两处来源，
 * 没撞不许凭空多一行（否则真冲突会被噪声淹掉）。
 */
class NestedModIdCollisionTest {

    /**
     * 两处来源同 id：按主导者 2026-12-01 的口径改为<b>整件拒绝</b>（此前只留观测行），
     * 观测与判决分两条出口——拒绝时理由里必须同时点名 id 与两处来源。
     */
    @Test
    void nestedPayloadDeclaringTheOuterIdRefusesTheArtifact(@TempDir Path directory) throws IOException {
        NestedModules.Result result = collect(directory, "probe", "probe");

        NestedModules.Result.Refused refused = assertInstanceOf(
                NestedModules.Result.Refused.class, result, () -> "两处来源同 id 必须整件拒：" + result);
        assertTrue(refused.refusal().code().equals("MOD_ID_DECLARED_TWICE"), () -> refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("id \"probe\""), () -> refused.refusal().detail());
        assertTrue(
                refused.refusal().detail().contains("META-INF/jars/inner.jar"),
                () -> "两处来源都要点到（外层制品 + 内层路径），只说「有冲突」查不出是哪两份："
                        + refused.refusal().detail());
    }

    @Test
    void distinctIdsProduceNoCollisionLine(@TempDir Path directory) throws IOException {
        NestedModules.Result.Collected collected = assertInstanceOf(
                NestedModules.Result.Collected.class, collect(directory, "probe", "inner-mod"));

        assertFalse(
                collected.notes().stream().anyMatch(note -> note.startsWith("NESTED_MOD_ID_COLLIDES")),
                () -> "没有同 id 就不许多一行，否则真冲突会被噪声淹掉：" + collected.notes());
    }

    private static NestedModules.Result collect(Path directory, String outerId, String innerId)
            throws IOException {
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
