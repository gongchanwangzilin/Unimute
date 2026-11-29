package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.Version;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code net.fabricmc.loader.api} 这一族垫片：模组第一次调用加载器身份查询时不能再 {@code NoClassDefFoundError}。
 *
 * <p>这一类调用是 Fabric 生态里最普通的一行（{@code FabricLoader.getInstance().isModLoaded("fabric-api")}），
 * 也是语料里被引用最多的一格（本批扫描：{@code FabricLoader.getInstance()} 148 次、
 * {@code isModLoaded} 36 次）。所以判据不是「类写好了」，而是**入口点真的跑过去并说出了答案**。
 *
 * <p>答案的唯一来源是 {@code FabricModIndex}（宿主装配的那张模组表），因此这里同时验两件事：
 * 请求的模组在表里 → {@code true}；不在表里 → {@code false}——只验一个方向的话，恒 {@code true}
 * 与恒 {@code false} 都能通过。
 */
class FabricLoaderShimTest {

    private static final String PROBE = "com/example/probe/LoaderProbe";
    private static final String PROBE_ENTRY = PROBE + ".class";

    /** 入口点里调加载器身份查询：请求本模组（在表里）与一个不存在的模组（不在表里），两行都打出来。 */
    @Test
    void entrypointCanAskTheLoaderWhichModsAreLoaded(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, Map.of(PROBE_ENTRY, probeClass()));
        String printed = run(jar);

        assertTrue(printed.contains("MODLOADED_SELF=true"),
                "本模组在本次加载的模组表里，isModLoaded 必须答 true: " + printed);
        assertTrue(printed.contains("MODLOADED_ABSENT=false"),
                "不在表里的模组必须答 false（否则这条判据是常量）: " + printed);
        assertTrue(printed.contains("GAMEDIR_THREW=ISE"),
                "命令行路径没有启动目录，getGameDir 必须抛而不是编一个默认目录: " + printed);
    }

    /** 版本解析：能解析的按段比较，解析不了的抛——不返回「差不多」的版本。 */
    @Test
    void versionParsingComparesByComponentsAndRefusesGarbage() throws Exception {
        Version a = Version.parse("1.20.1");
        Version b = Version.parse("1.21");
        assertEquals("1.20.1", a.getFriendlyString(), "原样字符串必须保留");
        assertTrue(a.compareTo(b) < 0, "1.20.1 < 1.21 按段比较，不是按字符串");
        assertTrue(Version.parse("1.20.1").compareTo(Version.parse("1.20.1")) == 0, "同版本相等");

        SemanticVersion beta = SemanticVersion.parse("1.20.1-beta");
        assertTrue(beta.compareTo(SemanticVersion.parse("1.20.1")) < 0,
                "同一组数字上，带预发布键的更旧（上游语义）");
        assertEquals("beta", beta.getPrereleaseKey().orElseThrow(), "预发布键要能读出来");

        assertThrows(net.fabricmc.loader.api.VersionParsingException.class,
                () -> Version.parse("not-a-version"),
                "读不懂的版本串必须抛，不许含糊成某个值");
    }

    /** 没承载的成员抛 {@code UnsupportedOperationException}，不返回假值（这条防「空表当事实」）。 */
    @Test
    void unimplementedSurfacesThrowInsteadOfInventingAnswers() {
        FabricLoader loader = FabricLoader.getInstance();
        assertThrows(UnsupportedOperationException.class, () -> loader.getMappingResolver(),
                "映射解析器没有承载，必须抛");
        assertThrows(UnsupportedOperationException.class, () -> loader.getEntrypoints("main", Object.class),
                "入口点不从加载器 API 再取一遍，必须抛");
        assertThrows(UnsupportedOperationException.class,
                () -> loader.getObjectShare().whenAvailable("x", (key, value) -> { }),
                "「等某个共享值出现」没有承载，必须抛");
    }

    private static String run(Path jar) throws IOException {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        HostRunner.Outcome outcome;
        try (PrintStream capture = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            outcome = HostRunner.run(
                    List.of(mod()),
                    Map.of("probemod.jar", jar),
                    FabricLoaderShimTest.class.getClassLoader(),
                    NeoForgeEntrypointArguments.declared(),
                    Map.of("probemod", new HostRunner.ModDeclarations(
                            List.of(), List.of(), List.of(),
                            RegistrySiteScanner.scan(HostClassLoader.readClasses(jar)))),
                    0);
            capture.flush();
        } finally {
            System.setOut(original);
        }
        String printed = buffer.toString(StandardCharsets.UTF_8);
        assertTrue(outcome instanceof HostRunner.Outcome.Ran,
                "这次加载必须跑完而不是被拒: " + printed + " outcome=" + outcome);
        return printed;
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
                        PROBE.replace('/', '.'),
                        "onInitialize",
                        "()V",
                        "net.fabricmc.api.ModInitializer",
                        PROBE_ENTRY,
                        new UmIr.Origin("FABRIC", "fabric.mod.json", "/entrypoints/main/0"))),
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

    /**
     * 入口点方法体：两层查询各打一行，{@code getGameDir} 包一层 {@code IllegalStateException} 捕获后打出来。
     */
    private static byte[] probeClass() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                return "java/lang/Object";
            }
        };
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, PROBE, null, "java/lang/Object", null);
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "onInitialize", "()V", null, null);
        body.visitCode();
        printModLoaded(body, "MODLOADED_SELF=", "probemod");
        printModLoaded(body, "MODLOADED_ABSENT=", "absentmod");

        org.objectweb.asm.Label guarded = new org.objectweb.asm.Label();
        org.objectweb.asm.Label guardedEnd = new org.objectweb.asm.Label();
        org.objectweb.asm.Label handler = new org.objectweb.asm.Label();
        body.visitTryCatchBlock(guarded, guardedEnd, handler, "java/lang/IllegalStateException");
        body.visitLabel(guarded);
        body.visitMethodInsn(Opcodes.INVOKESTATIC, "net/fabricmc/loader/api/FabricLoader", "getInstance",
                "()Lnet/fabricmc/loader/api/FabricLoader;", true);
        body.visitMethodInsn(Opcodes.INVOKEINTERFACE, "net/fabricmc/loader/api/FabricLoader", "getGameDir",
                "()Ljava/nio/file/Path;", true);
        body.visitInsn(Opcodes.POP);
        println(body, "GAMEDIR_OK");
        body.visitLabel(guardedEnd);
        org.objectweb.asm.Label after = new org.objectweb.asm.Label();
        body.visitJumpInsn(Opcodes.GOTO, after);
        body.visitLabel(handler);
        body.visitInsn(Opcodes.POP);
        println(body, "GAMEDIR_THREW=ISE");
        body.visitLabel(after);
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void printModLoaded(MethodVisitor body, String prefix, String modId) {
        body.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        body.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder");
        body.visitInsn(Opcodes.DUP);
        body.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "()V", false);
        body.visitLdcInsn(prefix);
        body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        body.visitMethodInsn(Opcodes.INVOKESTATIC, "net/fabricmc/loader/api/FabricLoader", "getInstance",
                "()Lnet/fabricmc/loader/api/FabricLoader;", true);
        body.visitLdcInsn(modId);
        body.visitMethodInsn(Opcodes.INVOKEINTERFACE, "net/fabricmc/loader/api/FabricLoader", "isModLoaded",
                "(Ljava/lang/String;)Z", true);
        body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                "(Z)Ljava/lang/StringBuilder;", false);
        body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "toString",
                "()Ljava/lang/String;", false);
        body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println",
                "(Ljava/lang/String;)V", false);
    }

    private static void println(MethodVisitor body, String text) {
        body.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        body.visitLdcInsn(text);
        body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println",
                "(Ljava/lang/String;)V", false);
    }
}
