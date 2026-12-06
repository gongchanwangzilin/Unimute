package net.fabricmc.loader.impl.util;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandleProxies;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.loader.api.LanguageAdapter;
import net.fabricmc.loader.api.LanguageAdapterException;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.launch.common.FabricLauncherBase;

/**
 * 上游 {@code fabric-loader 0.15.11} 的 {@code net.fabricmc.loader.impl.util.DefaultLanguageAdapter}
 * 的移植：{@link LanguageAdapter#getDefault()} 返回的就是这个类的单例。
 *
 * <p><b>依据</b>：{@code sources.jar} 里 {@code DefaultLanguageAdapter.java} 的完整正文，
 * 以及 {@code javap -p -c} 的等价字节码。
 *
 * upstream: fabric-loader 0.15.11 net/fabricmc/loader/impl/util/DefaultLanguageAdapter.java
 * —— 下面那处「字段不存在就继续走方法引用」的空 catch 是上游的既定语义，不是我们漏了处理；
 * 静态检查对它放行的唯一凭据就是这一行。
 *
 * <p>这是**会真被调用来实例化入口点**的一条路径，所以不做任何
 * 「反正没人调」的简化：三条声明形态与全部拒绝分支逐条对齐，连异常消息文本也一致——模组作者在
 * 日志里读到的那句话必须与上游相同，否则同一个制品在两个加载器上给出两种说法。
 *
 * <p><b>取类加载器那一步改用我们的接缝</b>：上游写的是
 * {@code FabricLauncherBase.getLauncher().getTargetClassLoader()}，我们保持同一写法，由
 * {@link FabricLauncherBase#getTargetClassLoader()} 作答（宿主加载器 → 线程上下文加载器 → 本类加载器）。
 *
 * <p>实现情况：{@code INSTANCE} 与 {@code create} 全部实现；未实现成员：无。
 */
public final class DefaultLanguageAdapter implements LanguageAdapter {

    /** 上游的唯一实例。 */
    public static final DefaultLanguageAdapter INSTANCE = new DefaultLanguageAdapter();

    private DefaultLanguageAdapter() {
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T create(ModContainer mod, String value, Class<T> type) throws LanguageAdapterException {
        String[] methodSplit = value.split("::");

        if (methodSplit.length >= 3) {
            throw new LanguageAdapterException("Invalid handle format: " + value);
        }

        Class<?> c;

        try {
            c = Class.forName(methodSplit[0], true, FabricLauncherBase.getLauncher().getTargetClassLoader());
        } catch (ClassNotFoundException e) {
            throw new LanguageAdapterException(e);
        }

        if (methodSplit.length == 1) {
            if (type.isAssignableFrom(c)) {
                try {
                    return (T) c.getDeclaredConstructor().newInstance();
                } catch (Exception e) {
                    throw new LanguageAdapterException(e);
                }
            } else {
                throw new LanguageAdapterException("Class " + c.getName() + " cannot be cast to " + type.getName() + "!");
            }
        } else {
            List<Method> methodList = new ArrayList<>();

            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(methodSplit[1])) {
                    continue;
                }

                methodList.add(m);
            }

            Optional<Field> declared = declaredField(c, methodSplit[1]);

            if (declared.isPresent()) {
                Field field = declared.get();
                Class<?> fType = field.getType();

                if ((field.getModifiers() & Modifier.STATIC) == 0) {
                    throw new LanguageAdapterException("Field " + value + " must be static!");
                }

                if (!methodList.isEmpty()) {
                    throw new LanguageAdapterException("Ambiguous " + value + " - refers to both field and method!");
                }

                if (!type.isAssignableFrom(fType)) {
                    throw new LanguageAdapterException("Field " + value + " cannot be cast to " + type.getName() + "!");
                }

                try {
                    return (T) field.get(null);
                } catch (IllegalAccessException e) {
                    throw new LanguageAdapterException("Field " + value + " cannot be accessed!", e);
                }
            }

            if (!type.isInterface()) {
                throw new LanguageAdapterException(
                        "Cannot proxy method " + value + " to non-interface type " + type.getName() + "!");
            }

            if (methodList.isEmpty()) {
                throw new LanguageAdapterException("Could not find " + value + "!");
            } else if (methodList.size() >= 2) {
                throw new LanguageAdapterException("Found multiple method entries of name " + value + "!");
            }

            final Method targetMethod = methodList.get(0);
            Object object = null;

            if ((targetMethod.getModifiers() & Modifier.STATIC) == 0) {
                try {
                    object = c.getDeclaredConstructor().newInstance();
                } catch (Exception e) {
                    throw new LanguageAdapterException(e);
                }
            }

            MethodHandle handle;

            try {
                handle = MethodHandles.lookup().unreflect(targetMethod);
            } catch (Exception ex) {
                throw new LanguageAdapterException(ex);
            }

            if (object != null) {
                handle = handle.bindTo(object);
            }

            // 上游注释：这里用代理同时覆盖接口的默认方法与 Object 方法。
            try {
                return MethodHandleProxies.asInterfaceInstance(type, handle);
            } catch (Exception ex) {
                throw new LanguageAdapterException(ex);
            }
        }
    }

    /** 找类自己声明的字段；没有就是 {@code Optional.empty()}——那表示「这份声明走方法引用那条路」。 */
    private static Optional<Field> declaredField(Class<?> owner, String name) {
        try {
            return Optional.of(owner.getDeclaredField(name));
        } catch (NoSuchFieldException absent) {
            return Optional.empty();
        }
    }
}
