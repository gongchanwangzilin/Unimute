package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * 构造器作为入口点：Forge 的 {@code @Mod} 就是这种形态（类本身是入口，实例由构造器造出来）。
 *
 * <p>回归点很具体：反射的 {@code getDeclaredMethods()} <b>不返回构造器</b>，所以「先找方法、找不到就报
 * {@code ENTRYPOINT_METHOD_ABSENT}」会把「构造器明明在」的制品判成模组缺陷。构造器分支必须先于方法查找。
 */
class ConstructorEntrypointTest {

    private static final String PROBE = "com.example.ctor.CtorProbe";
    private static final String PROBE_ENTRY = "com/example/ctor/CtorProbe.class";
    private static final String TOKEN = "CTOR-ENTERED";

    @Test
    void anEntrypointDeclaredAsConstructorIsResolvedAndInvoked(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, Map.of(PROBE_ENTRY, probe()));

        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        PrintStream original = System.out;
        HostRunner.Outcome outcome;
        try (PrintStream capture = new PrintStream(sink, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            outcome = HostRunner.run(
                    List.of(mod(entrypoint(UmIr.Slot.INIT, "<init>", "()V"))),
                    Map.of("probemod.jar", jar),
                    getClass().getClassLoader(),
                    NeoForgeEntrypointArguments.declared());
        } finally {
            System.setOut(original);
        }

        assertInstanceOf(HostRunner.Outcome.Ran.class, outcome,
                "只有无参构造器的类入口点必须能解析并调用成功: " + outcome);
        assertTrue(sink.toString(StandardCharsets.UTF_8).contains(TOKEN),
                "构造器必须真的被执行到（探针 token 应出现）: " + sink);
    }

    // ---------------------------------------------------------------- fixtures

    /** 只有一个无参构造器的探针类；构造器里打一行 token，证明「造出来了」而不只是「找到了」。 */
    private static byte[] probe() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                PROBE.replace('.', '/'),
                null,
                "java/lang/Object",
                null);
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        constructor.visitLdcInsn(TOKEN);
        constructor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static UmIr.Entrypoint entrypoint(UmIr.Slot slot, String method, String descriptor) {
        return new UmIr.Entrypoint(
                slot,
                PROBE,
                method,
                descriptor,
                "net.minecraftforge.common.MinecraftForge",
                PROBE_ENTRY,
                new UmIr.Origin("FORGE", "META-INF/mods.toml", "/mods/0"));
    }

    private static UmIr.Mod mod(UmIr.Entrypoint... entrypoints) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FORGE",
                UmIr.Side.BOTH,
                new UmIr.Artifact("probemod.jar", "0".repeat(63) + "1", 512L),
                new UmIr.Identity("probemod", "1.0.0", "probemod"),
                List.of(entrypoints),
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
