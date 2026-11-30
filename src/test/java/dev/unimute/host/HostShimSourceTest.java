package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 垫片字节源：宣布由我们提供的每个上游前缀，必须真的取得到字节，并且只由宿主加载器 define。
 *
 * <p>这条用例守的是一次真实启动的失败：{@code org/spongepowered/} 在 {@code EXCLUSIVE_PREFIXES} 里，
 * 字节源却只认 {@code dev/unimute/host/builtin/}，于是 {@code CallbackInfo} 五条来源全空，
 * 注入进原版方法的代码第一次链接就 {@code NoClassDefFoundError}。判据要能区分「这个类真的没有」
 * 与「我们根本没取到」——所以这里既查字节，也查缺字节时的失败形态点名了哪个类。
 */
class HostShimSourceTest {

    /** 每个垫片前缀至少一个代表类：前缀表里宣布的东西，必须有一个能读到字节的样本。 */
    private static final Map<String, String> REPRESENTATIVE = new LinkedHashMap<>();

    static {
        REPRESENTATIVE.put("net/fabricmc/", "net/fabricmc/api/ModInitializer");
        REPRESENTATIVE.put("net/minecraftforge/", "net/minecraftforge/eventbus/api/Event");
        REPRESENTATIVE.put("net/neoforged/", "net/neoforged/bus/api/Event");
        REPRESENTATIVE.put("org/spongepowered/", "org/spongepowered/asm/mixin/injection/callback/CallbackInfo");
        REPRESENTATIVE.put("dev/unimute/host/builtin/", "dev/unimute/host/builtin/BootstrapHook");
        // 垫片实现包：代表类取事件总线——它是「由我们提供字节、被模组经反射/注入消费」那一族里
        // 实例化路径最短的一个，能证明字节确实从我们自己的产物出来。
        REPRESENTATIVE.put("dev/unimute/host/shims/", "dev/unimute/host/shims/ForgeEventBus");
    }

    @Test
    void everyShimPrefixHasOneTruthInTheExclusiveTable() {
        for (String prefix : HostClassLoader.SHIM_PREFIXES) {
            assertTrue(HostClassLoader.EXCLUSIVE_PREFIXES.contains(prefix),
                    "垫片前缀必须同时在独占表里，否则同一 package 会出现两种来源: " + prefix);
            assertTrue(REPRESENTATIVE.containsKey(prefix),
                    "新增垫片前缀必须同时给一个代表类，否则这条判据对它形同未检查: " + prefix);
        }
    }

    @Test
    void shimBytesComeFromOurOwnArtifact() {
        for (Map.Entry<String, String> entry : REPRESENTATIVE.entrySet()) {
            Optional<byte[]> bytes = HostClassLoader.shimBytes(entry.getValue());
            assertTrue(bytes.isPresent(), "宣布了字节来源却读不到: " + entry.getValue());
            assertEquals(entry.getValue(), new ClassReader(bytes.get()).getClassName(),
                    "读到的那份字节必须就是那个类，不能是别处的同名文件: " + entry.getValue());
        }
    }

    @Test
    void nonShimClassesAreNotServedAsShims() {
        assertTrue(HostClassLoader.shimBytes("net/minecraft/client/MinecraftClient").isEmpty(),
                "游戏类不是垫片，必须走宿主 jar 那条来源");
        assertTrue(HostClassLoader.shimBytes("org/apache/logging/log4j/LogManager").isEmpty(),
                "没有实现的上游前缀不许假装提供字节");
    }

    @Test
    void shimClassesAreDefinedByTheHostLoaderNotTheAppLoader(@TempDir Path directory) throws Exception {
        Path hostJar = jar(directory.resolve("client.jar"), Map.of("net/minecraft/client/Main",
                classBytes("net/minecraft/client/Main", "java/lang/Object", null)));
        try (HostClassLoader loader = HostClassLoader.open(hostJar, Map.of())) {
            Class<?> shim = loader.loadClass("org.spongepowered.asm.mixin.injection.callback.CallbackInfo");
            assertSame(loader, shim.getClassLoader(),
                    "垫片只能由宿主加载器定义：应用加载器那份同名类和它不是同一个 Class");

            Class<?> initializer = loader.loadClass("net.fabricmc.api.ModInitializer");
            assertSame(loader, initializer.getClassLoader(), "Fabric 入口接口同样由宿主定义");

            Class<?> probe = loader.define("testmod.Probe",
                    classBytes("testmod/Probe", "java/lang/Object", "net/fabricmc/api/ModInitializer"));
            assertSame(initializer, probe.getInterfaces()[0],
                    "模组类 implements 的必须是同一个接口对象，否则 instanceof 与入口点判定当场失效");
        }
    }

    @Test
    void absentShimByteIsACodedFailureNamingTheClass(@TempDir Path directory) throws Exception {
        Path hostJar = jar(directory.resolve("client.jar"), Map.of("net/minecraft/client/Main",
                classBytes("net/minecraft/client/Main", "java/lang/Object", null)));
        try (HostClassLoader loader = HostClassLoader.open(hostJar, Map.of())) {
            ClassNotFoundException absent = assertThrows(ClassNotFoundException.class,
                    () -> loader.loadClass("net.fabricmc.api.NotAShimType"));
            assertTrue(absent.getMessage().contains(HostClassLoader.CLASS_ABSENT),
                    "缺垫片字节必须是带码失败: " + absent.getMessage());
            assertTrue(absent.getMessage().contains("net.fabricmc.api.NotAShimType"),
                    "证据必须点名缺哪个类: " + absent.getMessage());
        }
    }

    private static Path jar(Path target, Map<String, byte[]> classes) throws IOException {
        Files.createDirectories(target.getParent());
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(target))) {
            for (Map.Entry<String, byte[]> entry : classes.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey() + ".class"));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return target;
    }

    private static byte[] classBytes(String internalName, String superName, String implementedInterface) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, superName,
                implementedInterface == null ? null : new String[] {implementedInterface});
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        body.visitCode();
        body.visitVarInsn(Opcodes.ALOAD, 0);
        body.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(1, 1);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
