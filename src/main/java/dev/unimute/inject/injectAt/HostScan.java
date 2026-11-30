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
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 宿主类的一次只读扫描：每个方法的全部指令（带绝对序号与成员键）、return 条数、对哪些被盯住的调用命中了几次。
 *
 * <p>变换要先判定"能不能全部写进去"，再决定"要不要写"。判定需要的事实（方法在不在、return 有几条、
 * 目标调用命中几处、slice 区间从第几条到第几条）都在这里一次读完；写入阶段只按这些事实落指令，
 * 不在写入过程中做第二次判断——否则一次读错就会变成半途而废的类。
 *
 * <p>调用键与 {@link AtTarget#describe()} 同一形态（{@code L<owner>;<name><descriptor>}），
 * 字段键是 {@code L<owner>;<name>:<descriptor>}；计划侧与字节码侧因此不需要再写一层映射。
 */
public final class HostScan {

    /**
     * 方法里的一条指令：绝对序号、opcode，以及 {@code @At} 可以盯住的成员键（无关指令为空串）。
     *
     * @param index  绝对指令序号，从 0 起，不含 label/line/frame 伪指令
     * @param opcode JVM 操作码
     * @param key    调用写成 {@code L<owner>;<name><desc>}，字段写成 {@code L<owner>;<name>:<desc>}，其余为空串
     */
    /**
     * 一条指令。
     *
     * @param index    绝对序号（不含 label/行号/帧）
     * @param opcode   操作码
     * @param key      成员键（调用与字段才有）
     * @param varIndex 局部变量槽号（只有存/取类指令有，其余是 -1）；形参捕获要靠它核对槽有没有被覆盖
     */
    public record Instruction(int index, int opcode, String key, int varIndex,
            java.util.Optional<dev.unimute.inject.ConstantValue> constant) {

        public Instruction {
            if (index < 0) {
                throw new IllegalArgumentException("instruction.index 不能为负");
            }
            Objects.requireNonNull(key, "instruction.key");
            Objects.requireNonNull(constant, "instruction.constant");
        }

        /** 便捷构造：不是常量指令。 */
        Instruction(int index, int opcode, String key, int varIndex) {
            this(index, opcode, key, varIndex, java.util.Optional.empty());
        }


        /** 这条指令是不是把值写进了槽 {@code slot}。 */
        public boolean writesSlot(int slot) {
            boolean store = opcode >= Opcodes.ISTORE && opcode <= Opcodes.ASTORE;
            return store && varIndex == slot;
        }
    }

    /**
     * 局部变量表里的一条记录。
     *
     * <p>{@code startIndex}/{@code endIndex} 是<b>指令序号</b>而不是字节码偏移：LVT 在 class 文件里记的是
     * label 的偏移，而「这个名字在某个落点处还在不在作用域内」是按指令序号问的。换算只在这里做一次，
     * 别让消费方各自把偏移当序号用——那会在区间边界上错一格，而且看不出来。
     *
     * @param name       制品编译时留下的变量名（生产 jar 常常整段没有，见 {@link MethodFacts#hasLocalVariableTable()}）
     * @param descriptor 类型描述符
     * @param slot       槽号
     * @param startIndex 作用域起始指令序号（含）
     * @param endIndex   作用域结束指令序号（不含）
     */
    public record LocalVar(String name, String descriptor, int slot, int startIndex, int endIndex) {

        public LocalVar {
            Objects.requireNonNull(name, "localVar.name");
            Objects.requireNonNull(descriptor, "localVar.descriptor");
            if (startIndex > endIndex) {
                throw new IllegalArgumentException("localVar 作用域起点晚于终点: " + name);
            }
        }

        /** 这个序号落在这条记录的作用域里吗。 */
        public boolean covers(int instructionIndex) {
            return instructionIndex >= startIndex && instructionIndex < endIndex;
        }
    }

    /**
     * 一个方法的事实。
     *
     * @param returnCount  {@code IRETURN..RETURN} 的条数
     * @param invocations  被盯住的调用 → 各次命中的 opcode（按指令顺序）
     * @param instructions 全部指令的绝对序号与成员键，slice 区间就在这上面求值
     * @param localVars    局部变量表（按起点、槽号、名字排序）；没有 LVT 的方法这里是空表
     */
    public record MethodFacts(int access, int returnCount, Map<String, List<Integer>> invocations,
            List<Instruction> instructions, List<LocalVar> localVars) {

        public MethodFacts {
            invocations = Map.copyOf(invocations);
            instructions = List.copyOf(instructions);
            localVars = List.copyOf(localVars);
        }

        /**
         * 有没有调试信息。空表有两种成因：方法真的没有局部变量（静态方法纯计算），或者制品编译没带 {@code -g}。
         * 后者是<b>我们读不到</b>，不是模组写错——归因在消费方，这里只如实回答表空不空。
         */
        public boolean hasLocalVariableTable() {
            return !localVars.isEmpty();
        }

        /**
         * 落点处从第 {@code firstSlot} 个槽起仍在作用域的局部变量，按槽位升序，每槽取起点最大的那条。
         *
         * <p>这是 {@code @Inject(locals = CAPTURE_*)} 的捕获面：上游 {@code Locals.getLocalsAt} 给出一份
         * 按下标排布的局部变量数组，{@code CallbackInjector} 从 {@code frameSize}（第一个非形参槽）起逐个非空项
         * 传进处理器（{@code CallbackInjector.java:709-723} 的 {@code Locals.loadLocals(localTypes, …)}）。
         * 同槽多次声明（作用域重叠、变量复用槽）取起点最大的那条——那是此刻真正活着的那个。
         *
         * @param firstSlot        第一个非形参槽（形参占用的槽数：实例方法 +1，long/double 各占两格）
         * @param instructionIndex 落点指令序号
         */
        public List<LocalVar> localsFrom(int firstSlot, int instructionIndex) {
            Map<Integer, LocalVar> bySlot = new TreeMap<>();
            for (LocalVar candidate : localVars) {
                if (candidate.slot() < firstSlot || !candidate.covers(instructionIndex)) {
                    continue;
                }
                LocalVar prior = bySlot.get(candidate.slot());
                if (prior == null || candidate.startIndex() > prior.startIndex()) {
                    bySlot.put(candidate.slot(), candidate);
                }
            }
            return List.copyOf(bySlot.values());
        }

        /** 这个方法能不能被 {@code ALOAD 0} 拿到接收者。 */
        public boolean isStatic() {
            return (access & Opcodes.ACC_STATIC) != 0;
        }

        /** 方法的指令条数。 */
        public int instructionCount() {
            return instructions.size();
        }

        /** 序号落在 {@code [from, to]} 闭区间内的指令。 */
        public List<Instruction> within(int from, int to) {
            List<Instruction> selected = new ArrayList<>();
            for (Instruction instruction : instructions) {
                if (instruction.index() >= from && instruction.index() <= to) {
                    selected.add(instruction);
                }
            }
            return selected;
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

    /**
     * 每条方法自己声明的 {@code max_locals}。
     *
     * <p>注入时要往方法里塞临时槽与 {@code CallbackInfo}，槽位必须排在这些之后；按描述符推算只能算出形参占了
     * 几位，方法体里的局部变量一位都算不到。两处（注入点与实参改写）共用这一个实现，免得各自推算再各自算错。
     */
    public static Map<String, Integer> maxLocals(ClassReader reader) {
        Objects.requireNonNull(reader, "reader");
        Map<String, Integer> found = new TreeMap<>();
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                String member = name + descriptor;
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMaxs(int maxStack, int maxLocals) {
                        found.put(member, maxLocals);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return found;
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
                ClassReader.SKIP_FRAMES);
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
            return new MethodScanner(invokeTargets, sink, access, name + descriptor);
        }
    }

    private static final class MethodScanner extends MethodVisitor {

        private final Set<String> invokeTargets;
        private final Map<String, MethodFacts> sink;
        private final int access;
        private final String member;
        private final Map<String, List<Integer>> invocations = new TreeMap<>();
        private final List<Instruction> instructions = new ArrayList<>();
        private final Map<Label, Integer> labelIndex = new java.util.HashMap<>();
        private final List<LocalVar> localVars = new ArrayList<>();
        private int returnCount;

        private MethodScanner(
                Set<String> invokeTargets, Map<String, MethodFacts> sink, int access, String member) {
            super(Opcodes.ASM9);
            this.invokeTargets = invokeTargets;
            this.sink = sink;
            this.access = access;
            this.member = member;
        }

        @Override
        public void visitInsn(int opcode) {
            if (opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN) {
                returnCount++;
            }
            add(opcode, "", dev.unimute.inject.ConstantValue.of(opcode, null, 0).orElse(null));
        }

        @Override
        public void visitIntInsn(int opcode, int operand) {
            add(opcode, "", dev.unimute.inject.ConstantValue.of(opcode, null, operand).orElse(null));
        }

        @Override
        public void visitVarInsn(int opcode, int varIndex) {
            addVar(opcode, varIndex);
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            // NEW 要能被 @At(NEW) 按类型匹配上；CHECKCAST/INSTANCEOF 之类没有成员语义，键留空。
            add(opcode, opcode == Opcodes.NEW ? "L" + type + ";" : "");
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            add(opcode, "L" + owner + ";" + name + ":" + descriptor);
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            String key = "L" + owner + ";" + name + descriptor;
            add(opcode, key);
            if (invokeTargets.contains(key)) {
                invocations.computeIfAbsent(key, unused -> new ArrayList<>()).add(opcode);
            }
        }

        @Override
        public void visitInvokeDynamicInsn(String name, String descriptor, Handle handle, Object... arguments) {
            add(Opcodes.INVOKEDYNAMIC, "");
        }

        @Override
        public void visitJumpInsn(int opcode, Label label) {
            add(opcode, "");
        }

        @Override
        public void visitLdcInsn(Object value) {
            add(Opcodes.LDC, "", dev.unimute.inject.ConstantValue.of(Opcodes.LDC, value, 0).orElse(null));
        }

        @Override
        public void visitIincInsn(int varIndex, int increment) {
            add(Opcodes.IINC, "");
        }

        @Override
        public void visitTableSwitchInsn(int min, int max, Label defaultLabel, Label... labels) {
            add(Opcodes.TABLESWITCH, "");
        }

        @Override
        public void visitLookupSwitchInsn(Label defaultLabel, int[] keys, Label[] labels) {
            add(Opcodes.LOOKUPSWITCH, "");
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
            add(Opcodes.MULTIANEWARRAY, "");
        }

        @Override
        public void visitLabel(Label label) {
            // label 是伪指令，不占序号：它的「所在位置」就是下一条真实指令的序号。
            labelIndex.put(label, instructions.size());
        }

        @Override
        public void visitLocalVariable(
                String name, String descriptor, String signature, Label start, Label end, int index) {
            // 结束时才解析：end 常常指向方法末尾那个 label，visitEnd 之前还没出现过。
            localVars.add(new LocalVar(name, descriptor, index,
                    labelIndex.getOrDefault(start, -1), labelIndex.getOrDefault(end, -1)));
        }

        private void add(int opcode, String key) {
            add(opcode, key, null);
        }

        private void add(int opcode, String key, dev.unimute.inject.ConstantValue constant) {
            instructions.add(new Instruction(instructions.size(), opcode, key, -1,
                    java.util.Optional.ofNullable(constant)));
        }

        private void addVar(int opcode, int varIndex) {
            instructions.add(new Instruction(instructions.size(), opcode, "", varIndex));
        }

        @Override
        public void visitEnd() {
            Map<String, List<Integer>> copied = new TreeMap<>();
            for (Map.Entry<String, List<Integer>> entry : invocations.entrySet()) {
                copied.put(entry.getKey(), List.copyOf(entry.getValue()));
            }
            sink.put(member, new MethodFacts(access, returnCount, copied, instructions, resolvedLocalVars()));
        }

        /** 把还没解析到的 label（方法末尾那个）按最后一条指令之后的位置收口，并核对每条记录的顺序。 */
        private List<LocalVar> resolvedLocalVars() {
            if (localVars.isEmpty()) {
                return List.of();
            }
            int end = instructions.size();
            List<LocalVar> resolved = new ArrayList<>();
            for (LocalVar local : localVars) {
                int start = local.startIndex() >= 0 ? local.startIndex() : end;
                int stop = local.endIndex() >= 0 ? local.endIndex() : end;
                if (start > stop) {
                    // 起点在后、终点在前只可能出自我们自己换算 label 算错：不许把这种记录拿去判作用域。
                    throw new IllegalStateException("局部变量 " + local.name() + " 的作用域换算失败: "
                            + start + " > " + stop + "（LVT label 未解析）");
                }
                resolved.add(new LocalVar(local.name(), local.descriptor(), local.slot(), start, stop));
            }
            resolved.sort(java.util.Comparator.comparingInt(LocalVar::startIndex)
                    .thenComparingInt(LocalVar::slot)
                    .thenComparing(LocalVar::name));
            return resolved;
        }
    }
}
