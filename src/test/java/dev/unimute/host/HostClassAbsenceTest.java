package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 「我们找不到某个类」这一档必须带码离开加载器，不许以 {@code NoClassDefFoundError}
 * 或诊断工具自己的异常形态逃出去。
 *
 * <p>两条真机形态各一条：
 * <ol>
 *   <li>诊断行取请求方时用了不带 {@code RETAIN_CLASS_REFERENCE} 的 {@code StackWalker}，
 *       于是**常规的缺类路径**上抛 {@code UnsupportedOperationException}，把「模组引用了一个我们没有的类」
 *       升级成加载器崩溃（退出码 3）；</li>
 *   <li>{@code defineClass} 不解析超类，超类缺失要到 {@code resolveClass} 才炸，抛的是
 *       {@code NoClassDefFoundError}——它穿到进程边界同样被读成「加载器崩了」，而真相是我们没提供那个类。</li>
 * </ol>
 */
class HostClassAbsenceTest {

    @Test
    void aMissingClassLeavesTheLoaderAsACodedAbsenceInsteadOfADiagnosticCrash(@TempDir Path directory)
            throws IOException, ClassNotFoundException {
        Path hostJar = emptyHostJar(directory.resolve("host.jar"));

        try (HostClassLoader host = HostClassLoader.open(hostJar, Map.of())) {
            ClassNotFoundException absent =
                    assertThrows(ClassNotFoundException.class, () -> host.loadClass("com.mojang.brigadier.Missing"));
            String message = absent.getMessage();
            assertTrue(message.contains(HostClassLoader.CLASS_ABSENT), "拒绝必须带码，否则报表里归不了类: " + message);
            assertTrue(message.contains("requester="), "缺类行必须带上请求方，否则读的人只能靠猜: " + message);
            assertTrue(
                    message.contains("HostClassAbsenceTest"),
                    "请求方也得是真实的那一帧，而不是 {@code <unknown>} 这种编出来的名字: " + message);
            assertTrue(
                    message.contains("逐条查过："), "证据行必须真的逐条查过各来源，不许把来源清单抄一遍: " + message);
        }
    }

    @Test
    void aMissingSupertypeIsReportedAsTheAbsentClassNotAsANoClassDefFoundError(@TempDir Path directory)
            throws IOException {
        Path hostJar = hostJarWithChildOfMissingSuper(directory.resolve("host.jar"));

        try (HostClassLoader host = HostClassLoader.open(hostJar, Map.of())) {
            ClassNotFoundException absent = assertThrows(
                    ClassNotFoundException.class, () -> host.loadClass("net.minecraft.client.Ghost", true));
            String message = absent.getMessage();
            assertTrue(message.contains(HostClassLoader.CLASS_ABSENT), "解析期缺类同样必须带码: " + message);
            assertTrue(
                    message.contains("MissingSuper"),
                    "消息必须点名缺的那一环（缺的是超类，不是我们正在定义的那个类）: " + message);
            assertTrue(
                    absent.getCause() instanceof NoClassDefFoundError,
                    "JVM 的原文要挂在 cause 上，谁想追根因都不该被我们从链上掐掉");
        }
    }

    /** 一个合法的空宿主 jar：只有清单，没有类条目。 */
    private static Path emptyHostJar(Path jar) throws IOException {
        return write(jar, Map.of());
    }

    /** 宿主 jar 里放一个 {@code Ghost}，它的超类不在任何来源里。 */
    private static Path hostJarWithChildOfMissingSuper(Path jar) throws IOException {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "net/minecraft/client/Ghost", null,
                "net/minecraft/client/MissingSuper", null);
        writer.visitEnd();
        return write(jar, Map.of("net/minecraft/client/Ghost.class", writer.toByteArray()));
    }

    private static Path write(Path jar, Map<String, byte[]> entries) throws IOException {
        Files.createDirectories(jar.getParent());
        try (OutputStream out = Files.newOutputStream(jar);
                ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zip.write("Manifest-Version: 1.0\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return jar;
    }
}
