package dev.unimute.inject;

import java.util.Set;

/**
 * {@code @At} 上元素的**共同**词表：注入点族（{@link AtReader}）与实参族
 * （{@code arg/ArgInjectionParser}）共享的部分只有这一份。
 *
 * <p>为什么需要它：两族各自维护一份白名单，今天一致是因为写的人还记得；加一个新元素时改一处忘另一处，
 * 症状是「同一个 {@code @At} 在两条解析路径下判得不一样」——两边单独跑都绿，合起来才现形。
 *
 * <p>为什么不是把整份词表合成一份：两族**确实不同**。注入点族解释 {@code by}/{@code opcode}/{@code id}
 * 与作为元素的 {@code slice}，实参族不承载这几维（它的 slice 是注解上的独立元素，不是 {@code @At} 的成员）。
 * 所以这里固化的是交集：{@link #COMMON} 之外的差异必须在各自类里显式写出扩展，并有用例钉住两侧同源。
 */
public final class AtElements {

    /** 两族都解释的元素。新增元素默认加在这里；某族不承载时在那一侧显式扣掉，不许各写一份。 */
    public static final Set<String> COMMON =
            Set.of("value", "target", "ordinal", "shift", "remap", "args");

    private AtElements() {}
}
