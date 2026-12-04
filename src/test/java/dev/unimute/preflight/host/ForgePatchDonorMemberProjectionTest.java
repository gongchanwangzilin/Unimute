package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * donor 的成员描述符必须投到 intermediary：表按 intermediary 描述符找成员，投不过去就是
 * {@code CLIENT_RENDER_TYPE_PATCH_ABSENT}。正例证明投过去能对上，反例证明查不到的类型会被点名而不是静默留在描述符里。
 */
class ForgePatchDonorMemberProjectionTest {

    private static final String MOJMAP_TINY = "tiny\t2\t0\tmojmap\tintermediary\n"
            + "c\tnet/minecraft/world/level/block/state/BlockState\tnet/minecraft/class_2680\n";

    /** 表里至少要有一行类：空表会被 fromTinyV2 判成「没有任何类行」而不是「没有可映射的成员」。 */
    private static final String SRG_TINY = "tiny\t2\t0\tsrg\tintermediary\n"
            + "c\ta\tnet/minecraft/class_9999\n";

    @Test
    void memberDescriptorIsProjectedToIntermediary(@TempDir Path directory) throws IOException {
        Path source = sourceJar(directory.resolve("forge.jar"), "Lnet/minecraft/world/level/block/state/BlockState;");
        Path out = directory.resolve("donors.jar");

        ForgePatchDonorMain.main(new String[] {
            tiny(directory, "mojmap.tiny", MOJMAP_TINY).toString(),
            tiny(directory, "srg.tiny", SRG_TINY).toString(),
            out.toString(),
            "--source",
            source.toString()
        });

        try (JarFile jar = new JarFile(out.toFile())) {
            byte[] donor = jar.getInputStream(jar.getEntry("dev/unimute/patch/donor/BlockPatchDonor.class"))
                    .readAllBytes();
            String constantPool = new String(donor, StandardCharsets.ISO_8859_1);
            assertTrue(
                    constantPool.contains("Lnet/minecraft/class_2680;"),
                    "donor 的描述符必须是 intermediary，实际字节里找不到 class_2680" + constantPool);
            assertFalse(
                    constantPool.contains("Lnet/minecraft/world/level/block/state/BlockState;"),
                    "donor 的描述符不许留着 mojmap 形态");

            String map = new String(
                    jar.getInputStream(jar.getEntry(ForgePatchDonorMain.MAP_ENTRY)).readAllBytes(),
                    StandardCharsets.UTF_8);
            String row = map.lines()
                    .filter(line -> line.startsWith("dev/unimute/patch/donor/BlockPatchDonor\t"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("清单里没有 BlockPatchDonor 这一行: " + map));
            assertTrue(row.endsWith(".class\tnet/minecraftforge/common/extensions/IForgeBlock"), row);
            assertFalse(row.contains("MISSING"), row);
            assertTrue(
                    map.lines().anyMatch(line -> line.startsWith("dev/unimute/patch/donor/BrainPatchDonor\tMISSING\t")),
                    "取不到的源必须在清单里显式写 MISSING，不许省略: " + map);
        }
    }

    @Test
    void mojmapTypeThatTheTableDoesNotKnowIsNamedNotSilentlyKept(@TempDir Path directory) throws IOException {
        Path source = sourceJar(directory.resolve("forge.jar"), "Lnet/minecraft/world/level/Level;");

        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> ForgePatchDonorMain.main(new String[] {
                    tiny(directory, "mojmap.tiny", MOJMAP_TINY).toString(),
                    tiny(directory, "srg.tiny", SRG_TINY).toString(),
                    directory.resolve("donors.jar").toString(),
                    "--source",
                    source.toString()
                }));

        assertTrue(
                thrown.getMessage().contains("net/minecraft/world/level/Level"),
                "查不到的类型必须被点名，实际消息: " + thrown.getMessage());
    }

    private static Path tiny(Path directory, String name, String text) throws IOException {
        Path file = directory.resolve(name);
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return file;
    }

    /** 一个只有 IForgeBlock#getExpDrop 的 Forge 形态 jar；描述符参数由调用方决定，用来区分投得到与投不到。 */
    private static Path sourceJar(Path file, String parameterType) throws IOException {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE, "net/minecraftforge/common/extensions/IForgeBlock", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC, "getExpDrop", "(" + parameterType + ")I", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.ICONST_0);
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(1, 2);
        method.visitEnd();
        writer.visitEnd();

        try (OutputStream out = Files.newOutputStream(file);
                JarOutputStream jar = new JarOutputStream(out)) {
            jar.putNextEntry(new JarEntry("net/minecraftforge/common/extensions/IForgeBlock.class"));
            jar.write(writer.toByteArray());
            jar.closeEntry();
        }
        return file;
    }
}
