package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 入口点执行顺序的四条夹具：登记 → 触发（只一次）→ 兜底 → 已引导时跳过。
 *
 * <p>顺序错在这里的表现不是崩溃，而是「模组初始化撞上原版注册表守卫」被误读成模组缺陷
 * （见 {@link HostFailure#REGISTRY_NOT_BOOTSTRAPPED}）。因此四条用例各钉一种形态，不起游戏：
 *
 * <ol>
 *   <li>注入点存在时，引导方法返回后的那一次触发真的执行了登记项（探针 token 出现）；</li>
 *   <li>同一登记簿连续触发两次，入口点只执行一次；</li>
 *   <li>注入点不存在时走兜底：触发发生在 Main 之前，台账出现 fallback 行且带 ② 的拒绝码；</li>
 *   <li>已经引导过时兜底直接跳过：引导只发生一次，登记项没有凭空消失。</li>
 * </ol>
 */
class EntrypointOrderingTest {

    private static final String MOD_ID = "probemod";
    private static final String PROBE = "com.example.order.OrderProbe";
    private static final String PROBE_ENTRY = "com/example/order/OrderProbe.class";
    private static final String TOKEN = "S5PROBE-entrypoint-ordering";

    @AfterEach
    void clearSession() {
        // 登记簿与「引导已发生」都是进程级静态事实：用例之间必须回到干净状态，否则顺序会互相影响。
        PendingEntrypoints.reset();
        Probe.reset();
    }

    @Test
    void bootstrapHookTriggerRunsTheRegisteredEntrypointOnce(@TempDir Path directory) throws IOException {
        List<String> ledger = new ArrayList<>();
        try (ModClassLoader loader = probeLoader(directory)) {
            PendingEntrypoints pending = PendingEntrypoints.open(invoker(), ledger::add);
            pending.register(MOD_ID, loader, List.of(entrypoint()));
            pending.announceDeferred();
            assertEquals(0, Probe.calls, "登记阶段不许执行入口点");

            // 「引导方法返回」：BootstrapHook 的处理器执行的就是这一行。
            boolean fired = PendingEntrypoints.triggerFromBootstrap();

            assertTrue(fired, "引导结束后的那一次触发必须真的执行登记项");
            assertEquals(1, Probe.calls, "入口点刚好执行一次");
            assertEquals(TOKEN, Probe.token, "探针 token 必须出现在执行路径上");
            assertEquals(1, pending.executed().size(), "执行记录一条，不是零条也不是两条");
            // 登记与执行各一行、顺序固定；回执行只断它承接的那几个字段。
            // **不整串相等**：那行还带 code= 与 entrypoint=，把它们钉死等于每加一个字段就红一次，
            // 而那时的人只会把新字段补进期望串、不会去想它该不该有——判据就退化成了快照。
            assertEquals(4, ledger.size(), "台账必须是四行（登记 / 执行 / 回执 / 扩展点自证）: " + ledger);
            assertEquals("entrypoints deferred pending=1", ledger.get(0), "第一行是登记: " + ledger);
            assertEquals("entrypoints ran=1", ledger.get(1), "第二行是执行: " + ledger);
            assertTrue(ledger.get(2).startsWith("entrypoints outcome mod=probemod slot=INIT state=RAN"),
                    "第三行是回执，前四个字段固定: " + ledger.get(2));
            assertTrue(ledger.get(2).contains("entrypoint=" + PROBE + "#onInitialize()V"),
                    "回执必须点名跑的是哪个入口点: " + ledger.get(2));
            assertTrue(ledger.get(3).startsWith("extension-points registered="),
                    "第四行是扩展点自证：0 也要自己说 0: " + ledger.get(3));
        }
    }

    @Test
    void secondTriggerDoesNotRunTheEntrypointAgain(@TempDir Path directory) throws IOException {
        List<String> ledger = new ArrayList<>();
        try (ModClassLoader loader = probeLoader(directory)) {
            PendingEntrypoints pending = PendingEntrypoints.open(invoker(), ledger::add);
            pending.register(MOD_ID, loader, List.of(entrypoint()));
            pending.announceDeferred();

            assertTrue(pending.runPending(), "第一次触发执行登记项");
            assertFalse(pending.runPending(), "第二次触发必须被一次性守卫挡住");

            assertEquals(1, Probe.calls, "执行次数仍是 1");
            assertEquals(1, countOf(ledger, "entrypoints ran=1"), "台账里 ran 行只出现一次");
        }
    }

    @Test
    void hookAbsentFallsBackBeforeMainWithItsReason(@TempDir Path directory) throws IOException {
        List<String> ledger = new ArrayList<>();
        AtomicInteger bootstrapCalls = new AtomicInteger();
        AtomicInteger callsWhenMainRan = new AtomicInteger(-1);
        Runnable main = () -> callsWhenMainRan.set(Probe.calls);
        try (ModClassLoader loader = probeLoader(directory)) {
            PendingEntrypoints pending = PendingEntrypoints.open(invoker(), ledger::add);
            pending.register(MOD_ID, loader, List.of(entrypoint()));
            pending.announceDeferred();

            boolean fellBack = PendingEntrypoints.bootstrapBeforeMain(
                    bootstrapCalls::incrementAndGet,
                    new InjectionWiring.HookStatus(false, "MIXIN_TARGET_ABSENT"),
                    ledger::add);
            main.run();

            assertTrue(fellBack, "② 没装上时必须走兜底");
            assertEquals(1, bootstrapCalls.get(), "兜底引导刚好一次");
            assertEquals(1, callsWhenMainRan.get(), "Main 运行时入口点已经执行过：触发发生在它之前");
            assertTrue(
                    ledger.contains("entrypoints fallback=BOOTSTRAP_HOOK_UNAVAILABLE reason=MIXIN_TARGET_ABSENT"),
                    "兜底行必须带 ② 的拒绝码，实际台账: " + ledger);
            assertEquals(1, countOf(ledger, "entrypoints ran=1"), "兜底之后仍然只有一次执行");
        }
    }

    @Test
    void fallbackIsSkippedWhenBootstrapAlreadyHappened(@TempDir Path directory) throws IOException {
        List<String> ledger = new ArrayList<>();
        AtomicInteger bootstrapCalls = new AtomicInteger();
        try (ModClassLoader loader = probeLoader(directory)) {
            PendingEntrypoints pending = PendingEntrypoints.open(invoker(), ledger::add);
            pending.register(MOD_ID, loader, List.of(entrypoint()));
            pending.announceDeferred();

            // ② 的处理器先到：引导结束，登记项当场执行；随后原版那次引导也发生了（计数器 = 1）。
            assertTrue(PendingEntrypoints.triggerFromBootstrap(), "钩子先到时应执行登记项");
            bootstrapCalls.incrementAndGet();

            boolean fellBack = PendingEntrypoints.bootstrapBeforeMain(
                    bootstrapCalls::incrementAndGet,
                    new InjectionWiring.HookStatus(false, "MIXIN_TARGET_ABSENT"),
                    ledger::add);

            assertFalse(fellBack, "已经引导过，兜底必须直接跳过");
            assertEquals(1, bootstrapCalls.get(), "引导只发生一次，不许引导两遍");
            assertEquals(1, Probe.calls, "登记项没有凭空消失：跳过兜底不影响入口点已经执行过");
            assertTrue(
                    ledger.stream().noneMatch(line -> line.startsWith("entrypoints fallback=")),
                    "已引导时兜底行一行都不许出现，实际台账: " + ledger);
        }
    }

    // ---------------------------------------------------------------- fixtures

    private static EntrypointInvoker invoker() {
        return new EntrypointInvoker(NeoForgeEntrypointArguments.declared());
    }

    private static ModClassLoader probeLoader(Path directory) throws IOException {
        return ModClassLoader.open(MOD_ID, probeJar(directory), EntrypointOrderingTest.class.getClassLoader());
    }

    private static UmIr.Entrypoint entrypoint() {
        return new UmIr.Entrypoint(
                UmIr.Slot.INIT,
                PROBE,
                "onInitialize",
                "()V",
                "net.fabricmc.api.ModInitializer",
                PROBE_ENTRY,
                new UmIr.Origin("FABRIC", "fabric.mod.json", "/entrypoints/main/0"));
    }

    private static int countOf(List<String> lines, String expected) {
        int count = 0;
        for (String line : lines) {
            if (line.equals(expected)) {
                count++;
            }
        }
        return count;
    }

    private static Path probeJar(Path directory) throws IOException {
        Path jar = directory.resolve("probemod.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write("{\"schemaVersion\":1,\"id\":\"probemod\",\"version\":\"1.0.0\"}"
                    .getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry(PROBE_ENTRY));
            out.write(probeClass());
            out.closeEntry();
        }
        return jar;
    }

    /**
     * 探针类：入口点方法调用测试侧的 {@link Probe#bump(String)}，因此「执行过」是 JVM 里的真事实，
     * 而不是对返回值或日志的推断。{@code Probe} 是 public 嵌套类，模组加载器经父加载器解析它时不会撞访问检查。
     */
    private static byte[] probeClass() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                PROBE.replace('.', '/'),
                null,
                "java/lang/Object",
                null);

        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "onInitialize", "()V", null, null);
        body.visitCode();
        body.visitLdcInsn(TOKEN);
        body.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                Type.getInternalName(Probe.class),
                "bump",
                "(Ljava/lang/String;)V",
                false);
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 探针落点：被执行了几次、最后一次的 token 是什么。public 是因为它要被另一份 class 文件引用。 */
    public static final class Probe {

        static int calls;
        static String token;

        private Probe() {}

        public static void bump(String value) {
            calls++;
            token = value;
        }

        static void reset() {
            calls = 0;
            token = null;
        }
    }
}
