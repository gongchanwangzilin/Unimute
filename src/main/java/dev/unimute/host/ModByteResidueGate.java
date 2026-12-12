package dev.unimute.host;

import dev.unimute.host.WrittenBytecodeVerification.WrittenBytecodeInvalid;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;
import java.util.function.Consumer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.signature.SignatureReader;
import org.objectweb.asm.signature.SignatureVisitor;

/**
 * 模组字节的残留名闸门：投影之后的模组字节里，凡是我们<b>知道要换掉</b>的类名都不许留下。
 *
 * <p><b>为什么这道门必须存在。</b>{@link RemappedGameClasses} 那一侧早就有同一道门
 * （{@link ObfuscatedNameResidue}），模组这一侧没有。缺的后果不是「慢一点」：模组字节里留着一个
 * 我们明知该换成 intermediary 的官方名，运行期就是在那个类第一次被链接时 {@code NoClassDefFoundError}，
 * 而那条栈指向模组——玩家看到的是「这个模组坏了」，责任在我们没有把名字换完。
 *
 * <h2>三种结局必须分开，判据各一条（合起来就分不清了）</h2>
 *
 * <ol>
 *   <li><b>没有残留</b>：放行，一行都不记。产物里没有「本该换的名字」，我们不该为它记账。</li>
 *   <li><b>有残留，但表里没有这一行</b>（我们没覆盖到）：记能力缺口，<b>默认继续加载</b>。
 *       表是我们产出的，缺行是我们的债，不是模组写错；拒了就是误杀，而且归因方向反了。</li>
 *   <li><b>有残留，表里明明有映射却没替换</b>：{@link WrittenBytecodeInvalid}（码
 *       {@code WRITTEN_BYTECODE_INVALID}，归 {@code LOADER_DEFECT}），拒，并带证据：
 *       类名、成员位置、残留名、表里该换成什么、以及这个字符串在类文件里的字节位置。</li>
 * </ol>
 *
 * <h2>判据只有一份，在调用方手里</h2>
 *
 * <p>「表里有没有」不由本类回答：本类只问 {@link Naming}。{@link ModByteProjection} 把它**同一条**
 * 查找顺序（先投影表、再索引别名表，与 {@code OfficialNames#map} 一致）交进来，所以这道门与投影器
 * 不会对同一个名字给出两个答案——两个判据并存时，最坏的结果是门说「该换」而投影说「不用换」，
 * 于是每一件正常模组都被拒。
 *
 * <p><b>「目标真的没有」与「我们没取到」必须能分开。</b>{@link Naming} 的回答是三态，不是布尔：
 * {@link Standing.Mapped}（表里有那一行）、{@link Standing.Uncovered}（这一类名字我们的表**结构上**
 * 就不覆盖，证据随答复一起带上：查过几张表、多少行、别名表多少行）、{@link Standing.Neither}
 * （与投影无关：模组自己的类、{@code java/**}、我们提供的垫片）。判不出来的一律不进缺口台账——
 * 把「我们视野外的正常名字」记成债会凭空造出几百条假缺口（{@code ModByteProjection} 里那条
 * 「按前缀筛会造出两三百条假债」的实测记录说的就是这件事）。
 *
 * <p><b>观测不进制品声明通道。</b>本类记的缺口交给调用方走宿主缺口台账；一个字节都不写进
 * {@code UnmappedDeclaration}——那里只装制品自己的声明，塞进去等于替模组伪造一条它没说过的话。
 */
final class ModByteResidueGate {

    private ModByteResidueGate() {}

    /** 一个类名在我们眼里的地位：三态，与 {@code HostNameMappings.ClassResolution} 一一对应。 */
    sealed interface Standing {

        /** 表里有这一行，且目标名与原名不同：这个名字**必须**被替换。 */
        record Mapped(String target) implements Standing {}

        /**
         * 这个名字属于「我们的表结构上不覆盖」的一类，而字节里仍然带着它。
         *
         * @param evidence 判据规模原样：查过几张表、多少行、索引别名多少行。没有它，「目标真的没有」
         *     与「我们没取到」在报表上是同一句话。
         */
        record Uncovered(String evidence) implements Standing {}

        /** 与投影无关：模组自己的类、JDK 类、我们提供的垫片，或表里登记为同名的类（投影已完成）。 */
        record Neither() implements Standing {}
    }

    /** 「这个名字在我们眼里是什么」的唯一回答者；由 {@link ModByteProjection} 提供。 */
    interface Naming {

        Standing standingOf(String internalName);

        /** 本次判据的规模（写进缺口与拒绝的证据）：表几张、多少行、别名表多少行。 */
        String describe();
    }

    /** 一处「表里没有这一行」的残留：调用方把它记进能力缺口台账，**不拒**。 */
    record Gap(String name, String where, String detail) {}

    /**
     * 校验一份投影之后的模组字节。
     *
     * @param binaryName 点分二进制名，只用于证据与去重
     * @param modId      归属模组 id，只用于证据
     * @param bytes      即将交给 {@code defineClass} 的模组字节
     * @param naming     我们这一次的表（判据只有这一份）
     * @param uncoveredSink 每一处「表里没有这一行」的残留交出去记缺口；同一名字只交一次
     * @throws WrittenBytecodeInvalid 表里有映射、输出里却仍是原名的残留：这是加载器缺陷，必须拒
     */
    static void requireNoResidue(
            String binaryName, String modId, byte[] bytes, Naming naming, Consumer<Gap> uncoveredSink) {
        Objects.requireNonNull(binaryName, "binaryName");
        Objects.requireNonNull(modId, "modId");
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(naming, "naming");
        Objects.requireNonNull(uncoveredSink, "uncoveredSink");
        List<Reference> references = scan(binaryName, bytes);
        // 名单按「名字 + 位置」排：同一份字节跑两次必须给出同一条消息（仓库的确定性条款）。
        Map<String, String> residues = new TreeMap<>();
        Map<String, Gap> gaps = new TreeMap<>();
        for (Reference reference : references) {
            Standing standing = naming.standingOf(reference.name());
            if (standing instanceof Standing.Mapped mapped) {
                residues.putIfAbsent(reference.name() + " @ " + reference.where(), evidence(reference, mapped, bytes));
            } else if (standing instanceof Standing.Uncovered uncovered) {
                gaps.putIfAbsent(reference.name(), new Gap(reference.name(), reference.where(),
                        "模组 " + modId + " 的类 " + binaryName + " 在 " + reference.where()
                                + " 引用 " + reference.name() + "，" + uncovered.evidence()
                                + "；判据=" + naming.describe()
                                + "；这是我们的表没覆盖到这一类名字（能力缺口，继续加载），"
                                + "不是模组写错"));
            }
        }
        for (Gap gap : gaps.values()) {
            uncoveredSink.accept(gap);
        }
        if (residues.isEmpty()) {
            return;
        }
        throw new WrittenBytecodeInvalid(
                binaryName + " <mod-residue>",
                "投影后的模组字节里仍有 " + residues.size() + " 处表里明明有映射却没替换的类名"
                        + "（mod=" + modId + "，判据=" + naming.describe() + "）：" + residues.values()
                        + " —— 这份字节运行期会按官方名去解析，而宿主里那个类的名字是 intermediary，报错却指向模组");
    }

    /** 一条拒绝证据：位置、名字、表里的目标名、以及名字在类文件里的字节位置。 */
    private static String evidence(Reference reference, Standing.Mapped mapped, byte[] bytes) {
        return "[" + reference.where() + "] 残留 " + reference.name() + "，表里它应换成 " + mapped.target()
                + "，输出里仍是原名，" + offset(bytes, reference.name());
    }

    /**
     * 名字在类文件里的字节位置：常量池里那段 UTF-8 的第一个字节。
     *
     * <p>为什么要有它：只报「哪个类里有个名字」时，读的人还得自己把 jar 解开、逐个 {@code javap} 去找；
     * 给一个偏移，同一份字节上一次 {@code xxd} 就能定位到证据。找不到时<b>说找不到</b>，不编一个数。
     */
    private static String offset(byte[] bytes, String internalName) {
        byte[] needle = internalName.getBytes(StandardCharsets.ISO_8859_1);
        OptionalInt first = firstIndexOf(bytes, needle);
        return first.isPresent()
                ? "字节位置=" + first.getAsInt() + " (0x" + Integer.toHexString(first.getAsInt()) + ")"
                : "字节位置=未定位（这份字节里找不到这段连续字节，判据给不出位置）";
    }

    private static OptionalInt firstIndexOf(byte[] haystack, byte[] needle) {
        if (needle.length == 0) {
            return OptionalInt.empty();
        }
        int last = haystack.length - needle.length;
        for (int start = 0; start <= last; start++) {
            int index = 0;
            while (index < needle.length && haystack[start + index] == needle[index]) {
                index++;
            }
            if (index == needle.length) {
                return OptionalInt.of(start);
            }
        }
        return OptionalInt.empty();
    }

    // ---- 扫描：覆盖面与游戏侧那道门一致 ----

    /**
     * 一个类文件里出现的类名。
     *
     * <p>覆盖面**必须**与 {@link ObfuscatedNameResidue} 一致（父类、接口、字段/方法描述符与签名、
     * 指令里的 owner/type/数组描述符、{@code LDC} 的类常量、{@code invokedynamic} 的引导方法与参数）：
     * 两道门看的位置不一样时，会出现「游戏侧拒、模组侧看不见」的缝，而缝里的字节恰好就是没走改写的那种。
     * 两侧分开实现而不是共用一份遍历，是因为判据不同：那边问 {@code IntermediaryNames#mapClass}，
     * 这边问投影表，而且这边要带位置证据。
     */
    private record Reference(String name, String where) {}

    private static List<Reference> scan(String binaryName, byte[] bytes) {
        Scanner scanner = new Scanner();
        try {
            new ClassReader(bytes).accept(scanner, 0);
        } catch (RuntimeException malformed) {
            throw new WrittenBytecodeInvalid(binaryName + " <class>", "类文件头读不出来，查不了残留名: " + malformed);
        }
        return scanner.references;
    }

    private static final class Scanner extends ClassVisitor {

        private final List<Reference> references = new ArrayList<>();

        private Scanner() {
            super(Opcodes.ASM9);
        }

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] interfaces) {
            add(superName, "父类");
            if (interfaces != null) {
                for (String implemented : interfaces) {
                    add(implemented, "接口声明");
                }
            }
            noteSignature(signature, true, "类签名");
        }

        @Override
        public FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
            addDescriptor(descriptor, "字段 " + name + " 的描述符");
            noteSignature(signature, false, "字段 " + name + " 的签名");
            return null;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            String method = "方法 " + name + descriptor;
            addDescriptor(descriptor, method + " 的描述符");
            noteSignature(signature, true, method + " 的签名");
            if (exceptions != null) {
                for (String thrown : exceptions) {
                    add(thrown, method + " 的 throws");
                }
            }
            return new InstructionScanner(this, method);
        }

        /**
         * 签名里的类名与描述符走同一条判据：抽出来，逐个问命名。
         *
         * <p>判据不按「整份签名映射后变没变」——那样只能看出「有没有东西被映射」，看不出
         * 「还有没有东西该映射却没换」。
         */
        private void noteSignature(String signature, boolean classOrMethod, String where) {
            // 没有签名 = 这个位置没有泛型元数据，判据不成立（不是「查不到所以放行」）。
            Optional.ofNullable(signature).ifPresent(text -> collectSignatureNames(text, classOrMethod, where));
        }

        private void collectSignatureNames(String signature, boolean classOrMethod, String where) {
            SignatureVisitor collector = new SignatureScanner(this, where);
            SignatureReader reader = new SignatureReader(signature);
            try {
                if (classOrMethod) {
                    reader.accept(collector);
                } else {
                    reader.acceptType(collector);
                }
            } catch (IllegalArgumentException malformed) {
                // 读不懂的签名不许当「没有残留」放过：判不了就拒，并把原文贴出来。
                throw new WrittenBytecodeInvalid(
                        "signature <unreadable>", "签名读不出来，无法判定有没有残留混淆名: " + signature);
            }
        }

        private void add(String internalName, String where) {
            if (internalName != null && !internalName.isEmpty()) {
                references.add(new Reference(internalName, where));
            }
        }

        private void addDescriptor(String descriptor, String where) {
            if (descriptor != null) {
                collectDescriptorTypes(descriptor, where);
            }
        }

        private void collectDescriptorTypes(String descriptor, String where) {
            if (descriptor.startsWith("(")) {
                Type method = Type.getMethodType(descriptor);
                addType(method.getReturnType(), where);
                for (Type argument : method.getArgumentTypes()) {
                    addType(argument, where);
                }
                return;
            }
            addType(Type.getType(descriptor), where);
        }

        private void addType(Type type, String where) {
            if (type.getSort() == Type.OBJECT) {
                add(type.getInternalName(), where);
            } else if (type.getSort() == Type.ARRAY) {
                addType(type.getElementType(), where);
            } else if (type.getSort() == Type.METHOD) {
                addDescriptor(type.getDescriptor(), where);
            }
        }

        private void addHandle(Handle handle, String where) {
            add(handle.getOwner(), where);
            addDescriptor(handle.getDesc(), where);
        }

        private void addConstant(Object constant, String where) {
            if (constant instanceof Type type) {
                addType(type, where);
            } else if (constant instanceof Handle handle) {
                addHandle(handle, where);
            } else if (constant instanceof ConstantDynamic dynamic) {
                addDescriptor(dynamic.getDescriptor(), where);
                addHandle(dynamic.getBootstrapMethod(), where);
                for (int i = 0; i < dynamic.getBootstrapMethodArgumentCount(); i++) {
                    addConstant(dynamic.getBootstrapMethodArgument(i), where);
                }
            }
            // 字符串常量**不在这里**：它是值，不是类型引用。把 LDC "net.minecraft..." 当残留，
            // 会拒掉每一个用反射字符串或配置键的正常模组；那一类的边界见 dual-loader-split 的 F2。
        }
    }

    /**
     * 从签名里抽类名：点式内部类（{@code Outer<TT;>.Inner}）按「外部全名 + {@code $} + 短名」还原，
     * 与映射表的类名拼接规则一致——只映射短名会把内外两层的判据混在一起。
     */
    private static final class SignatureScanner extends SignatureVisitor {

        private final Scanner owner;

        private final String where;

        private String outer;

        private SignatureScanner(Scanner owner, String where) {
            super(Opcodes.ASM9);
            this.owner = owner;
            this.where = where;
        }

        @Override
        public void visitClassType(String name) {
            outer = name;
            owner.add(name, where);
        }

        @Override
        public void visitInnerClassType(String name) {
            outer = outer + "$" + name;
            owner.add(outer, where);
        }
    }

    /** 指令里出现的类名：owner、类型、数组描述符、类常量、调用点。 */
    private static final class InstructionScanner extends MethodVisitor {

        private final Scanner owner;

        private final String method;

        private InstructionScanner(Scanner owner, String method) {
            super(Opcodes.ASM9);
            this.owner = owner;
            this.method = method;
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            this.owner.add(owner, method + " 的字段指令 owner");
            this.owner.addDescriptor(descriptor, method + " 的字段指令描述符");
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            this.owner.add(owner, method + " 的方法指令 owner");
            this.owner.addDescriptor(descriptor, method + " 的方法指令描述符");
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            owner.add(type, method + " 的类型指令");
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int dimensions) {
            owner.addDescriptor(descriptor, method + " 的多维数组指令");
        }

        @Override
        public void visitLdcInsn(Object value) {
            owner.addConstant(value, method + " 的类常量");
        }

        @Override
        public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrap, Object... arguments) {
            owner.addDescriptor(descriptor, method + " 的 invokedynamic 描述符");
            owner.addHandle(bootstrap, method + " 的 invokedynamic 引导方法");
            for (Object argument : arguments) {
                owner.addConstant(argument, method + " 的 invokedynamic 参数");
            }
        }
    }
}
