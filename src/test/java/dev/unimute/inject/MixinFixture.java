package dev.unimute.inject;

import java.util.ArrayList;
import java.util.List;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 用 ASM 直接合成 Mixin class 字节码，供注入计划解析的单元测试使用。
 *
 * <p>不引入真实的 Mixin 注解 jar：解析器读的是字节码里的注解描述符，测试只要能写出这些描述符就够了。
 * 每个 fixture 只声明一个 {@code @Mixin} 目标列表与若干处理器方法，方法体不参与解析（扫描时 SKIP_CODE）。
 */
final class MixinFixture {

    static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    static final String OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";
    static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    static final String REDIRECT = "Lorg/spongepowered/asm/mixin/injection/Redirect;";
    static final String MODIFY_ARG = "Lorg/spongepowered/asm/mixin/injection/ModifyArg;";
    static final String MODIFY_VARIABLE = "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;";
    static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
    static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    static final String SLICE = "Lorg/spongepowered/asm/mixin/injection/Slice;";
    static final String AT_SHIFT = "Lorg/spongepowered/asm/mixin/injection/At$Shift;";

    /** 向注解里写元素。 */
    interface Body {
        void write(Elements elements);
    }

    private record Method(String name, String descriptor, String annotation, Body body, int access) {}

    private final String className;
    private boolean declaresMixin = true;
    private final List<String> targets = new ArrayList<>();
    private final List<Method> methods = new ArrayList<>();

    private MixinFixture(String className) {
        this.className = className;
    }

    static MixinFixture of(String className) {
        return new MixinFixture(className);
    }

    /** 负例：类上没有 {@code @Mixin}。 */
    MixinFixture withoutMixin() {
        declaresMixin = false;
        return this;
    }

    MixinFixture targets(String... classNames) {
        targets.addAll(List.of(classNames));
        return this;
    }

    MixinFixture handler(String name, String descriptor, String annotation, Body body) {
        return handler(name, descriptor, Opcodes.ACC_PUBLIC, annotation, body);
    }

    MixinFixture handler(String name, String descriptor, int access, String annotation, Body body) {
        methods.add(new Method(name, descriptor, annotation, body, access));
        return this;
    }

    byte[] build() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V21, Opcodes.ACC_PUBLIC, className.replace('.', '/'), null, "java/lang/Object", null);
        if (declaresMixin) {
            writeMixin(writer);
        }
        for (Method method : methods) {
            writeMethod(writer, method);
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private void writeMixin(ClassWriter writer) {
        AnnotationVisitor mixin = writer.visitAnnotation(MIXIN, true);
        if (!targets.isEmpty()) {
            AnnotationVisitor value = mixin.visitArray("value");
            for (String target : targets) {
                value.visit(null, Type.getObjectType(target.replace('.', '/')));
            }
            value.visitEnd();
        }
        mixin.visitEnd();
    }

    private static void writeMethod(ClassWriter writer, Method method) {
        MethodVisitor visitor =
                writer.visitMethod(method.access(), method.name(), method.descriptor(), null, null);
        visitor.visitCode();
        visitor.visitInsn(Type.getReturnType(method.descriptor()).getOpcode(Opcodes.IRETURN));
        visitor.visitMaxs(2, 2);
        AnnotationVisitor annotation = visitor.visitAnnotation(method.annotation(), true);
        method.body().write(new Elements(annotation));
        annotation.visitEnd();
        visitor.visitEnd();
    }

    /** 注解元素写入器：只提供测试真正需要的几个元素形态。 */
    static final class Elements {

        private final AnnotationVisitor visitor;

        Elements(AnnotationVisitor visitor) {
            this.visitor = visitor;
        }

        Elements selectors(String... selectors) {
            AnnotationVisitor array = visitor.visitArray("method");
            for (String selector : selectors) {
                array.visit(null, selector);
            }
            array.visitEnd();
            return this;
        }

        Elements at(String kind) {
            return writeAt(kind, null, null);
        }

        Elements at(String kind, String target) {
            return writeAt(kind, target, null);
        }

        Elements at(String kind, String target, int ordinal) {
            return writeAt(kind, target, Integer.valueOf(ordinal));
        }

        Elements value(String text) {
            visitor.visit("value", text);
            return this;
        }

        Elements number(String name, int value) {
            visitor.visit(name, value);
            return this;
        }

        /** 写一个 {@code @Slice(from=@At(...), to=@At(...))}；{@code target} 为 null 时不写。 */
        Elements slice(String fromKind, String fromTarget, String toKind, String toTarget) {
            AnnotationVisitor slice = visitor.visitAnnotation("slice", SLICE);
            writeEndpoint(slice, "from", fromKind, fromTarget);
            writeEndpoint(slice, "to", toKind, toTarget);
            slice.visitEnd();
            return this;
        }

        private static void writeEndpoint(AnnotationVisitor slice, String element, String kind, String target) {
            AnnotationVisitor endpoint = slice.visitAnnotation(element, AT);
            endpoint.visit("value", kind);
            if (target != null) {
                endpoint.visit("target", target);
            }
            endpoint.visitEnd();
        }

        /** 往嵌套的 {@code @At} 上写一个任意标量元素：给「@At 元素词表」那条一致性用例写输入。 */
        Elements atElement(String kind, String element, int value) {
            AnnotationVisitor nested = visitor.visitAnnotation("at", AT);
            nested.visit("value", kind);
            nested.visit(element, value);
            nested.visitEnd();
            return this;
        }

        Elements atWithShift(String kind, String shift) {
            AnnotationVisitor nested = visitor.visitAnnotation("at", AT);
            nested.visit("value", kind);
            nested.visitEnum("shift", AT_SHIFT, shift);
            nested.visitEnd();
            return this;
        }

        private Elements writeAt(String kind, String target, Integer ordinal) {
            AnnotationVisitor nested = visitor.visitAnnotation("at", AT);
            nested.visit("value", kind);
            if (target != null) {
                nested.visit("target", target);
            }
            if (ordinal != null) {
                nested.visit("ordinal", ordinal);
            }
            nested.visitEnd();
            return this;
        }
    }
}
