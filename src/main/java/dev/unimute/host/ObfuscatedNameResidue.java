package dev.unimute.host;

import dev.unimute.host.WrittenBytecodeVerification.WrittenBytecodeInvalid;
import java.util.Objects;
import java.util.Optional;
import java.util.SortedSet;
import java.util.TreeSet;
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
 * 改写后的类里不许还残留混淆类名：残留就说明这份字节没走改写器。
 *
 * <p>为什么这条比用例值钱：{@code com/mojang/blaze3d/**} 那批类的名字本身是明文，映射表不给它们
 * {@code class_} 名，于是「按对照表里有没有这个名字来判要不要改写」必然漏掉它们——它们的**名字不用变**，
 * 但**描述符里引用的混淆类型必须变**。一份没走改写器的字节在名字上看不出任何异常，直到运行期某个调用
 * 按 intermediary 描述符去解析，报一句 {@code NoSuchMethodError} 指回模组。
 *
 * <p>判据只有一条：输出里出现的每个类名，若它在对照表里有另一个名字（{@code mapClass(name) != name}），
 * 那就是残留。判据复用 {@link IntermediaryNames}，不另立一张表。
 *
 * <p>覆盖：父类、接口、字段与方法描述符、指令里的 owner/type/数组描述符、{@code LDC} 的类常量、
 * {@code invokedynamic} 的引导方法与参数，以及类/字段/方法签名（用 {@link IntermediaryNames#mapClass} 的映射结果比对，
 * 映射后仍与原文相同即有残留）。
 */
final class ObfuscatedNameResidue {

    private ObfuscatedNameResidue() {}

    /**
     * 校验一份改写后的字节。
     *
     * @param binaryName 点分二进制名，只用于证据
     * @param rewritten  即将被定义的字节
     * @param names      本次加载的对照表
     * @throws WrittenBytecodeInvalid 还残留混淆类名，消息里点名类与第一个残留名
     */
    static void requireNone(String binaryName, byte[] rewritten, IntermediaryNames names) {
        Objects.requireNonNull(binaryName, "binaryName");
        Objects.requireNonNull(rewritten, "rewritten");
        Objects.requireNonNull(names, "names");
        Collector collector = new Collector(names);
        try {
            new ClassReader(rewritten).accept(collector, 0);
        } catch (RuntimeException malformed) {
            throw new WrittenBytecodeInvalid(binaryName + " <class>", "类文件头读不出来，查不了残留名: " + malformed);
        }
        SortedSet<String> residues = new TreeSet<>();
        for (String reference : collector.references) {
            if (!names.mapClass(reference).equals(reference)) {
                residues.add(reference);
            }
        }
        if (!residues.isEmpty()) {
            throw new WrittenBytecodeInvalid(
                    binaryName + " <residue>",
                    "改写后仍引用混淆类名 " + residues
                            + "（对照表里这些名字另有 intermediary 名）——这份字节没走改写器，"
                            + "运行期会按 intermediary 描述符解析失败");
        }
    }

    /** 收集类文件里所有出现的类名，外加第一处「签名映射后仍与原文相同」的证据。 */
    private static final class Collector extends ClassVisitor {

        private final IntermediaryNames names;
        private final SortedSet<String> references = new TreeSet<>();

        private Collector(IntermediaryNames names) {
            super(Opcodes.ASM9);
            this.names = names;
        }

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] interfaces) {
            add(superName);
            if (interfaces != null) {
                for (String implemented : interfaces) {
                    add(implemented);
                }
            }
            noteSignature(signature, true);
        }

        @Override
        public FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
            addDescriptor(descriptor);
            noteSignature(signature, false);
            return null;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            addDescriptor(descriptor);
            noteSignature(signature, true);
            if (exceptions != null) {
                for (String thrown : exceptions) {
                    add(thrown);
                }
            }
            return new InstructionCollector(this);
        }

        /**
         * 签名里的类名与描述符走同一条判据：抽出来，逐个问对照表有没有另一个名字。
         *
         * <p>判据不按「整份签名映射后变没变」——那样只能看出「有没有东西被映射」，看不出
         * 「还有没有东西该映射却没映射」。抽名字才能与描述符那一路共用 {@code mapClass}。
         */
        private void noteSignature(String signature, boolean classOrMethod) {
            Optional.ofNullable(signature).ifPresent(text -> collectSignatureNames(text, classOrMethod));
        }

        private void collectSignatureNames(String signature, boolean classOrMethod) {
            SignatureVisitor collector = new SignatureNameCollector(this);
            SignatureReader reader = new SignatureReader(signature);
            try {
                // 类签名与方法签名走 accept（前者带形式类型参数、后者带参数列表），只有字段/类型签名走 acceptType。
                if (classOrMethod) {
                    reader.accept(collector);
                } else {
                    reader.acceptType(collector);
                }
            } catch (IllegalArgumentException malformed) {
                // 读不懂的签名不许当「没有残留」放过：判不了就拒，并把它原样贴出来。
                throw new WrittenBytecodeInvalid(
                        "signature <unreadable>", "签名读不出来，无法判定有没有残留混淆名: " + signature);
            }
        }

        private void add(String internalName) {
            if (internalName != null) {
                references.add(internalName);
            }
        }

        private void addDescriptor(String descriptor) {
            Optional.ofNullable(descriptor).ifPresent(this::collectDescriptorTypes);
        }

        private void collectDescriptorTypes(String descriptor) {
            if (descriptor.startsWith("(")) {
                Type method = Type.getMethodType(descriptor);
                addType(method.getReturnType());
                for (Type argument : method.getArgumentTypes()) {
                    addType(argument);
                }
                return;
            }
            addType(Type.getType(descriptor));
        }

        private void addType(Type type) {
            if (type.getSort() == Type.OBJECT) {
                add(type.getInternalName());
            } else if (type.getSort() == Type.ARRAY) {
                addType(type.getElementType());
            } else if (type.getSort() == Type.METHOD) {
                addDescriptor(type.getDescriptor());
            }
        }

        private void addHandle(Handle handle) {
            add(handle.getOwner());
            addDescriptor(handle.getDesc());
        }

        private void addConstant(Object constant) {
            if (constant instanceof Type type) {
                addType(type);
            } else if (constant instanceof Handle handle) {
                addHandle(handle);
            } else if (constant instanceof ConstantDynamic dynamic) {
                addDescriptor(dynamic.getDescriptor());
                addHandle(dynamic.getBootstrapMethod());
                for (int i = 0; i < dynamic.getBootstrapMethodArgumentCount(); i++) {
                    addConstant(dynamic.getBootstrapMethodArgument(i));
                }
            }
        }
    }

    /**
     * 从签名里抽类名：点式内部类（{@code Outer<TT;>.Inner}）按「外部全名 + {@code $} + 短名」还原，
     * 与 {@code IntermediaryNames} 的类名拼接规则必须一致——只映射短名会把内外两层的判据混在一起。
     */
    private static final class SignatureNameCollector extends SignatureVisitor {

        private final Collector owner;
        private String outer;

        private SignatureNameCollector(Collector owner) {
            super(Opcodes.ASM9);
            this.owner = owner;
        }

        @Override
        public void visitClassType(String name) {
            outer = name;
            owner.add(name);
        }

        @Override
        public void visitInnerClassType(String name) {
            String full = outer + "$" + name;
            outer = full;
            owner.add(full);
        }
    }

    /** 指令里出现的类名：owner、类型、数组描述符、类常量、调用点。 */
    private static final class InstructionCollector extends MethodVisitor {

        private final Collector owner;

        private InstructionCollector(Collector owner) {
            super(Opcodes.ASM9);
            this.owner = owner;
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            this.owner.add(owner);
            this.owner.addDescriptor(descriptor);
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            this.owner.add(owner);
            this.owner.addDescriptor(descriptor);
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            owner.add(type);
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int dimensions) {
            owner.addDescriptor(descriptor);
        }

        @Override
        public void visitLdcInsn(Object value) {
            owner.addConstant(value);
        }

        @Override
        public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrap, Object... arguments) {
            owner.addDescriptor(descriptor);
            owner.addHandle(bootstrap);
            for (Object argument : arguments) {
                owner.addConstant(argument);
            }
        }
    }
}
