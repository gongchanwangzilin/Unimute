package dev.unimute.host.builtin;

import dev.unimute.failure.HostCodes;
import java.lang.reflect.Method;

/**
 * 按中间名找成员的**唯一**实现：先在本类上精确匹配（名字 + 形参），再沿父类链与接口往上找。
 *
 * <p>为什么次序是这个方向：`addDrawableChild`（`method_37063`）声明在 `class_437`（Screen）上，
 * `class_442`（TitleScreen）自己不声明。按请求类精确匹配优先，是因为覆写关系是从子类指向父类的——
 * 先看父类会把子类上那份覆写漏掉，也会让 `@Shadow` 一类的归属判断跟着反过来。
 *
 * <p>为什么必须只有这一份：每个钩子各写一套「按名字扫方法 + 遍历父类」的循环，就会各自在某个版本上
 * 差一个继承层，表现为「这个屏幕上找不到那个方法」——而真正的原因是查找实现写歪了。
 *
 * <p>找不到时抛 {@link HostCodes#UI_BUTTON_BUILD_FAILED}：这是**我们解析错了**，不是「这个版本没有」。
 * 真要区分两者，判据是「该类及其整条父链都没有」，此时错误消息里会带上走过的链路。
 */
final class MemberResolver {

    private MemberResolver() {}

    /** 精确匹配：名字与形参类型都要对；本类没有才向上找。 */
    static Method method(Class<?> owner, String name, Class<?>... parameterTypes) {
        for (Class<?> candidate : chainOf(owner)) {
            for (Method method : candidate.getDeclaredMethods()) {
                if (matches(method, name, parameterTypes)) {
                    method.setAccessible(true);
                    return method;
                }
            }
        }
        throw new IllegalStateException(HostCodes.UI_BUTTON_BUILD_FAILED + ": " + owner.getName() + "." + name
                + "（形参 " + parameterTypes.length + " 个）在整条继承链上都不存在，走过的链路: " + chainOf(owner));
    }

    /** 只按形参个数匹配：给「签名在运行时才知道」的调用点用，同样先本类后父类。 */
    static Method methodByArity(Class<?> owner, String name, int parameterCount) {
        for (Class<?> candidate : chainOf(owner)) {
            for (Method method : candidate.getDeclaredMethods()) {
                if (name.equals(method.getName()) && method.getParameterCount() == parameterCount) {
                    method.setAccessible(true);
                    return method;
                }
            }
        }
        throw new IllegalStateException(HostCodes.UI_BUTTON_BUILD_FAILED + ": " + owner.getName() + "." + name
                + "（" + parameterCount + " 个形参）在整条继承链上都不存在，走过的链路: " + chainOf(owner));
    }

    /**
     * 一条链路：请求类 → 每个父类 → 每个类实现的接口。
     *
     * <p><b>接口必须走</b>：{@code getString()} 声明在 {@code class_5348}（{@code StringVisitable}）与
     * {@code class_2561} 上，{@code class_5250}（{@code Text} 接口）自己不声明。只看声明类的写法在接口类型上
     * 永远差一层，而日志里那句「这个类上没有」会被读成「这个方法不存在」——今晚 {@code getString} 就是这么丢的。
     */
    static java.util.List<Class<?>> chain(Class<?> owner) {
        java.util.List<Class<?>> chain = new java.util.ArrayList<>();
        for (Class<?> current = owner; current != null; current = current.getSuperclass()) {
            chain.add(current);
            java.util.Collections.addAll(chain, current.getInterfaces());
        }
        return chain;
    }

    /** 沿整条链路找一个零参成员（不看返回类型），找不到返回 {@code null}：问的是「有没有」。 */
    static Method zeroArg(Class<?> owner, String name) {
        for (Class<?> candidate : chain(owner)) {
            for (Method method : candidate.getDeclaredMethods()) {
                if (name.equals(method.getName()) && method.getParameterCount() == 0) {
                    method.setAccessible(true);
                    return method;
                }
            }
        }
        return null;
    }

    /** 沿整条链路找一个零参、返回指定类型的成员，找不到返回 {@code null}。 */
    static Method zeroArgReturning(Class<?> owner, String name, Class<?> returns) {
        for (Class<?> candidate : chain(owner)) {
            for (Method method : candidate.getDeclaredMethods()) {
                if (name.equals(method.getName()) && method.getParameterCount() == 0
                        && method.getReturnType() == returns) {
                    method.setAccessible(true);
                    return method;
                }
            }
        }
        return null;
    }

    private static boolean matches(Method method, String name, Class<?>... parameterTypes) {
        if (!name.equals(method.getName())) {
            return false;
        }
        Class<?>[] actual = method.getParameterTypes();
        if (actual.length != parameterTypes.length) {
            return false;
        }
        for (int index = 0; index < actual.length; index++) {
            if (!actual[index].equals(parameterTypes[index])) {
                return false;
            }
        }
        return true;
    }

    /** 从请求类到根的链路（类 + 它实现的接口），既用于查找也用于证据。 */
    private static Iterable<Class<?>> chainOf(Class<?> owner) {
        return chain(owner);
    }
}
