package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code forgespi} 的 {@code IModFile} 这一族在宿主里的形状：成员签名必须与上游逐字一致，
 * 而且**模组能在一个真实的加载器里解析到它**。
 *
 * <p><b>为什么这条非有不可。</b>45 件语料里 9 件引用 {@code IModFile}、18 处成员调用，
 * 其中 {@code touhoulittlemaid}、{@code Steam_Rails}、{@code Create} 把它写进了**自己类的描述符**——
 * 缺这个类型，那几个类连加载都过不去。第十轮 smoke 的形态正是这一类：
 * {@code NoClassDefFoundError} 在加载阶段发生，栈指向模组。
 *
 * <p>判据分两层：① 反射核签名（丢一个成员就是 {@code NoSuchMethodError}，而我们要在 CI 里先知道）；
 * ② 合成一个「字段类型是 {@code IModFile}」的模组类，用宿主加载器 + 模组加载器真的装一遍。
 */
class ForgeSpiLocatingShimTest {

    private static final String LOCATING = "net/minecraftforge/forgespi/locating/";

    @Test
    void theInterfaceDeclaresEveryUpstreamMemberWithTheSameDescriptor() throws Exception {
        Class<?> modFile = Class.forName(LOCATING.replace('/', '.') + "IModFile");

        assertMember(modFile, "getLoaders", "()Ljava/util/List;");
        assertMember(modFile, "findResource", "([Ljava/lang/String;)Ljava/nio/file/Path;");
        assertMember(modFile, "getSubstitutionMap", "()Ljava/util/function/Supplier;");
        assertMember(modFile, "getType", "()L" + LOCATING + "IModFile$Type;");
        assertMember(modFile, "getFilePath", "()Ljava/nio/file/Path;");
        assertMember(modFile, "getSecureJar", "()Lcpw/mods/jarhandling/SecureJar;");
        assertMember(modFile, "setSecurityStatus", "(Lcpw/mods/jarhandling/SecureJar$Status;)V");
        assertMember(modFile, "getModInfos", "()Ljava/util/List;");
        assertMember(modFile, "getScanResult", "()Lnet/minecraftforge/forgespi/language/ModFileScanData;");
        assertMember(modFile, "getFileName", "()Ljava/lang/String;");
        assertMember(modFile, "getProvider", "()L" + LOCATING + "IModProvider;");
        assertMember(modFile, "getModFileInfo", "()Lnet/minecraftforge/forgespi/language/IModFileInfo;");
    }

    @Test
    void theTypeEnumKeepsTheUpstreamConstantsAndOrder() throws Exception {
        Class<?> type = Class.forName(LOCATING.replace('/', '.') + "IModFile$Type");
        Object[] values = type.getEnumConstants();

        assertEquals(
                List.of("MOD", "LIBRARY", "LANGPROVIDER", "GAMELIBRARY"),
                java.util.Arrays.stream(values).map(value -> ((Enum<?>) value).name()).toList(),
                "上游四个取值与顺序都被语料用到（ordinal/values），少一个就是数组越界");
    }

    @Test
    void theScanDataRefusesInsteadOfPretendingThereWereNoClasses() {
        var scan = new net.minecraftforge.forgespi.language.ModFileScanData();

        UnsupportedOperationException refused = assertThrows(
                UnsupportedOperationException.class, scan::getClasses,
                "没有真值时必须抛：返回空集会被读成「这个文件里没有类」");
        assertTrue(refused.getMessage().contains("假值"), "理由要说明这是假值而不是「我们没做」: " + refused.getMessage());

        assertNotNull(scan.getAnnotations(), "注解表是真实记账（谁加了就有），不是抛");
        assertTrue(scan.getAnnotations().isEmpty(), "新建时本来就没有注解，这是事实不是缺省值");
    }

    @Test
    void aModClassCarryingTheTypeInItsDescriptorActuallyLoads(@TempDir Path directory) throws Exception {
        Path hostJar = ModJarBuilder.write(directory.resolve("host"), "host.jar", Map.of());
        Path modJar = ModJarBuilder.write(directory.resolve("mods"), "spiprobe.jar",
                Map.of("com/example/spi/ModFileProbe.class", modFileProbe()));

        try (HostClassLoader host = HostClassLoader.openWithParent(
                        hostJar, Map.of(), Map.of(), getClass().getClassLoader());
                ModClassLoader mod = ModClassLoader.open("spiprobe", modJar, host)) {
            Class<?> probe = mod.load("com.example.spi.ModFileProbe");

            assertEquals("net.minecraftforge.forgespi.locating.IModFile",
                    probe.getDeclaredField("file").getType().getName(),
                    "字段类型必须解析到我们的垫片（不是同一个名字的另一次定义）");
            assertEquals(host, probe.getDeclaredField("file").getType().getClassLoader(),
                    "这个类型必须由宿主加载器定义：两份定义会让 instanceof 与反射当场分叉");
        }
    }

    private static void assertMember(Class<?> owner, String name, String descriptor) throws Exception {
        boolean found = java.util.Arrays.stream(owner.getDeclaredMethods())
                .anyMatch(method -> method.getName().equals(name) && org.objectweb.asm.Type.getMethodDescriptor(method).equals(descriptor));
        assertTrue(found, owner.getName() + " 缺少上游成员 " + name + descriptor + "（模组调到就是 NoSuchMethodError）");
    }

    /** 一个字段类型是 {@code IModFile} 的类：它的描述符里带着那个类型，加载期就要解析到。 */
    private static byte[] modFileProbe() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, "com/example/spi/ModFileProbe", null,
                "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "file", "Lnet/minecraftforge/forgespi/locating/IModFile;", null, null)
                .visitEnd();
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(1, 1);
        constructor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
