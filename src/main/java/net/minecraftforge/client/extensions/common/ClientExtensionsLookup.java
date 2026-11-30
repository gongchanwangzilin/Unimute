package net.minecraftforge.client.extensions.common;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.minecraft.class_756;
import net.minecraft.class_918;
import net.minecraftforge.client.ClientMemberProbes;

/**
 * 客户端扩展（{@code IClientItemExtensions} / {@code IClientBlockExtensions} /
 * {@code IClientMobEffectExtensions} / {@code IClientFluidTypeExtensions}）的**取法**，四处共用一份。
 *
 * <p><b>上游怎么取</b>：{@code Item#getRenderPropertiesInternal()} 返回一个 {@code Object} 字段，那个字段由
 * 上游注入到原版类里的 {@code initializeClient(Consumer)} 在**构造该 Item 时**填好；四个
 * {@code IClient*Extensions#of(...)} 都是「字段 instanceof 扩展类型 ? 该实例 : DEFAULT」。
 *
 * <p><b>我们为什么不能照抄</b>：{@code getRenderPropertiesInternal()} 与 {@code initializeClient} 都是 Forge
 * 往原版类上注入的成员，我们的宿主 {@code class_1792} / {@code class_2248} / {@code class_1291} /
 * {@code FluidType} 上都没有这两个名字。照抄会得到 {@code NoSuchMethodError}，而「静默回 DEFAULT」会让模组
 * 自定义的渲染器/字体/粒子**默默不生效**——那是最坏的一档。
 *
 * <p><b>实际做法</b>：模组为了被上游发现，一定覆写了自己那个类上的
 * {@code initializeClient(Consumer)}（四个族的 {@code @see} 都指向它）。我们就在**第一次查询该实例**时
 * 反射调一次这条方法，把模组交给 {@code Consumer} 的实例收下来并缓存（按实例身份，用 {@code IdentityHashMap}）。
 * 这条路径与上游的差别只有**时机**：上游在构造时跑，我们在首次查询时跑；模组在这条方法里做的仍是它自己写的事。
 *
 * <p><b>没有这条方法时不打缺口</b>：原版/不覆写的类在上游也是「字段为空 → DEFAULT」，两者逐字节等价。
 * 只有「我们确实做不到」的形态（例如即使用了扩展也画不出来）才走 {@link #gapOnce} 留痕。
 */
final class ClientExtensionsLookup {

    private static final Object ABSENT = new Object();

    /** 每个宿主实例上解析出的扩展（含「没有」这个结论）。身份语义：同一个实例同一份。 */
    private static final Map<Object, Object> RESOLVED = Collections.synchronizedMap(new IdentityHashMap<>());

    /** 正在解析的类：模组的 {@code initializeClient} 里若回头调 {@code of(...)}，直接回「没有」而不是死循环。 */
    private static final ThreadLocal<Set<Class<?>>> RESOLVING = ThreadLocal.withInitial(LinkedHashSet::new);

    /** 已留痕过的缺口（「类#成员」聚合，只打一次）。 */
    private static final Set<String> GAPS = ConcurrentHashMap.newKeySet();

    private ClientExtensionsLookup() {}

    /** 模组自己声明的那条注册钩子；{@code empty} 表示这个类没有（缓存按类）。 */
    private static final ClassValue<Optional<Method>> HOOKS = new ClassValue<>() {
        @Override
        protected Optional<Method> computeValue(Class<?> type) {
            return ClientMemberProbes.declaredUp(
                    type,
                    Object.class,
                    candidate -> candidate.getName().equals("initializeClient")
                            && candidate.getParameterCount() == 1
                            && candidate.getParameterTypes()[0] == Consumer.class
                            && candidate.getReturnType() == void.class);
        }
    };

    /**
     * 取某个宿主实例上的扩展实例；没有就回 {@code null}（调用方自己折成 {@code DEFAULT}）。
     *
     * @param owner 宿主对象（{@code Item}/{@code Block}/{@code MobEffect}/{@code FluidType} 实例）
     * @param type  扩展接口
     */
    static <T> T extensionOf(Object owner, Class<T> type) {
        Objects.requireNonNull(owner, "extension owner");
        Objects.requireNonNull(type, "extension type");
        Object cached = RESOLVED.get(owner);
        if (cached == null) {
            cached = resolve(owner, type);
            RESOLVED.put(owner, cached == null ? ABSENT : cached);
        }
        return cached == ABSENT ? null : type.cast(cached);
    }

    private static Object resolve(Object owner, Class<?> type) {
        Set<Class<?>> resolving = RESOLVING.get();
        Class<?> ownerClass = owner.getClass();
        if (!resolving.add(ownerClass)) {
            return null;
        }
        try {
            // 模组也可能自己实现上游那条 getter（例如自己手写过 patch 形态的类），先认它。
            Object direct = invokeNoArg(owner, "getRenderPropertiesInternal");
            if (type.isInstance(direct)) {
                return direct;
            }
            return HOOKS.get(ownerClass)
                    .map(hook -> registered(owner, hook, type))
                    .orElse(null);
        } finally {
            resolving.remove(ownerClass);
        }
    }

    /** 跑一次模组的注册钩子，收回它交给 {@code Consumer} 的那个实例。 */
    private static Object registered(Object owner, Method hook, Class<?> type) {
        Collector collector = new Collector(type);
        try {
            hook.trySetAccessible();
            hook.invoke(owner, collector);
        } catch (IllegalAccessException | InvocationTargetException failed) {
            throw new IllegalStateException(
                    "客户端扩展注册失败：" + owner.getClass().getName()
                            + "#initializeClient(Consumer) 抛出（上游会在构造该对象时把同一个异常抛给注册方）",
                    failed instanceof InvocationTargetException ite ? ite.getCause() : failed);
        }
        return collector.value;
    }

    /** 模组的注册钩子的收集器：只收一个，最后交来的那个生效（上游填的是一个字段，语义相同）。 */
    private static final class Collector implements Consumer<Object> {

        private final Class<?> type;
        private Object value;

        Collector(Class<?> type) {
            this.type = type;
        }

        @Override
        public void accept(Object candidate) {
            if (candidate == null) {
                throw new NullPointerException("initializeClient 交来了 null，扩展类型是 " + type.getName());
            }
            if (!type.isInstance(candidate)) {
                throw new IllegalArgumentException(
                        "initializeClient 交来的 " + candidate.getClass().getName()
                                + " 不是 " + type.getName());
            }
            this.value = candidate;
        }
    }

    /**
     * 无参方法调用；没有这条方法回 {@code null}（不抛、不留痕：这是「模组没声明」的常态，
     * 与上游「字段为空」逐字节等价）。找到了却调不通则带码抛——那是真的失败，不许折成 null。
     */
    static Object invokeNoArg(Object target, String methodName) {
        return ClientMemberProbes.publicMethod(target.getClass(), methodName)
                .map(method -> invokeNoArg(target, method))
                .orElse(null);
    }

    private static Object invokeNoArg(Object target, Method method) {
        try {
            method.trySetAccessible();
            return method.invoke(target);
        } catch (IllegalAccessException | InvocationTargetException failed) {
            throw new IllegalStateException(
                    target.getClass().getName() + "#" + method.getName() + "() 抛出",
                    failed instanceof InvocationTargetException ite ? ite.getCause() : failed);
        }
    }

    /**
     * 留一条缺口痕迹（同一「类#成员」只打一次）。
     *
     * <p>用它的地方只有一个语义：**我们真的做不到这件事**，而不是「模组没要求」。所以不许拿它当
     * 「静默返回假值」的挡箭牌。
     */
    static void gapOnce(String key, String message) {
        if (GAPS.add(key)) {
            System.out.println(message);
        }
    }

    /**
     * 原版 {@code ItemRenderer} 里那个 {@code BlockEntityWithoutLevelRenderer}（
     * {@code IClientItemExtensions#getCustomRenderer} 的上游缺省返回值）。
     *
     * <p>上游走 {@code Minecraft#getItemRenderer()#getBlockEntityRenderer()}；后一条是 Forge 注入的 getter，
     * 原版 {@code class_918} 上只有那个 {@code private final class_756} 字段（真客户端 jar
     * {@code class_918} 声明：{@code private final net.minecraft.class_756 field_27770;}）。这里直接读那个字段：
     * **是同一个对象**，不是新造一个（新造一个会缺图集与缓冲，画出来是空的）。
     */
    static class_756 blockEntityWithoutLevelRenderer(class_918 itemRenderer) {
        Object direct = invokeNoArg(itemRenderer, "getBlockEntityRenderer");
        if (direct instanceof class_756 renderer) {
            return renderer;
        }
        try {
            Field field = class_918.class.getDeclaredField("field_27770");
            field.setAccessible(true);
            return (class_756) field.get(itemRenderer);
        } catch (NoSuchFieldException | IllegalAccessException | RuntimeException failed) {
            gapOnce("IClientItemExtensions#getCustomRenderer",
                    "CLIENT_EXTENSION_UNRESOLVED: IClientItemExtensions#getCustomRenderer —— 取不到原版"
                            + " ItemRenderer 里的 BlockEntityWithoutLevelRenderer（class_918.field_27770 反射失败："
                            + failed + "）");
            throw new IllegalStateException(
                    "CLIENT_EXTENSION_UNRESOLVED: IClientItemExtensions#getCustomRenderer", failed);
        }
    }
}
