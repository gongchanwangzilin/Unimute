package dev.unimute.inject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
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
 * 同一个落点上两份注入的<b>代码</b>是不是同一段：归一化后的指令序列逐条相同。
 *
 * <p><b>判据只有代码，不看 API 形状</b>（用户 2026-12-12）：注解、类名、方法名、描述符一律不参与比较——
 * API 不同而代码相同是双加载器的常态，那不是冲突，是「一份代码、两个名字」（见 {@code InjectionEngine}
 * 的双持处置）。反过来，签名逐字相同而代码不同（一处 {@code return true}、一处 {@code return false}）
 * 是冲突，不是等价。
 *
 * <p><b>归一化掉的是编译产物的差异</b>：指令偏移、局部变量槽号（按首次引用重编号）、常量池顺序
 * （比常量值）、行号与调试表（{@code SKIP_DEBUG}）、栈帧（{@code SKIP_FRAMES}）、跳转标签
 * （按首次引用重编号）。指令里<b>引用</b>的类型与成员名属于代码本身，照原样保留。
 *
 * <p><b>比不出来时不许猜</b>：载荷里有 {@code invokedynamic}（lambda、字符串拼接）、方法句柄或动态常量时，
 * 真正会执行的代码在引导方法引用的那个方法体里，归一化看不到——两条不同的 lambda 会因指令序列相同被判成
 * 「同一段代码」。这类情形返回 {@link Uncomputable}，由调用方按 <b>加载器缺陷</b>拒绝（不是缺口、不是冲突）。
 */
public final class LandingPayload {

    private LandingPayload() {}

    /** 一次比较的三种结局。{@code Uncomputable} 既不是「一样」也不是「不一样」。 */
    public sealed interface Verdict permits Same, Different, Uncomputable {}

    /**
     * 同一段代码。
     *
     * @param codeDigest 这段代码的身份；同一段代码的两个名字共用它（双持就靠它认亲）
     * @param evidence   判据来自哪一层：{@code class-bytes}（类字节与成员键都相同，即同一个方法）
     *                   或 {@code normalized}（归一化后逐条相同）
     */
    public record Same(String codeDigest, String evidence) implements Verdict {}

    /** 不同：{@code reason} 点名第一条不同的指令，读的人不必自己再反编译一遍。 */
    public record Different(String reason) implements Verdict {}

    /** 比不出来：{@code reason} 写清是哪一种形态、缺哪一样东西。 */
    public record Uncomputable(String reason) implements Verdict {}

    /** 归一化的结果。 */
    public sealed interface Normalized permits Instructions, Unreadable {}

    /** 归一化后的指令序列：每条是「操作码 + 归一化操作数」的一行文本，顺序即执行顺序。 */
    public record Instructions(List<String> steps) implements Normalized {
        public Instructions {
            steps = List.copyOf(steps);
        }

        /** 这段代码的身份：与类名、方法名无关，只由归一化后的指令流决定。 */
        public String digest() {
            return sha256(String.join("\n", steps));
        }
    }

    /** 取不到或判不了：{@code reason} 必须具体（缺字节、缺方法体、哪条指令没归一化）。 */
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
     * @param member     处理器方法 {@code name+descriptor}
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
     * 快路径 + 慢路径：先比类文件的 sha256，字节不同才归一化再比。
     *
     * <p><b>快路径的边界（不能说大）</b>：类文件逐字节相同<b>只对「同一个成员」</b>证明方法体相同。
     * 同一个类里两个不同处理器的类文件当然相同，方法体可以完全不同（一处 {@code return true}、
     * 一处 {@code return false}）——把「类字节相同」当成「这两段代码相同」，等于把两个不同的注入合成一个。
     * 所以快路径要求<b>类字节相同且成员键相同</b>（此时两者就是同一个方法），其余一律走慢路径。
     *
     * <p>用户的原始口径是「先比方法体 {@code Code} 字节」，那要自写一个 class-file 读取器从
     * {@code methods[]} 里取 {@code Code} 属性——本仓 ASM 9.11.1 没有 {@code readBytecode(MethodNode)}
     * （{@code javap} 只列出 {@code readBytecodeInstructionOffset}）。这一笔没做，记在
     * {@code docs/known-gaps.md}；今天的形态在语义上与它等价（慢路径逐条比指令与操作数），
     * 只是双加载器上两份字节不同类的常见形态仍要走慢路径。
     */
    public static Verdict compare(byte[] firstClass, String firstMember, byte[] secondClass, String secondMember) {
        if (firstClass != null && secondClass != null && firstMember.equals(secondMember)
                && java.util.Arrays.equals(firstClass, secondClass)) {
            return new Same(sha256(java.util.Base64.getEncoder().encodeToString(firstClass)), "class-bytes");
        }
        return compare(normalize(firstClass, firstMember), normalize(secondClass, secondMember));
    }

    /** 两份载荷比一次。任一侧判不了，结局就是判不了——不许拿另一侧去猜。 */
    public static Verdict compare(Normalized first, Normalized second) {
        if (first instanceof Unreadable unreadable) {
            return new Uncomputable(unreadable.reason());
        }
        if (second instanceof Unreadable unreadable) {
            return new Uncomputable(unreadable.reason());
        }
        List<String> left = ((Instructions) first).steps();
        List<String> right = ((Instructions) second).steps();
        int common = Math.min(left.size(), right.size());
        for (int index = 0; index < common; index++) {
            if (!left.get(index).equals(right.get(index))) {
                return new Different("归一化后第 " + (index + 1) + " 条指令不同：前一份是 " + left.get(index)
                        + "，这一份是 " + right.get(index) + "（归一化后分别是 " + left.size() + " / "
                        + right.size() + " 条指令）");
            }
        }
        if (left.size() != right.size()) {
            return new Different("归一化后指令条数不同：前一份 " + left.size() + " 条，这一份 " + right.size()
                    + " 条（前 " + common + " 条相同）");
        }
        return new Same(((Instructions) first).digest(), "normalized");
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
     * 让同一段代码永远判成不一样。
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

    /** 一条指令的归一化文本；{@code null} 表示这条不参与比较（行号、帧、不作为跳转目标的标签位）。 */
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
                    + "）：真正执行的代码在引导方法引用的那个方法体里，我们看不到，判不出两份是不是同一段代码");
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
                text.append(" ").append(lookup.keys.get(index)).append("=L")
                        .append(label(lookup.labels.get(index), labels));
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
                + "（opcode=" + opcode + "），判不出两份是不是同一段代码");
    }

    /** 常量按<b>值</b>归一化：常量池顺序与池项编号都不进文本。 */
    private static String constantText(Object constant) {
        if (constant instanceof Type type) {
            return "type " + type.getDescriptor();
        }
        if (constant instanceof Handle handle) {
            throw new UnsupportedPayload("载荷里有方法句柄常量（" + handle.getOwner() + "." + handle.getName()
                    + "）：它指向的方法体我们看不到，判不出两份是不是同一段代码");
        }
        if (constant instanceof ConstantDynamic dynamic) {
            throw new UnsupportedPayload("载荷里有动态常量（" + dynamic.getName() + " " + dynamic.getDescriptor()
                    + "）：引导方法算出来的值我们算不出来，判不出两份是不是同一段代码");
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
                + "，判不出两份是不是同一段代码");
    }

    private static int slot(int raw, Map<Integer, Integer> slots) {
        return slots.computeIfAbsent(raw, unused -> slots.size());
    }

    private static int label(LabelNode node, Map<LabelNode, Integer> labels) {
        return labels.computeIfAbsent(node, unused -> labels.size());
    }

    /**
     * 操作码的助记符。
     *
     * <p>不用 {@code asm-util} 的 {@code Printer.OPCODES}：那一族不在运行期 classpath 上（见
     * {@code host/WrittenBytecodeVerification} 的说明）。表按 JVM 规范的操作码<b>数值顺序</b>排。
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

    /** 归一化碰上了「看不见真正会执行的代码」的形态：往上折成 {@link Unreadable}，由调用方判缺陷。 */
    static final class UnsupportedPayload extends RuntimeException {
        UnsupportedPayload(String message) {
            super(message);
        }
    }

    /**
     * 代码身份：sha256 的十六进制前 16 位。
     *
     * <p>不引第三方摘要库：{@code java.security.MessageDigest} 就在 JDK 里，而这里只需要「同内容同串」。
     */
    private static String sha256(String text) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(16);
            for (int index = 0; index < 8; index++) {
                hex.append(String.format("%02x", digest[index]));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException absent) {
            // SHA-256 是 JVM 规范强制提供的算法；拿不到只可能是运行时被人换过。不静默降级成 hashCode：
            // 那种「身份」会随进程变化，落盘的选择下次启动就对不上。
            throw new IllegalStateException("JVM 没有提供 SHA-256：代码身份无从计算，不做降级", absent);
        }
    }

    /** 一组身份（例如两条注入的 modId#mixin#handler）→ 稳定的短指纹，供选择落盘做键。 */
    public static String fingerprintOf(String feature, List<String> identities) {
        return sha256(feature + "|" + String.join(",", new TreeSet<>(identities)));
    }
}
