package net.minecraftforge.fml.util;

import cpw.mods.modlauncher.api.INameMappingService;
import dev.unimute.host.SrgMemberNames;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 上游 {@code fmlcore-1.20.1-47.4.28} 的 {@code net.minecraftforge.fml.util.ObfuscationReflectionHelper}。
 *
 * <h2>成员面（{@code javap -p} 原文，逐个对齐）</h2>
 *
 * <pre>
 * public static String remapName(INameMappingService.Domain, String)
 * public static &lt;T, E&gt; T getPrivateValue(Class&lt;? super E&gt;, E, String)
 * public static &lt;T, E&gt; void setPrivateValue(Class&lt;? super T&gt;, T, E, String)
 * public static Method findMethod(Class&lt;?&gt;, String, Class&lt;?&gt;...)
 * public static &lt;T&gt; Constructor&lt;T&gt; findConstructor(Class&lt;T&gt;, Class&lt;?&gt;...)
 * public static &lt;T&gt; Field findField(Class&lt;? super T&gt;, String)
 * </pre>
 *
 * <h2>它在我们这里到底要做哪一步</h2>
 *
 * <p>上游的 {@code remapName} 把 SRG 名换成运行期的真名（生产环境里其实就是同一个 SRG 名，所以上游看起来
 * 像恒等）。<b>我们不是</b>：宿主类是按 intermediary 名装载的，运行期那个字段叫 {@code field_44794}，
 * 而模组写的是 {@code f_79109_}。这一跳由 {@link SrgMemberNames} 补，本类只负责把「补不上」变成一条能读的
 * 响亮失败。
 *
 * <h2>查不到就抛，不返回原名</h2>
 *
 * <p>上游失败时抛 {@code RuntimeException("Unable to find field …")}，我们保留这条语义并补上证据：
 * 查的是哪个名字、翻译成了什么、翻了哪张表（{@code srg-tables=present(N)|absent}）。
 *
 * <p>「静默降级」在这里是最贵的一种错：返回原名会让模组的 {@code findField} 抛出指向它自己的
 * {@code NoSuchFieldException}，而真相是我们这次启动没拿到映射表。玩家看到的是模组坏了。
 */
public class ObfuscationReflectionHelper {

    /**
     * SRG 名 → 本次运行的真名。
     *
     * <p>只有 SRG 形态的名字需要翻译；模组直接写中介名或官方名时原样返回（不猜、不改写），
     * 找不到由各查询口抛。
     */
    public static String remapName(INameMappingService.Domain domain, String name) {
        Objects.requireNonNull(domain, "domain");
        Objects.requireNonNull(name, "name");
        Optional<String> mapped = switch (domain) {
            case CLASS -> SrgMemberNames.className(name.replace('.', '/'));
            case FIELD -> SrgMemberNames.field(name);
            case METHOD -> SrgMemberNames.method(name);
        };
        return mapped.orElseThrow(() -> new IllegalStateException(
                "OBFUSCATION_REFLECTION_NAME_UNMAPPED: remapName(" + domain + ", " + name + ") 在我们的映射表里没有对应项"
                        + " srg-tables=" + SrgMemberNames.tables()
                        + "——表里没这一条时不许把原名当结果返回：原名在本宿主里不是一个存在的成员，"
                        + "拿它去反射只会得到指向模组的 NoSuchFieldException"));
    }

    /** 按 SRG 名取私有字段的值（上游语义：反射读，不缓存 Field 对象）。 */
    public static <T, E> T getPrivateValue(Class<? super E> clazz, E instance, String name) {
        Objects.requireNonNull(clazz, "clazz");
        Objects.requireNonNull(name, "name");
        try {
            @SuppressWarnings("unchecked")
            T value = (T) findField(clazz, name).get(instance);
            return value;
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("OBFUSCATION_REFLECTION_ACCESS_DENIED: 读不到 " + clazz.getName()
                    + " 的 " + name + "——Field#setAccessible 已经调用过，仍被拒说明模块/权限层拦了", e);
        }
    }

    /** 按 SRG 名写私有字段（上游语义：反射写，不缓存 Field 对象）。 */
    public static <T, E> void setPrivateValue(Class<? super T> clazz, T instance, E value, String name) {
        Objects.requireNonNull(clazz, "clazz");
        Objects.requireNonNull(name, "name");
        try {
            findField(clazz, name).set(instance, value);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("OBFUSCATION_REFLECTION_ACCESS_DENIED: 写不进 " + clazz.getName()
                    + " 的 " + name + "——Field#setAccessible 已经调用过，仍被拒说明模块/权限层拦了", e);
        }
    }

    /**
     * 按名字（+ 形参类型）找方法，沿父类与接口向上找。
     *
     * <p>上游同样从声明类往上走，本实现只是不靠 {@code getDeclaredMethod} 的异常来推进——
     * 遍历声明表能把「走到第几层、看过几个类」写进失败信息里。
     */
    public static Method findMethod(Class<?> clazz, String methodName, Class<?>... parameterTypes) {
        Objects.requireNonNull(clazz, "clazz");
        Objects.requireNonNull(methodName, "methodName");
        String runtime = runtimeName(INameMappingService.Domain.METHOD, methodName);
        Set<Class<?>> visited = new HashSet<>();
        Deque<Class<?>> queue = new ArrayDeque<>();
        queue.add(clazz);
        while (!queue.isEmpty()) {
            Class<?> current = queue.removeFirst();
            if (!visited.add(current)) {
                continue;
            }
            Method found = declaredMethod(current, runtime, parameterTypes);
            if (found != null) {
                found.setAccessible(true);
                return found;
            }
            if (current.getSuperclass() != null) {
                queue.addLast(current.getSuperclass());
            }
            queue.addAll(Arrays.asList(current.getInterfaces()));
        }
        throw new IllegalStateException("OBFUSCATION_REFLECTION_MEMBER_ABSENT: Unable to find method "
                + methodName + "(" + descriptors(parameterTypes) + ")"
                + (runtime.equals(methodName) ? "" : " → " + runtime)
                + " in " + clazz.getName() + " 及其 " + visited.size() + " 个父类/接口"
                + " srg-tables=" + SrgMemberNames.tables());
    }

    /** 按形参类型找构造器。 */
    public static <T> Constructor<T> findConstructor(Class<T> clazz, Class<?>... parameterTypes) {
        Objects.requireNonNull(clazz, "clazz");
        Class<?>[] expected = parameterTypes == null ? new Class<?>[0] : parameterTypes;
        for (Constructor<?> candidate : clazz.getDeclaredConstructors()) {
            if (Arrays.equals(candidate.getParameterTypes(), expected)) {
                candidate.setAccessible(true);
                @SuppressWarnings("unchecked")
                Constructor<T> constructor = (Constructor<T>) candidate;
                return constructor;
            }
        }
        throw new IllegalStateException("OBFUSCATION_REFLECTION_MEMBER_ABSENT: Unable to find constructor "
                + clazz.getName() + "(" + descriptors(expected) + ")"
                + " 声明表里 " + clazz.getDeclaredConstructors().length + " 个构造器都对不上");
    }

    /** 按 SRG 名找字段，沿父类向上找（接口没有实例字段，不走）。 */
    public static <T> Field findField(Class<? super T> clazz, String fieldName) {
        Objects.requireNonNull(clazz, "clazz");
        Objects.requireNonNull(fieldName, "fieldName");
        String runtime = runtimeName(INameMappingService.Domain.FIELD, fieldName);
        int looked = 0;
        for (Class<?> current = clazz; current != null; current = current.getSuperclass()) {
            looked++;
            for (Field field : current.getDeclaredFields()) {
                if (field.getName().equals(runtime)) {
                    field.setAccessible(true);
                    return field;
                }
            }
        }
        throw new IllegalStateException("OBFUSCATION_REFLECTION_MEMBER_ABSENT: Unable to find field "
                + fieldName + (runtime.equals(fieldName) ? "" : " → " + runtime)
                + " in " + clazz.getName() + " 及其 " + (looked - 1) + " 个父类"
                + " srg-tables=" + SrgMemberNames.tables());
    }

    /**
     * 名字 → 运行期真名。
     *
     * <p>SRG 形态（{@code f_12345_} / {@code m_12345_}）才查表，查不到<b>抛</b>；其它形态原样用，
     * 由查询口在找不到时抛——两条路径的失败信息都带 {@code srg-tables}，因为「名字不存在」与「没表可查」
     * 必须能分开。
     */
    private static String runtimeName(INameMappingService.Domain domain, String name) {
        boolean srg = name.length() > 4
                && (name.charAt(0) == 'f' || name.charAt(0) == 'm')
                && name.charAt(1) == '_'
                && name.charAt(name.length() - 1) == '_'
                && name.substring(2, name.length() - 1).chars().allMatch(Character::isDigit);
        if (!srg) {
            return name;
        }
        return remapName(domain, name);
    }

    private static Method declaredMethod(Class<?> owner, String name, Class<?>[] parameterTypes) {
        List<Method> declared = Arrays.asList(owner.getDeclaredMethods());
        for (Method method : declared) {
            if (method.getName().equals(name) && Arrays.equals(method.getParameterTypes(), parameterTypes)) {
                return method;
            }
        }
        return null;
    }

    private static String descriptors(Class<?>[] parameterTypes) {
        StringBuilder text = new StringBuilder();
        for (Class<?> type : parameterTypes) {
            if (text.length() > 0) {
                text.append(", ");
            }
            text.append(type.getName());
        }
        return text.toString();
    }
}
