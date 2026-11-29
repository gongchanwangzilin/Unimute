package dev.unimute.host;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Objects;

/**
 * 从模组自己的字节码里解析监听器：把「回调类 + 回调方法」变成可调用对象，或一条明确的缺口理由。
 *
 * <p>只认真实存在的东西，不做任何猜测：
 * <ul>
 *   <li>回调类必须真的在<b>该模组</b>的制品里，且能被该模组的加载器装载；</li>
 *   <li>实例方法要有无参构造器；静态方法不需要实例；</li>
 *   <li>方法参数个数与事件对象必须相容：{@code (String)} 能接 {@code String} 负载，{@code (ServerStarting)}
 *       在我们还没有这个事件类型时解析失败——这正是缺口，不能假装调用成功。</li>
 * </ul>
 *
 * <p>接不上时不抛异常：返回 {@link HostEvents.Resolution.Unresolved}，理由随缺口行一起进加载报告。
 * 抛异常会把「宿主还没接上这条订阅」升级成整包拒绝——那是误杀合法模组。
 */
public final class ModListenerResolver implements HostEvents.ListenerResolver, ClientHooks.ListenerResolver {

    private final Map<String, ModClassLoader> loaders;

    public ModListenerResolver(Map<String, ModClassLoader> loaders) {
        this.loaders = Objects.requireNonNull(loaders, "loaders");
    }

    @Override
    public HostEvents.Resolution resolve(String modId, String callbackClass, String callbackMethod) {
        return bind(modId, callbackClass, callbackMethod);
    }

    /**
     * 客户端钩子的监听器描述有两种形态：{@code Owner::method}（方法引用）与类名（SAM）。
     * 解析不出具体方法时给出理由，不返回 null、不抛异常。
     */
    @Override
    public HostEvents.Resolution resolve(String modId, String listener) {
        Objects.requireNonNull(listener, "listener");
        int separator = listener.indexOf("::");
        if (separator <= 0) {
            return new HostEvents.Resolution.Unresolved(
                    "监听器描述 " + listener + " 不是 Owner::method 形态，宿主无法从字节码里解析出方法");
        }
        return bind(modId, listener.substring(0, separator), listener.substring(separator + 2));
    }

    /** 接不上监听器也是一条拒绝记录（进报告的缺口栏），catch 块里的合法出路。 */
    private static HostEvents.Resolution refuseUnresolved(String reason) {
        return new HostEvents.Resolution.Unresolved(reason);
    }

    private HostEvents.Resolution bind(String modId, String callbackClass, String callbackMethod) {
        ModClassLoader loader = loaders.get(modId);
        if (loader == null) {
            return new HostEvents.Resolution.Unresolved("模组 " + modId + " 没有打开的类加载器");
        }
        if (!loader.contains(callbackClass)) {
            return new HostEvents.Resolution.Unresolved(
                    "回调类 " + callbackClass + " 不在模组 " + modId + " 的制品里（可能写作了 lambda 或匿名类）");
        }
        Class<?> type;
        try {
            type = loader.load(callbackClass);
        } catch (ModClassLoader.HostFailureException unloadable) {
            return refuseUnresolved("回调类 " + callbackClass + " 无法装载：" + unloadable.failure().detail());
        }
        Method target = null;
        for (Method method : type.getMethods()) {
            if (method.getName().equals(callbackMethod) && method.getParameterCount() <= 1) {
                target = method;
                break;
            }
        }
        if (target == null) {
            return new HostEvents.Resolution.Unresolved(
                    "回调类 " + callbackClass + " 没有可调用的 " + callbackMethod + "（参数不超过 1 个）");
        }
        Object instance;
        if (java.lang.reflect.Modifier.isStatic(target.getModifiers())) {
            instance = null;
        } else {
            try {
                Constructor<?> constructor = type.getDeclaredConstructor();
                constructor.trySetAccessible();
                instance = constructor.newInstance();
            } catch (ReflectiveOperationException | LinkageError notInstantiable) {
                return refuseUnresolved(
                        "回调类 " + callbackClass + " 无法实例化：" + notInstantiable.getClass().getName());
            }
        }
        Method call = target;
        Object owner = instance;
        if (call.getParameterCount() == 0) {
            return new HostEvents.Resolution.Bound(event -> call.invoke(owner));
        }
        Class<?> parameter = call.getParameterTypes()[0];
        return new HostEvents.Resolution.Bound(event -> {
            if (event != null && !parameter.isInstance(event)) {
                throw new IllegalArgumentException("监听器 " + callbackClass + "#" + callbackMethod + " 的参数类型是 "
                        + parameter.getName() + "，而宿主派发的是 " + event.getClass().getName());
            }
            call.invoke(owner, event);
        });
    }
}
