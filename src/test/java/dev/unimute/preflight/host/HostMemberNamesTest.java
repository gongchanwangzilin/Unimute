package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 成员改名的覆盖链解析，用 1.20.1 上真实崩过的那三个类做判据。
 *
 * <p>映射表的原始行文（{@code mappings.tiny}）：接口 {@code fux} 有 {@code m ()V e → method_4622}；
 * 实现类 {@code fuu} 的 {@code e()V} <b>一行都没有</b>；父类 {@code fug} 的 {@code private e()V} 有自己的名字
 * {@code method_22604}。逐类查表的结果是接口改名、实现不改名 → 运行期 {@code AbstractMethodError}。
 * 这里把崩因钉死：
 *
 * <ol>
 *   <li>实现类必须取到接口那个名字；</li>
 *   <li>父类那个 private 声明<b>不许</b>参与（否则同层两个候选，正确答案会被一个不该继承的名字搅乱）；</li>
 *   <li>同层两个接口给出不同名字时返回 {@code Ambiguous}，不猜。</li>
 * </ol>
 */
class HostMemberNamesTest {

    private static final String REAL_SHAPE_TINY = "tiny\t2\t0\tofficial\tintermediary\n"
            + "c\tfug\tclass_1044\n"
            + "\tm\t()V\te\tmethod_22604\n"
            + "c\tfux\tclass_1061\n"
            + "\tm\t()V\te\tmethod_4622\n"
            + "c\tfuu\tclass_1059\n";

    @Test
    void implementationTakesTheInterfaceNameWhenItsOwnRowIsAbsent(@TempDir Path directory) throws IOException {
        HostMemberNames names = fixture(
                directory,
                REAL_SHAPE_TINY,
                spec(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "fug", "java/lang/Object", null,
                        member(Opcodes.ACC_PRIVATE, "e()V")),
                spec(Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT, "fux", "java/lang/Object", null,
                        member(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "e()V")),
                spec(Opcodes.ACC_PUBLIC, "fuu", "fug", new String[] {"fux"},
                        member(Opcodes.ACC_PUBLIC, "e()V")));

        HostMemberNames.Resolution resolution = names.resolve("fuu", "e", "()V", HostNameMappings.MemberKind.METHOD);

        HostMemberNames.Resolution.Mapped mapped =
                assertInstanceOf(HostMemberNames.Resolution.Mapped.class, resolution, "实现类必须继承接口的改名: " + resolution);
        assertEquals("method_4622", mapped.name(), "接口那份的名字要应用到实现类那个成员上");
        assertEquals("fux", mapped.declaredBy(), "答案来自接口，不是那个 private 的父类声明");
    }

    @Test
    void ownRowWinsWithoutWalkingTheChain(@TempDir Path directory) throws IOException {
        HostMemberNames names = fixture(
                directory,
                REAL_SHAPE_TINY,
                spec(Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT, "fux", "java/lang/Object", null,
                        member(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "e()V")));

        HostMemberNames.Resolution.Mapped mapped = assertInstanceOf(
                HostMemberNames.Resolution.Mapped.class,
                names.resolve("fux", "e", "()V", HostNameMappings.MemberKind.METHOD));

        assertEquals("method_4622", mapped.name());
        assertEquals("fux", mapped.declaredBy(), "自己那行命中时声明者就是自己");
    }

    @Test
    void privateSuperclassDeclarationIsNotInherited(@TempDir Path directory) throws IOException {
        HostMemberNames names = fixture(
                directory,
                REAL_SHAPE_TINY,
                spec(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "fug", "java/lang/Object", null,
                        member(Opcodes.ACC_PRIVATE, "e()V")),
                spec(Opcodes.ACC_PUBLIC, "fuy", "fug", null, member(Opcodes.ACC_PUBLIC, "e()V")));

        HostMemberNames.Resolution resolution = names.resolve("fuy", "e", "()V", HostNameMappings.MemberKind.METHOD);

        assertInstanceOf(
                HostMemberNames.Resolution.Unmapped.class,
                resolution,
                "private 声明不被继承，它那行名字不许摊到子类成员上: " + resolution);
    }

    @Test
    void twoInterfacesWithDifferentNamesAreAmbiguous(@TempDir Path directory) throws IOException {
        HostMemberNames names = fixture(
                directory,
                "tiny\t2\t0\tofficial\tintermediary\n"
                        + "c\tfux1\tclass_1061\n"
                        + "\tm\t()V\te\tmethod_4622\n"
                        + "c\tfux2\tclass_9000\n"
                        + "\tm\t()V\te\tmethod_9000\n"
                        + "c\tfuw\tclass_1060\n",
                spec(Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT, "fux1", "java/lang/Object", null,
                        member(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "e()V")),
                spec(Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT, "fux2", "java/lang/Object", null,
                        member(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "e()V")),
                spec(Opcodes.ACC_PUBLIC, "fuw", "java/lang/Object", new String[] {"fux1", "fux2"},
                        member(Opcodes.ACC_PUBLIC, "e()V")));

        HostMemberNames.Resolution resolution = names.resolve("fuw", "e", "()V", HostNameMappings.MemberKind.METHOD);

        HostMemberNames.Resolution.Ambiguous ambiguous = assertInstanceOf(
                HostMemberNames.Resolution.Ambiguous.class, resolution, "同层两个答案不许猜: " + resolution);
        assertEquals(2, ambiguous.candidates().size(), "两个候选都要报出来: " + ambiguous.candidates());
    }

    @Test
    void memberWithNoRowAnywhereStaysUnmapped(@TempDir Path directory) throws IOException {
        HostMemberNames names = fixture(
                directory,
                REAL_SHAPE_TINY,
                spec(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "fug", "java/lang/Object", null,
                        member(Opcodes.ACC_PRIVATE, "e()V")),
                spec(Opcodes.ACC_PUBLIC, "fuu", "fug", null,
                        member(Opcodes.ACC_PUBLIC, "e()V"), member(Opcodes.ACC_PUBLIC, "nope()V")));

        HostMemberNames.Resolution resolution = names.resolve("fuu", "nope", "()V", HostNameMappings.MemberKind.METHOD);

        assertInstanceOf(
                HostMemberNames.Resolution.Unmapped.class, resolution, "链上没有名字就是没有，不许编一个: " + resolution);
    }

    @Test
    void privateMemberOfTheSubclassItselfIsNotANameableOverride(@TempDir Path directory) throws IOException {
        HostMemberNames names = fixture(
                directory,
                REAL_SHAPE_TINY,
                spec(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "fug", "java/lang/Object", null),
                spec(Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT, "fux", "java/lang/Object", null,
                        member(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "e()V")),
                spec(Opcodes.ACC_PUBLIC, "fuu", "fug", new String[] {"fux"},
                        member(Opcodes.ACC_PRIVATE, "e()V")));

        HostMemberNames.Resolution resolution = names.resolve("fuu", "e", "()V", HostNameMappings.MemberKind.METHOD);

        assertInstanceOf(
                HostMemberNames.Resolution.Unmapped.class,
                resolution,
                "自己的 private 方法不是任何人的覆盖，给它安接口的名字会把两个成员合成一个: " + resolution);
    }

    @Test
    void staticMemberIsNameableThroughASubclassBecauseCallSitesNameTheReceiver(@TempDir Path directory) throws IOException {
        String descriptor = "(Ljava/lang/Object;Ljava/util/function/Function;)Ljava/lang/Object;";
        HostMemberNames names = fixture(
                directory,
                "tiny\t2\t0\tofficial\tintermediary\n"
                        + "c\tfua\tclass_2680\n"
                        + "\tm\t" + descriptor + "\ta\tmethod_11655\n"
                        + "c\tfub\tclass_2681\n",
                spec(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "fua", "java/lang/Object", null,
                        member(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "a" + descriptor)),
                spec(Opcodes.ACC_PUBLIC, "fub", "fua", null));

        HostMemberNames.Resolution resolution = names.resolve("fub", "a", descriptor, HostNameMappings.MemberKind.METHOD);

        HostMemberNames.Resolution.Mapped mapped = assertInstanceOf(
                HostMemberNames.Resolution.Mapped.class,
                resolution,
                "静态方法经子类引用时必须拿到声明者那一行的名字，否则调用点与声明各用一套名字: " + resolution);
        assertEquals("method_11655", mapped.name());
        assertEquals("fua", mapped.declaredBy());
    }

    @Test
    void staticTargetNeverTakesAnInstanceDeclarationName(@TempDir Path directory) throws IOException {
        String descriptor = "(I)V";
        HostMemberNames names = fixture(
                directory,
                "tiny\t2\t0\tofficial\tintermediary\n"
                        + "c\tfua\tclass_2680\n"
                        + "\tm\t" + descriptor + "\ta\tmethod_11655\n"
                        + "c\tfub\tclass_2681\n",
                spec(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "fua", "java/lang/Object", null,
                        member(Opcodes.ACC_PUBLIC, "a" + descriptor)),
                spec(Opcodes.ACC_PUBLIC, "fub", "fua", null,
                        member(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "a" + descriptor)));

        HostMemberNames.Resolution resolution = names.resolve("fub", "a", descriptor, HostNameMappings.MemberKind.METHOD);

        assertInstanceOf(
                HostMemberNames.Resolution.Unmapped.class,
                resolution,
                "父类那条是实例方法，不是这个静态成员的声明: " + resolution);
    }

    private static HostMemberNames fixture(Path directory, String tinyText, ClassSpec... classes) throws IOException {
        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(tiny, tinyText, StandardCharsets.UTF_8);
        Path root = directory.resolve("classes");
        for (ClassSpec spec : classes) {
            writeClass(root, spec);
        }
        return HostMemberNames.of(
                HostNameMappings.fromTinyV2("intermediary", tiny), HostClassIndex.ofClassesDirectory(root));
    }

    private record Member(int access, String text) {}

    private record ClassSpec(int access, String name, String superName, String[] interfaces, Member[] members) {}

    private static Member member(int access, String text) {
        return new Member(access, text);
    }

    private static ClassSpec spec(
            int access, String name, String superName, String[] interfaces, Member... members) {
        return new ClassSpec(access, name, superName, interfaces, members);
    }

    private static void writeClass(Path root, ClassSpec spec) throws IOException {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, spec.access(), spec.name(), null, spec.superName(), spec.interfaces());
        for (Member member : spec.members()) {
            String text = member.text();
            int paren = text.indexOf('(');
            if (paren > 0) {
                MethodVisitor visitor = writer.visitMethod(
                        member.access(), text.substring(0, paren), text.substring(paren), null, null);
                if ((member.access() & Opcodes.ACC_ABSTRACT) == 0) {
                    visitor.visitCode();
                    visitor.visitInsn(Opcodes.RETURN);
                    visitor.visitMaxs(0, 1);
                }
                visitor.visitEnd();
            } else {
                int colon = text.indexOf(':');
                FieldVisitor visitor = writer.visitField(
                        member.access(), text.substring(0, colon), text.substring(colon + 1), null, null);
                visitor.visitEnd();
            }
        }
        writer.visitEnd();
        Path file = root.resolve(spec.name() + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, writer.toByteArray());
    }
}
