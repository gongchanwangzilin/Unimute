package dev.unimute.host;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 「本次加载有哪些类」的**唯一对象**：外层 jar 与它里面每一个嵌套 jar 的条目，一次问得出来。
 *
 * <p>为什么需要它：注入与校验都要回答「{@code c2me.…ChunkDataSerializer} 在不在」这类问题，而这些类可能
 * 不在外层 jar 里、而在同一个制品的另一个模块里（c2me 把它 26 个模块放在 {@code META-INF/jars/}）。
 * 各处自己扫一遍 jar 的后果不是「少一条结论」，而是**把正常模组判成缺陷**——今天已经在
 * {@code CLASS_UNRESOLVED} 上发生过。
 *
 * <p>与转换**同源**：条目来自 {@link dev.unimute.convert.SourceJar#entryNames()} 的同一次读取，
 * 不是重新打开制品再扫一遍（那样两处判据会漂移，而且「我验的是哪一份」说不清）。
 *
 * <p>「查不到」与「不存在」必须分得开：{@link #lookup(String)} 只在**每一个容器都枚举成功**时才敢答
 * {@link Lookup.Absent}；有任何一个容器读不开，答案就是 {@link Lookup.NotCovered}，
 * 因为那时「没有这个类」只是我们的视野缺口，不是事实。
 */
public final class LoadClassSet {

    /** 集合里的一个类：内部名（斜杠）+ 它在哪个容器里 + 容器在制品内的位置。 */
    public record Entry(String className, String artifact, String location) {

        public Entry {
            Objects.requireNonNull(className, "entry.className");
            Objects.requireNonNull(artifact, "entry.artifact");
            Objects.requireNonNull(location, "entry.location");
        }
    }

    /** 一次查询的三种结局：在、明确不在、看不着。 */
    public sealed interface Lookup {

        record Found(Entry entry) implements Lookup {}

        /** 枚举过的容器都成功，这个类确实不在这批制品里。 */
        record Absent(String className, List<String> containers) implements Lookup {

            public Absent {
                containers = List.copyOf(containers);
            }
        }

        /** 有容器读不开：我们不知道，不许当成「不存在」。 */
        record NotCovered(String className, String reason) implements Lookup {}
    }

    private final Map<String, Entry> entries;
    private final Map<String, Map<String, Entry>> byContainer;
    private final List<String> containers;
    private final Optional<String> uncoveredReason;

    private LoadClassSet(Map<String, Entry> entries, Map<String, Map<String, Entry>> byContainer,
            Optional<String> uncoveredReason) {
        this.entries = Map.copyOf(entries);
        this.byContainer = Map.copyOf(byContainer);
        this.containers = List.copyOf(byContainer.keySet());
        this.uncoveredReason = uncoveredReason;
    }

    /**
     * 装配入口：容器的枚举结果与「哪个容器没读开」一起交上来，两者必须来自同一次读取。
     *
     * @param entries         每个容器的条目（键是容器位置，值是 {@code 内部名 → Entry}）
     * @param uncoveredReason 有容器读不开时的原因；全部读开则为空
     */
    static LoadClassSet of(Map<String, Map<String, Entry>> entries, Optional<String> uncoveredReason) {
        Map<String, Entry> flattened = new LinkedHashMap<>();
        for (Map<String, Entry> container : entries.values()) {
            flattened.putAll(container);
        }
        return new LoadClassSet(flattened, entries, uncoveredReason);
    }

    /** 有容器读不开时的原因；全部读开则为空。 */
    Optional<String> uncoveredReason() {
        return uncoveredReason;
    }

    /** 逐容器的条目：装配层跨制品合并时用（不重新扫制品，拿的就是这一次读取的结果）。 */
    Map<String, Map<String, Entry>> byContainer() {
        return byContainer;
    }

    /** 类总数（去重后）。 */
    public int size() {
        return entries.size();
    }

    /** 枚举过的容器（制品外层 + 每个嵌套 jar），顺序即装配顺序。 */
    public List<String> containers() {
        return containers;
    }

    /** 同内部名在多个容器里出现时，后装配的覆盖先装配的——运行期也是同样的「谁先定义谁生效」之外的一致形态。 */
    public Optional<Entry> find(String internalClassName) {
        return Optional.ofNullable(entries.get(internalClassName));
    }

    /**
     * 值语义：同一批制品、同样的容器与条目，就是同一个类集合。
     *
     * <p>为什么必须有它：{@code Verdict.Planned} 被拿去做「同一份制品两次装配给出同一个计划」的
     * 确定性断言，而集合若按身份比较，那条断言会变成「两次装配不可能相等」——判据被自己的容器类型弄坏。
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof LoadClassSet theirs
                && entries.equals(theirs.entries)
                && containers.equals(theirs.containers)
                && uncoveredReason.equals(theirs.uncoveredReason);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(entries, containers, uncoveredReason);
    }

    @Override
    public String toString() {
        return "LoadClassSet[containers=" + containers.size() + " classes=" + entries.size()
                + " uncovered=" + uncoveredReason.orElse("none") + "]";
    }

    /**
     * 区分「查不到」与「不存在」：只在全部容器都枚举成功时才给 {@link Lookup.Absent}。
     */
    public Lookup lookup(String internalClassName) {
        Objects.requireNonNull(internalClassName, "className");
        Entry found = entries.get(internalClassName);
        if (found != null) {
            return new Lookup.Found(found);
        }
        return uncoveredReason
                .<Lookup>map(reason -> new Lookup.NotCovered(internalClassName, reason))
                .orElseGet(() -> new Lookup.Absent(internalClassName, containers));
    }
}
