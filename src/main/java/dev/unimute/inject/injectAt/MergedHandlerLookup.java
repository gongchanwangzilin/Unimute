package dev.unimute.inject.injectAt;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * 在既有处理器表之上叠一层"已经合入宿主"的处理器。
 *
 * <p>为什么需要这一层：合入之后，处理器不再是 Mixin 类的成员，而是宿主的成员——所属类换了、名字可能因为
 * {@code @Unique} 改名、可见性从"跨类要看包"变成"同类私有可调"。查询方（{@code InjectTransform}）只认
 * {@link HandlerLookup} 这一张表，所以把合入事实做成表的一层覆盖，而不是让它去猜"这个名字是不是改过"。
 *
 * <p>键是 {@code Mixin 点分类名#成员}：同一个成员名在不同 Mixin 类里含义不同，不能只按成员名合并。
 */
public final class MergedHandlerLookup implements HandlerLookup {

    private final HandlerLookup base;
    private final Map<String, HandlerMethod> merged;

    public MergedHandlerLookup(HandlerLookup base, Map<String, HandlerMethod> merged) {
        this.base = Objects.requireNonNull(base, "base");
        Map<String, HandlerMethod> normalized = new TreeMap<>();
        for (Map.Entry<String, HandlerMethod> entry : Objects.requireNonNull(merged, "merged").entrySet()) {
            normalized.put(normalizeKey(entry.getKey()), entry.getValue());
        }
        this.merged = Map.copyOf(normalized);
    }

    @Override
    public Optional<String> ownerProblem(String mixinClass) {
        return base.ownerProblem(mixinClass);
    }

    @Override
    public Optional<HandlerMethod> find(String mixinClass, String member) {
        HandlerMethod found = merged.get(mixinClass.replace('/', '.') + "#" + member);
        if (found != null) {
            return Optional.of(found);
        }
        return base.find(mixinClass, member);
    }

    private static String normalizeKey(String key) {
        int separator = key.indexOf('#');
        if (separator < 0) {
            return key.replace('/', '.');
        }
        return key.substring(0, separator).replace('/', '.') + key.substring(separator);
    }
}
