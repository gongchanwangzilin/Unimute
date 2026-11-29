package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 构造器入口点「缺构造器」时的归因：必须是构造器那一档，不许落成「方法不存在」。
 *
 * <p>这条与 {@code ConstructorEntrypointTest} 成对：那边证「构造器在 → 能解析并真的执行」，这边证
 * 「构造器不在 → 由构造器那条路报，且报的码不是 {@code ENTRYPOINT_METHOD_ABSENT}」。只有正向一条的判据，
 * 通常是从没触发过的那个方向——而这里两侧的后果完全不同：方法不存在指向「制品字节码与声明不一致」，
 * 构造器形态对不上则还有可能是我们给错了描述符。
 */
class ConstructorAbsenceAttributionTest {

    private static final String PROBE = "com.example.ctor.NoCtorProbe";
    private static final String PROBE_ENTRY = "com/example/ctor/NoCtorProbe.class";

    @Test
    void aMissingConstructorIsReportedAsConstructorAbsenceNotMissingMethod(@TempDir Path directory)
            throws IOException {
        Path jar = jar(directory, Map.of(PROBE_ENTRY, probeWithOnlyAnIntConstructor()));

        HostRunner.Outcome outcome = runQuietly(jar, "<init>", "()V");

        HostRunner.Outcome.Refused refused = assertInstanceOf(HostRunner.Outcome.Refused.class, outcome,
                "类里没有无参构造器，必须拒绝: " + outcome);
        List<String> codes = refused.failures().stream().map(LoadRefusal::code).toList();
        assertTrue(codes.contains(HostFailure.ENTRYPOINT_CONSTRUCTOR_ABSENT),
                "缺构造器要落构造器那一档的码，实际: " + codes);
        assertFalse(codes.contains(HostFailure.ENTRYPOINT_METHOD_ABSENT),
                "构造器不继承、反射里也没有 <init> 方法条目，用「方法不存在」说它是错的: " + codes);
    }

    // ---------------------------------------------------------------- fixtures

    /** 只有一个 {@code (I)V} 构造器的类：无参构造器的确不存在。 */
    private static byte[] probeWithOnlyAnIntConstructor() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                PROBE.replace('.', '/'),
                null,
                "java/lang/Object",
                null);
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(I)V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static HostRunner.Outcome runQuietly(Path jar, String method, String descriptor) {
        PrintStream original = System.out;
        try (PrintStream sink = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8)) {
            System.setOut(sink);
            return HostRunner.run(
                    List.of(mod(new UmIr.Entrypoint(
                            UmIr.Slot.INIT,
                            PROBE,
                            method,
                            descriptor,
                            "net.minecraftforge.common.MinecraftForge",
                            PROBE_ENTRY,
                            new UmIr.Origin("FORGE", "META-INF/mods.toml", "/mods/0")))),
                    Map.of("probemod.jar", jar),
                    ConstructorAbsenceAttributionTest.class.getClassLoader(),
                    NeoForgeEntrypointArguments.declared());
        } catch (IOException failure) {
            throw new IllegalStateException("夹具写入失败", failure);
        } finally {
            System.setOut(original);
        }
    }

    private static UmIr.Mod mod(UmIr.Entrypoint entrypoint) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FORGE",
                UmIr.Side.BOTH,
                new UmIr.Artifact("probemod.jar", "0".repeat(63) + "1", 512L),
                new UmIr.Identity("probemod", "1.0.0", "probemod"),
                List.of(entrypoint),
                List.of(),
                List.of(),
                List.of());
    }

    private static Path jar(Path directory, Map<String, byte[]> entries) throws IOException {
        Path jar = directory.resolve("probemod.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return jar;
    }
}
