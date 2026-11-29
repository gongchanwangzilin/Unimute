package dev.unimute.host;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 写回前校验：我们自己写出来的字节在 {@code defineClass} 之前先过一遍，坏了就带码拒绝。
 *
 * <p><b>为什么要有这一步。</b>{@code 10f20120} 那次真实第二启动倒在 {@code GAME_MAIN_THREW}：
 * {@code net/minecraft/class_2244#method_30836 @31 aaload}，帧里局部 6 是 {@code [I}，指令却读它当数组元素取
 * （原版那里是 {@code int[][]}）。坏字节是我们自己重映射后写回去的，而 JVM 的报错只说方法体，指不到
 * 「谁的改写写坏了」。这道闸门把「我们写坏了」在写回那一刻说出来，而不是等游戏跑到那里。
 *
 * <p><b>校验级别：数据流级，不是结构级。</b>本次的失败形态（{@code [I} 配 {@code aaload}）在结构上完全合法：
 * opcode 编码正确、栈深度正确、帧表条目也齐，只做 {@code MethodVisitor} 走一遍的结构级检查（
 * {@code CheckClassAdapter} 不带数据流那种）必然放过它。所以这里做的是<b>数据流模拟</b>：以类文件
 * {@code StackMapTable} 里声明的帧作为基本块入口状态（帧由 javac/ASM 写下，是权威值，不是我们再算一遍），
 * 逐条指令前向模拟操作数栈与局部变量的类型，按<b>描述符精确匹配</b>检查每一条指令的操作数：
 * <ul>
 *   <li>数组取/存指令检查<b>元素类型</b>（{@code aaload} 要求引用数组、{@code iaload} 要求 int 数组……），
 *       这就是本次这个错；</li>
 *   <li>其余指令按类别检查（int 族 / {@code long} / {@code float} / {@code double} / 引用），
 *       方法调用与字段访问按描述符逐个匹配实参；</li>
 *   <li>栈下溢、局部变量槽没写过就读、返回值与描述符不符。</li>
 * </ul>
 *
 * <p><b>这一级为什么不再高、也不再低。</b>不做继承归并（{@code class_2338} 与 {@code class_2338$class_2339} 谁
 * 是谁的父类）：那要把整棵继承链解析出来，而校验发生在 {@code defineClass} 之前，被引用的父类此刻还没定义——
 * 一个解析父类的分析器在宿主加载器里只会给出「解析不到」的假失败，把正常类全拒掉。我们需要的判据是
 * 「写回去的字节是不是我们以为的那份」，描述符与类别的精确匹配够用：这次这个错、以及所有「改写时类型被
 * 改窄/改宽/指令与类型脱节」的错，都会以操作数类型不符的形式显形。反过来「两个类是不是父子关系」不在这道
 * 闸门的判据里，那种错由 JVM 在链接期说——那是它比我们更权威的地方。
 *
 * <p><b>边界，明写：</b>只校验带帧的类（class 版本 ≥ 50，Java 6 起）。更老的类没有 {@code StackMapTable} 当
 * 基本块入口，本校验不猜状态，直接放行——不是「静默跳过」，是判据不成立：本路径上的字节全部由我们自己
 * 重映射/注入产出，游戏 jar 是 61，1.20.1 上的模组字节最低也是 52，比这条线老的字节不会出现在这里。
 *
 * <p>实现只用 {@code org.objectweb.asm} 核心包：工程只声明了 {@code org.ow2.asm:asm}，
 * {@code asm-tree}/{@code asm-analysis}/{@code asm-util} 不在运行期 classpath 上。所以这里做的是 ASM
 * {@code Analyzer} + {@code BasicVerifier} 的同一件事，只是把「状态从哪来」换成类文件自己声明的帧。
 */
final class WrittenBytecodeVerification {

    /** 帧里 {@code long}/{@code double} 占两槽，第二槽是不可用的 top。 */
    private static final String TOP = "top";

    /** 定额无法确定时用的「不知道」：任何检查遇到它都放行，只保留槽位与类别占位。 */
    private static final String UNKNOWN = "?";

    private static final String NULL = "null";

    /** 带帧的最老 class 版本（Java 6）。低于它的字节本校验不适用，见类注释的边界。 */
    private static final int FRAMED_VERSION = Opcodes.V1_6;

    private WrittenBytecodeVerification() {}

    /**
     * 校验一份我们写出来的字节；坏了抛 {@link WrittenBytecodeInvalid}（码 {@code WRITTEN_BYTECODE_INVALID}）。
     *
     * @param binaryName 点分二进制名（{@code net.minecraft.class_2244}），只用于证据
     * @param bytes      即将交给 {@code defineClass} 的字节
     */
    static void requireValid(String binaryName, byte[] bytes) {
        Objects.requireNonNull(binaryName, "binaryName");
        Objects.requireNonNull(bytes, "bytes");
        ClassReader reader;
        try {
            reader = new ClassReader(bytes);
        } catch (RuntimeException malformed) {
            throw new WrittenBytecodeInvalid(binaryName + " <class>", "类文件头读不出来: " + malformed);
        }
        if (reader.readUnsignedShort(6) < FRAMED_VERSION) {
            return;
        }
        // 链尾挂一个 ClassWriter：只有它会把标签的字节偏移解析出来，证据里才能给出「块@偏移」。
        // 它的产物从不被使用（{@code toByteArray} 不调），作用仅仅是让 {@code Label#getOffset} 可以作答。
        Inspector inspector = new Inspector(new ClassWriter(0));
        reader.accept(inspector, ClassReader.EXPAND_FRAMES);
        if (inspector.violation != null) {
            throw new WrittenBytecodeInvalid(inspector.className + "#" + inspector.violation.method,
                    inspector.violation.detail);
        }
    }

    /**
     * 写回校验失败：码 + 定位（类#方法 + 第一处失败的行）。
     *
     * <p>归加载器缺陷而不是模组缺陷：字节是我们自己写出来的，模组没参与这一步。
     */
    static final class WrittenBytecodeInvalid extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final String code = HostFailure.WRITTEN_BYTECODE_INVALID;
        private final String subject;

        WrittenBytecodeInvalid(String subject, String detail) {
            super(subject + " " + detail);
            this.subject = subject;
        }

        /** 拒绝码；来自 {@link HostFailure#WRITTEN_BYTECODE_INVALID}，本类不写第二份字面量。 */
        String code() {
            return code;
        }

        /** 定位：{@code 类#方法}。 */
        String subject() {
            return subject;
        }

        /** 证据：{@code 类#方法 @偏移 指令: 原因}。 */
        String detail() {
            return getMessage();
        }
    }

    /** 第一处失败：方法名 + 一行证据（含基本块起点偏移、块内序号与指令助记符）。 */
    private record Violation(String method, String detail) {}

    /** 一个类文件：逐个方法模拟，只记第一处失败。 */
    private static final class Inspector extends ClassVisitor {

        private String className;
        private Violation violation;

        private Inspector(ClassVisitor sink) {
            super(Opcodes.ASM9, sink);
        }

        @Override
        public void visit(
                int version,
                int access,
                String name,
                String signature,
                String superName,
                String[] interfaces) {
            super.visit(version, access, name, signature, superName, interfaces);
            className = name;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            MethodVisitor sink = super.visitMethod(access, name, descriptor, signature, exceptions);
            if (violation != null || sink == null) {
                return sink;
            }
            return new MethodBody(sink, className, access, name, descriptor, this);
        }
    }

    /** 单个方法的抽象解释：帧点重置状态，指令之间前向推进。 */
    private static final class MethodBody extends MethodVisitor {

        private final String name;
        /** 局部变量表按需增长：{@code max_locals} 要等 {@code visitMaxs} 才知道，而那时方法已经走完。 */
        private final List<String> locals = new ArrayList<>();
        private final List<String> stack = new ArrayList<>();
        private final Inspector owner;
        /** 最近一个被访问过的标签：只在它存在时才有偏移可报（合成的夹具方法开头没有标签）。 */
        private Label label;
        /** 当前基本块起点之后走过多少条指令（{@code Label} 只给块起点偏移，指令自己不带偏移）。 */
        private int instructionIndex;
        /** 上一条指令是 {@code goto}/{@code return}/{@code athrow}：直线段到此为止，等下一个帧。 */
        private boolean unreachable;

        private MethodBody(
                MethodVisitor sink, String className, int access, String name, String descriptor, Inspector owner) {
            super(Opcodes.ASM9, sink);
            this.name = name;
            this.owner = owner;
            if ((access & Opcodes.ACC_STATIC) == 0) {
                locals.add("L" + className + ";");
            }
            for (Type argument : Type.getArgumentTypes(descriptor)) {
                locals.add(declared(argument));
                if (argument.getSize() == 2) {
                    locals.add(TOP);
                }
            }
        }

        /** 描述符 → 栈上的抽象类型：int 族统一成 {@code I}（JVM 栈上布尔/字节/字符/短整型都是 int）。 */
        private static String declared(Type type) {
            return switch (type.getSort()) {
                case Type.BOOLEAN, Type.CHAR, Type.BYTE, Type.SHORT, Type.INT -> "I";
                case Type.FLOAT -> "F";
                case Type.LONG -> "J";
                case Type.DOUBLE -> "D";
                default -> type.getDescriptor();
            };
        }

        // ---- 状态迁移 ----

        private void fail(String text) {
            if (owner.violation == null) {
                String where = label == null ? "方法开头" : "块@" + label.getOffset();
                owner.violation = new Violation(name, where + "+" + instructionIndex + " " + text);
            }
            unreachable = true;
        }

        private boolean live() {
            return owner.violation == null && !unreachable;
        }

        private void push(String type) {
            stack.add(type);
        }

        private String pop(String instruction) {
            if (stack.isEmpty()) {
                fail(instruction + ": 操作数栈下溢");
                return UNKNOWN;
            }
            return stack.remove(stack.size() - 1);
        }

        private String at(int depth) {
            return stack.size() > depth ? stack.get(stack.size() - 1 - depth) : null;
        }

        private int size(String type) {
            return ("J".equals(type) || "D".equals(type)) ? 2 : 1;
        }

        /** 按期望类别弹一个值：int 族 / {@code reference} / 精确的 {@code J}、{@code F}、{@code D}。 */
        private String popExpecting(String expected, String instruction) {
            String actual = pop(instruction);
            if (!compatible(actual, expected)) {
                fail(instruction + ": 操作数是 " + actual + "，要求 " + expected);
            }
            return actual;
        }

        private void popInt(String instruction) {
            popExpecting("I", instruction);
        }

        private void popReference(String instruction) {
            popExpecting("reference", instruction);
        }

        /** 弹一个 1 槽的值（{@code pop2}/{@code dup2} 这类按类别走位的指令要的就是这个）。 */
        private String popSingle(String instruction) {
            String value = pop(instruction);
            if (size(value) != 1) {
                fail(instruction + ": 操作数是 " + value + "（2 槽），这里要求 1 槽");
            }
            return value;
        }

        /**
         * 取/存数组指令：弹出数组本身，并检查元素类型与这条指令相符。
         *
         * @return 数组的抽象类型（调用方要拿它算 {@code aaload} 的元素类型）
         */
        private String popArray(String elementKind, String instruction) {
            String array = pop(instruction);
            if (UNKNOWN.equals(array) || NULL.equals(array)) {
                return array;
            }
            if (!array.startsWith("[")) {
                fail(instruction + ": 操作数是 " + array + "，不是数组");
                return array;
            }
            if (!elementKind.equals("any") && !elementMatches(array.substring(1), elementKind)) {
                fail(instruction + ": 数组 " + array + " 的元素是 " + array.substring(1) + "，这条指令要求 "
                        + elementKind);
            }
            return array;
        }

        private static boolean elementMatches(String element, String kind) {
            return switch (kind) {
                case "I" -> element.equals("I") || element.equals("Z") || element.equals("B")
                        || element.equals("C") || element.equals("S");
                case "reference" -> element.startsWith("L") || element.startsWith("[");
                default -> element.equals(kind);
            };
        }

        /**
         * 类别相容判据：只认「int 族 / 引用 / 精确描述符」三种，不做继承归并（理由见类注释）。
         */
        private static boolean compatible(String actual, String expected) {
            if (UNKNOWN.equals(actual) || UNKNOWN.equals(expected)) {
                return true;
            }
            if (TOP.equals(actual)) {
                return false;
            }
            return switch (expected) {
                case "I" -> actual.equals("I") || actual.equals("Z") || actual.equals("B")
                        || actual.equals("C") || actual.equals("S");
                case "reference" -> actual.startsWith("L") || actual.startsWith("[") || NULL.equals(actual);
                default -> expected.equals(actual);
            };
        }

        private void loadLocal(int index, String expected, String instruction) {
            if (index >= locals.size()) {
                fail(instruction + ": 局部变量槽 " + index + " 里没有可用的值（帧没有声明到这一槽）");
                return;
            }
            String type = locals.get(index);
            if (!compatible(type, expected)) {
                fail(instruction + ": 局部变量槽 " + index + " 是 " + type + "，要求 " + expected);
                return;
            }
            push(type);
        }

        private void storeLocal(int index, String type, String instruction) {
            while (locals.size() <= index) {
                locals.add(TOP);
            }
            locals.set(index, type);
            if (size(type) == 2) {
                while (locals.size() <= index + 1) {
                    locals.add(TOP);
                }
                locals.set(index + 1, TOP);
            }
        }

        private void popArguments(Type[] arguments, String instruction) {
            for (int index = arguments.length - 1; index >= 0; index--) {
                popExpecting(expectation(declared(arguments[index])), instruction);
            }
        }

        private void pushReturn(Type returned) {
            if (returned.getSort() != Type.VOID) {
                push(declared(returned));
            }
        }

        /** 顶上 n 个值按类别取出来（栈序：底 → 顶），用于 dup 家族重排。 */
        private List<String> take(int count, String instruction) {
            List<String> taken = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                taken.add(0, pop(instruction));
            }
            return taken;
        }

        private void pushAll(List<String> values) {
            values.forEach(this::push);
        }

        private static boolean allSingle(List<String> values) {
            return values.stream().allMatch(value -> ("J".equals(value) || "D".equals(value)) == false);
        }

        // ---- 帧与标签 ----

        @Override
        public void visitLabel(Label next) {
            super.visitLabel(next);
            label = next;
            instructionIndex = 0;
        }

        @Override
        public void visitFrame(int type, int numLocal, Object[] local, int numStack, Object[] stackEntries) {
            locals.clear();
            for (int index = 0; index < numLocal; index++) {
                String mapped = entry(local[index]);
                locals.add(mapped);
                if (size(mapped) == 2) {
                    locals.add(TOP);
                }
            }
            super.visitFrame(type, numLocal, local, numStack, stackEntries);
            stack.clear();
            for (int index = 0; index < numStack; index++) {
                stack.add(entry(stackEntries[index]));
            }
            instructionIndex = 0;
            unreachable = false;
        }

        private static String entry(Object item) {
            if (item instanceof String internalName) {
                return internalName.startsWith("[") ? internalName : "L" + internalName + ";";
            }
            if (item instanceof Integer tag) {
                // Opcodes.TOP/INTEGER/… 是 Integer 常量而不是 int，switch 的 case 标签不接受它们。
                int kind = tag;
                if (kind == Opcodes.TOP) {
                    return TOP;
                }
                if (kind == Opcodes.INTEGER) {
                    return "I";
                }
                if (kind == Opcodes.FLOAT) {
                    return "F";
                }
                if (kind == Opcodes.LONG) {
                    return "J";
                }
                if (kind == Opcodes.DOUBLE) {
                    return "D";
                }
                if (kind == Opcodes.NULL) {
                    return NULL;
                }
            }
            return UNKNOWN;
        }

        // ---- 指令 ----

        @Override
        public void visitInsn(int opcode) {
            // 先转给链尾的 ClassWriter：标签偏移要它按同一条指令流算出来，判据才拿得到块起点。
            super.visitInsn(opcode);
            instructionIndex++;
            if (!live()) {
                return;
            }
            String text = MNEMONICS.getOrDefault(opcode, "opcode " + opcode);
            switch (opcode) {
                case Opcodes.NOP -> {}
                case Opcodes.ACONST_NULL -> push(NULL);
                case Opcodes.ICONST_M1, Opcodes.ICONST_0, Opcodes.ICONST_1, Opcodes.ICONST_2,
                        Opcodes.ICONST_3, Opcodes.ICONST_4, Opcodes.ICONST_5 -> push("I");
                case Opcodes.LCONST_0, Opcodes.LCONST_1 -> push("J");
                case Opcodes.FCONST_0, Opcodes.FCONST_1, Opcodes.FCONST_2 -> push("F");
                case Opcodes.DCONST_0, Opcodes.DCONST_1 -> push("D");
                case Opcodes.IALOAD -> {
                    popInt(text);
                    popArray("I", text);
                    push("I");
                }
                case Opcodes.LALOAD -> {
                    popInt(text);
                    popArray("J", text);
                    push("J");
                }
                case Opcodes.FALOAD -> {
                    popInt(text);
                    popArray("F", text);
                    push("F");
                }
                case Opcodes.DALOAD -> {
                    popInt(text);
                    popArray("D", text);
                    push("D");
                }
                case Opcodes.AALOAD -> {
                    popInt(text);
                    String array = popArray("reference", text);
                    push(array.startsWith("[") ? array.substring(1) : UNKNOWN);
                }
                case Opcodes.BALOAD, Opcodes.CALOAD, Opcodes.SALOAD -> {
                    popInt(text);
                    popArray("I", text);
                    push("I");
                }
                case Opcodes.IASTORE, Opcodes.BASTORE, Opcodes.CASTORE, Opcodes.SASTORE -> {
                    popInt(text);
                    popInt(text);
                    popArray("I", text);
                }
                case Opcodes.LASTORE -> {
                    popExpecting("J", text);
                    popInt(text);
                    popArray("J", text);
                }
                case Opcodes.FASTORE -> {
                    popExpecting("F", text);
                    popInt(text);
                    popArray("F", text);
                }
                case Opcodes.DASTORE -> {
                    popExpecting("D", text);
                    popInt(text);
                    popArray("D", text);
                }
                case Opcodes.AASTORE -> {
                    popReference(text);
                    popInt(text);
                    popArray("reference", text);
                }
                case Opcodes.POP -> pop(text);
                case Opcodes.POP2 -> pop2(text);
                case Opcodes.DUP -> {
                    String top = at(0);
                    if (top == null) {
                        fail(text + ": 操作数栈下溢");
                        return;
                    }
                    push(top);
                }
                case Opcodes.DUP_X1 -> dupX1(text);
                case Opcodes.DUP_X2 -> dupX2(text);
                case Opcodes.DUP2 -> dup2(text);
                case Opcodes.DUP2_X1 -> dup2X1(text);
                case Opcodes.DUP2_X2 -> dup2X2(text);
                case Opcodes.SWAP -> {
                    String first = pop(text);
                    String second = pop(text);
                    push(first);
                    push(second);
                }
                case Opcodes.IADD, Opcodes.ISUB, Opcodes.IMUL, Opcodes.IDIV, Opcodes.IREM,
                        Opcodes.IAND, Opcodes.IOR, Opcodes.IXOR -> {
                    popInt(text);
                    popInt(text);
                    push("I");
                }
                case Opcodes.LADD, Opcodes.LSUB, Opcodes.LMUL, Opcodes.LDIV, Opcodes.LREM,
                        Opcodes.LAND, Opcodes.LOR, Opcodes.LXOR -> {
                    popExpecting("J", text);
                    popExpecting("J", text);
                    push("J");
                }
                case Opcodes.FADD, Opcodes.FSUB, Opcodes.FMUL, Opcodes.FDIV, Opcodes.FREM -> {
                    popExpecting("F", text);
                    popExpecting("F", text);
                    push("F");
                }
                case Opcodes.DADD, Opcodes.DSUB, Opcodes.DMUL, Opcodes.DDIV, Opcodes.DREM -> {
                    popExpecting("D", text);
                    popExpecting("D", text);
                    push("D");
                }
                case Opcodes.INEG -> {
                    popInt(text);
                    push("I");
                }
                case Opcodes.LNEG -> {
                    popExpecting("J", text);
                    push("J");
                }
                case Opcodes.FNEG -> {
                    popExpecting("F", text);
                    push("F");
                }
                case Opcodes.DNEG -> {
                    popExpecting("D", text);
                    push("D");
                }
                case Opcodes.ISHL, Opcodes.ISHR, Opcodes.IUSHR -> {
                    popInt(text);
                    popInt(text);
                    push("I");
                }
                case Opcodes.LSHL, Opcodes.LSHR, Opcodes.LUSHR -> {
                    popInt(text);
                    popExpecting("J", text);
                    push("J");
                }
                case Opcodes.I2L -> conversion(text, "I", "J");
                case Opcodes.I2F -> conversion(text, "I", "F");
                case Opcodes.I2D -> conversion(text, "I", "D");
                case Opcodes.L2I -> conversion(text, "J", "I");
                case Opcodes.L2F -> conversion(text, "J", "F");
                case Opcodes.L2D -> conversion(text, "J", "D");
                case Opcodes.F2I -> conversion(text, "F", "I");
                case Opcodes.F2L -> conversion(text, "F", "J");
                case Opcodes.F2D -> conversion(text, "F", "D");
                case Opcodes.D2I -> conversion(text, "D", "I");
                case Opcodes.D2L -> conversion(text, "D", "J");
                case Opcodes.D2F -> conversion(text, "D", "F");
                case Opcodes.I2B, Opcodes.I2C, Opcodes.I2S -> {
                    popInt(text);
                    push("I");
                }
                case Opcodes.LCMP -> {
                    popExpecting("J", text);
                    popExpecting("J", text);
                    push("I");
                }
                case Opcodes.FCMPL, Opcodes.FCMPG -> {
                    popExpecting("F", text);
                    popExpecting("F", text);
                    push("I");
                }
                case Opcodes.DCMPL, Opcodes.DCMPG -> {
                    popExpecting("D", text);
                    popExpecting("D", text);
                    push("I");
                }
                case Opcodes.IRETURN -> {
                    popInt(text);
                    unreachable = true;
                }
                case Opcodes.LRETURN -> {
                    popExpecting("J", text);
                    unreachable = true;
                }
                case Opcodes.FRETURN -> {
                    popExpecting("F", text);
                    unreachable = true;
                }
                case Opcodes.DRETURN -> {
                    popExpecting("D", text);
                    unreachable = true;
                }
                case Opcodes.ARETURN -> {
                    popReference(text);
                    unreachable = true;
                }
                case Opcodes.RETURN -> unreachable = true;
                case Opcodes.ARRAYLENGTH -> {
                    popArray("any", text);
                    push("I");
                }
                case Opcodes.ATHROW -> {
                    popReference(text);
                    unreachable = true;
                }
                case Opcodes.MONITORENTER, Opcodes.MONITOREXIT -> popReference(text);
                default -> fail(text + ": 本校验不认识这条指令，不能替它担保");
            }
        }

        private void conversion(String text, String from, String to) {
            popExpecting(from, text);
            push(to);
        }

        private void pop2(String text) {
            if (size(pop(text)) != 2) {
                popSingle(text);
            }
        }

        private void dupX1(String text) {
            List<String> taken = take(2, text);
            if (!allSingle(taken)) {
                fail(text + ": 需要两个 1 槽值");
                return;
            }
            String first = taken.get(1);
            String second = taken.get(0);
            pushAll(List.of(first, second, first));
        }

        private void dupX2(String text) {
            List<String> top = take(1, text);
            List<String> below = take(2, text);
            String first = top.get(0);
            if (size(first) != 1) {
                fail(text + ": 顶上的值必须是 1 槽");
                return;
            }
            String deepest = below.get(0);
            String middle = below.get(1);
            if (size(middle) == 2) {
                pushAll(List.of(first, middle, first));
                return;
            }
            if (size(deepest) != 1) {
                fail(text + ": 需要「一个 2 槽值」或「两个 1 槽值」在下面");
                return;
            }
            pushAll(List.of(first, deepest, middle, first));
        }

        private void dup2(String text) {
            String first = pop(text);
            if (size(first) == 2) {
                pushAll(List.of(first, first));
                return;
            }
            String second = popSingle(text);
            pushAll(List.of(second, first, second, first));
        }

        private void dup2X1(String text) {
            String first = pop(text);
            if (size(first) == 2) {
                // 形态 2：…, v2(1 槽), v1(2 槽) → …, v1, v2, v1
                String second = popSingle(text);
                pushAll(List.of(first, second, first));
                return;
            }
            // 形态 1：…, v3, v2, v1 全 1 槽 → …, v2, v1, v3, v2, v1
            String second = popSingle(text);
            String third = popSingle(text);
            pushAll(List.of(second, first, third, second, first));
        }

        private void dup2X2(String text) {
            String first = pop(text);
            if (size(first) == 2) {
                String second = pop(text);
                if (size(second) == 2) {
                    // 形态 4：…, v2(2 槽), v1(2 槽) → …, v1, v2, v1
                    pushAll(List.of(first, second, first));
                    return;
                }
                // 形态 2：…, v3, v2（各 1 槽）, v1(2 槽) → …, v1, v3, v2, v1
                String third = popSingle(text);
                pushAll(List.of(first, third, second, first));
                return;
            }
            String second = popSingle(text);
            String third = pop(text);
            if (size(third) == 2) {
                // 形态 3：…, v3(2 槽), v2, v1（各 1 槽）→ …, v2, v1, v3, v2, v1
                pushAll(List.of(second, first, third, second, first));
                return;
            }
            // 形态 1：…, v4, v3, v2, v1 全 1 槽 → …, v2, v1, v4, v3, v2, v1
            String fourth = popSingle(text);
            pushAll(List.of(second, first, fourth, third, second, first));
        }

        @Override
        public void visitIntInsn(int opcode, int operand) {
            // 先转给链尾的 ClassWriter：标签偏移要它按同一条指令流算出来，判据才拿得到块起点。
            super.visitIntInsn(opcode, operand);
            instructionIndex++;
            if (!live()) {
                return;
            }
            switch (opcode) {
                case Opcodes.BIPUSH, Opcodes.SIPUSH -> push("I");
                case Opcodes.NEWARRAY -> {
                    popInt("newarray");
                    switch (operand) {
                        case Opcodes.T_BOOLEAN -> push("[Z");
                        case Opcodes.T_CHAR -> push("[C");
                        case Opcodes.T_FLOAT -> push("[F");
                        case Opcodes.T_DOUBLE -> push("[D");
                        case Opcodes.T_BYTE -> push("[B");
                        case Opcodes.T_SHORT -> push("[S");
                        case Opcodes.T_INT -> push("[I");
                        case Opcodes.T_LONG -> push("[J");
                        default -> fail("newarray: 未知的数组元素类型 " + operand);
                    }
                }
                default -> fail("opcode " + opcode + ": 不是 int 型指令");
            }
        }

        @Override
        public void visitVarInsn(int opcode, int varIndex) {
            // 先转给链尾的 ClassWriter：标签偏移要它按同一条指令流算出来，判据才拿得到块起点。
            super.visitVarInsn(opcode, varIndex);
            instructionIndex++;
            if (!live()) {
                return;
            }
            String text = MNEMONICS.getOrDefault(opcode, "var " + opcode);
            switch (opcode) {
                case Opcodes.ILOAD -> loadLocal(varIndex, "I", text);
                case Opcodes.LLOAD -> loadLocal(varIndex, "J", text);
                case Opcodes.FLOAD -> loadLocal(varIndex, "F", text);
                case Opcodes.DLOAD -> loadLocal(varIndex, "D", text);
                case Opcodes.ALOAD -> loadLocal(varIndex, "reference", text);
                case Opcodes.ISTORE -> storeLocal(varIndex, popExpecting("I", text), text);
                case Opcodes.LSTORE -> storeLocal(varIndex, popExpecting("J", text), text);
                case Opcodes.FSTORE -> storeLocal(varIndex, popExpecting("F", text), text);
                case Opcodes.DSTORE -> storeLocal(varIndex, popExpecting("D", text), text);
                case Opcodes.ASTORE -> {
                    String value = popExpecting("reference", text);
                    storeLocal(varIndex, value, text);
                }
                case Opcodes.RET -> fail("ret: 本校验不支持子程序（JSR/RET 只出现在 Java 6 之前的字节里）");
                default -> fail("opcode " + opcode + ": 不是局部变量指令");
            }
        }

        @Override
        public void visitIincInsn(int varIndex, int increment) {
            // 先转给链尾的 ClassWriter：标签偏移要它按同一条指令流算出来，判据才拿得到块起点。
            super.visitIincInsn(varIndex, increment);
            instructionIndex++;
            if (!live()) {
                return;
            }
            if (varIndex >= locals.size() || !compatible(locals.get(varIndex), "I")) {
                fail("iinc: 局部变量槽 " + varIndex + " 不是 int 型");
            }
        }

        @Override
        public void visitJumpInsn(int opcode, Label target) {
            // 先转给链尾的 ClassWriter：标签偏移要它按同一条指令流算出来，判据才拿得到块起点。
            super.visitJumpInsn(opcode, target);
            instructionIndex++;
            if (!live()) {
                return;
            }
            String text = MNEMONICS.getOrDefault(opcode, "jump " + opcode);
            switch (opcode) {
                case Opcodes.IFEQ, Opcodes.IFNE, Opcodes.IFLT, Opcodes.IFGE, Opcodes.IFGT, Opcodes.IFLE ->
                        popInt(text);
                case Opcodes.IF_ICMPEQ, Opcodes.IF_ICMPNE, Opcodes.IF_ICMPLT, Opcodes.IF_ICMPGE,
                        Opcodes.IF_ICMPGT, Opcodes.IF_ICMPLE -> {
                    popInt(text);
                    popInt(text);
                }
                case Opcodes.IF_ACMPEQ, Opcodes.IF_ACMPNE -> {
                    popReference(text);
                    popReference(text);
                }
                case Opcodes.IFNULL, Opcodes.IFNONNULL -> popReference(text);
                case Opcodes.GOTO -> unreachable = true;
                case Opcodes.JSR -> fail("jsr: 本校验不支持子程序（JSR/RET 只出现在 Java 6 之前的字节里）");
                default -> fail("opcode " + opcode + ": 不是跳转指令");
            }
        }

        @Override
        public void visitLdcInsn(Object value) {
            // 先转给链尾的 ClassWriter：标签偏移要它按同一条指令流算出来，判据才拿得到块起点。
            super.visitLdcInsn(value);
            instructionIndex++;
            if (!live()) {
                return;
            }
            if (value instanceof Integer) {
                push("I");
            } else if (value instanceof Long) {
                push("J");
            } else if (value instanceof Float) {
                push("F");
            } else if (value instanceof Double) {
                push("D");
            } else if (value instanceof String) {
                push("Ljava/lang/String;");
            } else if (value instanceof Type type) {
                push(type.getSort() == Type.METHOD ? "Ljava/lang/invoke/MethodType;" : "Ljava/lang/Class;");
            } else if (value instanceof Handle) {
                push("Ljava/lang/invoke/MethodHandle;");
            } else {
                push(UNKNOWN);
            }
        }

        /** 描述符 → 检查用的期望类别：对象/数组都是「引用」，基本类型按精确类别。 */
        private static String expectation(String declaredType) {
            return declaredType.startsWith("L") || declaredType.startsWith("[") ? "reference" : declaredType;
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String fieldName, String descriptor) {
            // 先转给链尾的 ClassWriter：标签偏移要它按同一条指令流算出来，判据才拿得到块起点。
            super.visitFieldInsn(opcode, owner, fieldName, descriptor);
            instructionIndex++;
            if (!live()) {
                return;
            }
            String type = declared(Type.getType(descriptor));
            String expected = expectation(type);
            switch (opcode) {
                case Opcodes.GETSTATIC -> push(type);
                case Opcodes.PUTSTATIC -> popExpecting(expected, "putstatic " + fieldName);
                case Opcodes.GETFIELD -> {
                    popReference("getfield " + fieldName);
                    push(type);
                }
                case Opcodes.PUTFIELD -> {
                    popExpecting(expected, "putfield " + fieldName);
                    popReference("putfield " + fieldName);
                }
                default -> fail("opcode " + opcode + ": 不是字段指令");
            }
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String methodName, String descriptor, boolean isInterface) {
            // 先转给链尾的 ClassWriter：标签偏移要它按同一条指令流算出来，判据才拿得到块起点。
            super.visitMethodInsn(opcode, owner, methodName, descriptor, isInterface);
            instructionIndex++;
            if (!live()) {
                return;
            }
            Type method = Type.getMethodType(descriptor);
            popArguments(method.getArgumentTypes(), methodName);
            if (opcode != Opcodes.INVOKESTATIC) {
                popReference(methodName);
            }
            pushReturn(method.getReturnType());
        }

        @Override
        public void visitInvokeDynamicInsn(String methodName, String descriptor, Handle bootstrap, Object... arguments) {
            // 先转给链尾的 ClassWriter：标签偏移要它按同一条指令流算出来，判据才拿得到块起点。
            super.visitInvokeDynamicInsn(methodName, descriptor, bootstrap, arguments);
            instructionIndex++;
            if (!live()) {
                return;
            }
            Type method = Type.getMethodType(descriptor);
            popArguments(method.getArgumentTypes(), methodName);
            pushReturn(method.getReturnType());
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            // 先转给链尾的 ClassWriter：标签偏移要它按同一条指令流算出来，判据才拿得到块起点。
            super.visitTypeInsn(opcode, type);
            instructionIndex++;
            if (!live()) {
                return;
            }
            switch (opcode) {
                case Opcodes.NEW -> push("L" + type + ";");
                case Opcodes.ANEWARRAY -> {
                    popInt("anewarray");
                    push("[" + (type.startsWith("[") ? type : "L" + type + ";"));
                }
                case Opcodes.CHECKCAST -> {
                    popReference("checkcast " + type);
                    push(type.startsWith("[") ? type : "L" + type + ";");
                }
                case Opcodes.INSTANCEOF -> {
                    popReference("instanceof " + type);
                    push("I");
                }
                default -> fail("opcode " + opcode + ": 不是类型指令");
            }
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int dimensions) {
            // 先转给链尾的 ClassWriter：标签偏移要它按同一条指令流算出来，判据才拿得到块起点。
            super.visitMultiANewArrayInsn(descriptor, dimensions);
            instructionIndex++;
            if (!live()) {
                return;
            }
            for (int index = 0; index < dimensions; index++) {
                popInt("multianewarray");
            }
            push(descriptor);
        }

        @Override
        public void visitTableSwitchInsn(int min, int max, Label dflt, Label... labels) {
            super.visitTableSwitchInsn(min, max, dflt, labels);
            instructionIndex++;
            if (live()) {
                popInt("tableswitch");
                unreachable = true;
            }
        }

        @Override
        public void visitLookupSwitchInsn(Label dflt, int[] keys, Label[] labels) {
            super.visitLookupSwitchInsn(dflt, keys, labels);
            instructionIndex++;
            if (live()) {
                popInt("lookupswitch");
                unreachable = true;
            }
        }
    }

    /**
     * 助记符表：只为证据里的「哪一条指令」。逐条列出来而不是反射 {@code Opcodes} 的字段——
     * 那一堆常量里有非 opcode 的 int 字段（{@code ACC_PUBLIC} 之类），按值反查会串。
     */
    private static final Map<Integer, String> MNEMONICS = Map.ofEntries(
            Map.entry(Opcodes.NOP, "nop"),
            Map.entry(Opcodes.ACONST_NULL, "aconst_null"),
            Map.entry(Opcodes.ICONST_M1, "iconst_m1"),
            Map.entry(Opcodes.ICONST_0, "iconst_0"),
            Map.entry(Opcodes.ICONST_1, "iconst_1"),
            Map.entry(Opcodes.ICONST_2, "iconst_2"),
            Map.entry(Opcodes.ICONST_3, "iconst_3"),
            Map.entry(Opcodes.ICONST_4, "iconst_4"),
            Map.entry(Opcodes.ICONST_5, "iconst_5"),
            Map.entry(Opcodes.LCONST_0, "lconst_0"),
            Map.entry(Opcodes.LCONST_1, "lconst_1"),
            Map.entry(Opcodes.FCONST_0, "fconst_0"),
            Map.entry(Opcodes.FCONST_1, "fconst_1"),
            Map.entry(Opcodes.FCONST_2, "fconst_2"),
            Map.entry(Opcodes.DCONST_0, "dconst_0"),
            Map.entry(Opcodes.DCONST_1, "dconst_1"),
            Map.entry(Opcodes.IALOAD, "iaload"),
            Map.entry(Opcodes.LALOAD, "laload"),
            Map.entry(Opcodes.FALOAD, "faload"),
            Map.entry(Opcodes.DALOAD, "daload"),
            Map.entry(Opcodes.AALOAD, "aaload"),
            Map.entry(Opcodes.BALOAD, "baload"),
            Map.entry(Opcodes.CALOAD, "caload"),
            Map.entry(Opcodes.SALOAD, "saload"),
            Map.entry(Opcodes.IASTORE, "iastore"),
            Map.entry(Opcodes.LASTORE, "lastore"),
            Map.entry(Opcodes.FASTORE, "fastore"),
            Map.entry(Opcodes.DASTORE, "dastore"),
            Map.entry(Opcodes.AASTORE, "aastore"),
            Map.entry(Opcodes.BASTORE, "bastore"),
            Map.entry(Opcodes.CASTORE, "castore"),
            Map.entry(Opcodes.SASTORE, "sastore"),
            Map.entry(Opcodes.POP, "pop"),
            Map.entry(Opcodes.POP2, "pop2"),
            Map.entry(Opcodes.DUP, "dup"),
            Map.entry(Opcodes.DUP_X1, "dup_x1"),
            Map.entry(Opcodes.DUP_X2, "dup_x2"),
            Map.entry(Opcodes.DUP2, "dup2"),
            Map.entry(Opcodes.DUP2_X1, "dup2_x1"),
            Map.entry(Opcodes.DUP2_X2, "dup2_x2"),
            Map.entry(Opcodes.SWAP, "swap"),
            Map.entry(Opcodes.IADD, "iadd"),
            Map.entry(Opcodes.LADD, "ladd"),
            Map.entry(Opcodes.FADD, "fadd"),
            Map.entry(Opcodes.DADD, "dadd"),
            Map.entry(Opcodes.ISUB, "isub"),
            Map.entry(Opcodes.LSUB, "lsub"),
            Map.entry(Opcodes.FSUB, "fsub"),
            Map.entry(Opcodes.DSUB, "dsub"),
            Map.entry(Opcodes.IMUL, "imul"),
            Map.entry(Opcodes.LMUL, "lmul"),
            Map.entry(Opcodes.FMUL, "fmul"),
            Map.entry(Opcodes.DMUL, "dmul"),
            Map.entry(Opcodes.IDIV, "idiv"),
            Map.entry(Opcodes.LDIV, "ldiv"),
            Map.entry(Opcodes.FDIV, "fdiv"),
            Map.entry(Opcodes.DDIV, "ddiv"),
            Map.entry(Opcodes.IREM, "irem"),
            Map.entry(Opcodes.LREM, "lrem"),
            Map.entry(Opcodes.FREM, "frem"),
            Map.entry(Opcodes.DREM, "drem"),
            Map.entry(Opcodes.INEG, "ineg"),
            Map.entry(Opcodes.LNEG, "lneg"),
            Map.entry(Opcodes.FNEG, "fneg"),
            Map.entry(Opcodes.DNEG, "dneg"),
            Map.entry(Opcodes.ISHL, "ishl"),
            Map.entry(Opcodes.LSHL, "lshl"),
            Map.entry(Opcodes.ISHR, "ishr"),
            Map.entry(Opcodes.LSHR, "lshr"),
            Map.entry(Opcodes.IUSHR, "iushr"),
            Map.entry(Opcodes.LUSHR, "lushr"),
            Map.entry(Opcodes.IAND, "iand"),
            Map.entry(Opcodes.LAND, "land"),
            Map.entry(Opcodes.IOR, "ior"),
            Map.entry(Opcodes.LOR, "lor"),
            Map.entry(Opcodes.IXOR, "ixor"),
            Map.entry(Opcodes.LXOR, "lxor"),
            Map.entry(Opcodes.IINC, "iinc"),
            Map.entry(Opcodes.I2L, "i2l"),
            Map.entry(Opcodes.I2F, "i2f"),
            Map.entry(Opcodes.I2D, "i2d"),
            Map.entry(Opcodes.L2I, "l2i"),
            Map.entry(Opcodes.L2F, "l2f"),
            Map.entry(Opcodes.L2D, "l2d"),
            Map.entry(Opcodes.F2I, "f2i"),
            Map.entry(Opcodes.F2L, "f2l"),
            Map.entry(Opcodes.F2D, "f2d"),
            Map.entry(Opcodes.D2I, "d2i"),
            Map.entry(Opcodes.D2L, "d2l"),
            Map.entry(Opcodes.D2F, "d2f"),
            Map.entry(Opcodes.I2B, "i2b"),
            Map.entry(Opcodes.I2C, "i2c"),
            Map.entry(Opcodes.I2S, "i2s"),
            Map.entry(Opcodes.LCMP, "lcmp"),
            Map.entry(Opcodes.FCMPL, "fcmpl"),
            Map.entry(Opcodes.FCMPG, "fcmpg"),
            Map.entry(Opcodes.DCMPL, "dcmpl"),
            Map.entry(Opcodes.DCMPG, "dcmpg"),
            Map.entry(Opcodes.IFEQ, "ifeq"),
            Map.entry(Opcodes.IFNE, "ifne"),
            Map.entry(Opcodes.IFLT, "iflt"),
            Map.entry(Opcodes.IFGE, "ifge"),
            Map.entry(Opcodes.IFGT, "ifgt"),
            Map.entry(Opcodes.IFLE, "ifle"),
            Map.entry(Opcodes.IF_ICMPEQ, "if_icmpeq"),
            Map.entry(Opcodes.IF_ICMPNE, "if_icmpne"),
            Map.entry(Opcodes.IF_ICMPLT, "if_icmplt"),
            Map.entry(Opcodes.IF_ICMPGE, "if_icmpge"),
            Map.entry(Opcodes.IF_ICMPGT, "if_icmpgt"),
            Map.entry(Opcodes.IF_ICMPLE, "if_icmple"),
            Map.entry(Opcodes.IF_ACMPEQ, "if_acmpeq"),
            Map.entry(Opcodes.IF_ACMPNE, "if_acmpne"),
            Map.entry(Opcodes.GOTO, "goto"),
            Map.entry(Opcodes.JSR, "jsr"),
            Map.entry(Opcodes.RET, "ret"),
            Map.entry(Opcodes.TABLESWITCH, "tableswitch"),
            Map.entry(Opcodes.LOOKUPSWITCH, "lookupswitch"),
            Map.entry(Opcodes.IRETURN, "ireturn"),
            Map.entry(Opcodes.LRETURN, "lreturn"),
            Map.entry(Opcodes.FRETURN, "freturn"),
            Map.entry(Opcodes.DRETURN, "dreturn"),
            Map.entry(Opcodes.ARETURN, "areturn"),
            Map.entry(Opcodes.RETURN, "return"),
            Map.entry(Opcodes.GETSTATIC, "getstatic"),
            Map.entry(Opcodes.PUTSTATIC, "putstatic"),
            Map.entry(Opcodes.GETFIELD, "getfield"),
            Map.entry(Opcodes.PUTFIELD, "putfield"),
            Map.entry(Opcodes.INVOKEVIRTUAL, "invokevirtual"),
            Map.entry(Opcodes.INVOKESPECIAL, "invokespecial"),
            Map.entry(Opcodes.INVOKESTATIC, "invokestatic"),
            Map.entry(Opcodes.INVOKEINTERFACE, "invokeinterface"),
            Map.entry(Opcodes.INVOKEDYNAMIC, "invokedynamic"),
            Map.entry(Opcodes.NEW, "new"),
            Map.entry(Opcodes.NEWARRAY, "newarray"),
            Map.entry(Opcodes.ANEWARRAY, "anewarray"),
            Map.entry(Opcodes.ARRAYLENGTH, "arraylength"),
            Map.entry(Opcodes.ATHROW, "athrow"),
            Map.entry(Opcodes.CHECKCAST, "checkcast"),
            Map.entry(Opcodes.INSTANCEOF, "instanceof"),
            Map.entry(Opcodes.MONITORENTER, "monitorenter"),
            Map.entry(Opcodes.MONITOREXIT, "monitorexit"),
            Map.entry(Opcodes.MULTIANEWARRAY, "multianewarray"),
            Map.entry(Opcodes.IFNULL, "ifnull"),
            Map.entry(Opcodes.IFNONNULL, "ifnonnull"),
            Map.entry(Opcodes.BIPUSH, "bipush"),
            Map.entry(Opcodes.SIPUSH, "sipush"),
            Map.entry(Opcodes.ILOAD, "iload"),
            Map.entry(Opcodes.LLOAD, "lload"),
            Map.entry(Opcodes.FLOAD, "fload"),
            Map.entry(Opcodes.DLOAD, "dload"),
            Map.entry(Opcodes.ALOAD, "aload"),
            Map.entry(Opcodes.ISTORE, "istore"),
            Map.entry(Opcodes.LSTORE, "lstore"),
            Map.entry(Opcodes.FSTORE, "fstore"),
            Map.entry(Opcodes.DSTORE, "dstore"),
            Map.entry(Opcodes.ASTORE, "astore"),
            Map.entry(Opcodes.LDC, "ldc"));
}
