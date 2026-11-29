package dev.unimute.inject.upstream;

import dev.unimute.inject.InjectionEngine;
import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.ArrayList;
import java.util.List;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 用 ASM 直接合成 Mixin 类字节码，供 conformance 夹具使用。
 *
 * <p>注解描述符照抄上游 {@code SpongePowered/Mixin} 的包路径与元素名（见 {@code UpstreamFacts} 里记的
 * {@code 文件:行}），方法体只为「合入宿主」提供可执行的最小形态：静态处理器返回到默认值，因此处理器形状是
 * 唯一变量，不掺入别的东西。
 *
 * <p>不引上游 Mixin jar：解析层读的是字节码里的注解描述符，写出这些描述符就够了。这与仓内既有
 * {@code dev.unimute.inject.MixinFixture} 同一做法，区别是这里要写更完整的元素（{@code priority}、
 * {@code @Slice} 的说明符、{@code @ModifyVariable} 的 {@code index/ordinal/argsOnly}、{@code @LocalCapture}）。
 */
final class MixinBytes {

    static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    static final String PSEUDO = "Lorg/spongepowered/asm/mixin/Pseudo;";
    static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    static final String OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";
    static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    static final String REDIRECT = "Lorg/spongepowered/asm/mixin/injection/Redirect;";
    static final String MODIFY_ARG = "Lorg/spongepowered/asm/mixin/injection/ModifyArg;";
    static final String MODIFY_ARGS = "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;";
    static final String MODIFY_VARIABLE = "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;";
    static final String LOCAL_CAPTURE = "Lorg/spongepowered/asm/mixin/injection/callback/LocalCapture;";
    static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    static final String SLICE = "Lorg/spongepowered/asm/mixin/injection/Slice;";
    static final String AT_SHIFT = "Lorg/spongepowered/asm/mixin/injection/At$Shift;";
    static final String COERCE = "Lorg/spongepowered/asm/mixin/injection/Coerce;";
    static final String FINAL = "Lorg/spongepowered/asm/mixin/Final;";

    private MixinBytes() {}

    /** 一条 {@code @At}：元素名与上游 {@code At} 注解逐字对应。 */
    record AtSpec(String value, String target, Integer ordinal, Integer opcode, String shift, Integer by) {

        static AtSpec of(String value) {
            return new AtSpec(value, null, null, null, null, null);
        }

        static AtSpec to(String target) {
            return new AtSpec("INVOKE", target, null, null, null, null);
        }

        AtSpec target(String text) {
            return new AtSpec(value, text, ordinal, opcode, shift, by);
        }

        AtSpec ordinal(int value2) {
            return new AtSpec(value, target, value2, opcode, shift, by);
        }

        AtSpec opcode(int value2) {
            return new AtSpec(value, target, ordinal, value2, shift, by);
        }

        AtSpec shift(String value2) {
            return new AtSpec(value, target, ordinal, opcode, value2, by);
        }

        AtSpec by(int value2) {
            return new AtSpec(value, target, ordinal, opcode, shift, value2);
        }
    }

    /** 一条 {@code @Slice(from=..., to=...)}；两端照抄上游 {@code Slice.from()/to()} 的默认值。 */
    record SliceSpec(AtSpec from, AtSpec to) {

        static SliceSpec of(AtSpec from, AtSpec to) {
            return new SliceSpec(from, to);
        }

        static SliceSpec fromOnly(AtSpec from) {
            return new SliceSpec(from, AtSpec.of("TAIL"));
        }

        static SliceSpec toOnly(AtSpec to) {
            return new SliceSpec(AtSpec.of("HEAD"), to);
        }
    }

    /** 一个注解：描述符 + 逐元素写入器。链式写法让用例里的「注解原文」读起来就是注解本身。 */
    static final class Ann {

        private final String descriptor;
        private final List<java.util.function.Consumer<AnnotationVisitor>> writers = new ArrayList<>();

        private Ann(String descriptor) {
            this.descriptor = descriptor;
        }

        static Ann of(String descriptor) {
            return new Ann(descriptor);
        }

        static Ann inject() {
            return new Ann(INJECT);
        }

        static Ann redirect() {
            return new Ann(REDIRECT);
        }

        static Ann modifyArg() {
            return new Ann(MODIFY_ARG);
        }

        static Ann modifyArgs() {
            return new Ann(MODIFY_ARGS);
        }

        static Ann modifyVariable() {
            return new Ann(MODIFY_VARIABLE);
        }

        static Ann overwrite() {
            return new Ann(OVERWRITE);
        }

        static Ann shadow() {
            return new Ann(SHADOW);
        }

        static Ann localCapture(String enumName) {
            return new Ann(LOCAL_CAPTURE).enumValue("value", enumName);
        }

        Ann methods(String... selectors) {
            writers.add(visitor -> {
                AnnotationVisitor array = visitor.visitArray("method");
                for (String selector : selectors) {
                    array.visit(null, selector);
                }
                array.visitEnd();
            });
            return this;
        }

        Ann at(AtSpec spec) {
            writers.add(visitor -> writeAt(visitor.visitAnnotation("at", AT), spec));
            return this;
        }

        Ann slice(SliceSpec spec) {
            writers.add(visitor -> {
                AnnotationVisitor slice = visitor.visitAnnotation("slice", SLICE);
                if (spec.from() != null) {
                    writeAt(slice.visitAnnotation("from", AT), spec.from());
                }
                if (spec.to() != null) {
                    writeAt(slice.visitAnnotation("to", AT), spec.to());
                }
                slice.visitEnd();
            });
            return this;
        }

        Ann require(int value) {
            return intValue("require", value);
        }

        Ann expect(int value) {
            return intValue("expect", value);
        }

        /** {@code @Inject(allow = N)}：上游把它折成「最多接受几处命中」的上限（0.8.5 `InjectionInfo.java:393-395`）。 */
        Ann allow(int value) {
            return intValue("allow", value);
        }

        Ann index(int value) {
            return intValue("index", value);
        }

        Ann ordinal(int value) {
            return intValue("ordinal", value);
        }

        Ann by(int value) {
            return intValue("by", value);
        }

        Ann cancellable(boolean value) {
            writers.add(visitor -> visitor.visit("cancellable", value));
            return this;
        }

        /** {@code @Inject(locals = ...)}：上游 {@code Inject.locals()} 的枚举元素。 */
        Ann locals(String enumName) {
            writers.add(visitor -> visitor.visitEnum("locals", LOCAL_CAPTURE, enumName));
            return this;
        }

        Ann argsOnly(boolean value) {
            writers.add(visitor -> visitor.visit("argsOnly", value));
            return this;
        }

        Ann enumValue(String element, String name) {
            writers.add(visitor -> visitor.visitEnum(element, LOCAL_CAPTURE, name));
            return this;
        }

        private Ann intValue(String element, int value) {
            writers.add(visitor -> visitor.visit(element, value));
            return this;
        }

        void writeTo(AnnotationVisitor visitor) {
            for (java.util.function.Consumer<AnnotationVisitor> writer : writers) {
                writer.accept(visitor);
            }
        }

        private static void writeAt(AnnotationVisitor at, AtSpec spec) {
            at.visit("value", spec.value());
            if (spec.target() != null) {
                at.visit("target", spec.target());
            }
            if (spec.ordinal() != null) {
                at.visit("ordinal", spec.ordinal());
            }
            if (spec.opcode() != null) {
                at.visit("opcode", spec.opcode());
            }
            if (spec.shift() != null) {
                at.visitEnum("shift", AT_SHIFT, spec.shift());
            }
            if (spec.by() != null) {
                at.visit("by", spec.by());
            }
            at.visitEnd();
        }
    }

    private record Method(String name, String descriptor, int access, List<Ann> annotations,
            TransformFixtures.Body body, List<Integer> coerceParams) {}

    /** 一个 Mixin 类：{@code @Mixin} 目标列表、可选 {@code priority}、字段与方法。 */
    static final class Mixin {

        private final String className;
        private final List<String> targets = new ArrayList<>();
        private final List<String> classAnnotations = new ArrayList<>();
        private final List<TransformFixtures.FieldSpec> fields = new ArrayList<>();
        private final List<Method> methods = new ArrayList<>();
        private Integer priority;

        private Mixin(String className) {
            this.className = className;
        }

        static Mixin of(String className) {
            return new Mixin(className);
        }

        Mixin targets(String... names) {
            targets.addAll(List.of(names));
            return this;
        }

        Mixin priority(int value) {
            priority = value;
            return this;
        }

        Mixin pseudo() {
            classAnnotations.add(PSEUDO);
            return this;
        }

        Mixin field(String name, String descriptor, int access, Ann annotation) {
            fields.add(new TransformFixtures.FieldSpec(name, descriptor, access));
            if (annotation != null) {
                fieldAnnotations.add(annotation.descriptor);
            }
            return this;
        }

        private final List<String> fieldAnnotations = new ArrayList<>();

        /** {@code @Shadow} 字段：上游用它声明「宿主里有这个成员」。 */
        Mixin shadowField(String name, String descriptor) {
            return field(name, descriptor, Opcodes.ACC_PRIVATE | Opcodes.ACC_TRANSIENT, Ann.shadow());
        }

        Mixin method(String name, String descriptor, int access, TransformFixtures.Body body, Ann... annotations) {
            methods.add(new Method(name, descriptor, access, List.of(annotations), body, List.of()));
            return this;
        }

        /** 带 {@code @Coerce} 形参注解的处理器：上游用它在逐位比对里放宽类型。 */
        Mixin methodCoerce(String name, String descriptor, int access, TransformFixtures.Body body,
                List<Integer> coerceParams, Ann... annotations) {
            methods.add(new Method(name, descriptor, access, List.of(annotations), body, List.copyOf(coerceParams)));
            return this;
        }

        String internalName() {
            return className.replace('.', '/');
        }

        InjectionEngine.MixinSource source() {
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
            writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName(), null,
                    "java/lang/Object", null);
            writeMixin(writer);
            for (String descriptor : classAnnotations) {
                AnnotationVisitor visitor = writer.visitAnnotation(descriptor, true);
                visitor.visitEnd();
            }
            int fieldIndex = 0;
            for (TransformFixtures.FieldSpec field : fields) {
                FieldVisitor visitor =
                        writer.visitField(field.access(), field.name(), field.descriptor(), null, null);
                String annotation = fieldAnnotations.get(fieldIndex++);
                if (annotation != null) {
                    visitor.visitAnnotation(annotation, true).visitEnd();
                }
                visitor.visitEnd();
            }
            for (Method method : methods) {
                writeMethod(writer, method);
            }
            writer.visitEnd();
            return new InjectionEngine.MixinSource(className, writer.toByteArray());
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
            if (priority != null) {
                mixin.visit("priority", priority);
            }
            mixin.visitEnd();
        }

        private void writeMethod(ClassWriter writer, Method method) {
            MethodVisitor visitor =
                    writer.visitMethod(method.access(), method.name(), method.descriptor(), null, null);
            visitor.visitCode();
            TransformFixtures.Body body = method.body() == null
                    ? defaultReturn(method.descriptor())
                    : method.body();
            body.write(visitor);
            visitor.visitMaxs(0, 0);
            for (int index : method.coerceParams()) {
                AnnotationVisitor coerce = visitor.visitParameterAnnotation(index, COERCE, true);
                coerce.visitEnd();
            }
            for (Ann annotation : method.annotations()) {
                AnnotationVisitor writer2 = visitor.visitAnnotation(annotation.descriptor, true);
                annotation.writeTo(writer2);
                writer2.visitEnd();
            }
            visitor.visitEnd();
        }
    }

    /** 按返回类型写默认值：处理器体除了形状之外不携带语义，因此不做多余动作。 */
    static TransformFixtures.Body defaultReturn(String descriptor) {
        return visitor -> {
            switch (Type.getReturnType(descriptor).getSort()) {
                case Type.VOID -> visitor.visitInsn(Opcodes.RETURN);
                case Type.BOOLEAN, Type.BYTE, Type.CHAR, Type.SHORT, Type.INT -> {
                    visitor.visitInsn(Opcodes.ICONST_0);
                    visitor.visitInsn(Opcodes.IRETURN);
                }
                case Type.LONG -> {
                    visitor.visitInsn(Opcodes.LCONST_0);
                    visitor.visitInsn(Opcodes.LRETURN);
                }
                case Type.FLOAT -> {
                    visitor.visitInsn(Opcodes.FCONST_0);
                    visitor.visitInsn(Opcodes.FRETURN);
                }
                case Type.DOUBLE -> {
                    visitor.visitInsn(Opcodes.DCONST_0);
                    visitor.visitInsn(Opcodes.DRETURN);
                }
                default -> {
                    visitor.visitInsn(Opcodes.ACONST_NULL);
                    visitor.visitInsn(Opcodes.ARETURN);
                }
            }
        };
    }
}
