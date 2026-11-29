package dev.unimute.inject.injectAt;

import java.util.List;
import java.util.Objects;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 把操作数栈上已经压好的若干值整体搬进临时局部变量槽，再按原顺序压回去。
 *
 * <p>为什么需要它：实例处理器要的 {@code this} 必须压在<b>现有实参之下</b>，而实参此刻已经在栈上了；
 * 唯一不改写数据流的办法就是先把它们倒序存进新槽、压 {@code ALOAD 0}、再正序压回。{@code @Redirect}
 * 的实例处理器与之后的 {@code @ModifyArg}（取第 k 个实参、改掉、放回）用的是同一套搬运。
 *
 * <p>槽位分配：从目标方法的 {@code max_locals} 之后开始。{@code long}/{@code double} 占两个槽，槽号按
 * {@link Type#getSize()} 递增，因此后面的值不会踩到前一个值的高半槽——这条是"改完能过校验"的前提。
 *
 * <p>搬运只在直线代码里发生，存进去的槽在压回后即死，所以不会改变任何跳转目标处的栈/局部变量形状。
 */
public final class StackSpill {

    private final List<Type> types;
    private final int firstSlot;

    private StackSpill(List<Type> types, int firstSlot) {
        this.types = types;
        this.firstSlot = firstSlot;
    }

    /**
     * 目标方法里第一个真正可用的临时槽。
     *
     * <p>{@code declaredMaxLocals} 必须是方法自己的 {@code max_locals}，不能只看描述符：形参只占方法局部变量
     * 空间的前几位，方法体里的局部变量全在它之后。只按形参算出来，临时值就会写进<b>仍在使用的槽</b>——
     * 目标方法自己后面的指令读到的就不是它原先存的值了，而字节码校验器会在第一条类型对不上的指令上报错。
     * 真制品上踩过：{@code class_638#method_23777} 的 {@code float} 局部变量槽 3 被 {@code ASTORE} 覆盖。
     */
    public static int firstFreeSlot(String methodDescriptor, boolean isStatic, int declaredMaxLocals) {
        int argSlots = Type.getArgumentsAndReturnSizes(methodDescriptor) >> 2;
        int argEnd = isStatic ? argSlots - 1 : argSlots;
        return Math.max(argEnd, declaredMaxLocals);
    }

    /** 搬 {@code types.size()} 个值：栈顶是最后一个类型。 */
    public static StackSpill of(List<Type> types, int firstFreeSlot) {
        Objects.requireNonNull(types, "stackSpill.types");
        for (Type type : types) {
            Objects.requireNonNull(type, "stackSpill.type");
        }
        return new StackSpill(List.copyOf(types), firstFreeSlot);
    }

    /** 倒序存：栈顶那个值进最后分配到的槽。 */
    public void store(MethodVisitor visitor) {
        int slot = firstSlot;
        int[] slots = new int[types.size()];
        for (int index = 0; index < types.size(); index++) {
            slots[index] = slot;
            slot += types.get(index).getSize();
        }
        for (int index = types.size() - 1; index >= 0; index--) {
            visitor.visitVarInsn(storeOpcode(types.get(index)), slots[index]);
        }
    }

    /** 正序取：压回的栈形状与搬运前逐位相同。 */
    public void load(MethodVisitor visitor) {
        int slot = firstSlot;
        for (Type type : types) {
            visitor.visitVarInsn(loadOpcode(type), slot);
            slot += type.getSize();
        }
    }

    /** 搬运占用的槽数，调用方据此确认与目标方法已有的槽不重叠。 */
    public int slotCount() {
        int total = 0;
        for (Type type : types) {
            total += type.getSize();
        }
        return total;
    }

    private static int storeOpcode(Type type) {
        return switch (type.getSort()) {
            case Type.LONG -> Opcodes.LSTORE;
            case Type.FLOAT -> Opcodes.FSTORE;
            case Type.DOUBLE -> Opcodes.DSTORE;
            case Type.OBJECT, Type.ARRAY -> Opcodes.ASTORE;
            default -> Opcodes.ISTORE;
        };
    }

    private static int loadOpcode(Type type) {
        return switch (type.getSort()) {
            case Type.LONG -> Opcodes.LLOAD;
            case Type.FLOAT -> Opcodes.FLOAD;
            case Type.DOUBLE -> Opcodes.DLOAD;
            case Type.OBJECT, Type.ARRAY -> Opcodes.ALOAD;
            default -> Opcodes.ILOAD;
        };
    }
}
