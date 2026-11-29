package dev.unimute.host;

import java.util.Objects;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.TypePath;

/**
 * 把原版 jar 里的混淆字节改写成 intermediary 命名的字节：运行期宿主喂给 JVM 的唯一一份游戏类。
 *
 * <p>改写范围是**链接相关的一切**：类名、父类、接口、成员声明与引用、指令里的类型、{@code try/catch}
 * 类型、局部变量类型、{@code StackMapTable} 里的类型、注解里的类型常量与方法名。改名一律走
 * {@link IntermediaryNames}（沿继承链解析），因此接口侧与实现侧由同一张表、同一套规则改写——
 * 「只改一侧」那种 {@code AbstractMethodError} 在这里不可能发生。
 *
 * <p>唯一被**丢掉**的是泛型签名（{@code Signature} 属性）：它只影响反射读到的泛型信息，不参与链接，
 * 而按 Tiny v2 忠实翻译签名需要类型变量重排，收益为零、出错面很大。这是明写的边界，不是静默失败。
 */
public final class IntermediaryClassRewriter {

    /** lambda 的引导方法 owner：只有它这里的调用点名字是 SAM 方法名。 */
    private static final String LAMBDA_METAFACTORY = "java/lang/invoke/LambdaMetafactory";

    private final IntermediaryNames names;

    public IntermediaryClassRewriter(IntermediaryNames names) {
        this.names = Objects.requireNonNull(names, "names");
    }

    /** 读入混淆字节，返回 intermediary 命名的字节（同一个输入恒得同一个输出）。 */
    public byte[] rewrite(byte[] officialBytes) {
        Objects.requireNonNull(officialBytes, "officialBytes");
        ClassReader reader = new ClassReader(officialBytes);
        ClassWriter writer = new ClassWriter(reader, 0);
        reader.accept(new Rewriter(writer), 0);
        return writer.toByteArray();
    }

    /** 一个类文件里的全部改写点。 */
    private final class Rewriter extends ClassVisitor {

        private String className;

        private Rewriter(ClassVisitor delegate) {
            super(Opcodes.ASM9, delegate);
        }

        @Override
        public void visit(
                int version,
                int access,
                String name,
                String signature,
                String superName,
                String[] interfaces) {
            className = name;
            String[] mappedInterfaces = null;
            if (interfaces != null) {
                mappedInterfaces = new String[interfaces.length];
                for (int index = 0; index < interfaces.length; index++) {
                    mappedInterfaces[index] = names.mapClass(interfaces[index]);
                }
            }
            super.visit(
                    version,
                    access,
                    names.mapClass(name),
                    Signatures.mapClassOrMethodSignature(signature, names),
                    superName == null ? null : names.mapClass(superName),
                    mappedInterfaces);
        }

        @Override
        public void visitOuterClass(String owner, String name, String descriptor) {
            super.visitOuterClass(
                    names.mapClass(owner),
                    name == null ? null : names.mapMethod(owner, name, descriptor),
                    descriptor == null ? null : names.mapDesc(descriptor));
        }

        @Override
        public void visitNestHost(String nestHost) {
            super.visitNestHost(names.mapClass(nestHost));
        }

        @Override
        public void visitNestMember(String nestMember) {
            super.visitNestMember(names.mapClass(nestMember));
        }

        @Override
        public void visitPermittedSubclass(String permittedSubclass) {
            super.visitPermittedSubclass(names.mapClass(permittedSubclass));
        }

        @Override
        public void visitInnerClass(String name, String outerName, String innerName, int access) {
            super.visitInnerClass(
                    names.mapClass(name), outerName == null ? null : names.mapClass(outerName), innerName, access);
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            return annotation(super.visitAnnotation(names.mapDesc(descriptor), visible));
        }

        @Override
        public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
            return annotation(super.visitTypeAnnotation(typeRef, typePath, names.mapDesc(descriptor), visible));
        }

    @dev.unimute.check.ExplicitAbstain(clause = "CLS-004", reason = "返回 null 表示调用方不需要字段访问回调（ASM 的既有约定），不是丢数据：字段本身已由 super.visitField 写下")
        @Override
        public FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
            FieldVisitor visitor = super.visitField(
                    access,
                    names.mapField(className, name, descriptor),
                    names.mapDesc(descriptor),
                    Signatures.mapTypeSignature(signature, names),
                    remapValue(value));
            if (visitor == null) {
                return null;
            }
            return new FieldVisitor(Opcodes.ASM9, visitor) {
                @Override
                public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                    return annotation(super.visitAnnotation(names.mapDesc(descriptor), visible));
                }

                @Override
                public AnnotationVisitor visitTypeAnnotation(
                        int typeRef, TypePath typePath, String descriptor, boolean visible) {
                    return annotation(
                            super.visitTypeAnnotation(typeRef, typePath, names.mapDesc(descriptor), visible));
                }
            };
        }

    @dev.unimute.check.ExplicitAbstain(clause = "CLS-004", reason = "返回 null 表示调用方不需要方法访问回调（ASM 的既有约定），不是丢数据：方法与描述符已由 super.visitMethod 写下")
        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            String[] mappedExceptions = null;
            if (exceptions != null) {
                mappedExceptions = new String[exceptions.length];
                for (int index = 0; index < exceptions.length; index++) {
                    mappedExceptions[index] = names.mapClass(exceptions[index]);
                }
            }
            MethodVisitor visitor = super.visitMethod(
                    access,
                    names.mapMethod(className, name, descriptor),
                    names.mapDesc(descriptor),
                    Signatures.mapClassOrMethodSignature(signature, names),
                    mappedExceptions);
            if (visitor == null) {
                return null;
            }
            return new MethodRewriter(visitor);
        }
    }

    /** 方法体与注解里的全部改写点。 */
    private final class MethodRewriter extends MethodVisitor {

        private MethodRewriter(MethodVisitor delegate) {
            super(Opcodes.ASM9, delegate);
        }

        @Override
        public AnnotationVisitor visitAnnotationDefault() {
            return annotation(super.visitAnnotationDefault());
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            return annotation(super.visitAnnotation(names.mapDesc(descriptor), visible));
        }

        @Override
        public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
            return annotation(super.visitTypeAnnotation(typeRef, typePath, names.mapDesc(descriptor), visible));
        }

        @Override
        public AnnotationVisitor visitParameterAnnotation(int parameter, String descriptor, boolean visible) {
            return annotation(super.visitParameterAnnotation(parameter, names.mapDesc(descriptor), visible));
        }

        @Override
        public AnnotationVisitor visitInsnAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
            return annotation(super.visitInsnAnnotation(typeRef, typePath, names.mapDesc(descriptor), visible));
        }

        @Override
        public AnnotationVisitor visitTryCatchAnnotation(
                int typeRef, TypePath typePath, String descriptor, boolean visible) {
            return annotation(super.visitTryCatchAnnotation(typeRef, typePath, names.mapDesc(descriptor), visible));
        }

        @Override
        public AnnotationVisitor visitLocalVariableAnnotation(
                int typeRef,
                TypePath typePath,
                Label[] start,
                Label[] end,
                int[] index,
                String descriptor,
                boolean visible) {
            return annotation(super.visitLocalVariableAnnotation(
                    typeRef, typePath, start, end, index, names.mapDesc(descriptor), visible));
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            // 数组类型在这里也可能是描述符（例如 ANEWARRAY 的操作数恒为元素类型的内部名，但 CHECKCAST 可以是数组）。
            super.visitTypeInsn(opcode, type.startsWith("[") ? names.mapDesc(type) : names.mapClass(type));
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            super.visitFieldInsn(
                    opcode,
                    mapOwner(owner),
                    names.mapField(owner, name, descriptor),
                    names.mapDesc(descriptor));
        }

        @Override
        public void visitMethodInsn(
                int opcode, String owner, String name, String descriptor, boolean isInterface) {
            super.visitMethodInsn(
                    opcode,
                    mapOwner(owner),
                    names.mapMethod(owner, name, descriptor),
                    names.mapDesc(descriptor),
                    isInterface);
        }

        /**
         * {@code INVOKEVIRTUAL [Lxxx;.clone()} 这类调用的 owner 是**数组描述符**而不是内部名：
         * 直接当类名查表会原样留下混淆名，栈上的数组类型与之不符，校验期就是 {@code VerifyError}。
         */
        private String mapOwner(String owner) {
            return owner.startsWith("[") ? names.mapDesc(owner) : names.mapClass(owner);
        }

        @Override
        public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrap, Object... arguments) {
            Object[] mapped = new Object[arguments.length];
            for (int index = 0; index < arguments.length; index++) {
                mapped[index] = remapValue(arguments[index]);
            }
            String mappedDescriptor = names.mapDesc(descriptor);
            super.visitInvokeDynamicInsn(
                    samName(name, descriptor, bootstrap, arguments),
                    mappedDescriptor,
                    remapHandle(bootstrap),
                    mapped);
        }

        /**
         * lambda 的调用点里，{@code name} 就是**SAM 方法名**，必须按「它实现的那个接口」查映射。
         *
         * <p>按宿主类查是错的：同一个混淆名 {@code a} 与同一个描述符，在 {@code ajo} 名下是
         * {@code method_45188}，在 {@code ala} 名下是 {@code method_14486}——那是两个方法，
         * 拿错一个就等于让 lambda 类实现一个不存在的方法，调用方按改名后的方法名去调，
         * 得到 {@code AbstractMethodError}。接口从哪儿来：{@code descriptor} 的返回类型。
         *
         * <p><b>只对 {@code LambdaMetafactory} 这样做。</b>其它引导方法（自定义 indy、
         * {@code StringConcatFactory}）里的 {@code name} 不是成员名，改了就是造假；
         * 这条「不动」是判据，不是漏改。
         */
        private String samName(String name, String descriptor, Handle bootstrap, Object... arguments) {
            if (!LAMBDA_METAFACTORY.equals(bootstrap.getOwner())) {
                return name;
            }
            String rawInterface = Type.getReturnType(descriptor).getInternalName();
            // args[0] 是 SAM 的方法类型（擦除后），用它查表——indy 自己的描述符描述的是调用点，不是 SAM。
            String samDescriptor = arguments.length > 0 && arguments[0] instanceof Type type && type.getSort() == Type.METHOD
                    ? type.getDescriptor()
                    : descriptor;
            return names.mapMethod(rawInterface, name, samDescriptor);
        }

        @Override
        public void visitLdcInsn(Object value) {
            super.visitLdcInsn(remapValue(value));
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int dimensions) {
            super.visitMultiANewArrayInsn(names.mapDesc(descriptor), dimensions);
        }

        @Override
        public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
            super.visitTryCatchBlock(start, end, handler, type == null ? null : names.mapClass(type));
        }

        @Override
        public void visitLocalVariable(
                String name, String descriptor, String signature, Label start, Label end, int index) {
            super.visitLocalVariable(name, names.mapDesc(descriptor), null, start, end, index);
        }

        @Override
        public void visitFrame(int type, int numLocal, Object[] local, int numStack, Object[] stack) {
            super.visitFrame(type, numLocal, remapFrame(local), numStack, remapFrame(stack));
        }
    }

    /** {@code StackMapTable} 里的 Object 项要么是内部名，要么是数组描述符；两种都翻译，其余原样。 */
    @dev.unimute.check.ExplicitAbstain(clause = "CLS-004", reason = "entries 为 null 表示这一帧没有该栏（locals 或 stack），ASM 用 null 表达「无」，原样传回即可")
    private Object[] remapFrame(Object[] entries) {
        if (entries == null) {
            return null;
        }
        Object[] mapped = new Object[entries.length];
        for (int index = 0; index < entries.length; index++) {
            Object entry = entries[index];
            if (entry instanceof String text) {
                mapped[index] = text.startsWith("[") ? names.mapDesc(text) : names.mapClass(text);
            } else {
                mapped[index] = entry;
            }
        }
        return mapped;
    }

    private Object remapValue(Object value) {
        if (value instanceof Type type) {
            return Type.getType(names.mapDesc(type.getDescriptor()));
        }
        if (value instanceof Handle handle) {
            return remapHandle(handle);
        }
        if (value instanceof ConstantDynamic dynamic) {
            Object[] mappedArguments = new Object[dynamic.getBootstrapMethodArgumentCount()];
            for (int index = 0; index < mappedArguments.length; index++) {
                mappedArguments[index] = remapValue(dynamic.getBootstrapMethodArgument(index));
            }
            return new ConstantDynamic(
                    dynamic.getName(),
                    names.mapDesc(dynamic.getDescriptor()),
                    remapHandle(dynamic.getBootstrapMethod()),
                    mappedArguments);
        }
        return value;
    }

    private Handle remapHandle(Handle handle) {
        String descriptor = handle.getDesc();
        int tag = handle.getTag();
        boolean field = tag == Opcodes.H_GETFIELD
                || tag == Opcodes.H_GETSTATIC
                || tag == Opcodes.H_PUTFIELD
                || tag == Opcodes.H_PUTSTATIC;
        String name = field
                ? names.mapField(handle.getOwner(), handle.getName(), descriptor)
                : names.mapMethod(handle.getOwner(), handle.getName(), descriptor);
        return new Handle(
                tag, names.mapClass(handle.getOwner()), name, names.mapDesc(descriptor), handle.isInterface());
    }

    @dev.unimute.check.ExplicitAbstain(clause = "CLS-004", reason = "delegate 为 null 表示调用方不需要注解回调（ASM 约定），缺失是合法形态，注解本身仍在字节里")
    private AnnotationVisitor annotation(AnnotationVisitor delegate) {
        if (delegate == null) {
            return null;
        }
        return new AnnotationVisitor(Opcodes.ASM9, delegate) {
            @Override
            public void visit(String name, Object value) {
                super.visit(name, remapValue(value));
            }

            @Override
            public void visitEnum(String name, String descriptor, String value) {
                super.visitEnum(name, names.mapDesc(descriptor), value);
            }

            @Override
            public AnnotationVisitor visitAnnotation(String name, String descriptor) {
                return annotation(super.visitAnnotation(name, names.mapDesc(descriptor)));
            }

            @Override
            public AnnotationVisitor visitArray(String name) {
                return annotation(super.visitArray(name));
            }
        };
    }

}
