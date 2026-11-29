package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 注入注解没写 {@code method} 选择器时必须留痕。
 *
 * <p>来由：{@code @Inject} / {@code @Redirect} 的选择器读取器只在 {@code method} 数组里产出注入项，
 * 没写该属性时它一条都不产出、也不记任何声明——于是这条注入在我们这里既没落地也没记录，
 * 报表上它连「我们少做了一处」都看不出来。项目口径是三种结局才合法（做了 / 带码拒绝 / 做了一部分），
 * 「静默少做」不在其中。
 */
class InjectionSelectorAbsentTest {

    @Test
    void injectWithoutMethodSelectorIsRecordedAsUnmapped() {
        MixinClassReader.Declared declared = MixinClassReader.read(
                "com.example.mixin.NoSelectorMixin", mixinClassBytes(null));

        assertTrue(declared.injections().isEmpty(), "没有选择器就定位不到落点，不许凭空产出一条注入");
        assertTrue(
                declared.unmappable().stream()
                        .anyMatch(item -> item.declaration().equals("injection-selector-absent")),
                () -> "没写选择器必须留痕: " + declared.unmappable());
        assertTrue(
                declared.unmappable().stream()
                        .allMatch(item -> item.location().contains("handler")),
                () -> "留痕要指到具体方法: " + declared.unmappable());
    }

    @Test
    void injectWithMethodSelectorIsCarriedWithoutExtraUnmapped() {
        MixinClassReader.Declared declared = MixinClassReader.read(
                "com.example.mixin.SelectorMixin", mixinClassBytes("tick()V"));

        assertEquals(1, declared.injections().size(), () -> "写了选择器就该照旧承载: " + declared.injections());
        assertTrue(declared.unmappable().isEmpty(), () -> "正常形态不许被新判据波及: " + declared.unmappable());
    }

    /** 一个 {@code @Mixin(targets=...)} 类，方法上一条 {@code @Inject(at = @At("HEAD"))}，method 是否给出可控。 */
    private static byte[] mixinClassBytes(String methodSelector) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/mixin/Probe", null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("targets");
        targets.visit(null, "net/minecraft/client/Minecraft");
        targets.visitEnd();
        mixin.visitEnd();
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PRIVATE, "handler", "()V", null, null);
        AnnotationVisitor inject = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        if (methodSelector != null) {
            AnnotationVisitor array = inject.visitArray("method");
            array.visit(null, methodSelector);
            array.visitEnd();
        }
        AnnotationVisitor at = inject.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "HEAD");
        at.visitEnd();
        inject.visitEnd();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
