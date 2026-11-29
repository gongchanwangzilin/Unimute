package dev.unimute.inject.upstream;

import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.objectweb.asm.Opcodes;

/**
 * 宿主类形状：每个形状只承载一种「上游注入点会命中什么」，别的成分一概不加。
 *
 * <p>目标类固定叫 {@code bench.Target}（与仓内既有夹具同名，便于对照），桩类 {@code bench.Sink} /
 * {@code bench.Widget} 各只放被注入的那一个成员。三个桩的字节码对所有用例相同，因此任一用例的差异都只能来自
 * 自己那条注解与目标方法，而不是夹具里换了别的东西。
 */
final class Hosts {

    static final String TARGET = "bench.Target";
    static final String TARGET_INTERNAL = "bench/Target";
    static final String SINK = "bench.Sink";
    static final String SINK_INTERNAL = "bench/Sink";
    static final String WIDGET = "bench.Widget";
    static final String WIDGET_INTERNAL = "bench/Widget";

    private Hosts() {}

    /** 桩类：静态调用、实例调用、被构造的类型。 */
    static Map<String, byte[]> stubs() {
        byte[] sink = TransformFixtures.classFile(SINK, "java/lang/Object", List.of(), List.of(
                new TransformFixtures.MethodSpec("step", "()V",
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, TransformFixtures.EMPTY_VOID),
                new TransformFixtures.MethodSpec("num", "()I",
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, MixinBytes.defaultReturn("()I")),
                new TransformFixtures.MethodSpec("mix", "(II)V",
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, TransformFixtures.EMPTY_VOID),
                new TransformFixtures.MethodSpec("ping", "(I)I",
                        Opcodes.ACC_PUBLIC, MixinBytes.defaultReturn("(I)I"))));
        byte[] widget = TransformFixtures.classFile(WIDGET, "java/lang/Object", List.of(), List.of(
                new TransformFixtures.MethodSpec("<init>", "()V", Opcodes.ACC_PUBLIC,
                        visitor -> {
                            visitor.visitVarInsn(Opcodes.ALOAD, 0);
                            visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V",
                                    false);
                            visitor.visitInsn(Opcodes.RETURN);
                        })));
        Map<String, byte[]> stubs = new TreeMap<>();
        stubs.put(SINK_INTERNAL, sink);
        stubs.put(WIDGET_INTERNAL, widget);
        return stubs;
    }

    /** 目标类 + 两个桩类，外加一条静态字段 {@code value:I}（FIELD 注入点的靶子）。 */
    static Map<String, byte[]> with(byte[] target) {
        Map<String, byte[]> hosts = new TreeMap<>(stubs());
        hosts.put(TARGET_INTERNAL, target);
        return hosts;
    }

    /** 目标类只有一个方法，方法体由调用方给出。 */
    static byte[] target(String member, TransformFixtures.Body body) {
        int parenthesis = member.indexOf('(');
        return TransformFixtures.classFile(TARGET, "java/lang/Object",
                List.of(new TransformFixtures.FieldSpec("value", "I",
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC)),
                List.of(new TransformFixtures.MethodSpec(member.substring(0, parenthesis),
                        member.substring(parenthesis),
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, body)));
    }

    /** 非静态目标方法：实例处理器与 {@code this} 相关的形态要用它。 */
    static byte[] instanceTarget(String member, TransformFixtures.Body body) {
        int parenthesis = member.indexOf('(');
        return TransformFixtures.classFile(TARGET, "java/lang/Object",
                List.of(new TransformFixtures.FieldSpec("value", "I",
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC)),
                List.of(new TransformFixtures.MethodSpec(member.substring(0, parenthesis),
                        member.substring(parenthesis),
                        Opcodes.ACC_PUBLIC, body)));
    }

    /** 一条 {@code LocalVariableTable} 条目：{@code @ModifyVariable} 的 {@code ordinal}/{@code name} 判别器要用。 */
    record Local(String name, String descriptor, int index) {}

    /**
     * 带 {@code LocalVariableTable} 的目标方法。
     *
     * <p>真实 1.20.1 客户端类带这张表（编译时未去掉调试信息），{@code @ModifyVariable} 的 {@code ordinal}
     * 判别器与「槽位是不是方法形参」都必须靠它。没有这张表的合成类会让 {@code ordinal} 用例由夹具的缺陷
     * 而不是我们的能力决定，因此这里专门造带表的形状。
     */
    static byte[] targetWithLocals(String member, List<Local> locals, TransformFixtures.Body body) {
        int parenthesis = member.indexOf('(');
        org.objectweb.asm.ClassWriter writer =
                new org.objectweb.asm.ClassWriter(org.objectweb.asm.ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, TARGET_INTERNAL, null,
                "java/lang/Object", null);
        org.objectweb.asm.FieldVisitor field = writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "value", "I", null, null);
        field.visitEnd();
        org.objectweb.asm.MethodVisitor visitor = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                member.substring(0, parenthesis), member.substring(parenthesis), null, null);
        visitor.visitCode();
        org.objectweb.asm.Label start = new org.objectweb.asm.Label();
        visitor.visitLabel(start);
        body.write(visitor);
        org.objectweb.asm.Label end = new org.objectweb.asm.Label();
        visitor.visitLabel(end);
        for (Local local : locals) {
            visitor.visitLocalVariable(local.name(), local.descriptor(), null, start, end, local.index());
        }
        visitor.visitMaxs(0, 0);
        visitor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 三条相同的静态调用，末尾 {@code RETURN}：区分「全部命中」与「只取第一条」的最小形状。 */
    static final TransformFixtures.Body THREE_CALLS = visitor -> {
        for (int index = 0; index < 3; index++) {
            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK_INTERNAL, "step", "()V", false);
        }
        visitor.visitInsn(Opcodes.RETURN);
    };

    /** 一条静态调用，末尾 {@code RETURN}。 */
    static final TransformFixtures.Body ONE_CALL = visitor -> {
        visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK_INTERNAL, "step", "()V", false);
        visitor.visitInsn(Opcodes.RETURN);
    };

    /**
     * 两个分支各一条 {@code IRETURN}，描述符 {@code ()I}：RETURN 注入点要命中两处，TAIL 只命中最后一处。
     *
     * <p>不用 {@link TransformFixtures#TWO_RETURNS}：那一份的方法体读槽 1，方法描述符却是 {@code (Z)I}，
     * 合成出来的字节码只有槽 0 有效——校验器会把它判成坏字节码，于是用例测的会变成「我们的校验器尽责」。
     */
    static final TransformFixtures.Body TWO_RETURNS = visitor -> {
        org.objectweb.asm.Label otherwise = new org.objectweb.asm.Label();
        visitor.visitInsn(Opcodes.ICONST_0);
        visitor.visitJumpInsn(Opcodes.IFEQ, otherwise);
        visitor.visitInsn(Opcodes.ICONST_1);
        visitor.visitInsn(Opcodes.IRETURN);
        visitor.visitLabel(otherwise);
        visitor.visitInsn(Opcodes.ICONST_0);
        visitor.visitInsn(Opcodes.IRETURN);
    };

    /** 读静态字段 {@code bench/Target.value:I} 后丢弃。 */
    static final TransformFixtures.Body FIELD_READ = visitor -> {
        visitor.visitFieldInsn(Opcodes.GETSTATIC, TARGET_INTERNAL, "value", "I");
        visitor.visitInsn(Opcodes.POP);
        visitor.visitInsn(Opcodes.RETURN);
    };

    /** 写静态字段 {@code bench/Target.value:I}。 */
    static final TransformFixtures.Body FIELD_WRITE = visitor -> {
        visitor.visitInsn(Opcodes.ICONST_1);
        visitor.visitFieldInsn(Opcodes.PUTSTATIC, TARGET_INTERNAL, "value", "I");
        visitor.visitInsn(Opcodes.RETURN);
    };

    /** {@code new bench.Widget()} 后丢弃：NEW 注入点的靶子。 */
    static final TransformFixtures.Body NEW_WIDGET = visitor -> {
        visitor.visitTypeInsn(Opcodes.NEW, WIDGET_INTERNAL);
        visitor.visitInsn(Opcodes.DUP);
        visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, WIDGET_INTERNAL, "<init>", "()V", false);
        visitor.visitInsn(Opcodes.POP);
        visitor.visitInsn(Opcodes.RETURN);
    };

    /** {@code x = 1;}：写回形参槽 0 的 {@code ISTORE}——{@code ordinal} 判别器的靶子。 */
    static final TransformFixtures.Body STORE_PARAM = visitor -> {
        visitor.visitInsn(Opcodes.ICONST_1);
        visitor.visitVarInsn(Opcodes.ISTORE, 0);
        visitor.visitInsn(Opcodes.RETURN);
    };

    /** {@code int x = 1;}：一条 {@code ISTORE}，STORE 注入点的靶子。 */
    static final TransformFixtures.Body STORE_LOCAL = visitor -> {
        visitor.visitInsn(Opcodes.ICONST_1);
        visitor.visitVarInsn(Opcodes.ISTORE, 1);
        visitor.visitInsn(Opcodes.RETURN);
    };

    /** {@code int y = x;}：一条 {@code ILOAD}，LOAD 注入点的靶子。 */
    static final TransformFixtures.Body LOAD_LOCAL = visitor -> {
        visitor.visitVarInsn(Opcodes.ILOAD, 1);
        visitor.visitInsn(Opcodes.POP);
        visitor.visitInsn(Opcodes.RETURN);
    };

    /** 一个条件跳转：JUMP 注入点的靶子。 */
    static final TransformFixtures.Body JUMP = visitor -> {
        org.objectweb.asm.Label done = new org.objectweb.asm.Label();
        visitor.visitVarInsn(Opcodes.ILOAD, 1);
        visitor.visitJumpInsn(Opcodes.IFEQ, done);
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitLabel(done);
        visitor.visitInsn(Opcodes.RETURN);
    };

    /** 一个字符串常量：CONSTANT 注入点的靶子。 */
    static final TransformFixtures.Body CONSTANT = visitor -> {
        visitor.visitLdcInsn("unimute");
        visitor.visitInsn(Opcodes.POP);
        visitor.visitInsn(Opcodes.RETURN);
    };

    /** {@code int x = Sink.num();}：一条「调用后写回」的指令对，INVOKE_ASSIGN 的靶子。 */
    static final TransformFixtures.Body INVOKE_ASSIGN = visitor -> {
        visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK_INTERNAL, "num", "()I", false);
        visitor.visitVarInsn(Opcodes.ISTORE, 1);
        visitor.visitInsn(Opcodes.RETURN);
    };

    /** {@code Sink.mix(1, 2);}：两个 int 实参，ModifyArg 的靶子。 */
    static final TransformFixtures.Body MIX_CALL = visitor -> {
        visitor.visitInsn(Opcodes.ICONST_1);
        visitor.visitInsn(Opcodes.ICONST_2);
        visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK_INTERNAL, "mix", "(II)V", false);
        visitor.visitInsn(Opcodes.RETURN);
    };

    /** 实例调用 {@code sink.ping(1)}：Redirect 实例形态的靶子，描述符 {@code (Lbench/Sink;)I}。 */
    static final TransformFixtures.Body PING_CALL = visitor -> {
        visitor.visitVarInsn(Opcodes.ALOAD, 0);
        visitor.visitInsn(Opcodes.ICONST_1);
        visitor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, SINK_INTERNAL, "ping", "(I)I", false);
        visitor.visitInsn(Opcodes.POP);
        visitor.visitInsn(Opcodes.RETURN);
    };

    /** 一条静态调用 {@code Sink.step()}：Redirect 静态形态的靶子。 */
    static final TransformFixtures.Body STEP_CALL = ONE_CALL;

    /**
     * {@code Sink.num();} 丢弃返回值：{@code @Overwrite} 的替换体。
     *
     * <p>用它当替换体，是为了让「方法体到底换没换」在字节码里可数：原方法体调 {@code step()}，替换体调 {@code num()}，
     * 两者互不相同，于是「先合并后注入」与「先注入后合并」给出的指令序列不可能撞成一样。
     */
    static final TransformFixtures.Body NUM_CALL = visitor -> {
        visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK_INTERNAL, "num", "()I", false);
        visitor.visitInsn(Opcodes.POP);
        visitor.visitInsn(Opcodes.RETURN);
    };
}
