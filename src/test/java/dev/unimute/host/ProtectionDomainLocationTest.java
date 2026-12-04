package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 我们定义出来的类必须**带位置、不带证书**：模组读自己（或原版类）的 jar 位置是生态常见写法，
 * 位置为 null 时那一行会在模组的入口点里直接 NPE，而报错指向模组。
 *
 * <p>原样事故（第九轮 S5PROBE 前置）：
 * <pre>
 * entrypoints failed mod=s5probe slot=INIT code=ENTRYPOINT_INVOCATION_FAILED
 *   detail=… onInitialize()V 执行失败：java.lang.NullPointerException: Cannot invoke "java.net.URL.toString()"
 *   because the return value of "java.security.CodeSource.getLocation()" is null
 * </pre>
 * 成因是 {@code defineClass(name, bytes, 0, len)} 不挂 {@code ProtectionDomain}：JVM 给类的
 * {@code CodeSource} 位置是 null。修法是挂 {@code new ProtectionDomain(new CodeSource(制品 URL, null), null)}
 * ——**有位置、无证书**，不碰签名语义。这条用例直接执行模组会写的那一行，不看我们的日志。
 *
 * <p>两处定义路径都验：模组加载器（{@link ModClassLoader}）与宿主加载器（{@link HostClassLoader}，
 * 模组会读原版类的位置，同一处再撞一次）。
 */
class ProtectionDomainLocationTest {

    private static final String MOD_CLASS = "com/example/loc/WhereAmI";
    private static final String HOST_CLASS = "com/example/hostloc/WhereAmI";

    @Test
    void modClassesReportTheirOwnArtifactAsTheCodeSource(@TempDir Path directory) throws Exception {
        Path modJar = ModJarBuilder.write(directory, "locmod.jar", Map.of(MOD_CLASS + ".class", whereAmI(MOD_CLASS)));
        try (ModClassLoader loader = ModClassLoader.open("locmod", modJar, getClass().getClassLoader())) {
            Class<?> probe = loader.load(MOD_CLASS.replace('/', '.'));

            assertEquals(modJar.toUri().toURL(), probe.getProtectionDomain().getCodeSource().getLocation(),
                    "模组类的位置必须是它自己那份制品——模组读它找同目录资源/附属 jar");
            assertEquals(modJar.toUri().toURL().toString(), probe.getMethod("ownLocation").invoke(null),
                    "模组会写的那一行（getProtectionDomain().getCodeSource().getLocation()）必须跑得通，"
                            + "否则入口点第一次执行就 NPE，而报错指向模组");
        }
    }

    @Test
    void modClassesCarryNoCertificatesAtAll(@TempDir Path directory) throws Exception {
        Path modJar = ModJarBuilder.write(directory, "locmod2.jar", Map.of(MOD_CLASS + ".class", whereAmI(MOD_CLASS)));
        try (ModClassLoader loader = ModClassLoader.open("locmod2", modJar, getClass().getClassLoader())) {
            Class<?> probe = loader.load(MOD_CLASS.replace('/', '.'));

            assertNull(probe.getProtectionDomain().getCodeSource().getCertificates(),
                    "证书必须是 null（不是空数组）：空数组会被读成「签过但没证书」，而签名语义我们不碰");
            assertNull(probe.getSigners(), "getSigners() 也必须是 null，与「不做签名语义」的口径一致");
        }
    }

    @Test
    void hostClassesReportTheJarTheLoaderServes(@TempDir Path directory) throws Exception {
        Path hostJar = ModJarBuilder.write(directory, "host.jar", Map.of(HOST_CLASS + ".class", whereAmI(HOST_CLASS)));
        try (HostClassLoader host = HostClassLoader.openWithParent(
                hostJar, Map.of(), Map.of(), getClass().getClassLoader())) {
            Class<?> probe = Class.forName(HOST_CLASS.replace('/', '.'), false, host);

            assertEquals(hostJar.toUri().toURL(), probe.getProtectionDomain().getCodeSource().getLocation(),
                    "模组读原版类（经我们的宿主加载器定义）的位置时，同一处不许再撞 null");
            assertNull(probe.getProtectionDomain().getCodeSource().getCertificates(),
                    "宿主侧同样不带证书：一半带一半不带会让 JVM 以 signer mismatch 拒绝整个包");
            assertTrue(probe.getClassLoader() == host, "类必须由宿主加载器定义: " + probe.getClassLoader());
        }
    }

    /**
     * 一份「读出自己 jar 在哪」的类，正是模组会写的那行：
     * {@code WhereAmI.class.getProtectionDomain().getCodeSource().getLocation().toString()}。
     */
    private static byte[] whereAmI(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "ownLocation", "()Ljava/lang/String;", null, null);
        method.visitCode();
        method.visitLdcInsn(Type.getObjectType(internalName));
        method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class",
                "getProtectionDomain", "()Ljava/security/ProtectionDomain;", false);
        method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/security/ProtectionDomain",
                "getCodeSource", "()Ljava/security/CodeSource;", false);
        method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/security/CodeSource",
                "getLocation", "()Ljava/net/URL;", false);
        method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/net/URL", "toString", "()Ljava/lang/String;", false);
        method.visitInsn(Opcodes.ARETURN);
        method.visitMaxs(1, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
