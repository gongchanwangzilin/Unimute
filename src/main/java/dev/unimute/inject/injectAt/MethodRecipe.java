package dev.unimute.inject.injectAt;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 一段方法体的"配方"：把指令流记下来，之后可以往另一个方法里重放一遍。
 *
 * <p>为什么要重放而不是直接复制 {@code MethodNode}：核心 {@code asm} 包没有 tree API，而为了
 * {@code @Overwrite} 去加一条构建依赖是别人的路径。配方只记 {@code MethodVisitor} 的回调序列，
 * {@link Label} 沿用原对象，跳转、行号、异常表都原样成立。
 *
 * <p>刻意<b>不记</b>三样东西，因为它们在换类之后就不再成立：
 * <ul>
 *   <li>{@code visitFrame}：帧里的 {@code this} 类型属于原来的类，换到宿主后逐条失效；</li>
 *   <li>{@code visitMaxs}：新类里的 maxs 要按新方法重算；</li>
 *   <li>{@code visitLocalVariable}：局部变量表里的类型名同样指向原类。</li>
 * </ul>
 *
 * <p>重放出去的方法必须由 {@link FrameHierarchy#writer()} 那种重算 writer 承载，否则会因为缺帧被校验器拒。
 */
public final class MethodRecipe extends MethodVisitor {

    /** 方法体里出现的类型引用：换类时要逐条核对（模组自己的类、{@code @Shadow} 成员都在这儿显形）。 */
    public record Reference(Kind kind, int opcode, String owner, String name, String descriptor) {

        public enum Kind { FIELD, METHOD, TYPE, HANDLE }
    }

    private final List<Consumer<MethodVisitor>> steps = new ArrayList<>();
    private final List<Reference> references = new ArrayList<>();

    public MethodRecipe() {
        super(Opcodes.ASM9);
    }

    public List<Reference> references() {
        return List.copyOf(references);
    }

    /** 把记下的指令按原顺序重放；{@code ownerMapper} 决定每条指令里的 owner 换不换。 */
    public void replay(MethodVisitor target, java.util.function.Function<String, String> ownerMapper) {
        for (Consumer<MethodVisitor> step : steps) {
            step.accept(new RewritingVisitor(target, ownerMapper));
        }
    }

    @Override
    public void visitInsn(int opcode) {
        steps.add(target -> target.visitInsn(opcode));
    }

    @Override
    public void visitIntInsn(int opcode, int operand) {
        steps.add(target -> target.visitIntInsn(opcode, operand));
    }

    @Override
    public void visitVarInsn(int opcode, int slot) {
        steps.add(target -> target.visitVarInsn(opcode, slot));
    }

    @Override
    public void visitTypeInsn(int opcode, String type) {
        references.add(new Reference(Reference.Kind.TYPE, opcode, type, "", ""));
        steps.add(target -> target.visitTypeInsn(opcode, type));
    }

    @Override
    public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
        references.add(new Reference(Reference.Kind.FIELD, opcode, owner, name, descriptor));
        steps.add(target -> target.visitFieldInsn(opcode, owner, name, descriptor));
    }

    @Override
    public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
        references.add(new Reference(Reference.Kind.METHOD, opcode, owner, name, descriptor));
        steps.add(target -> target.visitMethodInsn(opcode, owner, name, descriptor, isInterface));
    }

    @Override
    public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrap, Object... arguments) {
        Object[] copied = arguments.clone();
        references.add(new Reference(Reference.Kind.HANDLE, Opcodes.INVOKEDYNAMIC, name, descriptor, ""));
        steps.add(target -> target.visitInvokeDynamicInsn(name, descriptor, bootstrap, copied));
    }

    @Override
    public void visitLdcInsn(Object value) {
        steps.add(target -> target.visitLdcInsn(value));
    }

    @Override
    public void visitJumpInsn(int opcode, Label label) {
        steps.add(target -> target.visitJumpInsn(opcode, label));
    }

    @Override
    public void visitLabel(Label label) {
        steps.add(target -> target.visitLabel(label));
    }

    @Override
    public void visitLineNumber(int line, Label start) {
        steps.add(target -> target.visitLineNumber(line, start));
    }

    @Override
    public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
        steps.add(target -> target.visitTryCatchBlock(start, end, handler, type));
    }

    @Override
    public void visitTableSwitchInsn(int min, int max, Label dflt, Label... labels) {
        Label[] copied = labels.clone();
        steps.add(target -> target.visitTableSwitchInsn(min, max, dflt, copied));
    }

    @Override
    public void visitLookupSwitchInsn(Label dflt, int[] keys, Label[] labels) {
        int[] copiedKeys = keys.clone();
        Label[] copiedLabels = labels.clone();
        steps.add(target -> target.visitLookupSwitchInsn(dflt, copiedKeys, copiedLabels));
    }

    /** 方法体里的类型引用也要能查出来：{@code NEW}/{@code CHECKCAST} 指向模组类时同样要核对。 */
    public static boolean isTypeReference(Reference reference) {
        return reference.kind() == Reference.Kind.TYPE
                && Type.getObjectType(reference.owner()) != null;
    }

    /**
     * 重放时的 owner 改写器：只改这次重放需要改的那一条，其它一律原样。
     *
     * <p>之所以用一层 {@code MethodVisitor} 包装而不是在 {@link #replay} 里逐条替换：指令已经记成回调，
     * 改写点集中在写入侧一处，读起来能一眼看到"哪些指令的 owner 会变"。
     */
    private static final class RewritingVisitor extends MethodVisitor {

        private final java.util.function.Function<String, String> ownerMapper;

        private RewritingVisitor(MethodVisitor delegate, java.util.function.Function<String, String> ownerMapper) {
            super(Opcodes.ASM9, delegate);
            this.ownerMapper = ownerMapper;
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            super.visitMethodInsn(opcode, ownerMapper.apply(owner), name, descriptor, isInterface);
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            super.visitFieldInsn(opcode, ownerMapper.apply(owner), name, descriptor);
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            super.visitTypeInsn(opcode, ownerMapper.apply(type));
        }
    }
}
