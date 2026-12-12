package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.AttributionTable;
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
 * 构造器入口点的另一半判据：构造器**存在但 private** 时必须落 {@code ENTRYPOINT_INACCESSIBLE}（我方债），
 * <b>不许</b>兜到 {@code ENTRYPOINT_CONSTRUCTOR_ABSENT}（模组写错）。
 *
 * <p>与 {@code ConstructorAbsenceAttributionTest} 成对：那边证「没有构造器 → ABSENT/MOD_DEFECT」，
 * 这边要证「有构造器但拿不到访问权 → INACCESSIBLE/OUR_DEBT」。
 *
 * <p><b>实测结论（本用例就是那条证据）</b>：普通模组类（未命名模块、非隐藏类）上的 private 构造器，
 * {@code Constructor#trySetAccessible()} **成功**，于是入口点照常实例化、运行成功（{@code Outcome.Ran}）。
 * 也就是说 {@code ENTRYPOINT_INACCESSIBLE} 这条分支在当前运行形态下**触发不了**——它只可能在模块受限
 * （具名模块/隐藏类/未来的访问策略）时出现。按本项目的口径，这条分支属于「从未分过类」，
 * 不许拿「代码里有这一支」当成验过；下面的用例把这个事实钉住，防止有人以为它已被行为覆盖。
 */
class PrivateConstructorEntrypointTest {

    private static final String PROBE = "com.example.ctor.PrivateCtorProbe";
    private static final String PROBE_ENTRY = "com/example/ctor/PrivateCtorProbe.class";

    @Test
    void aPrivateConstructorIsCurrentlyAccessibleSoTheBranchIsUnproven(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, Map.of(PROBE_ENTRY, probeWithPrivateNoArgConstructor()));

        HostRunner.Outcome outcome = runQuietly(jar, "<init>", "()V");

        assertInstanceOf(HostRunner.Outcome.Ran.class, outcome,
                "未命名模块里的 private 构造器 trySetAccessible 会成功：调用不该失败。"
                        + "若这条红，说明运行形态变了（模块受限），那正是 INACCESSIBLE 分支第一次被真实触发的时刻，"
                        + "此时应把本用例改成断言 ENTRYPOINT_INACCESSIBLE。实际: " + outcome);
        assertEquals(AttributionTable.Debt.OUR_DEBT, AttributionTable.of(HostFailure.ENTRYPOINT_INACCESSIBLE),
                "分支触发不了不代表归因可以写错：它仍是我们的债");
        assertEquals(AttributionTable.Debt.MOD_DEFECT, AttributionTable.of(HostFailure.ENTRYPOINT_CONSTRUCTOR_ABSENT),
                "另一档仍是模组的错");
    }

    // ---------------------------------------------------------------- fixtures

    /** 有一个 private 无参构造器的类：构造器确实存在，但反射拿不到它。 */
    private static byte[] probeWithPrivateNoArgConstructor() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                PROBE.replace('.', '/'),
                null,
                "java/lang/Object",
                null);
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PRIVATE, "<init>", "()V", null, null);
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
                    PrivateConstructorEntrypointTest.class.getClassLoader(),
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
