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

    /** 集合里的一个类：内部名（斜杠）+ 它在哪个容器里 + 容器在制品内的位置 + 容器内的条目名。 */
    public record Entry(String className, String artifact, String location, String entry) {

        public Entry {
            Objects.requireNonNull(className, "entry.className");
            Objects.requireNonNull(artifact, "entry.artifact");
            Objects.requireNonNull(location, "entry.location");
            Objects.requireNonNull(entry, "entry.entry");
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
    private final Map<String, java.util.function.Function<String, byte[]>> readers;
    private final List<String> containers;
    private final Optional<String> uncoveredReason;

    private LoadClassSet(Map<String, Entry> entries, Map<String, Map<String, Entry>> byContainer,
            Map<String, java.util.function.Function<String, byte[]>> readers, Optional<String> uncoveredReason) {
        this.entries = Map.copyOf(entries);
        this.byContainer = Map.copyOf(byContainer);
        this.readers = Map.copyOf(readers);
        this.containers = List.copyOf(byContainer.keySet());
        this.uncoveredReason = uncoveredReason;
    }

    /**
     * 装配入口：容器的枚举结果、每个容器的字节读取口、以及「哪个容器没读开」一起交上来，
     * 三者必须来自同一次读取——读取口就是那次读取用的那份容器视图。
     *
     * @param entries         每个容器的条目（键是容器位置，值是 {@code 内部名 → Entry}）
     * @param readers         容器位置 → 该容器按条目名取字节的动作
     * @param uncoveredReason 有容器读不开时的原因；全部读开则为空
     */
    static LoadClassSet of(
            Map<String, Map<String, Entry>> entries,
            Map<String, java.util.function.Function<String, byte[]>> readers,
            Optional<String> uncoveredReason) {
        Map<String, Entry> flattened = new LinkedHashMap<>();
        for (Map<String, Entry> container : entries.values()) {
            flattened.putAll(container);
        }
        return new LoadClassSet(flattened, entries, readers, uncoveredReason);
    }

    /**
     * 从一个制品建集合（外层 + 每个嵌套 jar）。**只用于没有现成集合的调用方**（测试夹具、
     * 以及还没有接上 pipeline 集合的路径）；生产路径要的是 {@link LoaderPipeline} 建的那一份。
     *
     * 枚举与读取都在这一个方法里，所以「怎么算一个集合」只有这一处实现。
     */
    static LoadClassSet ofJar(java.nio.file.Path jarPath) throws java.io.IOException {
        dev.unimute.convert.SourceJar.Outcome outcome = dev.unimute.convert.SourceJar.read(jarPath);
        if (!(outcome instanceof dev.unimute.convert.SourceJar.Outcome.Opened opened)) {
            throw new java.io.IOException("制品打不开，无法建类集合: " + jarPath.getFileName());
        }
        dev.unimute.convert.SourceJar jar = opened.jar();
        Map<String, Map<String, Entry>> containers = new LinkedHashMap<>();
        Map<String, java.util.function.Function<String, byte[]>> readers = new LinkedHashMap<>();
        addContainer(jar, jar, containers, readers);
        Optional<String> uncovered = Optional.empty();
        for (String nested : jar.nestedJars()) {
            Optional<dev.unimute.convert.SourceJar> view = jar.sub(nested);
            if (view.isEmpty()) {
                uncovered = Optional.of("嵌套容器读不开: " + nested);
                continue;
            }
            addContainer(jar, view.get(), containers, readers);
        }
        return of(containers, readers, uncovered);
    }

    private static void addContainer(
            dev.unimute.convert.SourceJar artifact,
            dev.unimute.convert.SourceJar container,
            Map<String, Map<String, Entry>> containers,
            Map<String, java.util.function.Function<String, byte[]>> readers) {
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (String name : container.entryNames()) {
            if (!name.endsWith(".class")) {
                continue;
            }
            String internal = name.substring(0, name.length() - ".class".length());
            entries.put(internal, new Entry(internal, artifact.fileName(), container.fileName(), name));
        }
        containers.put(container.fileName(), entries);
        readers.put(container.fileName(), container::requireEntry);
    }

    /** 没有字节读取口的集合（只要名字的场合）：{@link #bytesOf(String)} 会因此抛而不是给 null。 */
    static LoadClassSet of(Map<String, Map<String, Entry>> entries, Optional<String> uncoveredReason) {
        return of(entries, Map.of(), uncoveredReason);
    }

    /**
     * 只留一个容器的子集：键是 {@link #byContainer()} 里的容器位置（顶层是 jar 文件名，
     * 嵌套层是 {@code 外层!/层内路径}）。
     *
     * <p>为什么需要它：一个制品可以把别的模组放在 {@code META-INF/jarjar/} 里，而集合是**按制品合起来的**。
     * 整集交给模组加载器，等于让每个模组都「含有」别人的类——真机后果是四个 JiJ 模块的
     * {@code modclass classes=} 全等于外层整只 jar 的规模，冲突判据只好报「同一个类出现在四个模组里」。
     * 判据是对的，喂进去的输入是错的。
     *
     * <p>容器不在集合里时返回空，由调用方记一行缺口——**不回落整集**，那正是要修的东西。
     */
    java.util.Optional<LoadClassSet> onlyContainer(String containerName) {
        return onlyContainers(java.util.List.of(containerName));
    }

    /**
     * 只留其中几个容器（同 {@link #onlyContainer(String)}，但要「自己那层 + 随包依赖库」时用）。
     *
     * <p>任何一个名字不在集合里就整体返回空：少一层就这样悄悄过去，等于让一个制品的类一半有、一半没有，
     * 而那种残缺要到运行期才炸，且炸在模组身上。
     */
    java.util.Optional<LoadClassSet> onlyContainers(java.util.List<String> containerNames) {
        Objects.requireNonNull(containerNames, "containerNames");
        if (!byContainer.keySet().containsAll(containerNames)) {
            return java.util.Optional.empty();
        }
        Map<String, Map<String, Entry>> containers = new LinkedHashMap<>();
        Map<String, Entry> merged = new LinkedHashMap<>();
        // 读取口跟着容器一起搬：只留条目就成了「有名字、没读取口」的残废集合，
        // 而它要到读某个模组的第一个类时才炸，且炸在启动路径上。
        Map<String, java.util.function.Function<String, byte[]>> onlyReaders = new LinkedHashMap<>();
        for (String containerName : containerNames) {
            Map<String, Entry> only = byContainer.get(containerName);
            containers.put(containerName, only);
            merged.putAll(only);
            java.util.Optional.ofNullable(readers.get(containerName))
                    .ifPresent(reader -> onlyReaders.put(containerName, reader));
        }
        return java.util.Optional.of(new LoadClassSet(merged, containers, onlyReaders, uncoveredReason));
    }

    /** 有容器读不开时的原因；全部读开则为空。 */
    Optional<String> uncoveredReason() {
        return uncoveredReason;
    }

    /**
     * 内部名全集（排序、不可变）：注入与预检要的是「这批制品到底有哪些类」，不是「按名字猜得到的那些」。
     *
     * <p>这是**唯一**一份整集：{@code ModClassLoader} 的同类访问委托给这里，不自己枚举文件。
     */
    public java.util.Set<String> internalNames() {
        return java.util.Collections.unmodifiableSortedSet(new java.util.TreeSet<>(entries.keySet()));
    }

    /**
     * 某个类的字节。约定：**查不到返回 {@code null}**；整集里有却取不到时抛（那是我们两份视图不一致）。
     *
     * <p>与 {@link #lookup(String)} 的区别：这里只回答字节，三种结局的分辨用 {@code lookup}。
     */
    public byte[] bytesOf(String internalClassName) {
        Objects.requireNonNull(internalClassName, "className");
        // 「不在整集里」是这条契约的合法结局（HostClassView#bytesOf 用 null 表示它），走 Optional 的空值传播
        // 而不是一条早退分支：早退分支在静态检查里与「静默吞掉一个错误」同形，两种东西不能长得一样。
        return java.util.Optional.ofNullable(entries.get(internalClassName))
                .map(this::readBytesOf)
                .orElse(null);
    }

    /**
     * 整集里有的条目必须真的取到字节。读取口缺失、或容器取不到字节，都是我们两份视图不一致——抛，不返回 null：
     * 那两种结局与「这个类不在这批制品里」是两件事，混成一个返回值就再也分不开了。
     */
    private byte[] readBytesOf(Entry entry) {
        java.util.function.Function<String, byte[]> reader = readers.get(entry.location());
        if (reader == null) {
            throw new IllegalStateException(
                    "类集合里有 " + entry.className() + " 却没有它的容器读取口（" + entry.location() + "）："
                            + "装配时漏给了读取口，不许靠猜");
        }
        byte[] bytes = reader.apply(entry.entry());
        if (bytes == null) {
            throw new IllegalStateException(
                    "整集里有 " + entry.className() + " 但容器取不到它的字节（" + entry.location()
                            + "）：两份视图不一致");
        }
        return bytes;
    }

    /** 逐容器的条目：装配层跨制品合并时用（不重新扫制品，拿的就是这一次读取的结果）。 */
    Map<String, Map<String, Entry>> byContainer() {
        return byContainer;
    }

    /**
     * 每个容器的字节读取口：装配层跨制品合并时**必须与 {@link #byContainer()} 一起搬**。
     *
     * <p>只搬条目、不搬读取口，合并后的集合就成了「知道有这么个类、却读不出字节」的残废——
     * 真实事故：整批装载时外层 jar 的类一路抛 {@code IllegalStateException}
     * （{@code 类集合里有 me/shedaniel/clothconfig/… 却没有它的容器读取口}），
     * 一个模组的类读不出来把整场启动杀了。容器是条目身份的一部分，读取口也是。
     */
    Map<String, java.util.function.Function<String, byte[]>> readers() {
        return readers;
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
