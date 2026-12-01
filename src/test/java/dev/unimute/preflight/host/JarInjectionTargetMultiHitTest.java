package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 「同名成员」那一档（{@code hitsIn}）的四件事，逐条钉住：
 *
 * <ol>
 *   <li>带描述符的请求按描述符过滤，只剩一条（{@code matches=1} 是常态）；</li>
 *   <li>裸名给全部同名成员，次序是<b>描述符升序、访问位次键</b>——次序一变，注入点位置就变；</li>
 *   <li>零命中照样印自证行（{@code matches=0} 是一个事实）；</li>
 *   <li>「空列表」与「我们根本没取到」是两档，后者印 {@code matches=?}，不许冒充 0。</li>
 * </ol>
 *
 * <p>这几条同时是「一条判据要有两个方向」的用例：该返回多条时返回了多条（本站），该退化成一条时
 * 只有一条（第一站），两者之间唯一变化的量是请求里有没有描述符。
 */
class JarInjectionTargetMultiHitTest {

    @Test
    void descriptorRequestKeepsExactlyOneMember(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registryWithMethods(
                directory, "net/minecraft/Entity", "tick:()V", "tick:(I)V");

        JarInjectionTargetRegistry.MemberHits.Fetched hits = assertInstanceOf(
                JarInjectionTargetRegistry.MemberHits.Fetched.class,
                registry.hitsIn("net/minecraft/Entity", "tick(I)V"));

        assertEquals(1, hits.matches(), "带描述符的请求按描述符过滤，只剩一条: " + hits.line());
        assertEquals("tick(I)V", hits.members().get(0).text(), "命中的是请求点名的那个重载: " + hits.line());
        assertEquals("0x1", hits.members().get(0).accessText(), "命中要带真实访问位: " + hits.line());
        assertTrue(
                registry.hitLines().get(0).contains("matches=1"),
                "自证行要把命中数印出来: " + registry.hitLines());
    }

    @Test
    void bareNameReturnsEveryMatchInDescriptorOrder(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registryWithMethods(
                directory, "net/minecraft/Dup", "tick:(I)V", "tick:()V", "other:()V");

        JarInjectionTargetRegistry.MemberHits.Fetched hits = assertInstanceOf(
                JarInjectionTargetRegistry.MemberHits.Fetched.class,
                registry.hitsIn("net/minecraft/Dup", "tick"));

        assertEquals(2, hits.matches(), "只有裸名才给全部同名成员: " + hits.line());
        assertEquals(
                List.of("tick()V", "tick(I)V"),
                hits.members().stream().map(JarInjectionTargetRegistry.Hit::text).toList(),
                "次序固定为描述符升序：注入点位置随它变，这不是风格问题");
        assertTrue(hits.line().contains("matches=2 members=[" + "tick()V access=0x1"), hits.line());
    }

    @Test
    void accessComesFromTheDeclaringBytecodeNotFromADefault(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registryWith(
                directory,
                "net/minecraft/Holder",
                "java/lang/Object",
                new String[] {"tick:()V"},
                Opcodes.ACC_PUBLIC,
                new String[] {"secret"},
                Opcodes.ACC_PRIVATE);

        JarInjectionTargetRegistry.MemberHits.Fetched hits = assertInstanceOf(
                JarInjectionTargetRegistry.MemberHits.Fetched.class,
                registry.hitsIn("net/minecraft/Holder", "secret"));

        assertEquals(
                "0x2",
                hits.members().get(0).accessText(),
                "访问位取自声明处字节码；一律印 public 会让下游那道访问闸变成摆设: " + hits.line());
    }

    @Test
    void zeroMatchesIsAnEmptyListNotAMissingAnswer(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registryWithMethods(directory, "net/minecraft/Entity", "tick:()V");

        JarInjectionTargetRegistry.MemberHits.Fetched hits = assertInstanceOf(
                JarInjectionTargetRegistry.MemberHits.Fetched.class,
                registry.hitsIn("net/minecraft/Entity", "nope"));

        assertEquals(0, hits.matches(), "类在索引里、成员表读到了，零命中就是零命中: " + hits.line());
        assertTrue(
                registry.hitLines().get(0).contains("matches=0"),
                "零命中的自证行不许被过滤掉——滤掉它，「没对上」就与「没问过」长得一样: "
                        + registry.hitLines());
    }

    @Test
    void absentClassIsNotReportedAsAnEmptyList(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registryWithMethods(directory, "net/minecraft/Entity", "tick:()V");

        JarInjectionTargetRegistry.MemberHits hits = registry.hitsIn("net/minecraft/Missing", "tick");

        assertInstanceOf(
                JarInjectionTargetRegistry.MemberHits.NotFetched.class,
                hits,
                "类不在索引里是「我们没取到」，不许表达成空列表");
        String line = registry.hitLines().get(0);
        assertTrue(line.contains("matches=?"), "没取到印 ?，不印 0: " + line);
        assertFalse(line.contains("matches=0"), "「没取到」与「一条都没对上」必须是两行不同的话: " + line);
    }

    @Test
    void theMultiHitListAgreesWithTheMultipleResolution(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registryWithMethods(
                directory, "net/minecraft/Dup", "tick:()V", "tick:(I)V");

        JarInjectionTargetRegistry.MemberHits.Fetched hits = assertInstanceOf(
                JarInjectionTargetRegistry.MemberHits.Fetched.class,
                registry.hitsIn("net/minecraft/Dup", "tick"));
        JarInjectionTargetRegistry.Resolution.Multiple multiple = assertInstanceOf(
                JarInjectionTargetRegistry.Resolution.Multiple.class,
                registry.resolve("net/minecraft/Dup", "tick"),
                "裸名多命中给的是「命中了几条」，不是我们替上游挑的那一条");

        assertEquals(
                hits.members().stream().map(JarInjectionTargetRegistry.Hit::text).toList(),
                multiple.matches().stream()
                        .map(member -> member.descriptor().startsWith("(")
                                ? member.name() + member.descriptor()
                                : member.name() + ":" + member.descriptor())
                        .toList(),
                "取数原语与契约给的是同一组成员：两个入口给出两个集合就是两个真相");
        assertEquals(2, multiple.count(), "命中几条要能自己数出来");
        assertEquals(
                hits.matches(),
                registry.choices().get(0).expandCount(),
                "计划要展开几处，就是命中几处: " + registry.choiceLines());
        assertEquals(
                List.of("tick()V", "tick(I)V"),
                registry.choices().get(0).expanded(),
                "展开表存成员文本（name+descriptor），声明者只出现在 skipped 里");
    }

    private static JarInjectionTargetRegistry registryWithMethods(
            Path directory, String className, String... methods) throws IOException {
        return registryWith(
                directory, className, "java/lang/Object", methods, Opcodes.ACC_PUBLIC, new String[0], Opcodes.ACC_PUBLIC);
    }

    private static JarInjectionTargetRegistry registryWith(
            Path directory,
            String className,
            String superName,
            String[] methods,
            int methodAccess,
            String[] fields,
            int fieldAccess)
            throws IOException {
        Path classes = directory.resolve("classes");
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, className, null, superName, null);
        for (String method : methods) {
            int separator = method.indexOf(':');
            MethodVisitor visitor = writer.visitMethod(
                    methodAccess, method.substring(0, separator), method.substring(separator + 1), null, null);
            visitor.visitCode();
            visitor.visitInsn(Opcodes.RETURN);
            visitor.visitMaxs(0, 1);
            visitor.visitEnd();
        }
        for (String field : fields) {
            FieldVisitor visitor = writer.visitField(fieldAccess, field, "I", null, null);
            visitor.visitEnd();
        }
        writer.visitEnd();
        Path target = classes.resolve(className + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, writer.toByteArray());
        return new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classes));
    }
}
