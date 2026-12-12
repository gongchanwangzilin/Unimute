package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Accessor} / {@code @Invoker} 没有显式 {@code value} 时，成员名由方法名去前缀推定。
 *
 * <p>去前缀之后的首字母小写化只对驼峰成立。全大写的名字是<b>常量</b>，不是驼峰：
 * {@code getMAX_COUNT()} 推成 {@code mAX_COUNT} 在任何命名空间里都拼不出来，下游会把它报成
 * 「成员不存在」——那是我们改坏了名字，却记在制品头上。
 *
 * <p>{@code inject/GeneratedNames} 里同一件事一直带着 {@code allUpperCase} 保护；这个用例钉的是
 * 转换器这一份实现补齐成同一判据，两个方向各一条：全大写原样保留、驼峰照旧小写首字母。
 */
class GeneratedAccessorNameCaseTest {

    @Test
    void allCapsConstantNameKeepsItsCaseInsteadOfBeingMangled() {
        List<String> targets = accessorTargets("getMAX_COUNT");

        assertEquals(
                List.of("MAX_COUNT"),
                targets,
                () -> "全大写常量名不许被小写化，否则下游只会报「成员不存在」: " + targets);
    }

    @Test
    void camelCaseNameStillLosesItsFirstLetter() {
        List<String> targets = accessorTargets("getFooBar");

        assertEquals(List.of("fooBar"), targets, () -> "驼峰名照旧去前缀 + 首字母小写: " + targets);
    }

    private static List<String> accessorTargets(String methodName) {
        MixinClassReader.Declared declared =
                MixinClassReader.read("com.example.mixin.AccessorProbe", accessorClassBytes(methodName));
        return declared.injections().stream().map(MixinClassReader.Injection::targetMember).toList();
    }

    /** 一个 {@code @Mixin(targets=…)} 类，私有方法上一条**没有 value** 的 {@code @Accessor}。 */
    private static byte[] accessorClassBytes(String methodName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/mixin/AccessorProbe", null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("targets");
        targets.visit(null, "net/minecraft/client/Minecraft");
        targets.visitEnd();
        mixin.visitEnd();
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PRIVATE, methodName, "()I", null, null);
        AnnotationVisitor accessor = method.visitAnnotation("Lorg/spongepowered/asm/mixin/gen/Accessor;", true);
        accessor.visitEnd();
        method.visitInsn(Opcodes.ICONST_0);
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(1, 1);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
