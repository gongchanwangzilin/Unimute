package dev.unimute.preflight.host;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * {@link HostClassView} 的唯一产出方：一张字节表（外层制品 + 全部嵌套模块 + 宿主 + 库）加一份
 * 三答名字的索引。
 *
 * <p>索引由 {@link HostClassIndex#answering} 加了 intermediary 与 mojmap 两套别名，所以
 * {@link #resolve} 三套写法都命中同一条目；成员级再用 {@link HostMemberProjection} 把成员名在命名空间之间投影。
 *
 * <p>三结局的判法（写出来，别让人猜）：命中 = 索引里有这个写法；{@link Lookup.Uncovered} = 我们答不了
 * （索引一条都没有，或没有映射表可投影）；其余一律 {@link Lookup.Absent}——此时我们的视野是完整的，
 * 那句「宿主里没有它」是有证据的否定，不是我们在猜。
 */
public final class LoadedHostClasses implements HostClassView {

    private final Map<String, byte[]> classes;
    private final HostClassIndex index;
    private final Optional<HostMemberProjection> projection;

    private LoadedHostClasses(
            Map<String, byte[]> classes, HostClassIndex index, Optional<HostMemberProjection> projection) {
        this.classes = Collections.unmodifiableMap(new TreeMap<>(classes));
        this.index = index;
        this.projection = projection;
    }

    /**
     * 建唯一一份视图。
     *
     * @param classes    本次加载会定义的全部类（内部名 → 字节）
     * @param index      同一批类建出的结构索引，必须已 {@link HostClassIndex#answering} 过三套名字
     * @param projection mojmap↔intermediary 成员投影；没有映射表时传空，成员级会答 {@code Uncovered} 而不是「不存在」
     */
    public static LoadedHostClasses of(
            Map<String, byte[]> classes, HostClassIndex index, Optional<HostMemberProjection> projection) {
        Objects.requireNonNull(classes, "类字节表不得为空");
        Objects.requireNonNull(index, "索引不得为空");
        Objects.requireNonNull(projection, "投影槽位不得为空，没有映射表用 Optional.empty()");
        return new LoadedHostClasses(classes, index, projection);
    }

    /**
     * 只有索引与投影的视图：给「手里没有字节表、只需要三答解析」的调用方（注入目标注册表）。
     *
     * <p>判据与 {@link #of} 是同一份代码，差别只在字节：本视图不带字节表，{@link #bytesOf} 恒返回
     * {@code null}、{@link #internalNames} 为空集，{@link #resolve} 与 {@link #resolveMember} 完全按索引回答。
     * 要字节的调用方（类加载）必须用 {@link #of}——「这份视图不提供字节」与「这个类不在本次加载里」
     * 在 {@code bytesOf} 上长得一样，所以这条边界写在工厂名里，而不是靠调用方记住。
     */
    public static LoadedHostClasses indexOnly(HostClassIndex index, Optional<HostMemberProjection> projection) {
        return of(Map.of(), index, projection);
    }

    @Override
    public Set<String> internalNames() {
        return Collections.unmodifiableSet(new TreeSet<>(classes.keySet()));
    }

    @Override
    public byte[] bytesOf(String internalName) {
        return classes.get(Objects.requireNonNull(internalName, "内部名不得为空"));
    }

    @Override
    public Lookup resolve(String anyName) {
        String dotted = Objects.requireNonNull(anyName, "类名不得为空").trim();
        if (dotted.startsWith("L") && dotted.endsWith(";")) {
            // 归属限定写法里的类路径（Lfully/qualified/Owner;）：它不是成员名，拆掉 L 与 ; 再查。
            dotted = dotted.substring(1, dotted.length() - 1);
        }
        dotted = dotted.replace('/', '.');
        if (dotted.isEmpty()) {
            return new Lookup.Uncovered(anyName, "类名是空串，没有可查的东西");
        }
        if (index.facts(dotted).isPresent()) {
            return new Lookup.Hit(index.canonicalName(dotted).replace('.', '/'), namespaceOf(dotted));
        }
        if (index.classCount() == 0) {
            return new Lookup.Uncovered(anyName, "索引一条条目都没有：这次加载没建出类视图，查不到不等于没有");
        }
        if (projection.isEmpty() && isMinecraftName(dotted) && !isIntermediaryClassName(dotted)) {
            // 只有**官方名**才判「判不了」：intermediary 名（{@code net.minecraft.class_123}）本来就在索引的
            // 命名空间里，它查不到就是真的没有——把这种也丢进「没有投影」会把模组的目标缺失写成我们的债。
            return new Lookup.Uncovered(anyName, "没有 mojmap↔intermediary 映射表，这个名字无法投影到索引的拼写里查");
        }
        return new Lookup.Absent(anyName);
    }

    @Override
    public MemberLookup resolveMember(String ownerAnyName, String name, String descriptor) {
        Objects.requireNonNull(name, "成员名不得为空");
        Objects.requireNonNull(descriptor, "描述符不得为空");
        // 归属限定语法（Lowner;name(desc)ret）是 Mixin 的合法写法：把「成员声明在哪个类」写进选择器本身。
        // 拿整串当成员名查会永远 0 处——真实语料 iris 就是这么撞上的。这里在入口处拆开，
        // owner 比成员名更强（查找范围收窄到那个类型），所以拆出来的 owner 优先。
        String qualifiedOwner = "";
        String tail = "";
        if (ownerAnyName != null && ownerAnyName.startsWith("L") && ownerAnyName.indexOf(';') > 1) {
            int semicolon = ownerAnyName.indexOf(';');
            qualifiedOwner = ownerAnyName.substring(1, semicolon).replace('/', '.');
            tail = ownerAnyName.substring(semicolon + 1).trim();
        }
        if (!tail.isEmpty()) {
            int paren = tail.indexOf('(');
            int colon = tail.indexOf(':');
            if (paren > 0) {
                name = tail.substring(0, paren);
                descriptor = tail.substring(paren);
            } else if (colon > 0) {
                name = tail.substring(0, colon);
                descriptor = tail.substring(colon + 1);
            } else {
                name = tail;
            }
        }
        Lookup owner = resolve(qualifiedOwner.isEmpty() ? ownerAnyName : qualifiedOwner);
        if (!(owner instanceof Lookup.Hit hit)) {
            return new MemberLookup.Uncovered(ownerAnyName, name, descriptor,
                    "目标类先就没有解析出来：" + describe(owner));
        }
        String dotted = hit.internalName().replace('/', '.');
        // 索引里的成员键有两种形态：方法 {@code name(desc)}、字段 {@code name:desc}。描述符按本义传入
        // （不带冒号），拼键时按种类补分隔符——少一个冒号会让<b>每一个字段目标</b>都答「不存在」，
        // 而那正是这个类要消灭的那类假缺口。
        String wanted = descriptor.startsWith("(") ? name + descriptor : name + ":" + descriptor;
        Optional<String> declared = declaringClassOf(dotted, wanted);
        if (declared.isPresent()) {
            return new MemberLookup.Hit(
                    new MemberRef(hit.internalName(), name, descriptor),
                    declared.get().replace('/', '.'),
                    namespaceOf(dotted));
        }
        if (projection.isEmpty()) {
            return new MemberLookup.Uncovered(ownerAnyName, name, descriptor,
                    "没有成员名映射表，成员名的命名空间投影做不了；索引里的拼写对不上不等于宿主里没有");
        }
        HostMemberProjection translator = projection.get();
        for (String memberNamespace :
                List.of(translator.intermediaryNamespace(), translator.mojmapNamespace())) {
            HostMemberProjection.Resolution resolution =
                    translator.resolve(index, translator.mojmapNamespace(), memberNamespace, dotted, wanted);
            if (resolution instanceof HostMemberProjection.Resolution.Resolved resolved) {
                return new MemberLookup.Hit(
                        memberRef(hit.internalName(), resolved.member()),
                        resolved.declaredBy(),
                        memberNamespace);
            }
        }
        return new MemberLookup.MemberAbsent(dotted, name, descriptor, sameNameCandidates(dotted, name));
    }

    /** 名字的命名空间标签：只用于报表说明「这个名字是哪一套写的」，不参与判定。 */
    private static String namespaceOf(String className) {
        if (className.contains("class_") || className.contains("method_") || className.contains("field_")) {
            return "intermediary";
        }
        if (className.startsWith("net.minecraft.") || className.startsWith("com.mojang.")) {
            return "mojmap";
        }
        return "runtime";
    }

    /** 「这个名字是不是 Minecraft 自己的类名」（{@code net.minecraft.} / {@code com.mojang.}）。包内共用这一份。 */
    static boolean isMinecraftName(String className) {
        return className.startsWith("net.minecraft.") || className.startsWith("com.mojang.");
    }

    /**
     * 这个名字是不是<b>中介（intermediary）</b>拼写：{@code net.minecraft.class_437}、
     * {@code net.minecraft.class_437$class_21}、{@code net.minecraft.package_1}。
     *
     * <p>为什么必须分开：{@code isMinecraftName} 对两套命名空间都成立（intermediary 的类也叫
     * {@code net.minecraft.*}），于是「索引是 intermediary、目标也写 intermediary、查不到」会被判成
     * 「目标写的是官方名、我们没有投影表」——**把模组的目标缺失记成我们的债**，再往下就翻成
     * {@code LOADER_DEFECT}，玩家看到的是加载器的错。中介拼写本身就是索引里可能的键，
     * 它查不到只能是「真的没有」。
     */
    static boolean isIntermediaryClassName(String className) {
        String dotted = className.replace('/', '.');
        int dot = dotted.lastIndexOf('.');
        String simple = dot < 0 ? dotted : dotted.substring(dot + 1);
        int dollar = simple.indexOf('$');
        String outer = dollar < 0 ? simple : simple.substring(0, dollar);
        return outer.startsWith("class_") || outer.startsWith("package_");
    }

    /**
     * 沿<b>整条父类型链</b>（父类 + 接口，传递、去重）找声明这个成员的类。
     *
     * <p>只探一层会把上游最常见的形态判死：成员声明在接口或抽象父类上、注入落在实现类。
     * 1.20.1 的真实例子——{@code class_3218} 的父类是 {@code class_1937}，而
     * {@code method_8444(Lnet/minecraft/class_1657;ILnet/minecraft/class_2338;I)V access=1025}
     * 声明在 {@code class_1937} 的<b>接口</b> {@code class_1936} 上；{@code class_339} 自己没有父类，
     * 但 implements 了 {@code class_364 / class_4068 / class_6379 / class_8021} 四个接口。
     * 只看 {@code super} 会把这两条都写成「目标不存在」——那是把我们的账记到模组头上。
     */
    private Optional<String> declaringClassOf(String className, String member) {
        for (String current : chainOf(className)) {
            if (index.facts(current).filter(facts -> declares(facts, member)).isPresent()) {
                return Optional.of(current);
            }
        }
        return Optional.empty();
    }

    /** 目标类及其全部父类型（含接口，传递），按层序、名字升序去重。 */
    private Set<String> chainOf(String className) {
        Deque<String> pending = new ArrayDeque<>();
        Set<String> visited = new TreeSet<>();
        pending.add(className);
        while (!pending.isEmpty()) {
            String current = pending.pollFirst();
            if (!visited.add(current)) {
                continue;
            }
            index.superTypes(current).ifPresent(pending::addAll);
        }
        return visited;
    }

    private static boolean declares(HostClassIndex.ClassFacts facts, String member) {
        return facts.methods().contains(member) || facts.fields().contains(member);
    }

    /** 整条父类型链上同名不同描述符的候选（升序，去重）：拒绝理由里要能看见它们。 */
    private Set<String> sameNameCandidates(String className, String name) {
        Set<String> candidates = new TreeSet<>();
        for (String type : chainOf(className)) {
            index.facts(type).ifPresent(facts -> {
                for (String method : facts.methods()) {
                    if (method.startsWith(name + "(")) {
                        candidates.add(method + " @" + type);
                    }
                }
                for (String field : facts.fields()) {
                    if (field.startsWith(name + ":")) {
                        candidates.add(field + " @" + type);
                    }
                }
            });
        }
        return candidates;
    }

    /** 投影给出的成员文本（{@code name(…)T} 或 {@code name:L…;}）拆成名字与描述符。 */
    private static MemberRef memberRef(String ownerInternalName, String memberText) {
        int paren = memberText.indexOf('(');
        if (paren > 0) {
            return new MemberRef(ownerInternalName, memberText.substring(0, paren), memberText.substring(paren));
        }
        int colon = memberText.indexOf(':');
        if (colon > 0) {
            return new MemberRef(ownerInternalName, memberText.substring(0, colon), memberText.substring(colon + 1));
        }
        throw new IllegalStateException("投影给出的成员文本没有名字与描述符：" + memberText);
    }

    private static String describe(Lookup lookup) {
        if (lookup instanceof Lookup.Uncovered uncovered) {
            return "没有被索引覆盖（" + uncovered.reason() + "）";
        }
        if (lookup instanceof Lookup.Absent absent) {
            return "三个命名空间都没有 " + absent.anyName();
        }
        return "命中";
    }
}
