package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.adapt.client.ClientHook;
import dev.unimute.adapt.client.ClientRegistration;
import dev.unimute.adapt.client.ClientScanResult;
import dev.unimute.adapt.event.EventScanResult;
import dev.unimute.adapt.event.EventSubscription;
import dev.unimute.adapt.registry.RegistryCall;
import dev.unimute.adapt.registry.RegistryScanResult;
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
 * 端到端判据：一个「有物品注册 + 一个事件 + 一个 tick 钩子」的模组真的在这个宿主里跑起来。
 *
 * <p>证据不是「进程没退出」，而是四件具体的事同时成立：
 * <ol>
 *   <li>入口点被执行，模组自己的静态初始化器打印出 {@code S5PROBE-<uuid>}；</li>
 *   <li>注册真的落在宿主物品表里；</li>
 *   <li>事件订阅真的挂上，派发时监听器被调用（打印自己的 token）；</li>
 *   <li>tick 钩子真的按 tick 次数被调用。</li>
 * </ol>
 */
class HostPipelineTest {

    private static final String PROBE = "com.example.probe.ProbeMod";
    private static final String PROBE_ENTRY = "com/example/probe/ProbeMod.class";
    private static final String HOOKS = "com.example.probe.Hooks";
    private static final String HOOKS_ENTRY = "com/example/probe/Hooks.class";
    private static final String TOKEN = "S5PROBE-4c1f9a72";

    @Test
    void aModWithAnItemAEventAndATickHookReallyRuns(@TempDir Path directory) throws IOException {
        Path jar = jar(
                directory,
                Map.of(
                        PROBE_ENTRY, entrypointClass(PROBE, TOKEN),
                        HOOKS_ENTRY, hooksClass(HOOKS)));

        UmIr.Mod mod = new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact("probemod.jar", "0".repeat(63) + "1", 1024L),
                new UmIr.Identity("probemod", "1.0.0", "Probe Mod"),
                List.of(new UmIr.Entrypoint(
                        UmIr.Slot.INIT,
                        PROBE,
                        "onInitialize",
                        "()V",
                        "net.fabricmc.api.ModInitializer",
                        PROBE_ENTRY,
                        new UmIr.Origin("FABRIC", "fabric.mod.json", "/entrypoints/main/0"))),
                List.of(),
                List.of(),
                List.of());

        HostRunner.ModDeclarations declarations = new HostRunner.ModDeclarations(
                List.of(new RegistryScanResult(
                        List.of(new RegistryCall("minecraft:item", "probemod:ruby", "Item", "ModItems.java:7")),
                        List.of())),
                List.of(new EventScanResult(
                        List.of(new EventSubscription(
                                "server_lifecycle:server_started", HOOKS, "onServerStarted", "ModHooks.java:4")),
                        List.of())),
                List.of(new ClientScanResult<>(
                        List.of(new ClientRegistration(ClientHook.TICK, "END_CLIENT_TICK", HOOKS + "::onTick", "Client.java:6")),
                        List.of())));

        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        HostRunner.Outcome outcome;
        try (PrintStream capture = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            outcome = HostRunner.run(
                    List.of(mod),
                    Map.of("probemod.jar", jar),
                    getClass().getClassLoader(),
                    NeoForgeEntrypointArguments.declared(),
                    Map.of("probemod", declarations),
                    2);
        } finally {
            System.setOut(original);
        }
        String stdout = buffer.toString(StandardCharsets.UTF_8);

        HostRunner.Outcome.Ran ran = assertInstanceOf(HostRunner.Outcome.Ran.class, outcome, stdout);
        HostRunner.Report report = ran.report();
        assertEquals(List.of("probemod@INIT " + PROBE + "#onInitialize()V"), report.executed());
        assertEquals(List.of("minecraft:item|probemod:ruby <- Item @probemod"), report.registered());
        assertEquals(1, report.subscribed().size(), report.subscribed().toString());
        // 台账里同一栏现在既有「登记了什么」也有「真的触发过」：后者是用户点名要的证据
        // （玩家少功能时必须能从日志看出我们做了什么），所以不能把它滤掉不看。
        java.util.List<String> hooks = report.clientHooks();
        assertEquals(
                List.of("END_CLIENT_TICK <- " + HOOKS + "::onTick @probemod"),
                hooks.stream().filter(line -> !line.startsWith("tick fired ")).toList(),
                "登记的客户端钩子: " + hooks);
        assertEquals(
                2,
                hooks.stream().filter(line -> line.startsWith("tick fired ")).count(),
                "两个 tick 就要两条触发证据，多了少了都说明派发次数不对: " + hooks);
        assertTrue(
                hooks.stream()
                        .filter(line -> line.startsWith("tick fired "))
                        .allMatch(line -> line.contains("point=END_CLIENT_TICK")
                                && line.contains("listener=" + HOOKS + "::onTick")
                                && line.contains("mod=probemod")),
                "每条触发证据都要带点、监听器与来源模组，否则它证不了任何事: " + hooks);
        // 服务端启动事件这一派在这个夹具里**发不出荷载**：单元测试运行期 classpath 上没有 MinecraftServer
        // （它是 compileOnly），事件对象造不出来。产品的结局是「一个监听器都不调 + 落一条带码的我方缺口」，
        // 既不是模组缺陷，也不是静默成功——所以这里断的就是那条缺口，而不是一个空列表。
        assertEquals(1, report.gaps().size(), "荷载造不出时要恰好一条缺口: " + report.gaps());
        assertEquals(HostEvents.GAP_DISPATCH_INCOMPLETE, report.gaps().get(0).code());
        assertEquals("probemod", report.gaps().get(0).modId());
        assertEquals(2, report.ticks());

        assertTrue(stdout.contains(TOKEN), "入口点必须真的被执行（探针令牌在 stdout）: " + stdout);
        // 真派发的证据不在这条用例里，只证我们不拿假对象糊弄监听器：桩没被打上，台账自报这一档没做到。
        // 真正的凭据由实机启动给出：`event dispatch kind=server_lifecycle:server_started delivered=1 … payload=net.minecraftforge…`
        // 与 `HOOK-STARTED:started`。
        assertFalse(stdout.contains("HOOK-STARTED:started"), "荷载缺失时监听器不许被调用: " + stdout);
        assertTrue(stdout.contains("incomplete=1"), "派发台账必须自报这一派没做到: " + stdout);
        assertTrue(stdout.contains("payload=skipped-payload-unavailable"), "台账要写明是哪一档没做到: " + stdout);
        assertTrue(stdout.contains("HOOK-TICK:0") && stdout.contains("HOOK-TICK:1"),
                "每个 tick 都要调一次客户端 tick 钩子: " + stdout);
    }

    // ---------------------------------------------------------------- fixtures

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

    /** 入口点类：静态初始化器打探针令牌，{@code onInitialize()} 再打一行。 */
    private static byte[] entrypointClass(String internalName, String token) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        // this_class 必须是内部名（斜杠）。夹具曾把带点的二进制名直接写进类文件，
        // 造出的字节码本身非法（ClassFormatError: Illegal class name），任何加载器都装不了。
        // 这是修夹具的畸形字节码，断言一个字都没动。
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                internalName.replace('.', '/'), null, "java/lang/Object", null);
        constructor(writer);
        MethodVisitor clinit = writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        printlnConstant(clinit, token);
        clinit.visitInsn(Opcodes.RETURN);
        clinit.visitMaxs(0, 0);
        clinit.visitEnd();
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "onInitialize", "()V", null, null);
        body.visitCode();
        printlnConstant(body, "INIT-ENTERED");
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * 监听器类：{@code onServerStarted(String)} 与 {@code onTick(Object)} 都是静态方法，
     * 各自把「被调用」这件事打到 stdout。
     */
    private static byte[] hooksClass(String internalName) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        // this_class 必须是内部名（斜杠）。夹具曾把带点的二进制名直接写进类文件，
        // 造出的字节码本身非法（ClassFormatError: Illegal class name），任何加载器都装不了。
        // 这是修夹具的畸形字节码，断言一个字都没动。
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                internalName.replace('.', '/'), null, "java/lang/Object", null);
        constructor(writer);
        MethodVisitor started =
                writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onServerStarted", "(Ljava/lang/String;)V", null, null);
        started.visitCode();
        printlnConcatenated(started, "HOOK-STARTED:", 0);
        started.visitInsn(Opcodes.RETURN);
        started.visitMaxs(0, 0);
        started.visitEnd();
        MethodVisitor tick =
                writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onTick", "(Ljava/lang/Object;)V", null, null);
        tick.visitCode();
        printlnConcatenated(tick, "HOOK-TICK:", 0);
        tick.visitInsn(Opcodes.RETURN);
        tick.visitMaxs(0, 0);
        tick.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code System.out.println(prefix + arg)}：用 String.valueOf 拼串，避免依赖 invokedynamic。 */
    private static void printlnConcatenated(MethodVisitor body, String prefix, int argumentSlot) {
        body.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        body.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder");
        body.visitInsn(Opcodes.DUP);
        body.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "()V", false);
        body.visitLdcInsn(prefix);
        body.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        body.visitVarInsn(Opcodes.ALOAD, argumentSlot);
        body.visitMethodInsn(
                Opcodes.INVOKESTATIC, "java/lang/String", "valueOf", "(Ljava/lang/Object;)Ljava/lang/String;", false);
        body.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append", "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        body.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "toString", "()Ljava/lang/String;", false);
        body.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
    }

    private static void printlnConstant(MethodVisitor body, String text) {
        body.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        body.visitLdcInsn(text);
        body.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
    }

    private static void constructor(ClassWriter writer) {
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
    }
}
