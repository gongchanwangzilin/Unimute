package net.fabricmc.fabric.api.event;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.class_2960;

/**
 * 上游 {@code fabric-api 0.92.12} 的 {@code Event<T>}：按 {@code T} 聚合并派发监听器。
 *
 * <p>**这里是真的派发**：{@link #invoker()} 返回的实例按注册顺序调用每一个监听器，不是「登记了什么都不发生」。
 * 具体的聚合语义（第一个非 PASS 胜出、全部调用、结果为假即取消）由每个事件类自己的
 * {@link #combine(List)} 决定，因为那本来就是各事件自己的约定。
 *
 * <p>阶段（phase）：上游允许 {@code register(phase, listener)} 与 {@code addPhaseOrdering(a, b)}。
 * 我们按声明的顺序关系做拓扑排序，同一阶段内保持注册顺序；出现环时抛——顺序说不清时宁可拒绝，
 * 也不许按「碰巧的插入顺序」派发（那会让模组的注入顺序在重装之后变样）。
 *
 * <p>没实现：{@link EventFactory#getHandlerName(Object)}（调试名）与 {@link EventFactory#isProfilingEnabled()}
 * 的剖析开关；两者都不改变派发语义。
 */
public abstract class Event<T> {

    /** 默认阶段：{@code fabric:default}，与上游同名同命名空间。 */
    public static final class_2960 DEFAULT_PHASE = new class_2960("fabric", "default");

    private final List<Registered<T>> listeners = new ArrayList<>();

    /** 阶段之间的先后关系：键先于值。 */
    private final Map<class_2960, Set<class_2960>> ordering = new LinkedHashMap<>();

    private T combined;
    private boolean dirty = true;

    /**
     * 当前监听器聚合成的那个实例。
     *
     * <p>注册之后返回的是新实例（上游同样如此），所以「先拿到 invoker 再注册」不会丢监听器——
     * 拿到的每个实例都只是当时的快照，每次调用都重新取。
     */
    public final T invoker() {
        if (dirty) {
            combined = combine(ordered());
            dirty = false;
        }
        return combined;
    }

    /** 把按阶段排好序的监听器聚合成一个实例。各事件类的语义差异都在这里。 */
    protected abstract T combine(List<T> ordered);

    public abstract void register(T listener);

    /** 指定阶段注册；未声明的阶段按默认阶段处理（上游语义：阶段只影响顺序，不影响是否派发）。 */
    public void register(class_2960 phase, T listener) {
        Objects.requireNonNull(phase, "phase");
        listeners.add(new Registered<>(phase, Objects.requireNonNull(listener, "listener")));
        dirty = true;
    }

    /** 声明「first 阶段先于 second 阶段派发」。 */
    public void addPhaseOrdering(class_2960 first, class_2960 second) {
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(second, "second");
        ordering.computeIfAbsent(first, unused -> new LinkedHashSet<>()).add(second);
        dirty = true;
    }

    /** 已注册的监听器条数：给「登记之后必须查得到」那条判据用。 */
    public final int listenerCount() {
        return listeners.size();
    }

    private List<T> ordered() {
        Map<class_2960, List<T>> byPhase = new LinkedHashMap<>();
        for (Registered<T> registered : listeners) {
            byPhase.computeIfAbsent(registered.phase(), unused -> new ArrayList<>()).add(registered.listener());
        }
        List<class_2960> phases = phasesInOrder(byPhase.keySet());
        List<T> ordered = new ArrayList<>();
        for (class_2960 phase : phases) {
            ordered.addAll(byPhase.getOrDefault(phase, List.of()));
        }
        return List.copyOf(ordered);
    }

    /** 阶段拓扑排序：只对「声明过顺序关系」的阶段生效，其余按首次出现的顺序。 */
    private List<class_2960> phasesInOrder(Set<class_2960> present) {
        List<class_2960> order = new ArrayList<>();
        Set<class_2960> visited = new LinkedHashSet<>();
        for (class_2960 phase : present) {
            visit(phase, present, visited, order, new LinkedHashSet<>());
        }
        return order;
    }

    private void visit(class_2960 phase, Set<class_2960> present, Set<class_2960> visited, List<class_2960> order,
            Set<class_2960> path) {
        if (visited.contains(phase) || !present.contains(phase)) {
            return;
        }
        if (!path.add(phase)) {
            throw new IllegalStateException("事件的阶段顺序成环: " + path + " → " + phase);
        }
        for (class_2960 later : ordering.getOrDefault(phase, Set.of())) {
            visit(later, present, visited, order, path);
        }
        path.remove(phase);
        visited.add(phase);
        order.add(phase);
    }

    private record Registered<T>(class_2960 phase, T listener) {
    }
}
