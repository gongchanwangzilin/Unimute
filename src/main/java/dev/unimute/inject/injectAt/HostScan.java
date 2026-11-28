package dev.unimute.inject.injectAt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 宿主类的一次只读扫描：每个方法有几条 return、对哪些被盯住的调用命中了几次、命中指令各是什么。
 *
 * <p>变换要先判定"能不能全部写进去"，再决定"要不要写"。判定需要的事实（方法在不在、return 有几条、
 * 目标调用命中几处）都在这里一次读完；写入阶段只按这些事实落指令，不在写入过程中做第二次判断——
 * 否则一次读错就会变成半途而废的类。
 *
 * <p>调用键与 {@link AtTarget#describe()} 同一形态（{@code L<owner>;<name><descriptor>}），计划侧与
 * 字节码侧因此不需要再写一层映射。
 */
public final class HostScan {

    /**
     * 一个方法的事实。
     *
     * @param returnCount  {@code IRETURN..RETURN} 的条数
     * @param invocations  被盯住的调用 → 各次命中的 opcode（按指令顺序）
     */
    public record MethodFacts(int returnCount, Map<String, List<Integer>> invocations) {

        public MethodFacts {
            invocations = Map.copyOf(invocations);
        }

        /** 对该调用目标的命中次数。 */
        public int invoked(String targetKey) {
            return invocations.getOrDefault(targetKey, List.of()).size();
        }

        /** 该调用目标各次命中的 opcode；下标与命中顺序一致。 */
        public List<Integer> opcodes(String targetKey) {
            return invocations.getOrDefault(targetKey, List.of());
        }
    }

    private final String className;
    private final Map<String, MethodFacts> methods;

    private HostScan(String className, Map<String, MethodFacts> methods) {
        this.className = className;
        this.methods = Collections.unmodifiableMap(methods);
    }

    /**
     * 扫一遍类字节码。
     *
     * @param reader        已建好的 {@link ClassReader}
     * @param invokeTargets 要计数的调用目标，形如 {@link AtTarget#describe()}；
     *                      不在集合里的调用一律不计数，扫描结果与类里还有多少别的调用无关
     */
    public static HostScan of(ClassReader reader, Set<String> invokeTargets) {
        Objects.requireNonNull(reader, "reader");
        Objects.requireNonNull(invokeTargets, "invokeTargets");
        Map<String, MethodFacts> methods = new TreeMap<>();
        reader.accept(
                new ClassScanner(Set.copyOf(invokeTargets), methods),
                ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return new HostScan(reader.getClassName(), methods);
    }

    /** 宿主类内部名。 */
    public String internalName() {
        return className;
    }

    /** 宿主类点分二进制名。 */
    public String className() {
        return className.replace('/', '.');
    }

    /** 这个 {@code name+descriptor} 的方法在不在；空表示类里没有声明它。 */
    public Optional<MethodFacts> method(String name, String descriptor) {
        return Optional.ofNullable(methods.get(name + descriptor));
    }

    private static final class ClassScanner extends ClassVisitor {

        private final Set<String> invokeTargets;
        private final Map<String, MethodFacts> sink;

        private ClassScanner(Set<String> invokeTargets, Map<String, MethodFacts> sink) {
            super(Opcodes.ASM9);
            this.invokeTargets = invokeTargets;
            this.sink = sink;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            return new MethodScanner(invokeTargets, sink, name + descriptor);
        }
    }

    private static final class MethodScanner extends MethodVisitor {

        private final Set<String> invokeTargets;
        private final Map<String, MethodFacts> sink;
        private final String member;
        private final Map<String, List<Integer>> invocations = new TreeMap<>();
        private int returnCount;

        private MethodScanner(Set<String> invokeTargets, Map<String, MethodFacts> sink, String member) {
            super(Opcodes.ASM9);
            this.invokeTargets = invokeTargets;
            this.sink = sink;
            this.member = member;
        }

        @Override
        public void visitInsn(int opcode) {
            if (opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN) {
                returnCount++;
            }
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            String key = "L" + owner + ";" + name + descriptor;
            if (invokeTargets.contains(key)) {
                invocations.computeIfAbsent(key, unused -> new ArrayList<>()).add(opcode);
            }
        }

        @Override
        public void visitEnd() {
            Map<String, List<Integer>> copied = new TreeMap<>();
            for (Map.Entry<String, List<Integer>> entry : invocations.entrySet()) {
                copied.put(entry.getKey(), List.copyOf(entry.getValue()));
            }
            sink.put(member, new MethodFacts(returnCount, copied));
        }
    }
}
