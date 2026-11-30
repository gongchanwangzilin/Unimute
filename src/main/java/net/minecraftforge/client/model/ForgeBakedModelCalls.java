package net.minecraftforge.client.model;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 把「Forge 加到 {@code BakedModel} 接口上的那几条方法」转交给内部模型，缺方法时让调用方走默认行为。
 *
 * <p><b>为什么需要它</b>：{@code getQuads} 五参、{@code getModelData}、{@code getRenderTypes}、
 * {@code getRenderPasses}、{@code getParticleIcon(ModelData)}、两条 {@code useAmbientOcclusion}、
 * {@code applyTransform} 都是 Forge 注入到原版 {@code class_1087} 上的<b>接口方法</b>，
 * 我们的宿主 {@code class_1087} 上没有它们（那是 L5/接口一侧的缺口）。
 * 于是「{@code originalModel.useAmbientOcclusion(state)}」这种委托在编译期就写不出来。
 *
 * <p>这里按「名字 + 形参类型」在内部模型的实际类上找同名方法：找到就调（模组自己实现了，语义与上游一致）；
 * 找不到就回 {@link #ABSENT}，由调用方按上游接口的**默认实现**算（那几个默认实现都是原版成员能表达的）。
 * 这条路径不会把「有实现」误当成「没实现」，也不会静默返回假值。
 */
final class ForgeBakedModelCalls {

    /** 「这条方法不存在」的哨兵（与「方法返回 null」严格区分）。 */
    static final Object ABSENT = new Object();

    private static final Map<String, Optional<Method>> METHODS = new ConcurrentHashMap<>();

    private ForgeBakedModelCalls() {}

    static Object call(Object target, String name, Class<?>[] parameters, Object... arguments) {
        String key = target.getClass().getName() + '#' + name + java.util.Arrays.toString(parameters);
        Optional<Method> cached = METHODS.computeIfAbsent(key, k -> find(target.getClass(), name, parameters));
        if (cached.isEmpty()) {
            return ABSENT;
        }
        try {
            return cached.get().invoke(target, arguments);
        } catch (IllegalAccessException failed) {
            throw new IllegalStateException(
                    "ForgeBakedModelCalls: 无法调用 " + target.getClass().getName() + "#" + name, failed);
        } catch (InvocationTargetException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(
                    "ForgeBakedModelCalls: " + target.getClass().getName() + "#" + name + " 抛出", cause);
        }
    }

    private static Optional<Method> find(Class<?> type, String name, Class<?>[] parameters) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Method method = c.getDeclaredMethod(name, parameters);
                method.setAccessible(true);
                return Optional.of(method);
            } catch (NoSuchMethodException absent) {
                continue;
            } catch (RuntimeException inaccessible) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }
}
