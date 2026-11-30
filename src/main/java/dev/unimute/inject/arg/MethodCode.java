package dev.unimute.inject.arg;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 一个宿主方法的只读指令模型：按字节码顺序编号的指令、方法访问标志与 LocalVariableTable。
 *
 * <p>只读、不改写。编号是<b>指令序号</b>（从 0 起，不含 label/line/frame 伪指令），不是字节偏移：
 * {@link ArgPoint} 用它定位"改第几条指令"，重编译引起的常量池微调不会让它漂移。
 *
 * <p>局部变量表的作用域用 label 的位置换算成指令序号，而不是用字节偏移：label 在读取时按出现顺序
 * 映射到"下一条指令的序号"，同一份 class 字节给出的作用域与 JVM 语义一致且与读取顺序无关。
 */
final class MethodCode {

    /**
     * 一条指令：序号、操作码、成员信息（方法/字段/类型）或局部变量槽位，以及常量指令的取值。
     *
     * <p>{@code constant} 是 {@code @At("CONSTANT")} 唯一的匹配依据：它不是"操作码看起来像常量"，
     * 而是上游 {@code Bytecode.isConstant} 认定的那几种常量指令所承载的值。
     */
    record Instruction(int index, int opcode, String owner, String name, String descriptor, int varIndex,
            java.util.Optional<dev.unimute.inject.ConstantValue> constant) {

        Instruction(int index, int opcode, String owner, String name, String descriptor, int varIndex) {
            this(index, opcode, owner, name, descriptor, varIndex, java.util.Optional.empty());
        }

        boolean isMethodCall() {
            return opcode == Opcodes.INVOKEVIRTUAL
                    || opcode == Opcodes.INVOKESPECIAL
                    || opcode == Opcodes.INVOKESTATIC
                    || opcode == Opcodes.INVOKEINTERFACE;
        }

        boolean isFieldAccess() {
            return opcode == Opcodes.GETFIELD
                    || opcode == Opcodes.PUTFIELD
                    || opcode == Opcodes.GETSTATIC
                    || opcode == Opcodes.PUTSTATIC;
        }

        boolean isNew() {
            return opcode == Opcodes.NEW;
        }

        boolean isReturn() {
            return opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN;
        }

        boolean isStore() {
            return opcode >= Opcodes.ISTORE && opcode <= Opcodes.ASTORE;
        }

        boolean isLoad() {
            return opcode >= Opcodes.ILOAD && opcode <= Opcodes.ALOAD;
        }

        boolean isVariableAccess() {
            return isStore() || isLoad() || opcode == Opcodes.IINC;
        }

        String describe() {
            String opcodeName = opcodeName(opcode);
            if (isMethodCall() || isFieldAccess()) {
                return opcodeName + ' ' + owner + '.' + name + descriptor;
            }
            if (isNew()) {
                return opcodeName + ' ' + descriptor;
            }
            if (isVariableAccess()) {
                return opcodeName + ' ' + varIndex;
            }
            return opcodeName;
        }
    }

    /** 一条 LocalVariableTable 条目；作用域已换算成指令序号区间 {@code [startIndex, endIndex)}。 */
    record Local(int slot, String name, String descriptor, int startIndex, int endIndex) {

        boolean covers(int instructionIndex) {
            return instructionIndex >= startIndex && instructionIndex < endIndex;
        }
    }

    /** 目标方法。 */
    record Method(int access, String name, String descriptor, List<Instruction> instructions, List<Local> locals) {

        Method {
            instructions = List.copyOf(instructions);
            locals = List.copyOf(locals);
        }

        boolean isStatic() {
            return (access & Opcodes.ACC_STATIC) != 0;
        }

        Type[] argumentTypes() {
            return Type.getArgumentTypes(descriptor);
        }

        /** 形参占用的局部变量槽位数（含 {@code this}）。 */
        int argumentSlots() {
            int slots = isStatic() ? 0 : 1;
            for (Type argument : argumentTypes()) {
                slots += argument.getSize();
            }
            return slots;
        }
    }

    /** 一个 class 的读取结果：{@code method} 为空表示类里没有目标方法。 */
    record ClassScan(String className, Optional<Method> method) {
        ClassScan {
            method = method == null ? Optional.empty() : method;
        }
    }

    private MethodCode() {}

    /**
     * 读取 {@code classBytes} 里的 {@code methodName+methodDescriptor}。
     *
     * @throws RuntimeException class 字节码无法解析（由调用方转成 {@link ArgRefusalCode#UNREADABLE_CLASS}）
     */
    static ClassScan scan(byte[] classBytes, String methodName, String methodDescriptor) {
        Collector collector = new Collector(methodName, methodDescriptor);
        new ClassReader(classBytes).accept(collector, 0);
        return new ClassScan(collector.className, Optional.ofNullable(collector.method).map(Collected::build));
    }

    private static String opcodeName(int opcode) {
        String name = opcodeNames.get(opcode);
        return name == null ? "OPCODE_" + opcode : name;
    }

    private static final Map<Integer, String> opcodeNames = opcodeNames();

    private static Map<Integer, String> opcodeNames() {
        Map<Integer, String> names = new HashMap<>();
        names.put(Opcodes.NOP, "NOP");
        names.put(Opcodes.ACONST_NULL, "ACONST_NULL");
        names.put(Opcodes.ICONST_M1, "ICONST_M1");
        names.put(Opcodes.ICONST_0, "ICONST_0");
        names.put(Opcodes.ICONST_1, "ICONST_1");
        names.put(Opcodes.ICONST_2, "ICONST_2");
        names.put(Opcodes.ICONST_3, "ICONST_3");
        names.put(Opcodes.ICONST_4, "ICONST_4");
        names.put(Opcodes.ICONST_5, "ICONST_5");
        names.put(Opcodes.LCONST_0, "LCONST_0");
        names.put(Opcodes.LCONST_1, "LCONST_1");
        names.put(Opcodes.FCONST_0, "FCONST_0");
        names.put(Opcodes.FCONST_1, "FCONST_1");
        names.put(Opcodes.FCONST_2, "FCONST_2");
        names.put(Opcodes.DCONST_0, "DCONST_0");
        names.put(Opcodes.DCONST_1, "DCONST_1");
        names.put(Opcodes.BIPUSH, "BIPUSH");
        names.put(Opcodes.SIPUSH, "SIPUSH");
        names.put(Opcodes.LDC, "LDC");
        names.put(Opcodes.ILOAD, "ILOAD");
        names.put(Opcodes.LLOAD, "LLOAD");
        names.put(Opcodes.FLOAD, "FLOAD");
        names.put(Opcodes.DLOAD, "DLOAD");
        names.put(Opcodes.ALOAD, "ALOAD");
        names.put(Opcodes.IALOAD, "IALOAD");
        names.put(Opcodes.LALOAD, "LALOAD");
        names.put(Opcodes.FALOAD, "FALOAD");
        names.put(Opcodes.DALOAD, "DALOAD");
        names.put(Opcodes.AALOAD, "AALOAD");
        names.put(Opcodes.BALOAD, "BALOAD");
        names.put(Opcodes.CALOAD, "CALOAD");
        names.put(Opcodes.SALOAD, "SALOAD");
        names.put(Opcodes.ISTORE, "ISTORE");
        names.put(Opcodes.LSTORE, "LSTORE");
        names.put(Opcodes.FSTORE, "FSTORE");
        names.put(Opcodes.DSTORE, "DSTORE");
        names.put(Opcodes.ASTORE, "ASTORE");
        names.put(Opcodes.IASTORE, "IASTORE");
        names.put(Opcodes.LASTORE, "LASTORE");
        names.put(Opcodes.FASTORE, "FASTORE");
        names.put(Opcodes.DASTORE, "DASTORE");
        names.put(Opcodes.AASTORE, "AASTORE");
        names.put(Opcodes.BASTORE, "BASTORE");
        names.put(Opcodes.CASTORE, "CASTORE");
        names.put(Opcodes.SASTORE, "SASTORE");
        names.put(Opcodes.POP, "POP");
        names.put(Opcodes.POP2, "POP2");
        names.put(Opcodes.DUP, "DUP");
        names.put(Opcodes.DUP_X1, "DUP_X1");
        names.put(Opcodes.DUP_X2, "DUP_X2");
        names.put(Opcodes.DUP2, "DUP2");
        names.put(Opcodes.DUP2_X1, "DUP2_X1");
        names.put(Opcodes.DUP2_X2, "DUP2_X2");
        names.put(Opcodes.SWAP, "SWAP");
        names.put(Opcodes.IADD, "IADD");
        names.put(Opcodes.LADD, "LADD");
        names.put(Opcodes.FADD, "FADD");
        names.put(Opcodes.DADD, "DADD");
        names.put(Opcodes.ISUB, "ISUB");
        names.put(Opcodes.LSUB, "LSUB");
        names.put(Opcodes.FSUB, "FSUB");
        names.put(Opcodes.DSUB, "DSUB");
        names.put(Opcodes.IMUL, "IMUL");
        names.put(Opcodes.LMUL, "LMUL");
        names.put(Opcodes.FMUL, "FMUL");
        names.put(Opcodes.DMUL, "DMUL");
        names.put(Opcodes.IDIV, "IDIV");
        names.put(Opcodes.LDIV, "LDIV");
        names.put(Opcodes.FDIV, "FDIV");
        names.put(Opcodes.DDIV, "DDIV");
        names.put(Opcodes.IREM, "IREM");
        names.put(Opcodes.LREM, "LREM");
        names.put(Opcodes.FREM, "FREM");
        names.put(Opcodes.DREM, "DREM");
        names.put(Opcodes.INEG, "INEG");
        names.put(Opcodes.LNEG, "LNEG");
        names.put(Opcodes.FNEG, "FNEG");
        names.put(Opcodes.DNEG, "DNEG");
        names.put(Opcodes.ISHL, "ISHL");
        names.put(Opcodes.LSHL, "LSHL");
        names.put(Opcodes.ISHR, "ISHR");
        names.put(Opcodes.LSHR, "LSHR");
        names.put(Opcodes.IUSHR, "IUSHR");
        names.put(Opcodes.LUSHR, "LUSHR");
        names.put(Opcodes.IAND, "IAND");
        names.put(Opcodes.LAND, "LAND");
        names.put(Opcodes.IOR, "IOR");
        names.put(Opcodes.LOR, "LOR");
        names.put(Opcodes.IXOR, "IXOR");
        names.put(Opcodes.LXOR, "LXOR");
        names.put(Opcodes.IINC, "IINC");
        names.put(Opcodes.I2L, "I2L");
        names.put(Opcodes.I2F, "I2F");
        names.put(Opcodes.I2D, "I2D");
        names.put(Opcodes.L2I, "L2I");
        names.put(Opcodes.L2F, "L2F");
        names.put(Opcodes.L2D, "L2D");
        names.put(Opcodes.F2I, "F2I");
        names.put(Opcodes.F2L, "F2L");
        names.put(Opcodes.F2D, "F2D");
        names.put(Opcodes.D2I, "D2I");
        names.put(Opcodes.D2L, "D2L");
        names.put(Opcodes.D2F, "D2F");
        names.put(Opcodes.I2B, "I2B");
        names.put(Opcodes.I2C, "I2C");
        names.put(Opcodes.I2S, "I2S");
        names.put(Opcodes.LCMP, "LCMP");
        names.put(Opcodes.FCMPL, "FCMPL");
        names.put(Opcodes.FCMPG, "FCMPG");
        names.put(Opcodes.DCMPL, "DCMPL");
        names.put(Opcodes.DCMPG, "DCMPG");
        names.put(Opcodes.IFEQ, "IFEQ");
        names.put(Opcodes.IFNE, "IFNE");
        names.put(Opcodes.IFLT, "IFLT");
        names.put(Opcodes.IFGE, "IFGE");
        names.put(Opcodes.IFGT, "IFGT");
        names.put(Opcodes.IFLE, "IFLE");
        names.put(Opcodes.IF_ICMPEQ, "IF_ICMPEQ");
        names.put(Opcodes.IF_ICMPNE, "IF_ICMPNE");
        names.put(Opcodes.IF_ICMPLT, "IF_ICMPLT");
        names.put(Opcodes.IF_ICMPGE, "IF_ICMPGE");
        names.put(Opcodes.IF_ICMPGT, "IF_ICMPGT");
        names.put(Opcodes.IF_ICMPLE, "IF_ICMPLE");
        names.put(Opcodes.IF_ACMPEQ, "IF_ACMPEQ");
        names.put(Opcodes.IF_ACMPNE, "IF_ACMPNE");
        names.put(Opcodes.GOTO, "GOTO");
        names.put(Opcodes.JSR, "JSR");
        names.put(Opcodes.RET, "RET");
        names.put(Opcodes.TABLESWITCH, "TABLESWITCH");
        names.put(Opcodes.LOOKUPSWITCH, "LOOKUPSWITCH");
        names.put(Opcodes.IRETURN, "IRETURN");
        names.put(Opcodes.LRETURN, "LRETURN");
        names.put(Opcodes.FRETURN, "FRETURN");
        names.put(Opcodes.DRETURN, "DRETURN");
        names.put(Opcodes.ARETURN, "ARETURN");
        names.put(Opcodes.RETURN, "RETURN");
        names.put(Opcodes.GETSTATIC, "GETSTATIC");
        names.put(Opcodes.PUTSTATIC, "PUTSTATIC");
        names.put(Opcodes.GETFIELD, "GETFIELD");
        names.put(Opcodes.PUTFIELD, "PUTFIELD");
        names.put(Opcodes.INVOKEVIRTUAL, "INVOKEVIRTUAL");
        names.put(Opcodes.INVOKESPECIAL, "INVOKESPECIAL");
        names.put(Opcodes.INVOKESTATIC, "INVOKESTATIC");
        names.put(Opcodes.INVOKEINTERFACE, "INVOKEINTERFACE");
        names.put(Opcodes.INVOKEDYNAMIC, "INVOKEDYNAMIC");
        names.put(Opcodes.NEW, "NEW");
        names.put(Opcodes.NEWARRAY, "NEWARRAY");
        names.put(Opcodes.ANEWARRAY, "ANEWARRAY");
        names.put(Opcodes.ARRAYLENGTH, "ARRAYLENGTH");
        names.put(Opcodes.ATHROW, "ATHROW");
        names.put(Opcodes.CHECKCAST, "CHECKCAST");
        names.put(Opcodes.INSTANCEOF, "INSTANCEOF");
        names.put(Opcodes.MONITORENTER, "MONITORENTER");
        names.put(Opcodes.MONITOREXIT, "MONITOREXIT");
        names.put(Opcodes.MULTIANEWARRAY, "MULTIANEWARRAY");
        names.put(Opcodes.IFNULL, "IFNULL");
        names.put(Opcodes.IFNONNULL, "IFNONNULL");
        return Map.copyOf(names);
    }

    private static final class Collector extends ClassVisitor {

        private final String targetName;
        private final String targetDescriptor;
        private String className;
        private Collected method;

        Collector(String targetName, String targetDescriptor) {
            super(Opcodes.ASM9);
            this.targetName = targetName;
            this.targetDescriptor = targetDescriptor;
        }

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] interfaces) {
            className = name.replace('/', '.');
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            if (!name.equals(targetName) || !descriptor.equals(targetDescriptor)) {
                return null;
            }
            method = new Collected(access, name, descriptor);
            return method;
        }
    }

    /** 目标方法的收集槽：指令按出现顺序编号，label 映射到"下一条指令"的序号。 */
    private static final class Collected extends MethodVisitor {

        private final int access;
        private final String name;
        private final String descriptor;
        private final List<Instruction> instructions = new ArrayList<>();
        private final List<RawLocal> rawLocals = new ArrayList<>();
        private final Map<Label, Integer> labelPositions = new HashMap<>();

        Collected(int access, String name, String descriptor) {
            super(Opcodes.ASM9);
            this.access = access;
            this.name = name;
            this.descriptor = descriptor;
        }

        @Override
        public void visitLabel(Label label) {
            labelPositions.put(label, instructions.size());
        }

        @Override
        public void visitInsn(int opcode) {
            add(new Instruction(instructions.size(), opcode, "", "", "", -1,
                    dev.unimute.inject.ConstantValue.of(opcode, null, 0)));
        }

        @Override
        public void visitIntInsn(int opcode, int operand) {
            add(new Instruction(instructions.size(), opcode, "", "", "", -1,
                    dev.unimute.inject.ConstantValue.of(opcode, null, operand)));
        }

        @Override
        public void visitVarInsn(int opcode, int varIndex) {
            add(new Instruction(instructions.size(), opcode, "", "", "", varIndex));
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            add(new Instruction(instructions.size(), opcode, type, "", "L" + type + ";", -1));
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            add(new Instruction(instructions.size(), opcode, owner, name, descriptor, -1));
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            add(new Instruction(instructions.size(), opcode, owner, name, descriptor, -1));
        }

        @Override
        public void visitInvokeDynamicInsn(String name, String descriptor, org.objectweb.asm.Handle handle,
                Object... arguments) {
            add(new Instruction(instructions.size(), Opcodes.INVOKEDYNAMIC, "", name, descriptor, -1));
        }

        @Override
        public void visitJumpInsn(int opcode, Label label) {
            add(new Instruction(instructions.size(), opcode, "", "", "", -1));
        }

        @Override
        public void visitLdcInsn(Object value) {
            add(new Instruction(instructions.size(), Opcodes.LDC, "", "", "", -1,
                    dev.unimute.inject.ConstantValue.of(Opcodes.LDC, value, 0)));
        }

        @Override
        public void visitIincInsn(int varIndex, int increment) {
            add(new Instruction(instructions.size(), Opcodes.IINC, "", "", "", varIndex));
        }

        @Override
        public void visitTableSwitchInsn(int min, int max, Label defaultLabel, Label... labels) {
            add(new Instruction(instructions.size(), Opcodes.TABLESWITCH, "", "", "", -1));
        }

        @Override
        public void visitLookupSwitchInsn(Label defaultLabel, int[] keys, Label[] labels) {
            add(new Instruction(instructions.size(), Opcodes.LOOKUPSWITCH, "", "", "", -1));
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
            add(new Instruction(instructions.size(), Opcodes.MULTIANEWARRAY, "", "", descriptor, -1));
        }

        @Override
        public void visitLocalVariable(
                String name, String descriptor, String signature, Label start, Label end, int index) {
            rawLocals.add(new RawLocal(index, name, descriptor, start, end));
        }

        private void add(Instruction instruction) {
            instructions.add(instruction);
        }

        Method build() {
            List<Local> locals = new ArrayList<>();
            for (RawLocal raw : rawLocals) {
                int startIndex = labelPositions.getOrDefault(raw.start, 0);
                int endIndex = labelPositions.getOrDefault(raw.end, instructions.size());
                locals.add(new Local(raw.slot, raw.name, raw.descriptor, startIndex, endIndex));
            }
            return new Method(access, name, descriptor, instructions, locals);
        }
    }

    private record RawLocal(int slot, String name, String descriptor, Label start, Label end) {}
}
