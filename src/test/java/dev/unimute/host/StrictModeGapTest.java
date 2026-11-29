package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 缺口在两条判决口径下的结局：**默认带着它继续跑，{@code --strict} 下中止**。
 *
 * <p>为什么必须有一条真走 CLI 的用例：{@code --strict} 那条分支写在 {@link LoaderMain} 里
 * （{@code strict && !report.gaps().isEmpty()}），此前缺口只能由注入面产出，适配面那几条走的是硬拒，
 * 于是这条分支「写了但几乎走不到」。适配面改缺口之后它才真的可达——可达的东西要有证据，
 * 否则下一轮谁把它删了都没人发现。
 *
 * <p>两个方向都验，唯一变量是 {@code --strict} 那一个开关：同一份制品、同一份输入。
 */
class StrictModeGapTest {

    private static final String PROBE = "com/example/probe/StrictProbe";
    private static final String PROBE_ENTRY = PROBE + ".class";

    private static final String DEFERRED_CREATE = "(Lnet/minecraftforge/registries/IForgeRegistry;"
            + "Ljava/lang/String;)Lnet/minecraftforge/registries/DeferredRegister;";
    private static final String REGISTER_EVENT_CONSUMER = "(Lnet/minecraft/resources/ResourceKey;"
            + "Ljava/util/function/Consumer;)V";

    /** 不带 {@code --strict}：同一份制品照常放行，判决行说「部分生效」，缺口逐条列出。 */
    @Test
    void gapIsReportedAndTheLoadContinuesWithoutStrict(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = modJar(directory.resolve("mods"));

        Captured captured = capture("--run", host.toString(), mod.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(),
                "默认口径是带着缺口继续跑，不是拒绝: " + captured.out() + captured.err());
        assertTrue(captured.out().contains("DEGRADED"),
                "有缺口就必须打出 DEGRADED 摘要，否则玩家看不出我们少做了什么: " + captured.out());
        assertTrue(captured.out().contains(RegistryBridge.UNMAPPED_GAP_CODE),
                "缺口要带码出现: " + captured.out());
        assertTrue(captured.out().contains("PARTIALLY_EFFECTIVE"),
                "带缺口的件判决是「部分生效」，不是 REFUSED: " + captured.out());
    }

    /** 带 {@code --strict}：同一份输入必须中止，并把缺口当拒绝逐条印出来。 */
    @Test
    void theSameInputIsRefusedUnderStrict(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = modJar(directory.resolve("mods"));

        Captured captured = capture("--run", "--strict", host.toString(), mod.toString());

        assertEquals(LoaderMain.EXIT_REFUSED, captured.exitCode(),
                "严格模式下任何我方债都是拒绝: " + captured.out() + captured.err());
        assertTrue(captured.out().contains("STRICT-REFUSED"),
                "中止要有一行说得清的判决: " + captured.out());
        assertTrue(captured.out().contains("refusal STRICT/" + RegistryBridge.UNMAPPED_GAP_CODE),
                "被中止的缺口要逐条印出来（码 + subject + detail）: " + captured.out());
        assertTrue(captured.out().contains("tally CAPABILITY_GAP="),
                "严格模式中止也要给四桶计数，否则报表侧归不了因: " + captured.out());
    }

    private static Captured capture(String... args) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
                PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
            int exitCode = LoaderMain.run(args, outStream, errStream);
            return new Captured(exitCode, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
        }
    }

    private record Captured(int exitCode, String out, String err) {}

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("net/minecraft/client/MinecraftClient.class",
                ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }

    /**
     * 一份正常制品 + 一处我们今天没有执行路径的注册形态（{@code RegisterEvent.register}）。
     *
     * <p>那一处放在**没人调用的方法**里：扫描读指令表、不看可达性；真放进入口点里，运行期会因为
     * 我们没提供这个类型而以 {@code MOD_CLASS_UNRESOLVED} 拒绝，那时验的就不是缺口而是另一件事。
     */
    private static Path modJar(Path directory) throws IOException {
        Path jar = directory.resolve("strictprobe.jar");
        Files.createDirectories(directory);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write("""
                    {
                      "schemaVersion": 1,
                      "id": "strictprobe",
                      "version": "1.0.0",
                      "name": "Strict Probe",
                      "entrypoints": {
                        "main": ["com.example.probe.StrictProbe"]
                      }
                    }
                    """.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry(PROBE_ENTRY));
            out.write(probeClass());
            out.closeEntry();
        }
        return jar;
    }

    private static byte[] probeClass() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                return "java/lang/Object";
            }
        };
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, PROBE, null, "java/lang/Object",
                new String[] {"net/fabricmc/api/ModInitializer"});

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
        code.visitLdcInsn("strictprobe");
        code.visitMethodInsn(Opcodes.INVOKESTATIC, "net/minecraftforge/registries/DeferredRegister", "create",
                DEFERRED_CREATE, false);
        code.visitInsn(Opcodes.POP);
        code.visitInsn(Opcodes.RETURN);
        code.visitMaxs(0, 0);
        code.visitEnd();

        MethodVisitor blocked = writer.visitMethod(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "blockedRegistration", "()V", null, null);
        blocked.visitCode();
        blocked.visitInsn(Opcodes.ACONST_NULL);
        blocked.visitInsn(Opcodes.ACONST_NULL);
        blocked.visitInsn(Opcodes.ACONST_NULL);
        blocked.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraftforge/registries/RegisterEvent", "register",
                REGISTER_EVENT_CONSUMER, false);
        blocked.visitInsn(Opcodes.RETURN);
        blocked.visitMaxs(0, 0);
        blocked.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
