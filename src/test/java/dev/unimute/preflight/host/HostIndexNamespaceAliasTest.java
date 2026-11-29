package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 条目键是 intermediary 时，mojmap 名也必须查得到。
 *
 * <p>线上那条拒绝的原话是「宿主字节码索引里没有类
 * {@code net.minecraft.client.gui.Font$StringRenderOutput}」——那句话是假的：类在 1.20.1 里存在
 * （{@code Font$StringRenderOutput -> eov$b}），索引里也有它的条目（{@code class_327$class_5232}）。
 * 真因是 {@code answering(HostNameMappings...)} 只在**条目键是 official**时建得出别名：
 * 两张映射表的 source 侧都是 official，拿一份 intermediary 键的索引去问，什么也换不出来
 * （实测 {@code minecraft-1.20.1-intermediary.jar}：7436 个类、0 个别名），于是**任何** mojmap 名
 * 都答「索引里没有这个类」，不只是内部类。
 *
 * <p>这条用例钉住修复后的形态：intermediary 键 + 投影 → mojmap 名命中同一条条目。
 */
class HostIndexNamespaceAliasTest {

    private static final String MOJMAP_INNER = "net.minecraft.client.gui.Font$StringRenderOutput";
    private static final String INTERMEDIARY_INNER = "net.minecraft.class_327$class_5232";
    private static final String LIBRARY_CLASS = "com.example.Library";

    @Test
    void intermediaryKeyedIndexAnswersTheMojmapNameOfAnInnerClass(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        assertFalse(
                fixture.raw().facts(MOJMAP_INNER).isPresent(),
                "没有别名时 mojmap 名查不到——这正是线上那条拒绝的形态，" +
                        "所以这条一旦变绿就说明别名不生效");

        HostClassIndex answered = fixture.raw().answering(fixture.projection());

        assertEquals(
                INTERMEDIARY_INNER,
                answered.canonicalName(MOJMAP_INNER),
                "mojmap 名必须落到 intermediary 那条条目上");
        assertTrue(answered.facts(MOJMAP_INNER).isPresent(), "mojmap 名必须命中索引");
        assertTrue(answered.facts(INTERMEDIARY_INNER).isPresent(), "条目自己的名字照旧命中");
        assertTrue(answered.facts("eov$b").isPresent(), "official 写法也必须能答");
    }

    @Test
    void aliasDoesNotSwallowClassesThatWereNeverMapped(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostClassIndex answered = fixture.raw().answering(fixture.projection());

        assertTrue(
                answered.facts(LIBRARY_CLASS).isPresent(),
                "库类两个命名空间同名，它靠恒等命中；别名不许把它变成「查不到」");
        assertEquals(
                LIBRARY_CLASS,
                answered.canonicalName(LIBRARY_CLASS),
                "恒等写法必须原样返回，不能换成某条 MC 条目");
        assertTrue(answered.aliasCount() > 0, "这条用例只在别名真的建出来了的时候才有意义");
    }

    private record Fixture(HostClassIndex raw, HostMemberProjection projection) {}

    private static Fixture fixture(Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        writeClass(classes, "net/minecraft/class_327$class_5232", "()V");
        writeClass(classes, "com/example/Library", "()V");

        Path proguard = directory.resolve("client.txt");
        Files.writeString(
                proguard,
                String.join(
                        "\n",
                        "net.minecraft.client.gui.Font$StringRenderOutput -> eov$b:",
                        "    1:1:void <init>() -> <init>"),
                StandardCharsets.UTF_8);
        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(
                tiny,
                String.join(
                        "\n",
                        "tiny\t2\t0\tofficial\tintermediary",
                        "c\teov$b\tnet/minecraft/class_327$class_5232",
                        "\tm\t()V\t<init>\t<init>"),
                StandardCharsets.UTF_8);

        return new Fixture(
                HostClassIndex.ofClassesDirectory(classes),
                HostMemberProjection.join(
                        HostNameMappings.fromProguardText("mojmap", proguard),
                        HostNameMappings.fromTinyV2("intermediary", tiny)));
    }

    static void writeClass(Path root, String internalName, String... methodTexts) throws IOException {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null);
        for (String text : methodTexts) {
            int paren = text.indexOf('(');
            String name = text.substring(0, paren);
            String descriptor = text.substring(paren);
            MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, name, descriptor, null, null);
            method.visitCode();
            method.visitInsn(Opcodes.RETURN);
            method.visitMaxs(0, 1);
            method.visitEnd();
        }
        writer.visitEnd();
        Path target = root.resolve(internalName + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, writer.toByteArray());
    }
}
