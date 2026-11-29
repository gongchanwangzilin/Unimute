package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.io.IOException;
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
 * 注册这一栏的**记账口径**：命中的站点必须要么可执行、要么在缺口里被点名。
 *
 * <p>两层证据，缺一层这条口径就是纸上的：
 * <ul>
 *   <li>摘要记录自己拒绝算不平的分栏——{@code matched != executable + blocked} 当场抛，错误无处可写；</li>
 *   <li>真实类文件的字节扫出来确实是那样的分栏（一处可执行形态 + 一处没有执行路径的形态 → 1 + 1 = 2），
 *       另配一条只有可执行形态的，证明那两栏不是在数常数。</li>
 * </ul>
 *
 * <p>这条口径<b>只管静态轴</b>。{@code registered} 是运行台账（延迟项由模组字节码在运行期登记，一条站点
 * 可能对应多个落地项），与 {@code matched} 不是同一个群体，两边相加会把「我们看见了声明」算成
 * 「模组的东西进了注册表」——那条算式只在台账轴上成立，判据在 {@code RegistryBridgeWiringTest}。
 */
class RegistryAccountingTest {

    private static final String PROBE = "com.example.probe.AccountingProbe";
    /** {@code this_class} 只认内部名（斜杠）：带点的二进制名写进类文件会被 JVM 以 ClassFormatError 拒绝。 */
    private static final String PROBE_INTERNAL = "com/example/probe/AccountingProbe";
    private static final String PROBE_ENTRY = PROBE_INTERNAL + ".class";

    private static final String DEFERRED_CREATE = "(Lnet/minecraftforge/registries/IForgeRegistry;"
            + "Ljava/lang/String;)Lnet/minecraftforge/registries/DeferredRegister;";
    private static final String REGISTER_EVENT_CONSUMER = "(Lnet/minecraft/resources/ResourceKey;"
            + "Ljava/util/function/Consumer;)V";

    /** 算不平的分栏不许被写进摘要：{@code matched=3} 而 {@code executable+blocked=2} 是有站点既没执行也没记账。 */
    @Test
    void summaryRefusesAMatchedCountItsPartitionDoesNotAddUpTo() {
        IllegalArgumentException raised = assertThrows(
                IllegalArgumentException.class,
                () -> new RegistryBridge.Summary(1, 3, 1, 1, 0, List.of()),
                "命中 3 处却只有 1 可执行 + 1 记账，摘要必须当场拒绝");
        assertTrue(raised.getMessage().contains("matched=3"),
                "拒绝消息要把三个数原样写出来，否则读的人不知道差在哪: " + raised.getMessage());
    }

    /** 算得平的分栏照样能建：这条防「把不变式写成永远抛」。 */
    @Test
    void summaryAcceptsAPartitionThatAddsUp() {
        RegistryBridge.Summary summary = new RegistryBridge.Summary(1, 3, 1, 2, 0, List.of());
        assertEquals(3, summary.matched());
        assertEquals(1, summary.executable());
        assertEquals(2, summary.blocked());
    }

    /**
     * 真实字节上的分栏：{@code DeferredRegister.create}（今天有执行路径）+ {@code RegisterEvent.register(
     * ResourceKey, Consumer)}（事件派发路径还没接通 → 带码缺口）。
     *
     * <p>走的是产品入口 {@link HostRunner#run}，扫描面来自制品字节，不是手搭的 {@code Scan}。
     */
    @Test
    void matchedSitesSplitIntoExecutableAndBlocked(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, twoShapes());
        HostRunner.Report report = run(jar);

        assertEquals(2, report.registry().matched(),
                "夹具里两处注册站点，规则表两处都该命中: " + report.registry().line());
        assertEquals(1, report.registry().executable(),
                "只有 DeferredRegister.create 这一处今天有执行路径: " + report.registry().line());
        assertEquals(1, report.registry().blocked(),
                "RegisterEvent.register(ResourceKey, Consumer) 没有派发点，必须进缺口台账: "
                        + report.registry().line());
        assertEquals(report.registry().matched(),
                report.registry().executable() + report.registry().blocked(),
                "两个分栏必须与命中数对得上: " + report.registry().line());

        String line = report.registry().line();
        assertTrue(line.contains("blocked=1") && line.contains("executable=1"),
                "摘要行要把两栏同一次取出、一行打印: " + line);
        assertEquals(1, named(report, "RegisterEvent"),
                "没有执行路径的那一条必须被点名，只报「有缺口」等于没记账: " + report.gaps());
    }

    /** 反向：只有可执行形态时 {@code blocked=0}——证明那两栏不是常数。 */
    @Test
    void executableOnlyFixtureHasNoBlockedSite(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, executableOnly());
        HostRunner.Report report = run(jar);

        assertEquals(1, report.registry().matched(), "夹具只有一处站点: " + report.registry().line());
        assertEquals(1, report.registry().executable(), "这一处今天有执行路径: " + report.registry().line());
        assertEquals(0, report.registry().blocked(),
                "没有不可执行的形态时 blocked 必须是 0，不许是常数: " + report.registry().line());
        assertEquals(0, named(report, "RegisterEvent"), "这次没有任何 RegisterEvent 站点: " + report.gaps());
    }

    private static int named(HostRunner.Report report, String needle) {
        int count = 0;
        for (HostRunner.Gap gap : report.gaps()) {
            if (gap.declaration().contains(needle)) {
                count++;
            }
        }
        return count;
    }

    private static HostRunner.Report run(Path jar) throws IOException {
        HostRunner.Outcome outcome = HostRunner.run(
                List.of(mod()),
                Map.of("probemod.jar", jar),
                RegistryAccountingTest.class.getClassLoader(),
                NeoForgeEntrypointArguments.declared(),
                Map.of("probemod", new HostRunner.ModDeclarations(
                        List.of(), List.of(), List.of(), RegistrySiteScanner.scan(HostClassLoader.readClasses(jar)))),
                0);
        HostRunner.Outcome.Ran ran = assertInstanceOf(HostRunner.Outcome.Ran.class, outcome, String.valueOf(outcome));
        return ran.report();
    }

    private static UmIr.Mod mod() {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact("probemod.jar", "0".repeat(63) + "1", 512L),
                new UmIr.Identity("probemod", "1.0.0", "probemod"),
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

    private static Path jar(Path directory, byte[] probe) throws IOException {
        Path jar = directory.resolve("probemod.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write("{\"schemaVersion\":1,\"id\":\"probemod\",\"version\":\"1.0.0\"}"
                    .getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry(PROBE_ENTRY));
            out.write(probe);
            out.closeEntry();
        }
        return jar;
    }

    /** 一处可执行形态 + 一处没有执行路径的形态。 */
    private static byte[] twoShapes() {
        return probeClass(true);
    }

    /** 只有可执行形态。唯一变量就是第二处站点在不在。 */
    private static byte[] executableOnly() {
        return probeClass(false);
    }

    /**
     * 入口点方法体只有一处可执行形态 {@code DeferredRegister.create(null, "probemod")}；
     * 另一处没有执行路径的形态 {@code RegisterEvent.register(...)} 放在没人调用的方法里。
     *
     * <p>栈上的值是不是真的合法无关紧要（那一处永远不会被调用），但入口点本身必须真的能被调用——
     * 它要是连装载都过不去，验的就是别的判据了。
     */
    private static byte[] probeClass(boolean withBlockedShape) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, PROBE_INTERNAL, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "TOKEN", "Ljava/lang/String;", null, null)
                .visitEnd();

        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();

        MethodVisitor code = writer.visitMethod(Opcodes.ACC_PUBLIC, "onInitialize", "()V", null, null);
        code.visitCode();
        code.visitInsn(Opcodes.ACONST_NULL);
        code.visitLdcInsn("probemod");
        code.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                "net/minecraftforge/registries/DeferredRegister",
                "create",
                DEFERRED_CREATE,
                false);
        code.visitInsn(Opcodes.POP);
        code.visitInsn(Opcodes.RETURN);
        code.visitMaxs(0, 0);
        code.visitEnd();

        if (withBlockedShape) {
            // 没有执行路径的那处形态放在**没人调用的方法里**：扫描读的是类文件的指令表，不看可达性；
            // 真放进入口点里，运行期会因为没有 RegisterEvent 这个类型而以 MOD_CLASS_UNRESOLVED 拒绝，
            // 那时验到的就不是分栏而是「我们没提供这个 API」——那是另一件事，别在这里混进来。
            MethodVisitor blocked = writer.visitMethod(
                    Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "blockedRegistration", "()V", null, null);
            blocked.visitCode();
            blocked.visitInsn(Opcodes.ACONST_NULL);
            blocked.visitInsn(Opcodes.ACONST_NULL);
            blocked.visitInsn(Opcodes.ACONST_NULL);
            blocked.visitMethodInsn(
                    Opcodes.INVOKEVIRTUAL,
                    "net/minecraftforge/registries/RegisterEvent",
                    "register",
                    REGISTER_EVENT_CONSUMER,
                    false);
            blocked.visitInsn(Opcodes.RETURN);
            blocked.visitMaxs(0, 0);
            blocked.visitEnd();
        }

        writer.visitEnd();
        return writer.toByteArray();
    }
}
