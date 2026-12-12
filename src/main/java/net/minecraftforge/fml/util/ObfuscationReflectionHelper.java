package net.minecraftforge.fml.util;

import cpw.mods.modlauncher.api.INameMappingService;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.StringJoiner;

/**
 * 反射取私有成员的助手（对标 {@code net.minecraftforge:fmlcore:1.20.1-47.4.28} 里同名类，
 * 六个方法体与五个嵌套异常按 {@code javap -p -c} 逐条对齐）。
 *
 * <p><b>已实现</b>（语义与上游逐条一致，含异常形态）：
 * <ul>
 *   <li>{@link #findField}：{@code checkNotNull}/{@code checkArgument} 的三道校验（空名字也拒）→
 *       {@code getDeclaredField} → {@code setAccessible(true)}；任何异常包成
 *       {@link UnableToFindFieldException}。</li>
 *   <li>{@link #findMethod}：同样三道校验（外加参数类型非 null）→ {@code getDeclaredMethod} →
 *       {@code setAccessible(true)}；异常包成 {@link UnableToFindMethodException}。</li>
 *   <li>{@link #findConstructor}：两道校验 → {@code getDeclaredConstructor} → {@code setAccessible(true)}；
 *       异常包成 {@link UnknownConstructorException}，消息按上游
 *       {@code "无法找到 " + SimpleName + "(p1,p2)" } 的形态拼。</li>
 *   <li>{@link #getPrivateValue}/{@link #setPrivateValue}：找不到字段时上游记日志后**原样重抛**
 *       {@link UnableToFindFieldException}（不是吞掉、不是返回 null）；反射访问被拒时包成
 *       {@link UnableToAccessFieldException}。我们不引 log4j（运行期没有那个依赖），日志那两行没有，
 *       异常形态一字不差。</li>
 * </ul>
 *
 * <p><b>{@link #remapName} 的语义与依据</b>：上游是
 * {@code FMLLoader.getNameFunction("srg").map(fn -> fn.apply(domain, name)).orElse(name)}——
 * 也就是「把制品里的名字翻成运行期的名字，翻不到就原样返回」。我们的运行期**已经在更早的一步**做了这件事：
 * 模组字节码在加载期被投影到 intermediary 名字，连字符串常量里的成员名也走同一条投影
 * （宿主侧 {@code REFLECT_SYMBOL_UNRESOLVED} 负责把翻不动的那些显式记账）。所以到这里时，
 * 传进来的名字已经是运行期名字，原子返回即是上游那个 {@code orElse(name)} 分支的正确取值。
 * 若宿主没有做那一步字符串投影，这里会把名字原样返回、随后 {@code getDeclaredField} 找不到——
 * **是响亮的 {@link UnableToFindFieldException}，不是静默拿到错值**。
 *
 * <p><b>未实现</b>：{@code getNameFunction} 这一路（上游用它在运行期查映射服务）——我们运行期没有
 * ModLauncher 的命名服务注册表（唯一主导原则：上游加载器不进运行期），声明一个恒定返回
 * {@code Optional.empty()} 的同名方法会把「我们没有映射服务」伪装成「服务存在但没查到这个服务名」。
 */
public class ObfuscationReflectionHelper {

    public ObfuscationReflectionHelper() {}

    /**
     * 把制品命名空间的名字翻成运行期名字（见类 javadoc「remapName 的语义与依据」）。
     */
    public static String remapName(INameMappingService.Domain domain, String name) {
        if (name == null || name.isEmpty()) {
            return name;
        }
        if (domain == INameMappingService.Domain.FIELD) {
            return dev.unimute.host.SrgMemberNames.field(name).orElse(name);
        }
        if (domain == INameMappingService.Domain.METHOD) {
            return dev.unimute.host.SrgMemberNames.method(name).orElse(name);
        }
        return name;
    }

    /**
     * 读私有字段值。
     *
     * @throws UnableToFindFieldException 字段不存在（上游记日志后原样重抛）
     * @throws UnableToAccessFieldException 字段存在但访问被拒
     */
    public static <T, E> T getPrivateValue(Class<? super E> clazz, E instance, String name) {
        try {
            @SuppressWarnings("unchecked")
            T value = (T) findField(clazz, name).get(instance);
            return value;
        } catch (IllegalAccessException e) {
            throw new UnableToAccessFieldException(e);
        }
    }

    /**
     * 写私有字段值。
     *
     * @throws UnableToFindFieldException 字段不存在（上游记日志后原样重抛）
     * @throws UnableToAccessFieldException 字段存在但访问被拒
     */
    public static <T, E> void setPrivateValue(Class<? super T> clazz, T instance, E value, String name) {
        try {
            findField(clazz, name).set(instance, value);
        } catch (IllegalAccessException e) {
            throw new UnableToAccessFieldException(e);
        }
    }

    /**
     * 找一个已声明的方法并放开访问。
     *
     * @throws NullPointerException 类、名字或参数类型数组为 {@code null}（上游 {@code checkNotNull}）
     * @throws IllegalArgumentException 名字为空串（上游 {@code checkArgument}）
     * @throws UnableToFindMethodException 找不到（或放开访问失败）
     */
    public static Method findMethod(Class<?> clazz, String name, Class<?>... parameterTypes) {
        if (clazz == null) {
            throw new NullPointerException("Class to find method on cannot be null.");
        }
        if (name == null) {
            throw new NullPointerException("Name of method to find cannot be null.");
        }
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Name of method to find cannot be empty.");
        }
        if (parameterTypes == null) {
            throw new NullPointerException("Parameter types of method to find cannot be null.");
        }
        try {
            Method method = clazz.getDeclaredMethod(remapName(INameMappingService.Domain.METHOD, name), parameterTypes);
            method.setAccessible(true);
            return method;
        } catch (Exception e) {
            throw new UnableToFindMethodException(e);
        }
    }

    /**
     * 找一个已声明的构造器并放开访问。
     *
     * @throws NullPointerException 类或参数类型数组为 {@code null}
     * @throws UnknownConstructorException 找不到（或放开访问失败），消息按上游形态拼出签名
     */
    public static <T> Constructor<T> findConstructor(Class<T> clazz, Class<?>... parameterTypes) {
        if (clazz == null) {
            throw new NullPointerException("Class to find constructor on cannot be null.");
        }
        if (parameterTypes == null) {
            throw new NullPointerException("Parameter types of constructor to find cannot be null.");
        }
        try {
            Constructor<T> constructor = clazz.getDeclaredConstructor(parameterTypes);
            constructor.setAccessible(true);
            return constructor;
        } catch (NoSuchMethodException e) {
            StringJoiner joiner = new StringJoiner(",", "(", ")");
            for (Class<?> parameterType : parameterTypes) {
                joiner.add(parameterType.getSimpleName());
            }
            throw new UnknownConstructorException(
                    "无法找到 " + clazz.getSimpleName() + joiner + "；类 " + clazz);
        }
    }

    /**
     * 找一个已声明的字段并放开访问。
     *
     * @throws NullPointerException 类或名字为 {@code null}
     * @throws IllegalArgumentException 名字为空串
     * @throws UnableToFindFieldException 找不到（或放开访问失败）
     */
    public static <T> Field findField(Class<? super T> clazz, String name) {
        if (clazz == null) {
            throw new NullPointerException("Class to find field on cannot be null.");
        }
        if (name == null) {
            throw new NullPointerException("Name of field to find cannot be null.");
        }
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Name of field to find cannot be empty.");
        }
        try {
            Field field = clazz.getDeclaredField(remapName(INameMappingService.Domain.FIELD, name));
            field.setAccessible(true);
            return field;
        } catch (Exception e) {
            throw new UnableToFindFieldException(fieldMissDetail(clazz, name), e);
        }
    }

    /**
     * 字段查不到时的归因句：**指向加载器**，不指向模组。
     *
     * <p>SRG 形状的名字（{@code f_12345_}）查不到只有两种原因，两种都是我们的：表没装载（{@code absent}）
     * 或表里没有这一条。把它们写成「模组写错字段名」会把我们的债记到模组头上——玩家会去翻模组源码，
     * 而真相在这边的映射表。
     */
    private static String fieldMissDetail(Class<?> clazz, String name) {
        if (!dev.unimute.host.SrgMemberNames.looksLikeSrgMember(name)) {
            return "字段 " + clazz.getName() + "#" + name + " 不存在";
        }
        boolean mapped = dev.unimute.host.SrgMemberNames.field(name).isPresent();
        return "字段 " + clazz.getName() + "#" + name + " 找不到：SRG 名 "
                + (mapped ? "在表里但目标类没有这个成员" : "没能解析（加载器的 SRG 表 " + dev.unimute.host.SrgMemberNames.tables()
                        + "），这是加载器侧的映射问题，不是模组写错");
    }

    /** 字段找不到（上游：消息里带名字与类型；这里补一句归因，见 {@link #fieldMissDetail}）。 */
    public static class UnableToFindFieldException extends RuntimeException {
        private UnableToFindFieldException(Exception e) {
            super(e);
        }

        private UnableToFindFieldException(String message, Exception e) {
            super(message, e);
        }
    }

    /** 字段找到了但访问被拒。 */
    public static class UnableToAccessFieldException extends RuntimeException {
        private UnableToAccessFieldException(Exception e) {
            super(e);
        }
    }

    /** 方法找不到。上游这个构造器是 {@code public}（其余几个是包内）。 */
    public static class UnableToFindMethodException extends RuntimeException {
        public UnableToFindMethodException(Throwable e) {
            super(e);
        }
    }

    /** 构造器找不到。 */
    public static class UnknownConstructorException extends RuntimeException {
        UnknownConstructorException(String message) {
            super(message);
        }
    }
}
