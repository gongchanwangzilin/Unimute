package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * donor 的成员必须按「源类 + 名字 + 完整描述符」取（同名重载是常态），描述符要投到 intermediary，
 * 而「接口有一条、宿主类要另一条」只允许走一条窄合成规则：目标 = 接口条去掉首参、首参是宿主类或它的 state。
 */
class ForgePatchDonorMemberProjectionTest {

    private static final String SIX_ARG = "(Lnet/minecraft/world/level/block/state/BlockState;"
            + "Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/util/RandomSource;"
            + "Lnet/minecraft/core/BlockPos;II)I";

    private static final String FIVE_ARG = "(Lnet/minecraft/world/level/LevelReader;"
            + "Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;II)I";

    private static final String SIX_ARG_INTERMEDIARY = "(Lnet/minecraft/class_2680;Lnet/minecraft/class_4538;"
            + "Lnet/minecraft/class_5819;Lnet/minecraft/class_2338;II)I";

    private static final String FIVE_ARG_INTERMEDIARY =
            "(Lnet/minecraft/class_4538;Lnet/minecraft/class_5819;Lnet/minecraft/class_2338;II)I";

    private static final String BLOCK = "net/minecraftforge/common/extensions/IForgeBlock";

    /** 故意不列 `net/minecraft/world/level/Level`：反例要用它触发「查不到的类型必须点名」。 */
    private static final String MOJMAP_TINY = "tiny\t2\t0\tmojmap\tintermediary\n"
            + "c\tnet/minecraft/world/level/block/state/BlockState\tnet/minecraft/class_2680\n"
            + "c\tnet/minecraft/world/level/LevelReader\tnet/minecraft/class_4538\n"
            + "c\tnet/minecraft/util/RandomSource\tnet/minecraft/class_5819\n"
            + "c\tnet/minecraft/core/BlockPos\tnet/minecraft/class_2338\n"
            + "c\tnet/minecraft/world/item/ItemStack\tnet/minecraft/class_1799\n";

    /** 表里至少要有一行类：空表会被 fromTinyV2 判成「没有任何类行」而不是「没有可映射的成员」。 */
    private static final String SRG_TINY = "tiny\t2\t0\tsrg\tintermediary\n"
            + "c\ta\tnet/minecraft/class_9999\n";

    @Test
    void memberDescriptorIsProjectedToIntermediary(@TempDir Path directory) throws IOException {
        Map<String, String[]> classes = new LinkedHashMap<>();
        classes.put(BLOCK, new String[] {"getExpDrop" + SIX_ARG});
        Path out = run(directory, sourceJar(directory.resolve("forge.jar"), classes));

        String block = bytes(out, "dev/unimute/patch/donor/BlockPatchDonor.class");
        assertTrue(block.contains(SIX_ARG_INTERMEDIARY), "Block 的 donor 必须是 6 参 intermediary 描述符");
        assertFalse(block.contains("BlockState;"), "donor 的描述符不许留着 mojmap 形态");

        String base = bytes(out, "dev/unimute/patch/donor/BlockStateBasePatchDonor.class");
        assertTrue(base.contains(FIVE_ARG_INTERMEDIARY), "BlockStateBase 要的是 5 参版");
        assertTrue(base.contains(BLOCK), "合成的 5 参版必须委托到接口那条，类里看不到接口名就是没委托");
        assertTrue(base.indexOf('\u00b9') >= 0, "委托必须是指向接口的 INVOKEINTERFACE");

        String map = text(out, ForgePatchDonorMain.MAP_ENTRY);
        assertTrue(
                map.lines().anyMatch(line -> line.startsWith("dev/unimute/patch/donor/BrainPatchDonor\tMISSING\t")),
                "取不到的源必须在清单里显式写 MISSING，不许省略: " + map);

        String provenance = text(out, ForgePatchDonorMain.PROVENANCE_ENTRY);
        assertTrue(provenance.contains("synthesized=1"), "合成必须留痕: " + provenance);
        assertTrue(provenance.contains("rule=" + ForgePatchDonorMain.SYNTHESIS_RULE), provenance);
        assertTrue(provenance.contains("source=" + BLOCK + "#getExpDrop" + SIX_ARG), provenance);
    }

    @Test
    void overloadWithTheSameNameIsSelectedByItsDescriptor(@TempDir Path directory) throws IOException {
        Map<String, String[]> classes = new LinkedHashMap<>();
        classes.put(BLOCK, new String[] {"getExpDrop" + FIVE_ARG, "getExpDrop" + SIX_ARG});
        Path out = run(directory, sourceJar(directory.resolve("forge.jar"), classes));

        String donor = bytes(out, "dev/unimute/patch/donor/BlockPatchDonor.class");
        assertTrue(donor.contains(SIX_ARG_INTERMEDIARY), "表要 6 参版，取到的必须是 6 参版");
        assertFalse(donor.contains(FIVE_ARG_INTERMEDIARY), "同名的 5 参版不许混进来当 Block 的 donor");
    }

    @Test
    void mojmapTypeThatTheTableDoesNotKnowIsNamedNotSilentlyKept(@TempDir Path directory) throws IOException {
        Map<String, String[]> classes = new LinkedHashMap<>();
        classes.put(
                "net/minecraftforge/common/extensions/IForgeItem",
                new String[] {"getEntityLifespan(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/Level;)I"});

        IllegalStateException thrown = assertThrows(
                IllegalStateException.class, () -> run(directory, sourceJar(directory.resolve("forge.jar"), classes)));

        assertTrue(
                thrown.getMessage().contains("net/minecraft/world/level/Level"),
                "查不到的类型必须被点名，实际消息: " + thrown.getMessage());
    }

    @Test
    void targetThatIsNotTheInterfaceMemberMinusItsFirstParameterIsRefused() {
        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> ForgePatchDonorMain.requireDropSelfRule(new ForgePatchDonorMain.Target(
                        BLOCK,
                        "getExpDrop",
                        SIX_ARG,
                        "(Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;II)I",
                        "net/minecraft/world/level/block/Block",
                        null,
                        "BlockPatchDonor")));

        assertTrue(thrown.getMessage().contains("SHAPE_MISMATCH"), thrown.getMessage());
    }

    @Test
    void firstParameterThatIsNeitherHostNorItsStateIsRefused() {
        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> ForgePatchDonorMain.requireDropSelfRule(new ForgePatchDonorMain.Target(
                        BLOCK,
                        "getExpDrop",
                        SIX_ARG,
                        FIVE_ARG,
                        "net/minecraft/world/item/Item",
                        null,
                        "BlockPatchDonor")));

        assertTrue(thrown.getMessage().contains("SHAPE_MISMATCH"), thrown.getMessage());
    }

    private static Path run(Path directory, Path source) throws IOException {
        Path out = directory.resolve("donors.jar");
        ForgePatchDonorMain.main(new String[] {
            tiny(directory, "mojmap.tiny", MOJMAP_TINY).toString(),
            tiny(directory, "srg.tiny", SRG_TINY).toString(),
            out.toString(),
            "--source",
            source.toString()
        });
        return out;
    }

    private static String bytes(Path jar, String entry) throws IOException {
        return read(jar, entry, StandardCharsets.ISO_8859_1);
    }

    private static String text(Path jar, String entry) throws IOException {
        return read(jar, entry, StandardCharsets.UTF_8);
    }

    private static String read(Path jar, String entry, java.nio.charset.Charset charset) throws IOException {
        try (JarFile file = new JarFile(jar.toFile())) {
            JarEntry found = file.getJarEntry(entry);
            if (found == null) {
                throw new AssertionError("产物里没有 " + entry);
            }
            return new String(file.getInputStream(found).readAllBytes(), charset);
        }
    }

    private static Path tiny(Path directory, String name, String text) throws IOException {
        Path file = directory.resolve(name);
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return file;
    }

    /** 每个类名给一组 `名字+描述符`，方法体只返回 0；用来摆出同名重载这种真实形态。 */
    private static Path sourceJar(Path file, Map<String, String[]> classes) throws IOException {
        try (OutputStream out = Files.newOutputStream(file);
                JarOutputStream jar = new JarOutputStream(out)) {
            for (Map.Entry<String, String[]> entry : classes.entrySet()) {
                ClassWriter writer = new ClassWriter(0);
                writer.visit(
                        Opcodes.V17,
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE,
                        entry.getKey(),
                        null,
                        "java/lang/Object",
                        null);
                for (String nameAndDescriptor : entry.getValue()) {
                    int split = nameAndDescriptor.indexOf('(');
                    MethodVisitor method = writer.visitMethod(
                            Opcodes.ACC_PUBLIC,
                            nameAndDescriptor.substring(0, split),
                            nameAndDescriptor.substring(split),
                            null,
                            null);
                    method.visitCode();
                    method.visitInsn(Opcodes.ICONST_0);
                    method.visitInsn(Opcodes.IRETURN);
                    method.visitMaxs(1, 1);
                    method.visitEnd();
                }
                writer.visitEnd();
                jar.putNextEntry(new JarEntry(entry.getKey() + ".class"));
                jar.write(writer.toByteArray());
                jar.closeEntry();
            }
        }
        return file;
    }
}
