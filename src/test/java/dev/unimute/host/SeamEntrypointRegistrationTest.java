package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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
 * 接缝自己按顺序做完：登记 → 调 Main → 点火 → 核对 pending==ran。四条夹具都不起游戏。
 *
 * <p>为什么必须验「登记在 Main 之前」：登记项里带的是模组加载器，执行时机是原版引导返回之后。
 * 若登记被挪到 Main 之后（例如顺手写进执行路径），玩家看到的是「模组入口点一个都没跑」，
 * 而日志里可能连 pending 行都没有——那是静默少做。所以假 Main 只记录「轮到我时 pending 行出现过没有、
 * 探针跑过没有」，顺序一错断言直接红。
 *
 * <p>为什么必须验「pending≠ran 带码拒绝」：两行台账都正常印出来、但数字不相等，是接缝最容易漏的一种形态。
 * 只看着日志正常就放行，等于把「一半入口点没跑」交给日志兜底。
 */
class SeamEntrypointRegistrationTest {

    private static final String MOD_ID = "seamprobe";
    private static final String PROBE = "com.example.seam.SeamProbe";
    private static final String PROBE_ENTRY = "com/example/seam/SeamProbe.class";
    private static final String TOKEN = "S5PROBE-seam-registration";

    private static final InjectionWiring.HookStatus HOOK_APPLIED = new InjectionWiring.HookStatus(true, "");
    private static final InjectionWiring.HookStatus HOOK_ABSENT =
            new InjectionWiring.HookStatus(false, "MIXIN_TARGET_ABSENT");

    @AfterEach
    void clearSession() {
        // 登记簿与「引导已发生」都是进程级静态事实：用例之间必须回到干净状态。
        PendingEntrypoints.reset();
        Probe.reset();
    }

    @Test
    void registrationHappensBeforeTheGameMainRuns(@TempDir Path directory) throws Exception {
        List<String> ledger = new ArrayList<>();
        AtomicReference<List<String>> seenAtMain = new AtomicReference<>();
        AtomicInteger probeCallsAtMain = new AtomicInteger(-1);
        List<UmIr.Mod> mods = List.of(probeMod());
        Map<String, ModClassLoader> modLoaders = openLoaders(mods, directory, MOD_ID);

        HostLauncher.seamedRun(
                mods,
                modLoaders,
                invoker(),
                HOOK_APPLIED,
                () -> {
                    throw new AssertionError("② 装上了就不许提前引导");
                },
                () -> {
                    // 轮到 Main：登记必须已经打完 pending 行，入口点必须一个都还没执行。
                    seenAtMain.set(new ArrayList<>(ledger));
                    probeCallsAtMain.set(Probe.calls);
                    // 游戏自己走到 Bootstrap.bootStrap() 的 RETURN：注入处理器执行的就是这一行。
                    PendingEntrypoints.triggerFromBootstrap();
                },
                ledger::add);

        assertEquals(List.of("entrypoints deferred pending=1"), seenAtMain.get(), "Main 之前台账里只能有登记行: " + ledger);
        assertEquals(0, probeCallsAtMain.get(), "Main 之前不许执行入口点");
        assertEquals(1, Probe.calls, "Main 内部的那次点火必须真的执行了登记项");
        assertEquals(TOKEN, Probe.token, "探针 token 必须出现在执行路径上");
        closeAll(modLoaders);
    }

    @Test
    void equalPendingAndRanPassAndLeaveBothLedgerLines(@TempDir Path directory) throws Exception {
        List<String> ledger = new ArrayList<>();
        List<UmIr.Mod> mods = List.of(probeMod());
        Map<String, ModClassLoader> modLoaders = openLoaders(mods, directory, MOD_ID);

        HostLauncher.seamedRun(
                mods,
                modLoaders,
                invoker(),
                HOOK_APPLIED,
                () -> {
                    throw new AssertionError("② 装上了就不许提前引导");
                },
                PendingEntrypoints::triggerFromBootstrap,
                ledger::add);

        // 前两行按整行断（它们是纯计数），后面两行是回执与扩展点自证：按前缀与关键字段断，
        // 不把 code=/entrypoint= 一起钉死——那样每加一个字段都会红，而红的原因与「pending==ran 时放行」无关。
        assertTrue(ledger.size() >= 4, "pending==ran 时台账是四行（登记 / 执行 / 回执 / 扩展点自证）: " + ledger);
        assertEquals("entrypoints deferred pending=1", ledger.get(0), "第一行是登记: " + ledger);
        assertEquals("entrypoints ran=1", ledger.get(1), "第二行是执行: " + ledger);
        assertTrue(ledger.get(2).startsWith("entrypoints outcome mod=seamprobe slot=INIT state=RAN"),
                "第三行是回执: " + ledger.get(2));
        assertTrue(ledger.get(3).startsWith("extension-points registered="),
                "第四行是扩展点自证: " + ledger.get(3));
        assertEquals(1, Probe.calls, "放行的前提是入口点真的执行过，不是数字凑巧相等");
        closeAll(modLoaders);
    }

    @Test
    void pendingGreaterThanRanIsRefusedAsLoaderDefect(@TempDir Path directory) throws Exception {
        List<String> ledger = new ArrayList<>();
        List<UmIr.Mod> mods = List.of(probeMod());
        Map<String, ModClassLoader> modLoaders = openLoaders(mods, directory, MOD_ID);

        HostLauncher.LaunchRefused refused = assertThrows(
                HostLauncher.LaunchRefused.class,
                () -> HostLauncher.seamedRun(
                        mods,
                        modLoaders,
                        invoker(),
                        HOOK_APPLIED,
                        () -> {
                            throw new AssertionError("② 装上了就不许提前引导");
                        },
                        // 假 Main 返回了，但 Bootstrap 的 RETURN 从没发生：登记项一条都没跑。
                        () -> {},
                        ledger::add));

        assertEquals(HostLauncher.ENTRYPOINT_PENDING_MISMATCH, refused.code(), "差账必须有自己的码，不许借用日志");
        assertEquals(FailureKind.LOADER_DEFECT, refused.kind(), "登记与执行都是我们给的，归加载器缺陷");
        String evidence = refused.getMessage();
        assertTrue(evidence.contains("pending=1"), "证据必须写出 pending 是几: " + evidence);
        assertTrue(evidence.contains("ran=0"), "证据必须写出 ran 是几: " + evidence);
        assertTrue(evidence.contains(MOD_ID + ":" + PROBE), "证据必须指出差的是哪一条登记项: " + evidence);
        assertEquals(0, Probe.calls, "拒绝时入口点确实没跑，不是码配错了");
        assertFalse(
                ledger.stream().anyMatch(line -> line.startsWith("entrypoints ran=")),
                "没点火就不许出现 ran 行，实际台账: " + ledger);
        closeAll(modLoaders);
    }

    @Test
    void hookAbsentIgnitesBeforeMainAndStillBalances(@TempDir Path directory) throws Exception {
        List<String> ledger = new ArrayList<>();
        AtomicReference<List<String>> seenAtMain = new AtomicReference<>();
        AtomicInteger probeCallsAtMain = new AtomicInteger(-1);
        List<UmIr.Mod> mods = List.of(probeMod());
        Map<String, ModClassLoader> modLoaders = openLoaders(mods, directory, MOD_ID);

        HostLauncher.seamedRun(
                mods,
                modLoaders,
                invoker(),
                HOOK_ABSENT,
                // ① 兜底：反射引导一次，再走同一个触发器。
                () -> PendingEntrypoints.bootstrapBeforeMain(() -> {}, HOOK_ABSENT, ledger::add),
                () -> {
                    seenAtMain.set(new ArrayList<>(ledger));
                    probeCallsAtMain.set(Probe.calls);
                },
                ledger::add);

        assertEquals(1, probeCallsAtMain.get(), "兜底路径也必须让入口点在 Main 之前就执行");
        assertTrue(
                seenAtMain.get().contains("entrypoints ran=1"),
                "兜底点火要先打出 ran 行，实际台账: " + seenAtMain.get());
        assertEquals(1, Probe.calls, "兜底之后入口点只执行一次");
        closeAll(modLoaders);
    }

    // ---------------------------------------------------------------- fixtures

    private static EntrypointInvoker invoker() {
        return new EntrypointInvoker(NeoForgeEntrypointArguments.declared());
    }

    private static Map<String, ModClassLoader> openLoaders(List<UmIr.Mod> mods, Path directory, String fileName)
            throws IOException {
        Path jar = probeJar(directory, fileName);
        Map<String, Path> jarsByFileName = new LinkedHashMap<>();
        jarsByFileName.put(jar.getFileName().toString(), jar);
        return HostRunner.openModLoaders(mods, jarsByFileName, SeamEntrypointRegistrationTest.class.getClassLoader());
    }

    private static void closeAll(Map<String, ModClassLoader> loaders) throws IOException {
        for (ModClassLoader loader : loaders.values()) {
            loader.close();
        }
    }

    private static UmIr.Mod probeMod() {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact(MOD_ID + ".jar", "0".repeat(63) + "1", 512L),
                new UmIr.Identity(MOD_ID, "1.0.0", "Seam Probe"),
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
    }

    private static Path probeJar(Path directory, String fileName) throws IOException {
        Path jar = directory.resolve(fileName + ".jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write("{\"schemaVersion\":1,\"id\":\"seamprobe\",\"version\":\"1.0.0\"}"
                    .getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry(PROBE_ENTRY));
            out.write(probeClass());
            out.closeEntry();
        }
        return jar;
    }

    /**
     * 探针类：入口点方法调用测试侧的 {@link Probe#bump(String)}，「执行过」因此是 JVM 里的真事实，
     * 不是对返回值或台账的推断。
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
                Opcodes.INVOKESTATIC, Type.getInternalName(Probe.class), "bump", "(Ljava/lang/String;)V", false);
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 探针落点：被执行了几次、最后一次的 token。public 是因为它要被另一份 class 文件引用。 */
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
