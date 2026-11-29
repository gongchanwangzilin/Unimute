package dev.unimute.inject.injectAt;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.InjectionPoint;
import dev.unimute.inject.SourceRef;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 用 ASM 合成宿主、处理器与桩类，供字节码变换用例使用。
 *
 * <p>不引入真实的 Minecraft / Mixin 制品：变换读的是指令与注解描述符，测试只要能写出这些事实就够了。
 * 合成类的构造用 {@code COMPUTE_FRAMES}，这样带分支的方法体也有合法栈帧，可以被真正加载执行。
 */
public final class TransformFixtures {

    public static final String HOST = "bench.Host";
    public static final String HANDLER = "bench.Handler";
    public static final String RENDER_SYSTEM = "com/mojang/blaze3d/systems/RenderSystem";

    /** 渲染组里出现 10 次的那条重定向目标：非 MC 包、无参、返回 boolean。 */
    public static final String RENDER_GATE = "L" + RENDER_SYSTEM + ";isOnRenderThread()Z";

    private TransformFixtures() {}

    /** 一个方法：名称、描述符、访问标志与写入指令体的回调。 */
    public record MethodSpec(String name, String descriptor, int access, Body body) {}

    /** 一个字段。 */
    public record FieldSpec(String name, String descriptor, int access) {}

    /** 指令体写入器。 */
    public interface Body {
        void write(MethodVisitor visitor);
    }

    /** 空 void 方法：只有一条 {@code RETURN}。 */
    public static final Body EMPTY_VOID = visitor -> visitor.visitInsn(Opcodes.RETURN);

    /** 两个分支各一条 {@code IRETURN}，描述符 {@code (Z)I}。 */
    public static final Body TWO_RETURNS = visitor -> {
        org.objectweb.asm.Label otherwise = new org.objectweb.asm.Label();
        visitor.visitVarInsn(Opcodes.ILOAD, 1);
        visitor.visitJumpInsn(Opcodes.IFEQ, otherwise);
        visitor.visitInsn(Opcodes.ICONST_1);
        visitor.visitInsn(Opcodes.IRETURN);
        visitor.visitLabel(otherwise);
        visitor.visitInsn(Opcodes.ICONST_0);
        visitor.visitInsn(Opcodes.IRETURN);
    };

    /** n 次静态调用 {@code bench/Clock.tick()V}，然后 {@code RETURN}。 */
    public static Body repeatedCalls(String owner, String name, String descriptor, int times) {
        return visitor -> {
            for (int index = 0; index < times; index++) {
                visitor.visitMethodInsn(Opcodes.INVOKESTATIC, owner, name, descriptor, false);
            }
            visitor.visitInsn(Opcodes.RETURN);
        };
    }

    /** n 次 {@code renderSystem.isOnRenderThread()}，丢弃结果，最后返回 {@code true}；描述符 {@code (LRenderSystem;)Z}。 */
    public static Body renderGate(int occurrences) {
        return visitor -> {
            for (int index = 0; index < occurrences; index++) {
                visitor.visitVarInsn(Opcodes.ALOAD, 0);
                visitor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, RENDER_SYSTEM, "isOnRenderThread", "()Z", false);
                visitor.visitInsn(Opcodes.POP);
            }
            visitor.visitInsn(Opcodes.ICONST_1);
            visitor.visitInsn(Opcodes.IRETURN);
        };
    }

    /** 合成一个类；方法体按规范描述符写默认返回值。 */
    public static byte[] classFile(String className, String superName, List<FieldSpec> fields, List<MethodSpec> methods) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, className.replace('.', '/'), null, superName, null);
        for (FieldSpec field : fields) {
            FieldVisitor visitor = writer.visitField(field.access(), field.name(), field.descriptor(), null, null);
            visitor.visitEnd();
        }
        for (MethodSpec method : methods) {
            MethodVisitor visitor =
                    writer.visitMethod(method.access(), method.name(), method.descriptor(), null, null);
            visitor.visitCode();
            method.body().write(visitor);
            visitor.visitMaxs(0, 0);
            visitor.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 合成宿主类 {@code bench.Host}，只声明一个方法。 */
    public static byte[] host(String methodName, String descriptor, Body body) {
        return classFile(HOST, "java/lang/Object", List.of(),
                List.of(new MethodSpec(methodName, descriptor, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, body)));
    }

    /** 合成处理器类 {@code bench.Handler}：每个成员都是 public static，方法体返回该描述符的默认值。 */
    public static byte[] handlerClass(String className, String... members) {
        return handlerClass(className, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, members);
    }

    /** 合成处理器类，访问标志由调用方给定（例如去掉 {@code static} 造反例）。 */
    public static byte[] handlerClass(String className, int access, String... members) {
        List<MethodSpec> methods = new ArrayList<>();
        for (String member : members) {
            int parenthesis = member.indexOf('(');
            String name = member.substring(0, parenthesis);
            String descriptor = member.substring(parenthesis);
            methods.add(new MethodSpec(name, descriptor, access, defaultReturn(descriptor)));
        }
        return classFile(className, "java/lang/Object", List.of(), methods);
    }

    /** 处理器表：{@code bench.Handler} 一个类。 */
    public static HandlerLookup handlers(byte[] handlerBytes) {
        return HandlerTable.of(Map.of(HANDLER, handlerBytes));
    }

    /** 处理器表：指定类名。 */
    public static HandlerLookup handlers(String className, byte[] handlerBytes) {
        return HandlerTable.of(Map.of(className, handlerBytes));
    }

    /** {@code bench.Host} 上的一条 {@code @Inject} 计划，处理器来自 {@code bench.Handler}。 */
    public static InjectionPlan injectPlan(
            String method, String descriptor, String handler, AtKind atKind, String atTarget, Integer ordinal) {
        return plan(HOST, HANDLER, InjectionKind.INJECT, "@Inject",
                method + descriptor, handler, atKind, atTarget, ordinal);
    }

    /** 指定宿主类与 Mixin 类的 {@code @Inject} 计划；{@code member} 是 {@code name+descriptor}。 */
    public static InjectionPlan injectPlanFor(
            String targetClass,
            String mixinClass,
            String member,
            String handler,
            AtKind atKind,
            String atTarget,
            Integer ordinal) {
        return plan(targetClass, mixinClass, InjectionKind.INJECT, "@Inject", member, handler, atKind, atTarget, ordinal);
    }

    /** {@code bench.Host} 上的一条 {@code @Redirect} 计划，处理器来自 {@code bench.Handler}。 */
    public static InjectionPlan redirectPlan(
            String method, String descriptor, String handler, AtKind atKind, String atTarget, Integer ordinal) {
        return plan(HOST, HANDLER, InjectionKind.REDIRECT, "@Redirect",
                method + descriptor, handler, atKind, atTarget, ordinal);
    }

    /** 指定宿主类与 Mixin 类的 {@code @Redirect} 计划；{@code member} 是 {@code name+descriptor}。 */
    public static InjectionPlan redirectPlanFor(
            String targetClass,
            String mixinClass,
            String member,
            String handler,
            AtKind atKind,
            String atTarget,
            Integer ordinal) {
        return plan(targetClass, mixinClass, InjectionKind.REDIRECT, "@Redirect", member, handler, atKind, atTarget, ordinal);
    }

    private static InjectionPlan plan(
            String targetClass,
            String mixinClass,
            InjectionKind kind,
            String annotation,
            String member,
            String handler,
            AtKind atKind,
            String atTarget,
            Integer ordinal) {
        String[] split = splitMember(member);
        return new InjectionPlan(
                targetClass,
                split[0],
                split[1],
                kind,
                handler,
                Optional.of(new InjectionPoint(
                        atKind,
                        Optional.ofNullable(atTarget),
                        ordinal == null ? OptionalInt.empty() : OptionalInt.of(ordinal))),
                Optional.empty(),
                new SourceRef(mixinClass, annotation, handler));
    }

    private static String[] splitMember(String member) {
        int parenthesis = member.indexOf('(');
        if (parenthesis <= 0) {
            throw new IllegalArgumentException("成员必须是 name+descriptor: " + member);
        }
        return new String[] {member.substring(0, parenthesis), member.substring(parenthesis)};
    }

    /**
     * 把一个方法的指令流读成可断言的文本序列：调用记成 {@code call <owner> <name> <descriptor>}，
     * 其余指令记成 {@code insn <opcode>}。往返验证就靠这份序列逐项对照。
     *
     * @param member 方法成员，{@code name+descriptor}
     */
    public static List<String> steps(byte[] bytes, String member) {
        String[] split = splitMember(member);
        String methodName = split[0];
        String methodDescriptor = split[1];
        List<String> steps = new ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                if (!name.equals(methodName) || !descriptor.equals(methodDescriptor)) {
                    return null;
                }
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitInsn(int opcode) {
                        steps.add("insn " + opcode);
                    }

                    @Override
                    public void visitMethodInsn(
                            int opcode, String owner, String name, String descriptor, boolean isInterface) {
                        steps.add("call " + owner + " " + name + " " + descriptor);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return List.copyOf(steps);
    }

    /** 某个方法里调用某条目标的次数。 */
    public static long calls(byte[] bytes, String member, String owner, String name, String descriptor) {
        String wanted = "call " + owner + " " + name + " " + descriptor;
        return steps(bytes, member).stream().filter(wanted::equals).count();
    }

    private static Body defaultReturn(String descriptor) {
        Type returnType = Type.getReturnType(descriptor);
        return visitor -> {
            switch (returnType.getSort()) {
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
