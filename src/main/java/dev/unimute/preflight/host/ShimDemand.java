package dev.unimute.preflight.host;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 需求面的记录本：本次加载里，**谁被点名过、要了哪个成员**。
 *
 * <p>为什么必须有这一层：{@link ShimCoverage} 的分母是需求面，而需求只存在于「解析那一刻」——
 * 真实制品经预检/注入问到的 owner 类、注入表里在本次装配中真的被挂上去的那几条。事后拿静态清单
 * 冒充「真实制品要什么」是错的（同一个清单在两次加载里命中的类并不相同），所以需求由解析方顺手记，
 * 统计方只读这份记录。
 *
 * <p>记账是**只增不改**的：同一个类被两件制品点名只留一份（键是类名），同一个成员被要两次只留一份。
 * 去重错了会让 {@code cov} 随制品数变化，玩家会以为装得越多越好。
 */
public final class ShimDemand {

    private final Map<String, Set<String>> members = new TreeMap<>();

    /** 点名一个类：只关心「它在不在、成员面全不全」，不关心具体成员。 */
    public void requestedClass(String className) {
        requireName(className);
        members.computeIfAbsent(className, key -> new TreeSet<>());
    }

    /**
     * 点名一个类上的一个成员：{@code selector} 是 {@code name(descriptor)} 或裸名。
     *
     * <p>记录的是「被要过」，不是「要到了」——要不要得上由 {@link ShimCoverage#of} 拿索引去判，
     * 需求侧不许自己下这个结论。
     */
    public void requestedMember(String className, String selector) {
        requireName(className);
        requireName(selector);
        members.computeIfAbsent(className, key -> new TreeSet<>()).add(selector);
    }

    /** 目前被点名的类数（去重后）。 */
    public int demandedClasses() {
        return members.size();
    }

    /** 读出一份不可变的快照：给 {@link ShimCoverage#of} 用，不暴露内部表。 */
    public Map<String, Set<String>> snapshot() {
        Map<String, Set<String>> frozen = new TreeMap<>();
        for (Map.Entry<String, Set<String>> entry : members.entrySet()) {
            frozen.put(entry.getKey(), Set.copyOf(entry.getValue()));
        }
        return Map.copyOf(frozen);
    }

    /** 按这份记录统计需求面的覆盖：C/D、P、A 与「差哪些成员」一次算出。 */
    public ShimCoverage coverage(HostClassIndex index) {
        return ShimCoverage.of(index, snapshot());
    }

    private static void requireName(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("点名不得为空：类名与成员选择器都必须给出");
        }
    }

    /** 供测试与调用方复算：某个类被要过的成员（升序）。 */
    public Collection<String> membersOf(String className) {
        return members.getOrDefault(className, Set.of());
    }
}
