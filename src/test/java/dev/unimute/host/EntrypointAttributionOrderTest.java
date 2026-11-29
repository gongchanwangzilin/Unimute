package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import dev.unimute.failure.FailureKind;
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
 * 归责顺序的回归用例：两处「说错了是谁的错」的形态，都曾经真的错过。
 *
 * <p>① 实参可提供性与方法存在性同时不成立时，必须报<b>我们的</b>能力缺口
 * （{@code ENTRYPOINT_ARGUMENT_UNSUPPORTED} / {@code LOADER_DEFECT}），不许报成模组方法不存在。
 * 顺序反过来时，玩家与日志都会去怪模组，而真正没做到的是宿主。
 *
 * <p>② {@code ExceptionInInitializerError} 是 {@link LinkageError} 的子类，判定顺序错了它就被折成
 * {@code MOD_CLASS_LINK_FAILED}，于是 {@code MOD_CLASS_INIT_FAILED} 成了永不产出的死码。
 */
class EntrypointAttributionOrderTest {

    private static final String PROBE = "com.example.order.OrderProbe";
    private static final String PROBE_ENTRY = "com/example/order/OrderProbe.class";

    @Test
    void unsupportedArgumentsAreBlamedOnTheHostEvenWhenTheMethodIsAlsoAbsent(@TempDir Path directory)
            throws IOException {
        Path jar = jar(directory, Map.of(PROBE_ENTRY, classWithoutArguments("onInitialize")));

        LoadRefusal refusal = singleFailure(HostRunner.run(
                List.of(mod(entrypoint(UmIr.Slot.INIT, "onInitialize", "(I)V"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared()));

        assertEquals("ENTRYPOINT_ARGUMENT_UNSUPPORTED", refusal.code(),
                "宿主喂不了参数是我们自己的债，不能被掩盖成「模组方法不存在」");
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind());
    }

    @Test
    void failingStaticInitializerGetsItsOwnCodeNotALinkFailure(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, Map.of(PROBE_ENTRY, classWithFailingInitializer("onInitialize")));

        LoadRefusal refusal = singleFailure(HostRunner.run(
                List.of(mod(entrypoint(UmIr.Slot.INIT, "onInitialize", "()V"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared()));

        assertEquals(HostFailure.MOD_CLASS_INIT_FAILED, refusal.code(),
                "ExceptionInInitializerError 先于 LinkageError 判定，否则这个码永远出不来");
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
    }

    // ---------------------------------------------------------------- fixtures

    private static LoadRefusal singleFailure(HostRunner.Outcome outcome) {
        HostRunner.Outcome.Refused refused = assertInstanceOf(HostRunner.Outcome.Refused.class, outcome);
        assertEquals(1, refused.failures().size(), "每条用例只应产生一条失败记录: " + refused.failures());
        return refused.failures().get(0);
    }

    private static UmIr.Entrypoint entrypoint(UmIr.Slot slot, String method, String descriptor) {
        return new UmIr.Entrypoint(
                slot,
                PROBE,
                method,
                descriptor,
                "net.fabricmc.api.ModInitializer",
                PROBE_ENTRY,
                new UmIr.Origin("FABRIC", "fabric.mod.json", "/entrypoints/main/0"));
    }

    private static UmIr.Mod mod(UmIr.Entrypoint... entrypoints) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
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
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write("{\"schemaVersion\":1,\"id\":\"probemod\",\"version\":\"1.0.0\"}"
                    .getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return jar;
    }

    /** 只有无参方法的探针类：声明里要的是带参方法，因此「方法不存在」与「参数喂不了」同时成立。 */
    private static byte[] classWithoutArguments(String method) {
        ClassWriter writer = header();
        noArgBody(writer, method);
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 静态初始化器抛异常：装载时 JVM 抛 ExceptionInInitializerError（LinkageError 的子类）。 */
    private static byte[] classWithFailingInitializer(String method) {
        ClassWriter writer = header();
        MethodVisitor clinit = writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        clinit.visitTypeInsn(Opcodes.NEW, "java/lang/IllegalStateException");
        clinit.visitInsn(Opcodes.DUP);
        clinit.visitLdcInsn("clinit boom");
        clinit.visitMethodInsn(
                Opcodes.INVOKESPECIAL,
                "java/lang/IllegalStateException",
                "<init>",
                "(Ljava/lang/String;)V",
                false);
        clinit.visitInsn(Opcodes.ATHROW);
        clinit.visitMaxs(0, 0);
        clinit.visitEnd();
        noArgBody(writer, method);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static ClassWriter header() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                PROBE.replace('.', '/'),
                null,
                "java/lang/Object",
                null);
        return writer;
    }

    private static void noArgBody(ClassWriter writer, String method) {
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, method, "()V", null, null);
        body.visitCode();
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
    }
}
