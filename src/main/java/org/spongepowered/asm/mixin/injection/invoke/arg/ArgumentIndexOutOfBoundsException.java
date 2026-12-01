package org.spongepowered.asm.mixin.injection.invoke.arg;

/**
 * 实参序号越界（对标 Mixin 0.8.5 的同名类：{@code extends IndexOutOfBoundsException}，构造器
 * {@code (I)V}）。
 *
 * <p>为什么单独一个类型而不是直接抛 JDK 的 {@code IndexOutOfBoundsException}：模组会按这个类型分支
 * （{@code catch (ArgumentIndexOutOfBoundsException)}），而它同时要能被 {@code IndexOutOfBoundsException}
 * 的捕获者接到——上游的继承关系就是这两件事一起满足，这里照抄。
 */
public class ArgumentIndexOutOfBoundsException extends IndexOutOfBoundsException {

    private static final long serialVersionUID = 1L;

    /** 越界的那个序号：消息里写清是哪一格，否则调用方只看到「越界」而不知道越到哪儿。 */
    private final int index;

    public ArgumentIndexOutOfBoundsException(int index) {
        super("Argument index out of bounds: " + index);
        this.index = index;
    }

    /** 越界的那个序号（上游没有这个访问器，这里给出是为了诊断，不改变任何描述符）。 */
    public int getIndex() {
        return this.index;
    }
}
