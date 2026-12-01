package org.spongepowered.asm.util;

import java.util.ArrayList;
import java.util.List;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 *
 * upstream: Mixin 0.8.5 org.spongepowered.asm.util.Bytecode —— 本类的返回 null / 兜底返回一律按上游语义，不是我们的降级。
 * 这一行必须**顶格**（只允许前面有 `*` 和空格）：静态检查的垫片范围豁免只认它，写成 `<p><b>upstream:` 一类嵌在正文里的形态不算凭据。
 * 这里的 {@code null} 是上游语义（「注解不在」「值不是常量」），模组字节码按它分支，**不得**改成 {@code Optional}——
 * 那会让模组看见与上游不同的语义，而豁免只管「照上游写」，不管「我们换个写法把它藏掉」。
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.util.Bytecode}：注入器作者最常用的那批
 * 「描述符 / 常量 / 局部变量槽位 / 访问标记」小工具（语料 28 个制品、283 处引用）。
 *
 * <p><b>已实现（按上游方法逐一对照，语义一致）</b>：{@code isStatic}、{@code generateDescriptor}（两个重载）、
 * {@code getDescriptor}、{@code getBoxingType}、{@code getUnboxingMethod}、{@code describeNode}（两个重载）、
 * {@code getOpcodeName}（两个重载）、{@code isConstant}、{@code getConstant}、{@code getConstantType}、
 * {@code getFirstNonArgLocalIndex}（两个重载）、{@code getArgsSize}、{@code loadArgs}（两个重载）、
 * {@code setVisibility}（类/方法/字段三个重载）、嵌套 {@link Visibility} 枚举（含 {@code isAtLeast}/
 * {@code isLessThan}）。这些**不依赖 mixin 的变换管线**（只依赖 ASM 的节点模型），所以是真实现，
 * 不是签名壳子——模组用它们算自己的写入点，算错了会在我们这边表现成注入落错位置。
 *
 * <p><b>未声明</b>：上游还有 {@code findMethod}/{@code findField}/{@code getClassNode}/{@code readClass}/
 * {@code writeClass}/{@code textify}/{@code dumpClass} 等十余个成员，它们依赖 {@code CheckClassAdapter}、
 * {@code TraceClassVisitor}（asm-util，我们不带）与 {@code SyntheticBridgeException}。没声明意味着模组
 * 在链接期拿到 {@code NoSuchMethodError}，不是假值——这条差异写在 javadoc 里而不是靠读者猜。
 * upstream: Mixin 0.8.5（1.20.1 世代）{@code org.spongepowered.asm.util.Bytecode}。
 * 本类成员<b>不是我们的设计</b>：{@code null} 表示「这个注解不在」「这个值不是常量」这类上游语义，
 * 模组字节码按它分支。所以这些返回 {@code null} 的写法<b>不得</b>改成 {@code Optional}——
 * 那会让模组看见与上游不同的语义，而闸门对这类形态的豁免正是以这条为准。
 */
public final class Bytecode {

    /** {@link Type#getSort()} → 装箱类型内部名。 */
    private static final String[] BOXING_TYPES = {
        null, "java/lang/Boolean", "java/lang/Character", "java/lang/Byte", "java/lang/Short",
        "java/lang/Integer", "java/lang/Float", "java/lang/Long", "java/lang/Double", null, null, null
    };

    /** {@link Type#getSort()} → 拆箱方法名。 */
    private static final String[] UNBOXING_METHODS = {
        null, "booleanValue", "charValue", "byteValue", "shortValue",
        "intValue", "floatValue", "longValue", "doubleValue", null, null, null
    };

    private Bytecode() {
    }

    /** 上游: 方法是不是 static。 */
    public static boolean isStatic(MethodNode method) {
        return (method.access & Opcodes.ACC_STATIC) != 0;
    }

    /** 上游: 由返回类型与实参类型拼一个方法描述符。 */
    public static String generateDescriptor(Object returnType, Object... args) {
        StringBuilder sb = new StringBuilder().append('(');
        for (Object arg : args) {
            sb.append(toDescriptor(arg));
        }
        return sb.append(')').append(returnType != null ? toDescriptor(returnType) : "V").toString();
    }

    /** 上游: 类型版 {@link #generateDescriptor(Object, Object...)}。 */
    public static String generateDescriptor(Type returnType, Type... args) {
        return generateDescriptor(returnType, (Object[]) args);
    }

    private static String toDescriptor(Object arg) {
        if (arg instanceof String) {
            return (String) arg;
        }
        if (arg instanceof Type) {
            return arg.toString();
        }
        if (arg instanceof Class) {
            return Type.getDescriptor((Class<?>) arg);
        }
        return arg == null ? "" : arg.toString();
    }

    /** 上游: 只有形参、不带返回类型的描述符片段。 */
    public static String getDescriptor(Type... args) {
        StringBuilder sb = new StringBuilder("(");
        for (Type arg : args) {
            sb.append(arg);
        }
        return sb.append(')').toString();
    }

    /** 上游: 带返回类型的方法描述符。 */
    public static String getDescriptor(Type returnType, Type... args) {
        return getDescriptor(args) + returnType;
    }

    /** 上游: 基本类型的装箱类型内部名（引用类型/void 返回 {@code null}）。 */
    public static String getBoxingType(Type type) {
        return type == null ? null : BOXING_TYPES[type.getSort()];
    }

    /** 上游: 基本类型的拆箱方法名（引用类型/void 返回 {@code null}）。 */
    public static String getUnboxingMethod(Type type) {
        return type == null ? null : UNBOXING_METHODS[type.getSort()];
    }

    /** 上游: 指令的可读描述（日志与报错用）。 */
    public static String describeNode(AbstractInsnNode node) {
        return describeNode(node, true);
    }

    /** 上游: 指令的可读描述（{@code listFormat} 对齐节点名）。 */
    public static String describeNode(AbstractInsnNode node, boolean listFormat) {
        if (node == null) {
            return listFormat ? String.format("   %-14s ", "null") : "null";
        }
        if (node instanceof LabelNode) {
            return String.format("[%s]", ((LabelNode) node).getLabel());
        }
        String head = String.format(listFormat ? "   %-14s " : "%s ",
                node.getClass().getSimpleName().replace("Node", ""));
        String out = head;
        if (node instanceof JumpInsnNode) {
            out += String.format("[%s] [%s]", getOpcodeName(node), ((JumpInsnNode) node).label.getLabel());
        } else if (node instanceof VarInsnNode) {
            out += String.format("[%s] %d", getOpcodeName(node), ((VarInsnNode) node).var);
        } else if (node instanceof MethodInsnNode) {
            MethodInsnNode mth = (MethodInsnNode) node;
            out += String.format("[%s] %s::%s%s", getOpcodeName(node), mth.owner, mth.name, mth.desc);
        } else if (node instanceof FieldInsnNode) {
            FieldInsnNode fld = (FieldInsnNode) node;
            out += String.format("[%s] %s::%s:%s", getOpcodeName(node), fld.owner, fld.name, fld.desc);
        } else if (node instanceof InvokeDynamicInsnNode) {
            InvokeDynamicInsnNode idc = (InvokeDynamicInsnNode) node;
            out += String.format("[%s] %s%s { %s %s::%s%s }", getOpcodeName(node), idc.name, idc.desc,
                    idc.bsm.getTag() == Opcodes.H_GETFIELD ? "H_GETFIELD" : "H_" + idc.bsm.getTag(),
                    idc.bsm.getOwner(), idc.bsm.getName(), idc.bsm.getDesc());
        } else if (node instanceof LineNumberNode) {
            LineNumberNode ln = (LineNumberNode) node;
            out += String.format("LINE=[%d] LABEL=[%s]", ln.line, ln.start.getLabel());
        } else if (node instanceof LdcInsnNode) {
            out += String.valueOf(((LdcInsnNode) node).cst);
        } else if (node instanceof IntInsnNode) {
            out += String.valueOf(((IntInsnNode) node).operand);
        } else if (node instanceof FrameNode) {
            out += String.format("[%s] ", frameTypeName(((FrameNode) node).type));
        } else if (node instanceof TypeInsnNode) {
            out += String.format("[%s] %s", getOpcodeName(node), ((TypeInsnNode) node).desc);
        } else {
            out += String.format("[%s] ", getOpcodeName(node));
        }
        return out;
    }

    private static String frameTypeName(int type) {
        return switch (type) {
            case Opcodes.F_NEW -> "F_NEW";
            case Opcodes.F_FULL -> "F_FULL";
            case Opcodes.F_APPEND -> "F_APPEND";
            case Opcodes.F_CHOP -> "F_CHOP";
            case Opcodes.F_SAME -> "F_SAME";
            case Opcodes.F_SAME1 -> "F_SAME1";
            default -> "F_" + type;
        };
    }

    /** 上游: 指令节点的操作码名。 */
    public static String getOpcodeName(AbstractInsnNode node) {
        return node != null ? getOpcodeName(node.getOpcode()) : "";
    }

    /** 上游: 操作码名（反射按 {@link Opcodes} 常量序查，语义同上游）。 */
    public static String getOpcodeName(int opcode) {
        if (opcode < 0) {
            return "NOP";
        }
        for (java.lang.reflect.Field field : Opcodes.class.getDeclaredFields()) {
            if (field.getType() != int.class) {
                continue;
            }
            try {
                if (field.getInt(null) == opcode) {
                    return field.getName();
                }
            } catch (IllegalAccessException inaccessible) {
                throw new IllegalStateException("Opcodes 常量读不出来：" + field.getName(), inaccessible);
            }
        }
        return "UNKNOWN_" + opcode;
    }

    /** 上游: 这条指令是不是「压常量」。 */
    public static boolean isConstant(AbstractInsnNode insn) {
        return constantValue(insn, false) != null;
    }

    /** 上游: 取这条常量指令的值；{@code null} 常量以 {@link Type#VOID_TYPE} 表示（与上游一致）。 */
    public static Object getConstant(AbstractInsnNode insn) {
        if (insn == null) {
            return null;
        }
        if (insn instanceof LdcInsnNode) {
            return ((LdcInsnNode) insn).cst;
        }
        if (insn instanceof IntInsnNode) {
            int value = ((IntInsnNode) insn).operand;
            if (insn.getOpcode() == Opcodes.BIPUSH || insn.getOpcode() == Opcodes.SIPUSH) {
                return value;
            }
            throw new IllegalArgumentException("IntInsnNode with invalid opcode " + insn.getOpcode() + " in getConstant");
        }
        if (insn instanceof TypeInsnNode) {
            return insn.getOpcode() < Opcodes.CHECKCAST ? null : Type.getObjectType(((TypeInsnNode) insn).desc);
        }
        if (insn instanceof InsnNode) {
            return constantValue(insn, true);
        }
        return null;
    }

    private static Object constantValue(AbstractInsnNode insn, boolean withType) {
        if (insn == null) {
            return null;
        }
        if (insn instanceof LdcInsnNode || insn instanceof IntInsnNode || insn instanceof TypeInsnNode) {
            return withType || insn.getOpcode() != Opcodes.NEW ? getConstant(insn) : null;
        }
        return switch (insn.getOpcode()) {
            case Opcodes.ACONST_NULL -> Type.VOID_TYPE;
            case Opcodes.ICONST_M1 -> -1;
            case Opcodes.ICONST_0 -> 0;
            case Opcodes.ICONST_1 -> 1;
            case Opcodes.ICONST_2 -> 2;
            case Opcodes.ICONST_3 -> 3;
            case Opcodes.ICONST_4 -> 4;
            case Opcodes.ICONST_5 -> 5;
            case Opcodes.LCONST_0 -> 0L;
            case Opcodes.LCONST_1 -> 1L;
            case Opcodes.FCONST_0 -> 0.0F;
            case Opcodes.FCONST_1 -> 1.0F;
            case Opcodes.FCONST_2 -> 2.0F;
            case Opcodes.DCONST_0 -> 0.0D;
            case Opcodes.DCONST_1 -> 1.0D;
            default -> null;
        };
    }

    /** 上游: 常量指令的载荷类型（不是常量返回 {@code null}）。 */
    public static Type getConstantType(AbstractInsnNode insn) {
        if (insn == null) {
            return null;
        }
        if (insn instanceof LdcInsnNode) {
            Object cst = ((LdcInsnNode) insn).cst;
            if (cst instanceof Integer) {
                return Type.getType("I");
            }
            if (cst instanceof Float) {
                return Type.getType("F");
            }
            if (cst instanceof Long) {
                return Type.getType("J");
            }
            if (cst instanceof Double) {
                return Type.getType("D");
            }
            if (cst instanceof String) {
                return Type.getType("Ljava/lang/String;");
            }
            if (cst instanceof Type) {
                return Type.getType("Ljava/lang/Class;");
            }
            throw new IllegalArgumentException("LdcInsnNode with invalid payload type " + cst.getClass() + " in getConstant");
        }
        Object value = getConstant(insn);
        if (value == null) {
            return null;
        }
        if (value == Type.VOID_TYPE) {
            return Type.VOID_TYPE;
        }
        if (value instanceof Integer) {
            return Type.getType("I");
        }
        if (value instanceof Long) {
            return Type.getType("J");
        }
        if (value instanceof Float) {
            return Type.getType("F");
        }
        if (value instanceof Double) {
            return Type.getType("D");
        }
        if (value instanceof Type) {
            return (Type) value;
        }
        return null;
    }

    /** 上游: 第一个不属于形参的局部变量槽（非 static 方法跳过 this）。 */
    public static int getFirstNonArgLocalIndex(MethodNode method) {
        return getFirstNonArgLocalIndex(Type.getArgumentTypes(method.desc), !isStatic(method));
    }

    /** 上游: 同上，显式给出形参与是否算 this。 */
    public static int getFirstNonArgLocalIndex(Type[] args, boolean includeThis) {
        return getArgsSize(args) + (includeThis ? 1 : 0);
    }

    /** 上游: 形参占多少个槽（long/double 各两格）。 */
    public static int getArgsSize(Type[] args) {
        int size = 0;
        for (Type arg : args) {
            size += arg.getSize();
        }
        return size;
    }

    /** 上游: 依次压入这些形参（从 {@code pos} 起）。 */
    public static void loadArgs(Type[] args, InsnList insns, int pos) {
        loadArgs(args, insns, pos, -1);
    }

    /** 上游: 依次压入 {@code [start, end]} 区间的形参；{@code end < 0} 表示到最后。 */
    public static void loadArgs(Type[] args, InsnList insns, int start, int end) {
        int pos = start;
        for (int index = 0; index < args.length; index++) {
            Type type = args[index];
            if (index >= start && (end < 0 || index <= end)) {
                insns.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD), pos));
                pos += type.getSize();
            } else {
                pos += type.getSize();
            }
        }
    }

    /** 上游: 改类的访问标记。 */
    public static void setVisibility(ClassNode classNode, Visibility visibility) {
        classNode.access = visibility.access | (classNode.access & ~Visibility.MASK);
    }

    /** 上游: 改方法的访问标记。 */
    public static void setVisibility(MethodNode method, Visibility visibility) {
        method.access = visibility.access | (method.access & ~Visibility.MASK);
    }

    /** 上游: 改字段的访问标记。 */
    public static void setVisibility(FieldNode field, Visibility visibility) {
        field.access = visibility.access | (field.access & ~Visibility.MASK);
    }

    /** 上游 {@code Bytecode.Visibility}：访问级别，序号即「谁比谁更宽」。 */
    public enum Visibility {

        PRIVATE(Opcodes.ACC_PRIVATE),

        PROTECTED(Opcodes.ACC_PROTECTED),

        PACKAGE(0),

        PUBLIC(Opcodes.ACC_PUBLIC);

        static final int MASK = Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED | Opcodes.ACC_PUBLIC;

        final int access;

        Visibility(int access) {
            this.access = access;
        }

        /** 上游: 本级别是否不低于 {@code other}。 */
        public boolean isAtLeast(Visibility other) {
            return other == null || other.ordinal() <= this.ordinal();
        }

        /** 上游: 本级别是否低于 {@code other}。 */
        public boolean isLessThan(Visibility other) {
            return other != null && this.ordinal() < other.ordinal();
        }
    }
}
