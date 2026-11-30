package net.minecraftforge.client;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * 垫片内部的成员探测：**一律用枚举代替异常**。这个类不属于上游 API 面（Forge 没有它），
 * 只由 {@code net.minecraftforge.client.**} 下的垫片共用——同一份判据不许有第二个实现。
 *
 * <p><b>为什么不用 {@code Class#getMethod}/{@code #getDeclaredMethod}</b>：那两个入口用
 * {@code NoSuchMethodException} 表达「没有」。而这里问的绝大多数是**正常缺席**——
 * 一个普通物品类没有 {@code initializeClient}、一个原版方块实体没有 {@code getModelData}、
 * 一个不覆写的 {@code KeyMapping} 没有 {@code getKeyModifier}。用异常表达正常，就只能写
 * {@code catch (NoSuchMethodException) { 返回默认值 }}，那正是静默降级的样子：
 * 报表上「上游签名不在」和「我们没实现」会长得一模一样。枚举把「没有」变成一个**有类型的返回值**，
 * 缺席与否由调用点显式说出，`catch` 完全消失（不是被收口，是不存在）。
 *
 * <p>真正的失败仍然响亮：找到了但调不通（{@code IllegalAccessException}/{@code InvocationTargetException}）
 * 由调用点抛带码异常，不在这一层折成 null。
 */
public final class ClientMemberProbes {

    /** 公开方法之间的取舍顺序：类自己声明的优先于接口默认的（与 {@code Class#getMethod} 的解析口径一致）。 */
    private static final Comparator<Method> MOST_SPECIFIC_FIRST = Comparator
            .comparing((Method method) -> method.getDeclaringClass().isInterface())
            .thenComparing(method -> method.getDeclaringClass().getName());

    private ClientMemberProbes() {}

    /**
     * 沿类层次向上找第一个**声明**出来、且形状满足 {@code shape} 的方法。
     *
     * @param start 起始类（含）
     * @param stop  到这类为止（不含）；{@code Object} 总是终点
     * @return 命中的方法；走完整个层次都没有就是 {@code Optional.empty()}
     */
    public static Optional<Method> declaredUp(Class<?> start, Class<?> stop, Predicate<Method> shape) {
        for (Class<?> c = start; c != null && c != stop && c != Object.class; c = c.getSuperclass()) {
            for (Method candidate : c.getDeclaredMethods()) {
                if (shape.test(candidate)) {
                    return Optional.of(candidate);
                }
            }
        }
        return Optional.empty();
    }

    /**
     * 公开方法（含继承来的，与 {@code Class#getMethod} 的可见面一致）按名字 + 形参类型精确定位。
     *
     * @return 命中的方法；没有就是 {@code Optional.empty()}
     */
    public static Optional<Method> publicMethod(Class<?> type, String name, Class<?>... parameters) {
        return Arrays.stream(type.getMethods())
                .filter(method -> method.getName().equals(name))
                .filter(method -> Arrays.equals(method.getParameterTypes(), parameters))
                .min(MOST_SPECIFIC_FIRST);
    }
}
