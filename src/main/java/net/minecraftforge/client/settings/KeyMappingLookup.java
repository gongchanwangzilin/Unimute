package net.minecraftforge.client.settings;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.class_304;
import net.minecraft.class_3675;

/**
 * 「键码 → 按键绑定」的多值表（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.settings.KeyMappingLookup}）。
 *
 * <p>上游：一张 {@code EnumMap<KeyModifier, Map<InputConstants.Key, List<KeyMapping>>>}（**静态**，
 * 上游自己就是这个形态），{@code getAll} 先按「当前生效的修饰键」找，找不到再退回 {@code KeyModifier.NONE}。
 * 这张表与「找到的绑定是不是真的按下且匹配」是两件事，后者靠 {@code KeyMapping#isActiveAndMatches}。
 *
 * <p><b>两处上游依赖是我们没有的，处理方式写在这里</b>：
 * <ol>
 *   <li>{@code KeyMapping#getKeyModifier()}：Forge 加到原版 {@code class_304} 上的方法。我们按实例反射取；
 *       取不到回 {@link KeyModifier#NONE}——Forge 自己的缺省值也是 {@code NONE}，所以「模组没有指定修饰键」
 *       这一态与上游等价。</li>
 *   <li>{@code KeyMapping#isActiveAndMatches(InputConstants.Key)}：同样是 Forge 加的方法，原版只有
 *       {@code isDown()} 与 {@code matches(int,int)}，拼不出「当前上下文里生效且键码匹配」这一条。
 *       取不到时**抛带码异常**，不拿 {@code isDown()} 冒充（那会把「按键被按住」当成「这条绑定生效」）。</li>
 * </ol>
 *
 * <p>{@code remove} 上游用 {@code getKey()#getKey()} 定位；原版 {@code class_304} 也没有 {@code getKey()}
 * （字段 {@code field_1655} 是私有的），所以这里按「在所属修饰键的表里移除这一个实例」，
 * 与上游语义相同（移除后该键的列表空掉时把键也删掉）。
 */
public class KeyMappingLookup {

    private static final EnumMap<KeyModifier, Map<class_3675.class_306, List<class_304>>> MAP =
            new EnumMap<>(KeyModifier.class);

    static {
        for (KeyModifier modifier : KeyModifier.values()) {
            MAP.put(modifier, new HashMap<>());
        }
    }

    /** 已废弃：用 {@link #getAll}。上游同样标了 {@code @Deprecated(forRemoval=true, since="1.20.1")}。 */
    @Deprecated(forRemoval = true, since = "1.20.1")
    @SuppressWarnings("removal")
    public class_304 get(class_3675.class_306 keyCode) {
        KeyModifier activeModifier = KeyModifier.getActiveModifier();
        if (!activeModifier.matches(keyCode)) {
            class_304 binding = get(keyCode, activeModifier);
            if (binding != null) {
                return binding;
            }
        }
        return get(keyCode, KeyModifier.NONE);
    }

    @Deprecated(forRemoval = true, since = "1.20.1")
    private class_304 get(class_3675.class_306 keyCode, KeyModifier keyModifier) {
        List<class_304> bindings = MAP.get(keyModifier).get(keyCode);
        if (bindings != null) {
            for (class_304 binding : bindings) {
                if (activeAndMatches(binding, keyCode)) {
                    return binding;
                }
            }
        }
        return null;
    }

    /**
     * 该键码上所有「在当前修饰键与上下文下真的生效」的绑定。
     *
     * <p>上游：先扫 {@code getValues(false)}（三个修饰键）里生效的那些，结果非空就直接返回；
     * 空才退回 {@code NONE} 那一档。
     */
    public List<class_304> getAll(class_3675.class_306 keyCode) {
        List<class_304> result = new ArrayList<>();
        for (KeyModifier modifier : KeyModifier.getValues(false)) {
            if (!modifier.isActive(null) || modifier.matches(keyCode)) {
                continue;
            }
            for (class_304 binding : get(modifier, keyCode)) {
                if (activeAndMatches(binding, keyCode)) {
                    result.add(binding);
                }
            }
        }
        if (!result.isEmpty()) {
            return result;
        }
        for (class_304 binding : get(KeyModifier.NONE, keyCode)) {
            if (activeAndMatches(binding, keyCode)) {
                result.add(binding);
            }
        }
        return result;
    }

    private List<class_304> get(KeyModifier modifier, class_3675.class_306 keyCode) {
        List<class_304> bindings = MAP.get(modifier).get(keyCode);
        return bindings == null ? Collections.emptyList() : bindings;
    }

    public void put(class_3675.class_306 keyCode, class_304 keyBinding) {
        Map<class_3675.class_306, List<class_304>> bindingsMap = MAP.get(modifierOf(keyBinding));
        bindingsMap.computeIfAbsent(keyCode, k -> new ArrayList<>()).add(keyBinding);
    }

    /** 移除这个实例（列表空了就把键码也删掉，与上游一致）。 */
    public void remove(class_304 keyBinding) {
        Map<class_3675.class_306, List<class_304>> bindingsMap = MAP.get(modifierOf(keyBinding));
        bindingsMap.entrySet().removeIf(entry -> {
            List<class_304> bindings = entry.getValue();
            bindings.remove(keyBinding);
            return bindings.isEmpty();
        });
    }

    public void clear() {
        MAP.values().forEach(Map::clear);
    }

    /** 该绑定声明的修饰键；原版 {@code class_304} 没有 {@code getKeyModifier()}，取不到按 {@code NONE}。 */
    private static KeyModifier modifierOf(class_304 keyBinding) {
        Method getter = MODIFIER_GETTERS.get(keyBinding.getClass());
        if (getter == null) {
            return KeyModifier.NONE;
        }
        try {
            Object value = getter.invoke(keyBinding);
            return value instanceof KeyModifier modifier ? modifier : KeyModifier.NONE;
        } catch (IllegalAccessException | InvocationTargetException failed) {
            throw new IllegalStateException(
                    "KeyMappingLookup: " + keyBinding.getClass().getName() + "#getKeyModifier() 抛出",
                    failed instanceof InvocationTargetException ite ? ite.getCause() : failed);
        }
    }

    private static final ClassValue<Method> MODIFIER_GETTERS = new ClassValue<>() {
        @Override
        protected Method computeValue(Class<?> type) {
            try {
                Method getter = type.getMethod("getKeyModifier");
                getter.setAccessible(true);
                return getter;
            } catch (NoSuchMethodException | RuntimeException absent) {
                return null;
            }
        }
    };

    /** {@code KeyMapping#isActiveAndMatches}（Forge 加到原版类上的方法）；没有就带码抛。 */
    private static boolean activeAndMatches(class_304 binding, class_3675.class_306 keyCode) {
        Method method = MATCHERS.get(binding.getClass());
        if (method == null) {
            throw new UnsupportedOperationException(
                    "CLIENT_KEYMAP_UNIMPLEMENTED: KeyMapping#isActiveAndMatches(Key) —— " + binding.getClass().getName()
                            + " 上没有这条方法（原版 class_304 只有 isDown()/matches(int,int)，"
                            + "拼不出「当前上下文生效且键码匹配」），不拿 isDown() 冒充");
        }
        try {
            return (Boolean) method.invoke(binding, keyCode);
        } catch (IllegalAccessException | InvocationTargetException failed) {
            throw new IllegalStateException(
                    "KeyMappingLookup: " + binding.getClass().getName() + "#isActiveAndMatches 抛出",
                    failed instanceof InvocationTargetException ite ? ite.getCause() : failed);
        }
    }

    private static final ClassValue<Method> MATCHERS = new ClassValue<>() {
        @Override
        protected Method computeValue(Class<?> type) {
            try {
                Method method = type.getMethod("isActiveAndMatches", class_3675.class_306.class);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException | RuntimeException absent) {
                return null;
            }
        }
    };
}
