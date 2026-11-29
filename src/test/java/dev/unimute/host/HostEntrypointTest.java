package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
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
 * 入口点执行的可运行判据：入口点必须被**真的调用**，而不是在日志里写一行字符串。
 *
 * <p>证据形态与探针口径一致：探针类自己的静态初始化器往 stdout 打印 {@code S5PROBE-<uuid>}，
 * 宿主只负责把它调用起来——「进程没退出」不算通过，日志里出现令牌才算。
 *
 * <p>每条失败用例断言的是「有码 + 有归因」，不是「有异常」：运行期失败必须落三分法（CLS-022）。
 */
class HostEntrypointTest {

    private static final String PROBE = "com.example.probe.ProbeMod";
    private static final String PROBE_ENTRY = "com/example/probe/ProbeMod.class";

    /** 入口点真的被执行：静态初始化器打印的探针令牌必须出现在宿主进程的 stdout 里。 */
    @Test
    void executesTheEntrypointAndTheProbeTokenReachesStdout(@TempDir Path directory) throws IOException {
        String token = "S5PROBE-7f3c1a9e";
        Path jar = jar(directory, Map.of(PROBE_ENTRY, probeClass(PROBE, "onInitialize", "()V", token)));

        Captured captured = run(capturedOut -> HostRunner.run(
                List.of(mod("probemod", entrypoint(UmIr.Slot.INIT, PROBE, "onInitialize", "()V"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared()));

        HostRunner.Outcome.Ran ran = assertInstanceOf(HostRunner.Outcome.Ran.class, captured.outcome());
        assertEquals(List.of("probemod@INIT " + PROBE + "#onInitialize()V"), ran.report().executed());
        assertTrue(captured.stdout().contains(token),
                "入口点执行后模组自己打印的探针令牌必须出现在 stdout: " + captured.stdout());
        assertTrue(captured.stdout().contains("INIT-ENTERED"),
                "onInitialize 方法体本身也必须真的跑到: " + captured.stdout());
    }

    /** 三种入口都在：执行顺序固定为 PRE_LAUNCH → INIT → CLIENT_INIT → SERVER_INIT。 */
    @Test
    void everySlotExecutesInTheFixedOrder(@TempDir Path directory) throws IOException {
        Path jar = jar(
                directory,
                Map.of(
                        "com/example/probe/PreLaunch.class",
                        probeClass("com.example.probe.PreLaunch", "onPreLaunch", "()V", "PRE-TOKEN"),
                        PROBE_ENTRY,
                        probeClass(PROBE, "onInitialize", "()V", "MAIN-TOKEN")));

        Captured captured = run(capturedOut -> HostRunner.run(
                List.of(mod(
                        "probemod",
                        entrypoint(UmIr.Slot.INIT, PROBE, "onInitialize", "()V"),
                        entrypoint(UmIr.Slot.PRE_LAUNCH, "com.example.probe.PreLaunch", "onPreLaunch", "()V"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared()));

        HostRunner.Outcome.Ran ran = assertInstanceOf(HostRunner.Outcome.Ran.class, captured.outcome());
        List<String> executed = ran.report().executed();
        assertEquals(2, executed.size(), executed.toString());
        assertTrue(executed.get(0).startsWith("probemod@PRE_LAUNCH "), executed.toString());
        assertTrue(executed.get(1).startsWith("probemod@INIT "), executed.toString());
    }

    /** 类既不在制品里、也不在宿主可见范围内：带码拒绝，不把 NoClassDefFoundError 抛给调用点。 */
    @Test
    void classAbsentEverywhereIsRefusedWithACodeAndALoaderAttribution(@TempDir Path directory)
            throws IOException {
        Path jar = jar(directory, Map.of("com/example/probe/Other.class", new byte[] {1, 2, 3}));

        Captured captured = run(capturedOut -> HostRunner.run(
                List.of(mod("probemod", entrypoint(UmIr.Slot.INIT, "com.example.absent.NotThere", "onInitialize", "()V"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared()));

        LoadRefusal refusal = singleFailure(captured.outcome());
        assertEquals(HostFailure.MOD_CLASS_UNRESOLVED, refusal.code());
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(),
                "证据不足以判定是模组缺依赖还是宿主缺 API，默认归加载器缺陷（CLS-004）");
        assertTrue(refusal.detail().contains("com.example.absent.NotThere"), refusal.detail());
    }

    /** 入口点自己抛异常：MOD_DEFECT，detail 带异常类型与消息。 */
    @Test
    void throwingEntrypointIsAttributedToTheMod(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, Map.of(PROBE_ENTRY, throwingClass(PROBE, "onInitialize", "()V", "boom")));

        Captured captured = run(capturedOut -> HostRunner.run(
                List.of(mod("probemod", entrypoint(UmIr.Slot.INIT, PROBE, "onInitialize", "()V"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared()));

        LoadRefusal refusal = singleFailure(captured.outcome());
        assertEquals(HostFailure.ENTRYPOINT_INVOCATION_FAILED, refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
        assertTrue(refusal.detail().contains("IllegalStateException"), refusal.detail());
        assertTrue(refusal.detail().contains("boom"), refusal.detail());
    }

    /** 类在、方法不在：声明与字节码不一致，MOD_DEFECT，且不静默跳过。 */
    @Test
    void missingEntrypointMethodIsAModDefect(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, Map.of(PROBE_ENTRY, probeClass(PROBE, "onInitializeClient", "()V", "OTHER")));

        Captured captured = run(capturedOut -> HostRunner.run(
                List.of(mod("probemod", entrypoint(UmIr.Slot.INIT, PROBE, "onInitialize", "()V"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared()));

        LoadRefusal refusal = singleFailure(captured.outcome());
        assertEquals(HostFailure.ENTRYPOINT_METHOD_ABSENT, refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
    }

    /** 静态初始化器抛异常与「方法抛异常」是两种事实，各自有码。 */
    @Test
    void failingStaticInitializerHasItsOwnCode(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, Map.of(PROBE_ENTRY, failingInitializerClass(PROBE, "onInitialize", "()V")));

        Captured captured = run(capturedOut -> HostRunner.run(
                List.of(mod("probemod", entrypoint(UmIr.Slot.INIT, PROBE, "onInitialize", "()V"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared()));

        LoadRefusal refusal = singleFailure(captured.outcome());
        assertEquals(HostFailure.MOD_CLASS_INIT_FAILED, refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
    }

    /** 实例入口点没有无参构造器：不能假装实例化，带码拒绝。 */
    @Test
    void instanceEntrypointWithoutANoArgConstructorIsRefused(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, Map.of(PROBE_ENTRY, onlyArgumentConstructorClass(PROBE, "onInitialize", "()V")));

        Captured captured = run(capturedOut -> HostRunner.run(
                List.of(mod("probemod", entrypoint(UmIr.Slot.INIT, PROBE, "onInitialize", "()V"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared()));

        LoadRefusal refusal = singleFailure(captured.outcome());
        assertEquals(HostFailure.ENTRYPOINT_CONSTRUCTOR_ABSENT, refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
    }

    /** 带参入口点在宿主没有实参来源时是能力缺口，不许传 null 顶替。 */
    @Test
    void entrypointArgumentsWithoutASourceAreACapabilityGap(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, Map.of(PROBE_ENTRY, probeClass(PROBE, "onInitialize", "()V", "TOKEN")));

        Captured captured = run(capturedOut -> HostRunner.run(
                List.of(mod("probemod", entrypoint(UmIr.Slot.INIT, PROBE, "onInitialize", "(I)V"))),
                Map.of("probemod.jar", jar),
                getClass().getClassLoader(),
                NeoForgeEntrypointArguments.declared()));

        LoadRefusal refusal = singleFailure(captured.outcome());
        assertEquals("ENTRYPOINT_ARGUMENT_UNSUPPORTED", refusal.code());
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind());
    }

    // ---------------------------------------------------------------- fixtures

    /** 一次运行的捕获：outcome 与宿主进程 stdout 的内容。 */
    private record Captured(HostRunner.Outcome outcome, String stdout) {}

    private interface Call {
        HostRunner.Outcome call(PrintStream out) throws IOException;
    }

    private static Captured run(Call call) throws IOException {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        HostRunner.Outcome outcome;
        try (PrintStream capture = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            outcome = call.call(capture);
        } finally {
            System.setOut(original);
        }
        return new Captured(outcome, buffer.toString(StandardCharsets.UTF_8));
    }

    private static LoadRefusal singleFailure(HostRunner.Outcome outcome) {
        HostRunner.Outcome.Refused refused = assertInstanceOf(HostRunner.Outcome.Refused.class, outcome);
        assertEquals(1, refused.failures().size(), "每条用例只应产生一条失败记录: " + refused.failures());
        return refused.failures().get(0);
    }

    private static UmIr.Entrypoint entrypoint(UmIr.Slot slot, String className, String method, String descriptor) {
        return new UmIr.Entrypoint(
                slot,
                className,
                method,
                descriptor,
                switch (slot) {
                    case PRE_LAUNCH -> "net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint";
                    case INIT -> "net.fabricmc.api.ModInitializer";
                    case CLIENT_INIT -> "net.fabricmc.api.ClientModInitializer";
                    case SERVER_INIT -> "net.fabricmc.api.DedicatedServerModInitializer";
                },
                className.replace('.', '/') + ".class",
                new UmIr.Origin("FABRIC", "fabric.mod.json", "/entrypoints/main/0"));
    }

    private static UmIr.Mod mod(String modId, UmIr.Entrypoint... entrypoints) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact(modId + ".jar", "0".repeat(63) + "1", 512L),
                new UmIr.Identity(modId, "1.0.0", modId),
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
            for (Map.Entry<String, byte[]> entry : new LinkedHashMap<>(entries).entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return jar;
    }

    /** 先打静态探针令牌，再在方法体里再打一行，证明「类初始化」与「方法执行」都发生了。 */
    private static byte[] probeClass(String internalName, String method, String descriptor, String token) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        // this_class 必须是内部名（斜杠）。夹具曾把带点的二进制名直接写进类文件，
        // 造出的字节码本身非法（ClassFormatError: Illegal class name），任何加载器都装不了。
        // 这是修夹具的畸形字节码，断言一个字都没动。
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                internalName.replace('.', '/'), null, "java/lang/Object", null);
        noArgConstructor(writer);
        staticInitializer(writer, token);
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, method, descriptor, null, null);
        body.visitCode();
        println(body, method.equals("onPreLaunch") ? "PRE-ENTERED" : "INIT-ENTERED");
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] throwingClass(String internalName, String method, String descriptor, String message) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        // this_class 必须是内部名（斜杠）。夹具曾把带点的二进制名直接写进类文件，
        // 造出的字节码本身非法（ClassFormatError: Illegal class name），任何加载器都装不了。
        // 这是修夹具的畸形字节码，断言一个字都没动。
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                internalName.replace('.', '/'), null, "java/lang/Object", null);
        noArgConstructor(writer);
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, method, descriptor, null, null);
        body.visitCode();
        body.visitTypeInsn(Opcodes.NEW, "java/lang/IllegalStateException");
        body.visitInsn(Opcodes.DUP);
        body.visitLdcInsn(message);
        body.visitMethodInsn(
                Opcodes.INVOKESPECIAL, "java/lang/IllegalStateException", "<init>", "(Ljava/lang/String;)V", false);
        body.visitInsn(Opcodes.ATHROW);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] failingInitializerClass(String internalName, String method, String descriptor) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        // this_class 必须是内部名（斜杠）。夹具曾把带点的二进制名直接写进类文件，
        // 造出的字节码本身非法（ClassFormatError: Illegal class name），任何加载器都装不了。
        // 这是修夹具的畸形字节码，断言一个字都没动。
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                internalName.replace('.', '/'), null, "java/lang/Object", null);
        noArgConstructor(writer);
        MethodVisitor clinit = writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        clinit.visitTypeInsn(Opcodes.NEW, "java/lang/IllegalArgumentException");
        clinit.visitInsn(Opcodes.DUP);
        clinit.visitLdcInsn("clinit-boom");
        clinit.visitMethodInsn(
                Opcodes.INVOKESPECIAL, "java/lang/IllegalArgumentException", "<init>", "(Ljava/lang/String;)V", false);
        clinit.visitInsn(Opcodes.ATHROW);
        clinit.visitMaxs(0, 0);
        clinit.visitEnd();
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, method, descriptor, null, null);
        body.visitCode();
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] onlyArgumentConstructorClass(String internalName, String method, String descriptor) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        // this_class 必须是内部名（斜杠）。夹具曾把带点的二进制名直接写进类文件，
        // 造出的字节码本身非法（ClassFormatError: Illegal class name），任何加载器都装不了。
        // 这是修夹具的畸形字节码，断言一个字都没动。
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                internalName.replace('.', '/'), null, "java/lang/Object", null);
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(I)V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, method, descriptor, null, null);
        body.visitCode();
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code System.out.println(text)}：GETSTATIC 取流在前，LDC 取串在后，顺序反了就是 VerifyError。 */
    private static void println(MethodVisitor body, String text) {
        body.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        body.visitLdcInsn(text);
        body.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
    }

    private static void noArgConstructor(ClassWriter writer) {
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
    }

    private static void staticInitializer(ClassWriter writer, String token) {
        MethodVisitor clinit = writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        println(clinit, token);
        clinit.visitInsn(Opcodes.RETURN);
        clinit.visitMaxs(0, 0);
        clinit.visitEnd();
    }
}
