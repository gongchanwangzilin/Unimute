package dev.unimute.inject.arg;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 用 ASM 直接合成 Mixin 类与宿主类字节码，供实参族解析/定位的单元用例使用。
 *
 * <p>不引入真实的 Mixin 注解 jar：解析器读的是字节码里的注解描述符，测试只要能写出这些描述符就够了。
 * 宿主类由 {@link Host} 合成，指令按书写顺序编号——测试断言的"第几条指令"与 {@link ArgPoint} 的
 * 指令序号是同一套编号。
 */
final class ArgFixture {

    static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    static final String MODIFY_ARG = "Lorg/spongepowered/asm/mixin/injection/ModifyArg;";
    static final String MODIFY_ARGS = "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;";
    static final String MODIFY_VARIABLE = "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;";
    static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    static final String SLICE = "Lorg/spongepowered/asm/mixin/injection/Slice;";
    static final String ARGS = "Lorg/spongepowered/asm/mixin/injection/invoke/arg/Args;";

    private ArgFixture() {}

    static Mixin mixin(String className) {
        return new Mixin(className);
    }

    static Host host(String className) {
        return new Host(className);
    }

    /** Mixin 类构造器：只写 {@code @Mixin} 与若干带注解的处理器方法。 */
    static final class Mixin {

        private final String className;
        private final List<String> targets = new ArrayList<>();
        private final List<Handler> handlers = new ArrayList<>();
        private boolean declaresMixin = true;

        private Mixin(String className) {
            this.className = className;
        }

        Mixin withoutMixin() {
            declaresMixin = false;
            return this;
        }

        Mixin targets(String... classNames) {
            targets.addAll(List.of(classNames));
            return this;
        }

        Mixin handler(String name, String descriptor, String annotation, Consumer<Elements> body) {
            handlers.add(new Handler(name, descriptor, annotation, body));
            return this;
        }

        byte[] build() {
            ClassWriter writer = new ClassWriter(0);
            writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, className.replace('.', '/'), null, "java/lang/Object", null);
            if (declaresMixin) {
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
            for (Handler handler : handlers) {
                MethodVisitor visitor =
                        writer.visitMethod(Opcodes.ACC_PUBLIC, handler.name, handler.descriptor, null, null);
                visitor.visitCode();
                visitor.visitInsn(Type.getReturnType(handler.descriptor).getOpcode(Opcodes.IRETURN));
                visitor.visitMaxs(2, 2);
                AnnotationVisitor annotation = visitor.visitAnnotation(handler.annotation, true);
                handler.body.accept(new Elements(annotation));
                annotation.visitEnd();
                visitor.visitEnd();
            }
            writer.visitEnd();
            return writer.toByteArray();
        }

        private record Handler(String name, String descriptor, String annotation, Consumer<Elements> body) {}
    }

    /** 注解元素写入器：只提供实参族用例需要的元素形态。 */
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

        Elements at(String value) {
            return at("at", value, null, null, null);
        }

        Elements at(String value, String target) {
            return at("at", value, target, null, null);
        }

        Elements at(String value, String target, int ordinal) {
            return at("at", value, target, ordinal, null);
        }

        /** 往嵌套的 {@code @At} 上写一个任意标量元素：给「@At 元素词表」那条一致性用例写输入。 */
        Elements atElement(String value, String element, int scalar) {
            AnnotationVisitor at = visitor.visitAnnotation("at", AT);
            at.visit("value", value);
            at.visit(element, scalar);
            at.visitEnd();
            return this;
        }

        Elements atShift(String value, String target, String shift) {
            return at("at", value, target, null, shift);
        }

        /** 两端都给出的 slice。 */
        Elements slice(String fromValue, String fromTarget, String toValue, String toTarget) {
            AnnotationVisitor slice = visitor.visitAnnotation("slice", SLICE);
            writeAt(slice, "from", fromValue, fromTarget, null, null);
            writeAt(slice, "to", toValue, toTarget, null, null);
            slice.visitEnd();
            return this;
        }

        /** 只给 from 的 slice：to 走 Mixin 缺省 TAIL。 */
        Elements sliceFrom(String fromValue, String fromTarget) {
            AnnotationVisitor slice = visitor.visitAnnotation("slice", SLICE);
            writeAt(slice, "from", fromValue, fromTarget, null, null);
            slice.visitEnd();
            return this;
        }

        Elements sliceId(String id) {
            AnnotationVisitor slice = visitor.visitAnnotation("slice", SLICE);
            slice.visit("id", id);
            slice.visitEnd();
            return this;
        }

        Elements index(int index) {
            visitor.visit("index", index);
            return this;
        }

        Elements ordinal(int ordinal) {
            visitor.visit("ordinal", ordinal);
            return this;
        }

        /** 任意标量元素：给「两族都不认识的元素」那条一致性用例写输入，不许为它单开一个方法名。 */
        Elements number(String name, int value) {
            visitor.visit(name, value);
            return this;
        }

        Elements print(boolean value) {
            visitor.visit("print", value);
            return this;
        }

        Elements argsOnly(boolean value) {
            visitor.visit("argsOnly", value);
            return this;
        }

        Elements name(String variableName) {
            visitor.visit("name", variableName);
            return this;
        }

        Elements names(String... names) {
            AnnotationVisitor array = visitor.visitArray("name");
            for (String name : names) {
                array.visit(null, name);
            }
            array.visitEnd();
            return this;
        }

        private Elements at(String element, String value, String target, Integer ordinal, String shift) {
            writeAt(visitor, element, value, target, ordinal, shift);
            return this;
        }

        private static void writeAt(
                AnnotationVisitor parent, String element, String value, String target, Integer ordinal, String shift) {
            AnnotationVisitor at = parent.visitAnnotation(element, AT);
            at.visit("value", value);
            if (target != null) {
                at.visit("target", target);
            }
            if (ordinal != null) {
                at.visit("ordinal", ordinal);
            }
            if (shift != null) {
                at.visitEnum("shift", "Lorg/spongepowered/asm/mixin/injection/At$Shift;", shift);
            }
            at.visitEnd();
        }
    }

    /** 宿主类构造器：一个或多个方法，方法体由 {@link Steps} 顺序写出。 */
    static final class Host {

        private final ClassWriter writer;
        private final String internalName;
        private int maxStack = 4;
        private int maxLocals = 8;

        private Host(String className) {
            this.writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            this.internalName = className.replace('.', '/');
            writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        }

        Host method(String name, String descriptor, Consumer<Steps> body) {
            return method(name, descriptor, Opcodes.ACC_PUBLIC, body);
        }

        Host staticMethod(String name, String descriptor, Consumer<Steps> body) {
            return method(name, descriptor, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, body);
        }

        Host withMaxLocals(int locals) {
            this.maxLocals = locals;
            return this;
        }

        private Host method(String name, String descriptor, int access, Consumer<Steps> body) {
            MethodVisitor visitor = writer.visitMethod(access, name, descriptor, null, null);
            Steps steps = new Steps(visitor);
            visitor.visitCode();
            body.accept(steps);
            steps.finish(writer, access, name, descriptor, maxStack, maxLocals);
            return this;
        }

        byte[] build() {
            writer.visitEnd();
            return writer.toByteArray();
        }
    }

    /** 方法体写入器：每条实指令按调用顺序占一个指令序号。 */
    static final class Steps {

        private final MethodVisitor visitor;
        private final Label start = new Label();
        private final Label end = new Label();
        private final List<LocalDef> locals = new ArrayList<>();
        private boolean terminated;

        private Steps(MethodVisitor visitor) {
            this.visitor = visitor;
            visitor.visitLabel(start);
        }

        Steps nop() {
            visitor.visitInsn(Opcodes.NOP);
            return this;
        }

        Steps iconst(int value) {
            if (value >= -1 && value <= 5) {
                visitor.visitInsn(Opcodes.ICONST_0 + value);
            } else {
                visitor.visitIntInsn(Opcodes.BIPUSH, value);
            }
            return this;
        }

        Steps ldc(int value) {
            visitor.visitLdcInsn(value);
            return this;
        }

        Steps iload(int slot) {
            visitor.visitVarInsn(Opcodes.ILOAD, slot);
            return this;
        }

        Steps fload(int slot) {
            visitor.visitVarInsn(Opcodes.FLOAD, slot);
            return this;
        }

        Steps aload(int slot) {
            visitor.visitVarInsn(Opcodes.ALOAD, slot);
            return this;
        }

        Steps aconstNull() {
            visitor.visitInsn(Opcodes.ACONST_NULL);
            return this;
        }

        Steps istore(int slot) {
            visitor.visitVarInsn(Opcodes.ISTORE, slot);
            return this;
        }

        Steps fstore(int slot) {
            visitor.visitVarInsn(Opcodes.FSTORE, slot);
            return this;
        }

        Steps astore(int slot) {
            visitor.visitVarInsn(Opcodes.ASTORE, slot);
            return this;
        }

        Steps invokeStatic(String owner, String name, String descriptor) {
            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, owner, name, descriptor, false);
            return this;
        }

        Steps invokeVirtual(String owner, String name, String descriptor) {
            visitor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, owner, name, descriptor, false);
            return this;
        }

        Steps getStatic(String owner, String name, String descriptor) {
            visitor.visitFieldInsn(Opcodes.GETSTATIC, owner, name, descriptor);
            return this;
        }

        Steps newObject(String internalType) {
            visitor.visitTypeInsn(Opcodes.NEW, internalType);
            return this;
        }

        Steps pop() {
            visitor.visitInsn(Opcodes.POP);
            return this;
        }

        Steps returnVoid() {
            visitor.visitInsn(Opcodes.RETURN);
            terminated = true;
            return this;
        }

        Steps returnInt() {
            visitor.visitInsn(Opcodes.IRETURN);
            terminated = true;
            return this;
        }

        Steps returnFloat() {
            visitor.visitInsn(Opcodes.FRETURN);
            terminated = true;
            return this;
        }

        Steps local(String name, String descriptor, int slot) {
            locals.add(new LocalDef(name, descriptor, slot, null));
            return this;
        }

        /** 局部变量的作用域从当前位置开始（用于验证"槽位在该处是另一个变量"的越界拒绝）。 */
        Steps localFromHere(String name, String descriptor, int slot) {
            Label scopeStart = new Label();
            visitor.visitLabel(scopeStart);
            locals.add(new LocalDef(name, descriptor, slot, scopeStart));
            return this;
        }

        private void finish(ClassWriter writer, int access, String name, String descriptor, int maxStack,
                int maxLocals) {
            visitor.visitLabel(end);
            if (!terminated) {
                visitor.visitInsn(Type.getReturnType(descriptor).getOpcode(Opcodes.IRETURN));
            }
            for (LocalDef local : locals) {
                Label scopeStart = local.scopeStart == null ? start : local.scopeStart;
                visitor.visitLocalVariable(local.name, local.descriptor, null, scopeStart, end, local.slot);
            }
            visitor.visitMaxs(maxStack, maxLocals);
            visitor.visitEnd();
        }

        private record LocalDef(String name, String descriptor, int slot, Label scopeStart) {}
    }
}
