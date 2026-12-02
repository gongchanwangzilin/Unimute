package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.HostClassView;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 宿主类的别名：同一个类以另一套命名空间的写法被问到，必须交回<b>同一个 Class</b>。
 *
 * <p>为什么这条是硬的：按请求名再定义一份的后果不是「多加载一次」，是两份 {@code Class} 身份——
 * {@code instanceof} 为假、注入身份按名字对不上、反射拿到的成员来自另一份字节。三处都静默分叉，
 * 而症状全部长在模组身上。
 *
 * <p>三向都测：别名命中（同一个 Class，且没有第二份）/ 别名指向的内部名也不存在（两个名字都点名）/
 * 视图答不了（是「我们答不了」，不是「不存在」）。
 */
class HostClassAliasTest {

    @Test
    void theSameHostClassAskedByItsOfficialNameIsTheSameClassObject(@TempDir Path directory) throws Exception {
        Path jar = jar(directory.resolve("client.jar"), "net/minecraft/class_310");

        try (HostClassLoader loader = HostClassLoader.open(jar, Map.of())) {
            loader.hostView(alias("net/minecraft/Client", "net/minecraft/class_310", "mojmap"));

            Class<?> byIntermediary = loader.loadClass("net.minecraft.class_310");
            Class<?> byOfficial = loader.loadClass("net.minecraft.Client");

            assertSame(byIntermediary, byOfficial,
                    "两种写法必须是同一个 Class：两份身份会让 instanceof、注入身份与反射三处静默分叉");
        }
    }

    @Test
    void anAliasPointingAtAnAbsentInternalNameNamesBothNames(@TempDir Path directory) throws Exception {
        Path jar = jar(directory.resolve("client.jar"), "net/minecraft/class_310");

        try (HostClassLoader loader = HostClassLoader.open(jar, Map.of())) {
            loader.hostView(alias("net/minecraft/Client", "net/minecraft/class_999", "mojmap"));

            ClassNotFoundException refused = assertThrows(ClassNotFoundException.class,
                    () -> loader.loadClass("net.minecraft.Client"),
                    "别名指向的内部名也不存在时必须拒，不许凭空定义一个类");
            String message = refused.getMessage();
            assertTrue(message.contains("net.minecraft.Client"), "要点名被请求的那个名字: " + message);
            assertTrue(message.contains("net/minecraft/class_999"), "也要点名视图答的那个内部名: " + message);
        }
    }

    @Test
    void anUncoveredNameSaysWeCannotAnswerInsteadOfAbsent(@TempDir Path directory) throws Exception {
        Path jar = jar(directory.resolve("client.jar"), "net/minecraft/class_310");

        try (HostClassLoader loader = HostClassLoader.open(jar, Map.of())) {
            loader.hostView(uncovered("索引没覆盖这个命名空间"));

            ClassNotFoundException refused = assertThrows(ClassNotFoundException.class,
                    () -> loader.loadClass("net.minecraft.Client"),
                    "答不了也要拒，并且理由必须是「我们答不了」");
            String message = refused.getMessage();
            assertTrue(message.contains("我们答不了"), "未覆盖不等于不存在: " + message);
            assertTrue(message.contains("索引没覆盖这个命名空间"), "要把答不了的原因原样带出来: " + message);
        }
    }

    private static HostClassView alias(String from, String to, String namespace) {
        return new StubView(from, new HostClassView.Lookup.Hit(to, namespace));
    }

    private static HostClassView uncovered(String reason) {
        return new StubView("net/minecraft/Client", new HostClassView.Lookup.Uncovered(
                "net/minecraft/Client", reason));
    }

    /** 只答 {@code resolve}：本用例验的是加载器的别名行为，不是索引本身。 */
    private record StubView(String from, HostClassView.Lookup answer) implements HostClassView {

        @Override
        public Set<String> internalNames() {
            return Set.of();
        }

        @Override
        public byte[] bytesOf(String internalName) {
            return null;
        }

        @Override
        public HostClassView.Lookup resolve(String anyName) {
            return from.replace('.', '/').equals(anyName.replace('.', '/'))
                    ? answer
                    : new HostClassView.Lookup.Absent(anyName);
        }

        @Override
        public HostClassView.MemberLookup resolveMember(String ownerAnyName, String name, String descriptor) {
            return new HostClassView.MemberLookup.Uncovered(ownerAnyName, name, descriptor, "夹具不答成员级");
        }
    }

    private static Path jar(Path target, String internalName) throws IOException {
        Files.createDirectories(target.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            zip.putNextEntry(new ZipEntry(internalName + ".class"));
            zip.write(classBytes(internalName));
            zip.closeEntry();
        }
        return target;
    }

    private static byte[] classBytes(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }
}
