package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * P5 的事实收集：{@code @Shadow} / {@code @Overwrite} / {@code @Accessor} / {@code @Invoker} 的声明是
 * **宿主已有成员的重述或替换**，不是新增。
 *
 * <p>把重述当新增，就会在「两个单元往同一个 owner 上新增同一成员」这条判据上造出假冲突，然后给正常模组改名
 * （主验收实测：锂 28 条、钠 5 条、氪 2 条）。每条正例都配一份**只差那个注解**的对照：判据必须吃注解，
 * 不许吃名字——只测「有注解就被排除」那一半，等于从没验过「没注解就留下」。
 */
class MemberNamespaceFactsTest {

    private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";
    private static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
    private static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";

    @Test
    void shadowedMembersAreNotAdditions() {
        List<LoaderPipeline.DeclaredMember> members = mixinMembers(SHADOW, true);

        assertFalse(find(members, "collection").additive(), "@Shadow 字段是宿主已有成员的空声明");
        assertFalse(find(members, "tick").additive(), "@Shadow 方法是宿主已有成员的空声明");
        assertTrue(find(members, "ownHelper").additive(), "没有注解的成员才是真新增");
    }

    @Test
    void overwrittenAccessorAndInvokerMembersAreNotAdditions() {
        assertFalse(find(mixinMembers(OVERWRITE, true), "tick").additive(), "@Overwrite 替换的是已有方法");
        assertFalse(find(mixinMembers(ACCESSOR, true), "collection").additive(), "@Accessor 生成的是已有字段的读写桥");
        assertFalse(find(mixinMembers(INVOKER, true), "tick").additive(), "@Invoker 生成的是已有方法的调用桥");
    }

    @Test
    void theSameBytesWithoutTheAnnotationStayAdditions() {
        List<LoaderPipeline.DeclaredMember> members = mixinMembers(SHADOW, false);

        assertTrue(find(members, "collection").additive(), "扰动注解后必须变回新增：判据不许吃名字");
        assertTrue(find(members, "tick").additive(), "扰动注解后必须变回新增：判据不许吃名字");
    }

    private static LoaderPipeline.DeclaredMember find(List<LoaderPipeline.DeclaredMember> members, String name) {
        return members.stream()
                .filter(each -> each.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("声明没被扫到：" + name + "，实际 " + members));
    }

    /** 一份混合类字节：一个字段、一个方法、一个没注解的方法；前三者按 {@code annotate} 决定挂不挂注解。 */
    private static List<LoaderPipeline.DeclaredMember> mixinMembers(String annotation, boolean annotate) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/mixin/OwnerMixin", null,
                "java/lang/Object", null);
        FieldVisitor field = writer.visitField(Opcodes.ACC_PRIVATE, "collection", "Ljava/util/List;", null, null);
        if (annotate) {
            field.visitAnnotation(annotation, true).visitEnd();
        }
        field.visitEnd();
        MethodVisitor shadowed = writer.visitMethod(Opcodes.ACC_PROTECTED, "tick", "()V", null, null);
        if (annotate) {
            shadowed.visitAnnotation(annotation, true).visitEnd();
        }
        shadowed.visitEnd();
        writer.visitMethod(Opcodes.ACC_PRIVATE, "ownHelper", "()V", null, null).visitEnd();
        writer.visitEnd();
        return LoaderPipeline.declaredMembers(writer.toByteArray());
    }
}
