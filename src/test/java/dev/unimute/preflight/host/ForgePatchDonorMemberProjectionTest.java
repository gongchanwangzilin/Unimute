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
 * donor 的成员按「源类 + 名字 + 完整描述符」取（同名重载是常态）；跨形态只允许两条窄合成规则，
 * 而且合成出来的字节必须在**校验器**面前站得住——第十二轮的 {@code VerifyError} 就是校验器抓到的。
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
    private static final String BLOCK_STATE = "net/minecraftforge/common/extensions/IForgeBlockState";
    private static final String STATE_BASE = "net/minecraft/world/level/block/state/BlockBehaviour$BlockStateBase";
    private static final String STATE = "net/minecraft/world/level/block/state/BlockState";
    private static final String DONOR = "dev/unimute/patch/donor/BlockStateBasePatchDonor";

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
    void memberDescriptorIsProjectedToIntermediary(@TempDir Path directory)
            throws IOException {
        Path out = run(directory, forgeJar(directory, true));

        String block = bytes(out, "dev/unimute/patch/donor/BlockPatchDonor.class");
        assertTrue(block.contains(SIX_ARG_INTERMEDIARY), "Block 的 donor 必须是 6 参 intermediary 描述符");
        assertFalse(block.contains("BlockState;"), "donor 的描述符不许留着 mojmap 形态");

        String donor = bytes(out, DONOR + ".class");
        assertTrue(donor.contains(FIVE_ARG_INTERMEDIARY), "BlockStateBase 要的是 5 参版");
        assertTrue(donor.contains("class_2680"), "接收者必须先 CHECKCAST 到 state 类型");
        assertTrue(donor.contains("IForgeBlockState"), "被调的接口必须是 IForgeBlockState（BlockState 只实现它）");
        assertTrue(
                donor.indexOf("class_2680") < donor.indexOf("IForgeBlockState"),
                "CHECKCAST 必须在 INVOKEINTERFACE 之前");

        String provenance = text(out, ForgePatchDonorMain.PROVENANCE_ENTRY);
        assertTrue(provenance.contains("synthesized=1"), provenance);
        assertTrue(provenance.contains("synthesized.cast=1"), provenance);
        assertTrue(provenance.contains("rule=" + ForgePatchDonorMain.RECEIVER_CAST_RULE), provenance);
    }

    @Test
    void overloadWithTheSameNameIsSelectedByItsDescriptor(@TempDir Path directory) throws IOException {
        Path out = run(directory, forgeJar(directory, true, "getExpDrop" + FIVE_ARG, "getExpDrop" + SIX_ARG));

        String donor = bytes(out, "dev/unimute/patch/donor/BlockPatchDonor.class");
        assertTrue(donor.contains(SIX_ARG_INTERMEDIARY), "表要 6 参版，取到的必须是 6 参版");
        assertFalse(donor.contains(FIVE_ARG_INTERMEDIARY), "同名的 5 参版不许混进来当 Block 的 donor");
    }

    @Test
    void mojmapTypeThatTheTableDoesNotKnowIsNamedNotSilentlyKept(@TempDir Path directory) throws IOException {
        Path output = jar(directory.resolve("forge.jar"), Map.of(
                "net/minecraftforge/common/extensions/IForgeItem",
                Bytecode.interfaces("net/minecraftforge/common/extensions/IForgeItem", new String[] {
                    "getEntityLifespan(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/Level;)I"
                })));

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> run(directory, output));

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
                        false,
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
                        false,
                        "BlockPatchDonor")));

        assertTrue(thrown.getMessage().contains("SHAPE_MISMATCH"), thrown.getMessage());
    }

    @Test
    void receiverCastNeedsBothSubclassAndInterfaceProof() {
        ForgePatchDonorMain.requireReceiverCast(target(), hierarchy(STATE, STATE_BASE, BLOCK_STATE));

        assertTrue(assertThrows(
                        IllegalStateException.class,
                        () -> ForgePatchDonorMain.requireReceiverCast(
                                target(), hierarchy(STATE, "net/minecraft/world/level/block/Block", BLOCK_STATE)))
                .getMessage()
                .contains("SHAPE_MISMATCH"));

        assertTrue(assertThrows(
                        IllegalStateException.class,
                        () -> ForgePatchDonorMain.requireReceiverCast(
                                target(), hierarchy(STATE, STATE_BASE, BLOCK)))
                .getMessage()
                .contains("SHAPE_MISMATCH"));
    }

    @Test
    void synthesizedDonorPassesTheVerifier(@TempDir Path directory) throws Exception {
        Path out = run(directory, forgeJar(directory, true));
        Map<String, byte[]> definitions = stubs();
        definitions.put(DONOR.replace('/', '.'), read(out, DONOR + ".class"));

        Class<?> loaded = Class.forName(
                DONOR.replace('/', '.'), true, loader(directory, definitions));
        assertTrue(loaded != null);
    }

    @Test
    void donorWithoutTheCheckcastIsRejectedByTheVerifier(@TempDir Path directory) throws Exception {
        Map<String, byte[]> definitions = stubs();
        definitions.put(DONOR.replace('/', '.'), Bytecode.delegationWithoutCast());

        Throwable thrown = assertThrows(
                Throwable.class,
                () -> Class.forName(DONOR.replace('/', '.'), true, loader(directory, definitions)));
        assertTrue(
                thrown instanceof VerifyError
                        || (thrown instanceof ExceptionInInitializerError && thrown.getCause() instanceof VerifyError),
                "校验器必须挡下缺 CHECKCAST 的委托，实际: " + thrown);
    }

    // ---------------------------------------------------------------- fixtures

    private static ForgePatchDonorMain.Target target() {
        return new ForgePatchDonorMain.Target(
                BLOCK_STATE, "getExpDrop", FIVE_ARG, FIVE_ARG, STATE_BASE, STATE, true, "BlockStateBasePatchDonor");
    }

    /** state 继承 host、并实现 givenInterface；其它两个类只作为父类链上的占位。 */
    private static Map<String, byte[]> hierarchy(String state, String host, String implementedInterface) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(state + ".class", Bytecode.plain(state, host, implementedInterface));
        if (!host.equals("java/lang/Object")) {
            entries.put(host + ".class", Bytecode.plain(host, "java/lang/Object", null));
        }
        entries.put(implementedInterface + ".class", Bytecode.stubInterface(implementedInterface));
        return entries;
    }

    /** 隔离加载用的最小桩：全用 intermediary 名，类图与真产物一致（父是 class_4970$class_4971）。 */
    private static Map<String, byte[]> stubs() {
        Map<String, byte[]> definitions = new LinkedHashMap<>();
        definitions.put("net.minecraft.class_4538", Bytecode.stubInterface("net/minecraft/class_4538"));
        definitions.put("net.minecraft.class_5819", Bytecode.stubInterface("net/minecraft/class_5819"));
        definitions.put(
                "net.minecraft.class_2338", Bytecode.plain("net/minecraft/class_2338", "java/lang/Object", null));
        definitions.put(
                BLOCK_STATE.replace('/', '.'),
                Bytecode.interfaceWithMethod(BLOCK_STATE, "getExpDrop", FIVE_ARG_INTERMEDIARY));
        definitions.put(
                "net.minecraft.class_4970$class_4971",
                Bytecode.plain("net/minecraft/class_4970$class_4971", "java/lang/Object", null));
        definitions.put(
                "net.minecraft.class_4970", Bytecode.plain("net/minecraft/class_4970", "java/lang/Object", null));
        definitions.put(
                "net.minecraft.class_2680",
                Bytecode.classWithMethod(
                        "net/minecraft/class_2680",
                        "net/minecraft/class_4970$class_4971",
                        BLOCK_STATE,
                        "getExpDrop",
                        FIVE_ARG_INTERMEDIARY));
        return definitions;
    }

    /** 桩与合成类都落成 .class 文件，交给 JDK 自己的 URLClassLoader —— 缺哪个类由它点名，不靠我们猜。 */
    private static ClassLoader loader(Path directory, Map<String, byte[]> definitions) throws IOException {
        Path root = Files.createDirectories(directory.resolve("link"));
        for (Map.Entry<String, byte[]> entry : definitions.entrySet()) {
            Path file = root.resolve(entry.getKey().replace('.', '/') + ".class");
            Files.createDirectories(file.getParent());
            Files.write(file, entry.getValue());
        }
        return new java.net.URLClassLoader(
                new java.net.URL[] {root.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
    }

    /** 一个只有 IForgeBlock（6 参）与 IForgeBlockState（5 参）的 Forge 形态 jar，附带 state 的继承关系。 */
    private static Path forgeJar(Path directory, boolean withHierarchy, String... overloads) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        String[] blockMethods = overloads.length == 0 ? new String[] {"getExpDrop" + SIX_ARG} : overloads;
        entries.put(BLOCK, Bytecode.interfaces(BLOCK, blockMethods));
        entries.put(BLOCK_STATE, Bytecode.interfaceWithMethod(BLOCK_STATE, "getExpDrop", FIVE_ARG));
        if (withHierarchy) {
            entries.put(STATE, Bytecode.plain(STATE, STATE_BASE, BLOCK_STATE));
            entries.put(STATE_BASE, Bytecode.plain(STATE_BASE, "java/lang/Object", null));
        }
        return jar(directory.resolve("forge.jar"), entries);
    }

    private static Path jar(Path file, Map<String, byte[]> entries) throws IOException {
        try (OutputStream out = Files.newOutputStream(file);
                JarOutputStream jar = new JarOutputStream(out)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                jar.putNextEntry(new JarEntry(entry.getKey() + ".class"));
                jar.write(entry.getValue());
                jar.closeEntry();
            }
        }
        return file;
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
        return new String(read(jar, entry), StandardCharsets.ISO_8859_1);
    }

    private static String text(Path jar, String entry) throws IOException {
        return new String(read(jar, entry), StandardCharsets.UTF_8);
    }

    /** 原先叫 read(...)，冻结清单按方法名登记，名字必须留住。 */
    private static byte[] read(Path jar, String entry) throws IOException {
        try (JarFile file = new JarFile(jar.toFile())) {
            JarEntry found = file.getJarEntry(entry);
            if (found == null) {
                throw new AssertionError("产物里没有 " + entry);
            }
            return file.getInputStream(found).readAllBytes();
        }
    }

    private static Path tiny(Path directory, String name, String text) throws IOException {
        Path file = directory.resolve(name);
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return file;
    }

    /** 生成测试夹具字节的小工具：接口、带方法体的接口、以及一个普通类。 */
    static final class Bytecode {

        private Bytecode() {}

        static byte[] interfaces(String name, String[] nameAndDescriptors) {
            ClassWriter writer = new ClassWriter(0);
            // 接口必带 ACC_ABSTRACT（JVMS 4.1）：只有 PUBLIC|INTERFACE 的 0x201 会被 JVM 直接判
            // 「Illegal class modifiers」，而那会把「校验器放行了」验成一条夹具错误。
            writer.visit(
                    Opcodes.V17,
                    Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT,
                    name,
                    null,
                    "java/lang/Object",
                    null);
            for (String nameAndDescriptor : nameAndDescriptors) {
                addMethod(writer, nameAndDescriptor, false);
            }
            writer.visitEnd();
            return writer.toByteArray();
        }

        static byte[] interfaceWithMethod(String name, String method, String descriptor) {
            return interfaces(name, new String[] {method + descriptor});
        }

        static byte[] stubInterface(String name) {
            ClassWriter writer = new ClassWriter(0);
            writer.visit(
                    Opcodes.V17,
                    Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT,
                    name,
                    null,
                    "java/lang/Object",
                    null);
            writer.visitEnd();
            return writer.toByteArray();
        }

        /** 一个实现接口方法的普通类（桩里 class_2680 必须实现它，否则会变成抽象类）。 */
        static byte[] classWithMethod(
                String name, String superName, String implementedInterface, String method, String descriptor) {
            ClassWriter writer = new ClassWriter(0);
            writer.visit(
                    Opcodes.V17,
                    Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                    name,
                    null,
                    superName,
                    new String[] {implementedInterface});
            MethodVisitor visitor = writer.visitMethod(Opcodes.ACC_PUBLIC, method, descriptor, null, null);
            visitor.visitCode();
            visitor.visitInsn(Opcodes.ICONST_0);
            visitor.visitInsn(Opcodes.IRETURN);
            visitor.visitMaxs(1, 6);
            visitor.visitEnd();
            writer.visitEnd();
            return writer.toByteArray();
        }

        static byte[] plain(String name, String superName, String implementedInterface) {
            ClassWriter writer = new ClassWriter(0);
            writer.visit(
                    Opcodes.V17,
                    Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                    name,
                    null,
                    superName,
                    implementedInterface == null ? null : new String[] {implementedInterface});
            writer.visitEnd();
            return writer.toByteArray();
        }

        /** 第十二轮那版字节：接收者不 CAST 直接当接口调，校验器必须挡下。 */
        static byte[] delegationWithoutCast() {
            ClassWriter writer = new ClassWriter(0);
            writer.visit(
                    Opcodes.V17,
                    Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                    DONOR,
                    null,
                    "java/lang/Object",
                    null);
            MethodVisitor method =
                    writer.visitMethod(Opcodes.ACC_PUBLIC, "getExpDrop", FIVE_ARG_INTERMEDIARY, null, null);
            method.visitCode();
            method.visitVarInsn(Opcodes.ALOAD, 0);
            for (int slot = 1; slot <= 5; slot++) {
                method.visitVarInsn(slot == 4 || slot == 5 ? Opcodes.ILOAD : Opcodes.ALOAD, slot);
            }
            method.visitMethodInsn(
                    Opcodes.INVOKEINTERFACE, BLOCK_STATE, "getExpDrop", FIVE_ARG_INTERMEDIARY, true);
            method.visitInsn(Opcodes.IRETURN);
            method.visitMaxs(0, 6);
            method.visitEnd();
            writer.visitEnd();
            return writer.toByteArray();
        }

        private static void addMethod(ClassWriter writer, String nameAndDescriptor, boolean hasBody) {
            int split = nameAndDescriptor.indexOf('(');
            // 接口里没有方法体的方法必须带 ACC_ABSTRACT（JVMS 4.6）：缺了它 JVM 报
            // 「Absent Code attribute in method that is not native or abstract」，同样是夹具错误。
            int access = hasBody ? Opcodes.ACC_PUBLIC : Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT;
            MethodVisitor method = writer.visitMethod(
                    access, nameAndDescriptor.substring(0, split), nameAndDescriptor.substring(split), null, null);
            if (hasBody) {
                method.visitCode();
                method.visitInsn(Opcodes.ICONST_0);
                method.visitInsn(Opcodes.IRETURN);
                method.visitMaxs(1, 1);
            }
            method.visitEnd();
        }
    }
}
