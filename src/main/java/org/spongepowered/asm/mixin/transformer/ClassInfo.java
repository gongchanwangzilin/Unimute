package org.spongepowered.asm.mixin.transformer;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.transformer.ClassInfo} 类型身份。
 *
 * <p>上游这个类是一整套「目标类的继承链 + 成员表 + mixin 归属」的索引（语料 30 个制品引用它，
 * 但绝大多数只是把 {@link #getName()} / 成员查找当查询用）。我们的注入引擎（{@code dev.unimute.inject/**}）
 * 自己的类表承担同一职责，不复刻上游这套结构，所以这里只作答**类型身份**：
 * 构造即抛 {@link UnsupportedOperationException}，成员调用同样抛——模组拿到的是明确的能力缺口，
 * 而不是一个字段全空的假索引。
 */
public class ClassInfo {

    public ClassInfo() {
        throw new UnsupportedOperationException("unimute 垫片未实现 ClassInfo："
                + "上游这个类是 mixin 引擎的类索引，我们的注入引擎用自己的类表（dev.unimute.inject/**），不复刻它");
    }

    /** 上游: 类的内部名。未实现（见类注释）。 */
    public String getName() {
        throw new UnsupportedOperationException("unimute 垫片未实现 ClassInfo#getName：见类注释");
    }

    /** 上游: 父类名。未实现（见类注释）。 */
    public String getSuperName() {
        throw new UnsupportedOperationException("unimute 垫片未实现 ClassInfo#getSuperName：见类注释");
    }

    /** 上游: 这个类是不是接口。未实现（见类注释）。 */
    public boolean isInterface() {
        throw new UnsupportedOperationException("unimute 垫片未实现 ClassInfo#isInterface：见类注释");
    }

    /** 上游: 这个类是不是 mixin。未实现（见类注释）。 */
    public boolean isMixin() {
        throw new UnsupportedOperationException("unimute 垫片未实现 ClassInfo#isMixin：见类注释");
    }
}
