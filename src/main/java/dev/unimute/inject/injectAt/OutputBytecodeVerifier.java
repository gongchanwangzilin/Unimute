package dev.unimute.inject.injectAt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.SimpleVerifier;

/**
 * 改写后的字节码在交给类加载器<b>之前</b>过一遍 ASM 的分析式校验。
 *
 * <p>为什么必须在 define 之前：改写坏了（临时槽踩到目标方法自己的局部变量、处理器形参多压了一位、栈帧与
 * 插入点不符）在 JVM 里的表现是 {@code java.lang.VerifyError}，而首帧指向的恰恰是模组的处理器方法或我们合成
 * 的成员——看日志的人分不清这是模组的错还是我们的错。带码拒绝之后，这一条会进「本次加载我们放弃了什么」，
 * 玩家知道自己少了一个功能、也知道是谁的问题。
 *
 * <p>这是 {@link StackSpill} 那类槽位分配的长期哨兵：今天「0 份验不过」是这条判据在起作用的结果，明天谁改
 * 坏了槽位，下一次启动就会带着类名与第一处失败的行说出来。第一天上这条闸门就在 BadOptimizations 上抓到
 * 11 条真缺陷（{@code @Overwrite} 抽象方法时「转存原体」写出了一个没有返回的合成方法）。
 *
 * <p>类型判定用类表（宿主 + 库 + 制品）而不是反射：类表里的类不必真的被 define，也不会因为某个祖先不在
 * 这份表里而让校验器自己抛 {@code NoClassDefFoundError}。真取不到的类型一律当作「判不了」拒绝，不猜。
 *
 * <p><b>依赖声明（垫片类型不在类表里）。</b>{@link ClassTableLoader} 的父加载器是
 * {@code OutputBytecodeVerifier.class.getClassLoader()}，也就是加载器自己——我们的
 * {@code org/spongepowered/**} 垫片（{@code CallbackInfo}/{@code CallbackInfoReturnable} …）由它解析，
 * <b>不进</b> {@code InjectionEngine.Targets} 的类表。这条依赖由装配点
 * {@code host/InjectionWiring.java:568} 决定（只喂 {@code hostClasses} + {@code modClasses}）。
 * <b>若将来把校验器搬进独立加载器，必须显式把垫片字节喂进类表</b>，否则每个带 ci 的注入点都会落
 * {@code INJECTION_OUTPUT_UNVERIFIABLE_TYPE_ABSENT}——那时它说的是「类表缺字节」，不是「改写坏了」。
 */
public final class OutputBytecodeVerifier {

    /**
     * 一处校验失败。
     *
     * @param rejection 已构造好的拒绝记录：类名、成员、原因都在里面，detail 带「类名 + 方法 + 第几条指令」
     */
    public record Failure(TransformRejection rejection) {

        public Failure {
            Objects.requireNonNull(rejection, "failure.rejection");
        }

        /** 人可读的一行：类名 + 方法 + 第几条指令 + 原因，缺一样这条码就等于没说。 */
        public String describe() {
            return rejection.reason();
        }
    }

    private final ClassLoader loader;

    private OutputBytecodeVerifier(Map<String, byte[]> classTable) {
        this.loader = new ClassTableLoader(classTable, OutputBytecodeVerifier.class.getClassLoader());
    }

    /** 建一个校验器；同一个类表应当只建一个，内部的类加载器会缓存已解析的类型。 */
    public static OutputBytecodeVerifier of(Map<String, byte[]> classTable) {
        Objects.requireNonNull(classTable, "classTable");
        return new OutputBytecodeVerifier(classTable);
    }

    /**
     * 校验一份改写后的字节码。
     *
     * @return 空表示这份字节码能交给 JVM；有值则是第一处失败
     */
    public Optional<Failure> verify(byte[] classBytes) {
        Objects.requireNonNull(classBytes, "classBytes");
        ClassNode node = new ClassNode();
        try {
            new ClassReader(classBytes).accept(node, 0);
        } catch (RuntimeException malformed) {
            return Optional.of(refuseOutput("<unreadable>", "<class>", -1,
                    "改写后的字节码连解析都过不去: " + Failures.messageOf(malformed)));
        }
        Type currentType = Type.getObjectType(node.name);
        Type superType = node.superName == null ? null : Type.getObjectType(node.superName);
        List<Type> interfaces = new ArrayList<>();
        for (String implemented : node.interfaces) {
            interfaces.add(Type.getObjectType(implemented));
        }
        boolean isInterface = (node.access & Opcodes.ACC_INTERFACE) != 0;
        for (MethodNode method : node.methods) {
            SimpleVerifier interpreter = new SimpleVerifier(currentType, superType, interfaces, isInterface);
            interpreter.setClassLoader(loader);
            try {
                new Analyzer<>(interpreter).analyze(node.name, method);
            } catch (AnalyzerException failed) {
                String message = Failures.messageOf(failed);
                int index = instructionOf(message);
                // 行上必须带**那一条指令本身**：只说「第 N 条指令出错了」，下一次读这条记录的人还得
                // 自己把改写后的类读出来数到第 N 条，而那一刻他手里只有台账。指令原文 + 分析器的原文
                // 一起给，才让「我们改坏了」这件事自己说出来。
                String instruction = describeInstruction(method, index);
                return Optional.of(refuseOutput(node.name, method.name + method.desc, index,
                        firstLine(message) + (instruction.isEmpty() ? "" : "；该处指令=" + instruction)));
            } catch (RuntimeException | LinkageError unresolved) {
                return Optional.of(refuseOutput(node.name, method.name + method.desc, -1,
                        "校验器在这个方法上判不了（类型取不到）：" + firstLine(unresolved.toString())
                                + "；判不了就不放行"));
            }
        }
        return Optional.empty();
    }

    private static Failure refuseOutput(String className, String member, int instruction, String reason) {
        String where = instruction < 0
                ? className + "#" + member
                : className + "#" + member + " 第 " + instruction + " 条指令";
        return new Failure(new TransformRejection(TransformRejectionCode.INJECT_OUTPUT_BYTECODE_INVALID,
                className, member, "<output>", where + " —— " + reason));
    }

    /**
     * 第 {@code index} 条指令的原文：操作码 + 它操作的东西（调用/字段的 owner.name+descriptor、
     * 类型指令的类型、变量指令的槽位）。
     *
     * <p>取不到就给空串，不写「未知指令」——那会让人以为我们查过。
     */
    private static String describeInstruction(MethodNode method, int index) {
        if (index < 0 || index >= method.instructions.size()) {
            return "";
        }
        AbstractInsnNode instruction = method.instructions.get(index);
        if (instruction instanceof MethodInsnNode call) {
            return "INVOKE " + call.owner + "." + call.name + call.desc;
        }
        if (instruction instanceof FieldInsnNode field) {
            return "FIELD " + field.owner + "." + field.name + " " + field.desc;
        }
        if (instruction instanceof TypeInsnNode type) {
            return "TYPE " + type.getOpcode() + " " + type.desc;
        }
        if (instruction instanceof VarInsnNode variable) {
            return "VAR " + variable.getOpcode() + " slot=" + variable.var;
        }
        if (instruction instanceof IntInsnNode integer) {
            return "INT " + integer.getOpcode() + " " + integer.operand;
        }
        return "OPCODE " + instruction.getOpcode();
    }

    /** {@code Analyzer} 的报错形如 {@code Error at instruction 25: …}；取不到序号返回 -1。 */
    private static int instructionOf(String message) {
        String marker = "Error at instruction ";
        int start = message.indexOf(marker);
        if (start < 0) {
            return -1;
        }
        int index = start + marker.length();
        int value = 0;
        int digits = 0;
        while (index + digits < message.length() && digits < 9) {
            char digit = message.charAt(index + digits);
            if (digit < '0' || digit > '9') {
                break;
            }
            value = value * 10 + (digit - '0');
            digits++;
        }
        return digits == 0 ? -1 : value;
    }

    private static String firstLine(String text) {
        String single = text.replace('\r', ' ').replace('\n', ' ').trim();
        return single.length() <= 300 ? single : single.substring(0, 300) + "…";
    }

    /**
     * 只认类表与平台类的加载器：类表里的类按需 define，取不到就抛 {@link ClassNotFoundException}，
     * 由调用方记成「判不了」而不是编一个父类。
     */
    private static final class ClassTableLoader extends ClassLoader {

        private final Map<String, byte[]> classTable;

        private ClassTableLoader(Map<String, byte[]> classTable, ClassLoader parent) {
            super("unimute-output-verifier", parent);
            this.classTable = classTable;
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] bytes = classTable.get(name.replace('.', '/'));
            if (bytes == null) {
                throw new ClassNotFoundException(name + " 不在类表里");
            }
            return defineClass(name, bytes, 0, bytes.length);
        }
    }
}
