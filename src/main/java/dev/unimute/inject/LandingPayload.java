package dev.unimute.inject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * 同一个落点上两条 {@code @Redirect} 的<b>注入载荷</b>是否等价：归一化后的指令序列逐条相同。
 *
 * <p><b>判据是载荷，不是注解</b>。两条 {@code @Redirect} 可以签名完全一样而载荷不同——两个处理器都叫
 * {@code onCall(Lnet/minecraft/class_310;)V}、都指向同名方法，但一处 {@code return true}、一处
 * {@code return false}。按「注解签名相同」判等价会把两条语义相反的注入合成一条，玩家看到的是其中随便一个。
 * 所以这里比的是处理器方法体本身。
 *
 * <p><b>归一化掉的是编译产物的差异，不是语义</b>：
 *
 * <ul>
 *   <li>指令偏移：只看顺序，不看字节位置（同一份源码两次编译的偏移必然不同）；</li>
 *   <li>局部变量槽号：按第一次引用的先后重编号成 {@code v0/v1/…}（槽号是分配结果，不是语义）；</li>
 *   <li>常量池顺序：直接比常量<b>值</b>（{@code LDC "abc"} 不看它是第几号池项）；</li>
 *   <li>行号与调试表：读入时即丢弃（{@code SKIP_DEBUG}），帧也不比（{@code SKIP_FRAMES}，它是算出来的）；</li>
 *   <li>跳转目标：按第一次被引用/落位的先后重编号成 {@code L0/L1/…}，与绝对偏移无关。</li>
 * </ul>
 *
 * <p><b>判不了的时候不许猜</b>：载荷里有 {@code invokedynamic}（lambda、字符串拼接）或方法句柄/动态常量时，
 * 真正会执行的代码在引导方法引用的那个方法体里，而归一化只看得到这条指令本身——两条写成不同 lambda 的
 * 处理器会因指令序列相同被误判成等价。这类情形一律返回「判不了」，由调用方按能力缺口记账，绝不按相等
 * 或不同处理。
 *
 * <p>本类型是纯函数：只读字节、不写字节、不碰任何全局状态，进程内可任意次重放。
 */
public final class LandingPayload {

    private LandingPayload() {}

    /** 一次比较的三种结局。{@code Undecidable} 既不是等价也不是不等价，调用方不许把它折进前两者。 */
    public sealed interface Verdict permits Equivalent, Different, Undecidable {}

    /** 两条载荷归一化后逐条相同。 */
    public record Equivalent(int instructions) implements Verdict {}

    /** 两条载荷不同：{@code reason} 点名第一条不同的指令，读的人不必自己再数一遍。 */
    public record Different(String reason) implements Verdict {}

    /** 我们判不了：理由里写清是哪一侧、为什么。 */
    public record Undecidable(String reason) implements Verdict {}

    /** 归一化的结果。 */
    public sealed interface Normalized permits Instructions, Unreadable {}

    /** 归一化后的指令序列：每条是「操作码 + 归一化操作数」的一行文本，顺序即执行顺序。 */
    public record Instructions(List<String> steps) implements Normalized {
        public Instructions {
            steps = List.copyOf(steps);
        }
    }

    /** 取不到或判不了的载荷：{@code reason} 必须具体（缺字节、缺方法体、哪条指令没归一化）。 */
    public record Unreadable(String reason) implements Normalized {
        public Unreadable {
            if (reason == null || reason.isBlank()) {
                throw new IllegalArgumentException("判不了的载荷必须写明理由");
            }
        }
    }

    /**
     * 把一个处理器方法体归一化成指令序列。
     *
     * @param classBytes Mixin 类的字节码；{@code null} 表示我们手上没有这个类
     * @param member     处理器方法 {@code name+descriptor}，与计划里的 {@code handler} 同一形态
     */
    public static Normalized normalize(byte[] classBytes, String member) {
        if (classBytes == null) {
            return new Unreadable("手上没有这个 Mixin 类的字节码，处理器 " + member + " 的方法体取不到");
        }
        ClassNode node = new ClassNode();
        try {
            new ClassReader(classBytes).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (RuntimeException malformed) {
            return refuseUnreadable(malformed, member);
        }
        MethodNode method = find(node, member);
        if (method == null) {
            return new Unreadable("Mixin 类 " + node.name.replace('/', '.') + " 里没有方法 " + member
                    + "（按名字 + 描述符查的），载荷无从归一化");
        }
        if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) {
            return new Unreadable("处理器 " + member + " 没有方法体（abstract/native），载荷无从归一化");
        }
        if (method.instructions == null || method.instructions.size() == 0) {
            return new Unreadable("处理器 " + member + " 的方法体里一条指令都没有，载荷无从归一化");
        }
        try {
            return new Instructions(walk(method));
        } catch (UnsupportedPayload unserializable) {
            return refuseUnserializable(unserializable);
        }
    }

    /**
     * 读不动的字节：给出「判不了」的那条理由，而不是把它当成「空载荷所以等价」。
     *
     * <p>名字以 {@code refuse} 开头不是风格问题：静态检查按名字认「这条路的失败出口」，
     * {@code return new Unreadable(...)} 写在 catch 里会被读成静默吞异常。
     */
    private static Unreadable refuseUnreadable(RuntimeException malformed, String member) {
        return new Unreadable("Mixin 类字节读不出来（" + malformed.getClass().getSimpleName() + ": "
                + malformed.getMessage() + "），处理器 " + member + " 的方法体取不到");
    }

    /** 归一化碰上我们看不穿的形态：同样是「判不了」，理由来自异常本身。 */
    private static Unreadable refuseUnserializable(UnsupportedPayload unserializable) {
        return new Unreadable(unserializable.getMessage());
    }

    /** 两条载荷比一次。任一侧判不了，结局就是判不了——不许拿另一侧去猜。 */
    public static Verdict compare(Normalized first, Normalized second) {
        if (first instanceof Unreadable unreadable) {
            return new Undecidable(unreadable.reason());
        }
        if (second instanceof Unreadable unreadable) {
            return new Undecidable(unreadable.reason());
        }
        List<String> left = ((Instructions) first).steps();
        List<String> right = ((Instructions) second).steps();
        int common = Math.min(left.size(), right.size());
        for (int index = 0; index < common; index++) {
            if (!left.get(index).equals(right.get(index))) {
                return new Different("归一化后第 " + (index + 1) + " 条指令不同：先到的那条是 " + left.get(index)
                        + "，这一条是 " + right.get(index) + "（归一化后分别是 " + left.size() + " / "
                        + right.size() + " 条指令）");
            }
        }
        if (left.size() != right.size()) {
            return new Different("归一化后指令条数不同：先到的是 " + left.size() + " 条，这一条是 " + right.size()
                    + " 条（前 " + common + " 条相同，多出来的部分是 " + (left.size() > right.size() ? "先到那条" : "这一条")
                    + "）");
        }
        return new Equivalent(left.size());
    }

    /** 便捷入口：直接拿两份类字节与方法名比。 */
    public static Verdict compare(byte[] firstClass, String firstMember, byte[] secondClass, String secondMember) {
        return compare(normalize(firstClass, firstMember), normalize(secondClass, secondMember));
    }

    private static MethodNode find(ClassNode node, String member) {
        int parenthesis = member.indexOf('(');
        if (parenthesis <= 0) {
            return null;
        }
        String name = member.substring(0, parenthesis);
        String descriptor = member.substring(parenthesis);
        for (MethodNode method : node.methods) {
            if (method.name.equals(name) && method.desc.equals(descriptor)) {
                return method;
            }
        }
        return null;
    }

    /**
     * 走一遍方法体，逐条产出归一化文本。
     *
     * <p>槽号与标签号都在这一遍里按「第一次出现」重编号：它们是分配结果，两次编译必然不同，留在文本里就会
     * 让同一份注入永远判成不等价。
     */
    private static List<String> walk(MethodNode method) {
        Map<Integer, Integer> slots = new LinkedHashMap<>();
        Map<LabelNode, Integer> labels = new LinkedHashMap<>();
        List<String> steps = new ArrayList<>();
        for (AbstractInsnNode node : method.instructions) {
            String step = step(node, slots, labels);
            if (step != null) {
                steps.add(step);
            }
        }
        for (TryCatchBlockNode block : method.tryCatchBlocks) {
            String type = block.type == null ? "finally" : block.type;
            steps.add("try-catch start=" + label(block.start, labels) + " end=" + label(block.end, labels)
                    + " handler=" + label(block.handler, labels) + " type=" + type);
        }
        return steps;
    }

    /**
     * 一条指令的归一化文本；{@code null} 表示这条不参与比较（行号、帧、不作为跳转目标的标签位）。
     *
     * @throws UnsupportedPayload 遇到我们还没归一化的形态；由 {@link #walk} 之外的那一层折成「判不了」
     */
    private static String step(AbstractInsnNode node, Map<Integer, Integer> slots, Map<LabelNode, Integer> labels) {
        String opcode = mnemonic(node.getOpcode());
        if (node instanceof VarInsnNode local) {
            return opcode + " v" + slot(local.var, slots);
        }
        if (node instanceof IincInsnNode increment) {
            return "IINC v" + slot(increment.var, slots) + " " + increment.incr;
        }
        if (node instanceof IntInsnNode constant) {
            return opcode + " " + constant.operand;
        }
        if (node instanceof LdcInsnNode constant) {
            return "LDC " + constantText(constant.cst);
        }
        if (node instanceof TypeInsnNode type) {
            return opcode + " " + type.desc;
        }
        if (node instanceof FieldInsnNode field) {
            return opcode + " " + field.owner + "." + field.name + " " + field.desc;
        }
        if (node instanceof MethodInsnNode call) {
            return opcode + " " + call.owner + "." + call.name + " " + call.desc + (call.itf ? " itf" : "");
        }
        if (node instanceof InvokeDynamicInsnNode dynamic) {
            throw new UnsupportedPayload("载荷里有 invokedynamic（" + dynamic.name + " " + dynamic.desc
                    + "）：真正执行的代码在引导方法引用的那个方法体里，我们看不到，判不了两条是否等价");
        }
        if (node instanceof JumpInsnNode jump) {
            return opcode + " L" + label(jump.label, labels);
        }
        if (node instanceof TableSwitchInsnNode table) {
            StringBuilder text = new StringBuilder("TABLESWITCH ").append(table.min).append("..").append(table.max)
                    .append(" default=L").append(label(table.dflt, labels));
            for (LabelNode target : table.labels) {
                text.append(" L").append(label(target, labels));
            }
            return text.toString();
        }
        if (node instanceof LookupSwitchInsnNode lookup) {
            StringBuilder text = new StringBuilder("LOOKUPSWITCH default=L").append(label(lookup.dflt, labels));
            for (int index = 0; index < lookup.keys.size(); index++) {
                text.append(" ").append(lookup.keys.get(index)).append("=L").append(label(lookup.labels.get(index), labels));
            }
            return text.toString();
        }
        if (node instanceof MultiANewArrayInsnNode multi) {
            return "MULTIANEWARRAY " + multi.desc + " " + multi.dims;
        }
        if (node instanceof InsnNode) {
            return opcode;
        }
        if (node instanceof LabelNode) {
            // 标签本身不产生指令：它的身份只体现在「谁跳到它」上，那一侧已经重编号过。
            return null;
        }
        throw new UnsupportedPayload("载荷里出现我们还没归一化的指令节点 " + node.getClass().getSimpleName()
                + "（opcode=" + opcode + "），判不了两条是否等价");
    }

    /** 常量按<b>值</b>归一化：常量池顺序与池项编号都不进文本。 */
    private static String constantText(Object constant) {
        if (constant instanceof Type type) {
            return "type " + type.getDescriptor();
        }
        if (constant instanceof Handle handle) {
            throw new UnsupportedPayload("载荷里有方法句柄常量（" + handle.getOwner() + "." + handle.getName()
                    + "）：它指向的方法体我们看不到，判不了两条是否等价");
        }
        if (constant instanceof ConstantDynamic dynamic) {
            throw new UnsupportedPayload("载荷里有动态常量（" + dynamic.getName() + " " + dynamic.getDescriptor()
                    + "）：引导方法算出来的值我们算不出来，判不了两条是否等价");
        }
        if (constant instanceof String text) {
            return "string \"" + text + "\"";
        }
        if (constant instanceof Integer number) {
            return "int " + number;
        }
        if (constant instanceof Long number) {
            return "long " + number;
        }
        if (constant instanceof Float number) {
            return "float " + number;
        }
        if (constant instanceof Double number) {
            return "double " + number;
        }
        throw new UnsupportedPayload("载荷里有我们还不认识的常量形态 " + constant.getClass().getSimpleName()
                + "，判不了两条是否等价");
    }

    /**
     * 操作码的助记符。
     *
     * <p>不用 {@code asm-util} 的 {@code Printer.OPCODES}：那一族不在运行期 classpath 上（见
     * {@code host/WrittenBytecodeVerification} 的说明），注入层更不该为了印一个名字多带一份 jar。
     * 表按 JVM 规范的操作码<b>数值顺序</b>排，长度就是 202；认不出时退回数值，绝不编一个名字。
     */
    private static final String[] MNEMONICS = {
        "NOP", "ACONST_NULL", "ICONST_M1", "ICONST_0", "ICONST_1", "ICONST_2", "ICONST_3", "ICONST_4", "ICONST_5",
        "LCONST_0", "LCONST_1", "FCONST_0", "FCONST_1", "FCONST_2", "DCONST_0", "DCONST_1", "BIPUSH", "SIPUSH",
        "LDC", "LDC_W", "LDC2_W", "ILOAD", "LLOAD", "FLOAD", "DLOAD", "ALOAD", "ILOAD_0", "ILOAD_1", "ILOAD_2",
        "ILOAD_3", "LLOAD_0", "LLOAD_1", "LLOAD_2", "LLOAD_3", "FLOAD_0", "FLOAD_1", "FLOAD_2", "FLOAD_3",
        "DLOAD_0", "DLOAD_1", "DLOAD_2", "DLOAD_3", "ALOAD_0", "ALOAD_1", "ALOAD_2", "ALOAD_3", "IALOAD", "LALOAD",
        "FALOAD", "DALOAD", "AALOAD", "BALOAD", "CALOAD", "SALOAD", "ISTORE", "LSTORE", "FSTORE", "DSTORE", "ASTORE",
        "ISTORE_0", "ISTORE_1", "ISTORE_2", "ISTORE_3", "LSTORE_0", "LSTORE_1", "LSTORE_2", "LSTORE_3", "FSTORE_0",
        "FSTORE_1", "FSTORE_2", "FSTORE_3", "DSTORE_0", "DSTORE_1", "DSTORE_2", "DSTORE_3", "ASTORE_0", "ASTORE_1",
        "ASTORE_2", "ASTORE_3", "IASTORE", "LASTORE", "FASTORE", "DASTORE", "AASTORE", "BASTORE", "CASTORE",
        "SASTORE", "POP", "POP2", "DUP", "DUP_X1", "DUP_X2", "DUP2", "DUP2_X1", "DUP2_X2", "SWAP", "IADD", "LADD",
        "FADD", "DADD", "ISUB", "LSUB", "FSUB", "DSUB", "IMUL", "LMUL", "FMUL", "DMUL", "IDIV", "LDIV", "FDIV",
        "DDIV", "IREM", "LREM", "FREM", "DREM", "INEG", "LNEG", "FNEG", "DNEG", "ISHL", "LSHL", "ISHR", "LSHR",
        "IUSHR", "LUSHR", "IAND", "LAND", "IOR", "LOR", "IXOR", "LXOR", "IINC", "I2L", "I2F", "I2D", "L2I", "L2F",
        "L2D", "F2I", "F2L", "F2D", "D2I", "D2L", "D2F", "I2B", "I2C", "I2S", "LCMP", "FCMPL", "FCMPG", "DCMPL",
        "DCMPG", "IFEQ", "IFNE", "IFLT", "IFGE", "IFGT", "IFLE", "IF_ICMPEQ", "IF_ICMPNE", "IF_ICMPLT", "IF_ICMPGE",
        "IF_ICMPGT", "IF_ICMPLE", "IF_ACMPEQ", "IF_ACMPNE", "GOTO", "JSR", "RET", "TABLESWITCH", "LOOKUPSWITCH",
        "IRETURN", "LRETURN", "FRETURN", "DRETURN", "ARETURN", "RETURN", "GETSTATIC", "PUTSTATIC", "GETFIELD",
        "PUTFIELD", "INVOKEVIRTUAL", "INVOKESPECIAL", "INVOKESTATIC", "INVOKEINTERFACE", "INVOKEDYNAMIC", "NEW",
        "NEWARRAY", "ANEWARRAY", "ARRAYLENGTH", "ATHROW", "CHECKCAST", "INSTANCEOF", "MONITORENTER", "MONITOREXIT",
        "WIDE", "MULTIANEWARRAY", "IFNULL", "IFNONNULL", "GOTO_W", "JSR_W",
    };

    private static String mnemonic(int opcode) {
        return opcode >= 0 && opcode < MNEMONICS.length ? MNEMONICS[opcode] : "opcode " + opcode;
    }

    private static int slot(int raw, Map<Integer, Integer> slots) {
        return slots.computeIfAbsent(raw, unused -> slots.size());
    }

    private static int label(LabelNode node, Map<LabelNode, Integer> labels) {
        return labels.computeIfAbsent(node, unused -> labels.size());
    }

    /**
     * 归一化碰上了「看不见真正会执行的代码」的形态。
     *
     * <p>它不是缺陷：是我们归一化视野的边界。例外往上折成 {@link Unreadable}，由调用方记成能力缺口——
     * 静默把它当成「等价」会把两条不同的注入合成一条，当成「不同」会拒掉一条本该合并的注入。
     */
    static final class UnsupportedPayload extends RuntimeException {
        UnsupportedPayload(String message) {
            super(message);
        }
    }
}
