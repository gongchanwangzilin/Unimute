package dev.unimute.depend;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 跨格式依赖图：Fabric 与 Forge/NeoForge 的依赖声明进同一张图求值，节点是 {@code (modId, version)}。
 *
 * <h2>求值口径：只校验，不软化</h2>
 *
 * <ul>
 *   <li>{@code REQUIRED} 的目标不在本次加载集合里，或版本不落在范围内 → 拒绝 {@code DEPENDENCY_MISSING}；</li>
 *   <li>范围解析不了 → 拒绝 {@code DEPENDENCY_RANGE_UNPARSEABLE}，理由明说「本加载器无法解析该范围」——
 *       诚实说我们不支持，但结果是拒，不是放行；</li>
 *   <li>{@code BREAKS} / {@code CONFLICTS} 命中 → 双方都拒 {@code DEPENDENCY_CONFLICT}，并给出最小冲突集
 *       （{@link Attribution.ConflictWitness}：每个单元素子集单独通过、全集失败）；</li>
 *   <li>{@code RECOMMENDS} / {@code SUGGESTS} 未满足 → 直接忽略，不记台账、不拒绝。</li>
 * </ul>
 *
 * <h2>为什么缺失依赖判 MOD_DEFECT 而不是 MOD_CONFLICT</h2>
 *
 * <p>三分法要求冲突必须有「每个单元素子集单独通过」的最小见证。缺失依赖只有一方：这个模组声明了一个
 * 本次加载里根本不存在的目标，把它判成冲突会造出一个不可重算的见证。因此归
 * {@link Attribution.SingleModArtifact}，证据指向声明本身在制品里的位置。
 *
 * <h2>跨格式</h2>
 *
 * <p>节点只按 {@code modId} 索引，不看来源加载器：Fabric 制品 {@code REQUIRED} 一个只在 Forge 制品里
 * 出现的 id 照样算满足，这正是「把三种格式翻译成同一种中间表示」的直接结果。
 */
public final class DependencyGraph {

    public static final String CODE_DEPENDENCY_MISSING = dev.unimute.failure.Refusals.DEPENDENCY_MISSING;
    public static final String CODE_DEPENDENCY_RANGE_UNPARSEABLE =
            dev.unimute.failure.CapabilityGapCodes.Code.DEPENDENCY_RANGE_UNPARSEABLE.code();
    public static final String CODE_DEPENDENCY_CONFLICT = dev.unimute.failure.Refusals.DEPENDENCY_CONFLICT;
    /** 自依赖与环依赖共用一个码：自依赖是长度为 1 的环，判据与证据形态相同。 */
    public static final String CODE_DEPENDENCY_CYCLE = Refusals.DEPENDENCY_CYCLE;
    /** {@code provides} 声明的 id 同时是组里另一件制品的真实 modId：那是冒充，不是兼容。 */
    public static final String CODE_PROVIDES_IMPERSONATES = Refusals.PROVIDES_IMPERSONATES;

    /** 一条求值后的边：谁声明、指向谁、什么类型、写了什么范围。 */
    public record Edge(String fromModId, String toModId, UmIr.DependencyKind kind, String versionRange, UmIr.Origin origin) {}

    /**
     * 一条依赖是用哪一档解析到的。六档的顺序就是枚举顺序，命中即停。
     *
     * <p>为什么要留这一列：同一个依赖可以由四种来源满足（同加载器、制品自带、跨加载器、垫片），
     * 它们的可信度不同——跨加载器那条<b>语义可能不一致</b>，垫片那条<b>是我们的债</b>。不给这一列，
     * 报表上四种结局长得一模一样。
     */
    public enum Tier {
        /** 第 0 档：平台身份（{@code minecraft}/{@code forge}/…），由加载器作答，不是依赖。 */
        PLATFORM("platform"),
        /** 第 1 档：同加载器、同版本（声明恰好指到装载的这一件）。 */
        EXACT("exact"),
        /** 第 2 档：同加载器、落在声明区间内。 */
        RANGE("range"),
        /** 第 3 档：制品自带（JiJ / nested）。 */
        NESTED("nested"),
        /** 第 4 档：跨加载器、同 modid。**必须打印**：API 面可能有差异。 */
        CROSS_LOADER("cross-loader"),
        /** 第 5 档：我们的 API 面等价物（垫片）。**必须落缺口台账**，它是我们的债。 */
        SHIM("shim"),
        /** 第 6 档：六档都不行。 */
        UNRESOLVED("unresolved");

        private final String label;

        Tier(String label) {
            this.label = label;
        }

        /** 报表里写的 {@code resolved-by=…} 取值。 */
        public String label() {
            return label;
        }
    }

    /**
     * 一条依赖解析记录。
     *
     * @param logged 要不要打印。第 1 档（同加载器同版本）是常态，不打印；其余档必须打印
     */
    public record Resolution(
            String fromModId,
            String dependencyId,
            UmIr.DependencyKind kind,
            Tier tier,
            String resolvedBy,
            String basis,
            boolean logged) {}

    /** 一次求值的完整结果：判决 + 逐条解析记录。判决本身仍是 {@link Verdict}，记录只是解释。 */
    public record Outcome(Verdict verdict, List<Resolution> resolutions) {

        public Outcome {
            resolutions = List.copyOf(resolutions);
        }
    }

    /** 一次求值的结果：要么全部满足（带回规范化后的边表），要么带一组拒绝记录。 */
    public sealed interface Verdict {

        record Accepted(List<Edge> edges, Map<String, String> providedBy) implements Verdict {
            public Accepted {
                edges = List.copyOf(edges);
                providedBy = Map.copyOf(providedBy);
            }

            public Accepted(List<Edge> edges) {
                this(edges, Map.of());
            }
        }

        record Refused(List<LoadRefusal> refusals, List<Edge> edges) implements Verdict {
            public Refused {
                refusals = List.copyOf(refusals);
                edges = List.copyOf(edges);
            }
        }
    }

    private final Map<String, LoadedMod> byModId;
    private final List<Edge> edges = new ArrayList<>();

    private DependencyGraph(
            Map<String, LoadedMod> byModId, java.util.Set<String> providedIds, DependencySources sources) {
        this.byModId = byModId;
        this.providedIds = java.util.Set.copyOf(providedIds);
        this.sources = sources;
    }

    /** 解析素材：本次装载的模组 + 夹带载荷 + 垫片覆盖。第 3–5 档只从这里取。 */
    private final DependencySources sources;

    /** 逐条解析记录（按（来源，依赖，档位）排序）。 */
    private final List<Resolution> resolutions = new ArrayList<>();

    /** 本次求值累积的拒绝记录（原先是方法局部变量，改成字段是为了让 six-tier 解析与判决共用一条通道）。 */
    private final List<LoadRefusal> refusals = new ArrayList<>();

    /** 由 {@code provides} 顶上的 id → 提供者；报表据此回答「是谁顶的」。 */
    private final Map<String, String> providedBy = new TreeMap<>();

    /** 一个参与求值的模组：身份 + 来源格式 + 版本 + 它声明的依赖。 */
    private record LoadedMod(
            String modId, String format, String version, List<UmIr.Dependency> declarations) {}

    /** 由加载器作答的 id：{@code REQUIRED} 指向它们时视为已满足（它们不在模组集合里是正常的）。 */
    private final java.util.Set<String> providedIds;

    /**
     * 对一次加载的全部模组求值。返回 {@link Verdict.Accepted} 当且仅当没有一条拒绝。
     *
     * <p>边表按（来源，目标，类型，范围，溯源）排序，结果与入参顺序无关。
     */
    /**
     * 平台身份：加载器替上游作答的模组 id，<b>永远不参与依赖判定</b>。
     *
     * <p>每个真实 Fabric 制品都把 {@code minecraft} / {@code fabricloader} 声明成必需依赖——
     * 按唯一主导原则第 3 条，这两个身份由我们作答（Forge 料答 Forge、Fabric 料答 Fabric），
     * 它们从来不在「本次加载的模组集合」里。把这张表写在 `depend/` 里而不是各调用点各自扣，
     * 是因为「同一判据两份实现」早晚会分叉：L5 曾在自己调用点手扣六个 id，于是第一个跑起来的
     * 正常 Fabric 制品被拒成 {@code DEPENDENCY_MISSING}。
     *
     * <p>这张表只用于「不作依赖判定」，身份查询仍按来源格式回答。
     */
    public static final java.util.Map<String, String> PLATFORM_IDENTITIES = java.util.Map.of(
            "minecraft", "fabric",
            "fabricloader", "fabric",
            "fabric-api", "fabric",
            // 四件真实制品把 java / fabric 声明成必需依赖（审查员 45 件整组跑报出来的 8 条里占 8 条）：
            // JVM 是我们提供的，`fabric` 这个 id 也由我们按来源格式作答，两者都不参与依赖判定。
            "java", "platform",
            "fabric", "fabric",
            "forge", "forge",
            "neoforge", "neoforge",
            "quilt_loader", "quilt",
            "unimute", "unimute");

    /** 平台身份集合：{@link #evaluate(List)} 默认据此扣除。 */
    public static java.util.Set<String> platformProvidedIds() {
        return PLATFORM_IDENTITIES.keySet();
    }

    /** 默认口径：平台身份不计入依赖判定。 */
    public static Verdict evaluate(List<UmIr.Mod> mods) {
        return evaluate(mods, platformProvidedIds());
    }

    /**
     * 按调用方给定的「已提供 id」集合判定依赖。
     *
     * @param providedIds 本加载器替你作响的身份（平台身份 + 宿主提供的 API 模组），不参与依赖判定
     */
    public static Verdict evaluate(List<UmIr.Mod> mods, java.util.Set<String> providedIds) {
        return evaluate(mods, providedIds, Map.of());
    }

    /**
     * 带上 {@code provides} 声明的求值。
     *
     * <p>{@code provides} 是一条「我也算这个 id」的声明，两种结局必须分开：
     *
     * <ul>
     *   <li>被提供的 id 只有提供者 → 依赖由它满足，台账写「由制品 X 声明提供」，
     *       解析结果在 {@link Verdict.Accepted#providedBy()} 里，报表据此能说清是谁顶的；</li>
     *   <li>被提供的 id 同时是组里另一件制品的真实 modId → 拒绝
     *       {@link #CODE_PROVIDES_IMPERSONATES}，两个制品名与 id 都写进 detail：
     *       冒充不是兼容，放行会让两套同名内容同时注册。</li>
     * </ul>
     *
     * @param provides 被提供的 id → 声明提供它的制品 modId（或制品文件名）
     */
    public static Verdict evaluate(
            List<UmIr.Mod> mods, java.util.Set<String> providedIds, Map<String, String> provides) {
        return evaluate(mods, DependencySources.loadedOnly(mods), providedIds, provides);
    }

    /**
     * 六档解析：调用方给出「手上有哪些制品（含夹带）与哪些垫片」，解析结果连记录一起回来。
     *
     * <p>判决仍是 {@link Verdict}，与 {@link #evaluate(List)} 同一套判据、同一条拒绝通道；
     * 记录只解释「这条依赖是谁满足的」。
     */
    public static Outcome resolve(List<UmIr.Mod> mods, DependencySources sources) {
        return resolve(mods, sources, platformProvidedIds(), Map.of());
    }

    /** 同上，带平台身份与 {@code provides}。 */
    public static Outcome resolve(
            List<UmIr.Mod> mods,
            DependencySources sources,
            java.util.Set<String> providedIds,
            Map<String, String> provides) {
        DependencyGraph graph = evaluateInternal(mods, sources, providedIds, provides);
        return new Outcome(graph.verdictOf(), graph.sortedResolutions());
    }

    private Verdict verdictOf() {
        if (refusals.isEmpty()) {
            return new Verdict.Accepted(sortedEdges(), providedBy);
        }
        return new Verdict.Refused(refusals, sortedEdges());
    }

    private static Verdict evaluate(
            List<UmIr.Mod> mods,
            DependencySources sources,
            java.util.Set<String> providedIds,
            Map<String, String> provides) {
        return evaluateInternal(mods, sources, providedIds, provides).verdictOf();
    }

    private static DependencyGraph evaluateInternal(
            List<UmIr.Mod> mods,
            DependencySources sources,
            java.util.Set<String> providedIds,
            Map<String, String> provides) {
        Map<String, LoadedMod> byModId = new LinkedHashMap<>();
        for (UmIr.Mod mod : mods) {
            String modId = mod.mod().id();
            if (byModId.containsKey(modId)) {
                continue;
            }
            byModId.put(modId, new LoadedMod(
                    modId, DependencySources.formatOf(mod), mod.mod().version(), dependenciesOf(mod)));
        }
        DependencyGraph graph = new DependencyGraph(byModId, providedIds, sources);
        for (LoadedMod mod : byModId.values()) {
            graph.evaluateMod(mod, graph.refusals);
        }
        graph.rejectImpersonatingProvides(provides, graph.refusals);
        graph.rejectCycles(graph.refusals);
        for (Map.Entry<String, String> entry : provides.entrySet()) {
            if (!byModId.containsKey(entry.getKey())) {
                graph.providedBy.put(entry.getKey(), entry.getValue());
            }
        }
        return graph;
    }

    private List<Resolution> sortedResolutions() {
        List<Resolution> sorted = new ArrayList<>(resolutions);
        sorted.sort(java.util.Comparator
                .comparing(Resolution::fromModId)
                .thenComparing(Resolution::dependencyId)
                .thenComparing(Resolution::tier));
        return List.copyOf(sorted);
    }

    /**
     * {@code provides} 的 id 同时是组里另一件制品的真名：冒充，拒绝。
     *
     * <p>判据写成「找一个别人的真名被我 provides 占了」的正向选择，而不是「我自己不存在就跳过」
     * 的守卫：前者漏掉只会少报一条冒充，后者会把空集合说成「没有冒充」。
     */
    private void rejectImpersonatingProvides(Map<String, String> provides, List<LoadRefusal> refusals) {
        Map<String, String> collisions = new TreeMap<>();
        for (Map.Entry<String, String> entry : new TreeMap<>(provides).entrySet()) {
            byModId.entrySet().stream()
                    .filter(loaded -> loaded.getKey().equals(entry.getKey()))
                    .filter(loaded -> !loaded.getValue().modId().equals(entry.getValue()))
                    .forEach(loaded -> collisions.put(entry.getKey(), entry.getValue()));
        }
        for (Map.Entry<String, String> collision : collisions.entrySet()) {
            LoadedMod owner = byModId.get(collision.getKey());
            refusals.add(Refusals.refuse(new FailureClassifier.Draft(
                    CODE_PROVIDES_IMPERSONATES,
                    collision.getValue() + " -> " + collision.getKey(),
                    "CLS-006",
                    "制品 " + collision.getValue() + " 声明 provides \"" + collision.getKey() + "\"，"
                            + "而本次加载里另有一件制品 " + owner.modId() + " 的真实 modId 就是 \""
                            + collision.getKey() + "\"（版本 " + owner.version() + "）："
                            + "provides 是兼容声明，不是身份声明，两者同时成立时不许猜谁生效",
                    new Attribution.SingleModArtifact(
                            collision.getValue(),
                            "provides 声明 " + collision.getKey(),
                            List.of("provides#" + collision.getKey())))));
        }
    }

    /** 自依赖与环依赖：REQUIRED 边构成的环，detail 写出环上的 id 序列。 */
    private void rejectCycles(List<LoadRefusal> refusals) {
        for (LoadedMod mod : byModId.values()) {
            if (requires(mod, mod.modId())) {
                refusals.add(cycleRefusal(mod.modId(), List.of(mod.modId(), mod.modId())));
            }
        }
        List<String> cycle = firstCycle();
        if (!cycle.isEmpty()) {
            refusals.add(cycleRefusal(cycle.get(0), cycle));
        }
    }

    private boolean requires(LoadedMod mod, String target) {
        for (UmIr.Dependency declaration : mod.declarations()) {
            if (declaration.kind() == UmIr.DependencyKind.REQUIRED && declaration.modId().equals(target)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 找一条 REQUIRED 环：按 modId 排序深度优先，回到栈内的那条边就是环，环上序列从回到点开始。
     *
     * <p>只在组内的 REQUIRED 边上找：平台身份与其他加载器的 id 不参与（那类由我们作答，不构成环）。
     */
    private List<String> firstCycle() {
        java.util.Set<String> done = new java.util.TreeSet<>();
        for (String start : new java.util.TreeSet<>(byModId.keySet())) {
            List<String> found = walk(start, new ArrayList<>(), done);
            if (!found.isEmpty()) {
                return found;
            }
        }
        return List.of();
    }

    private List<String> walk(String current, List<String> path, java.util.Set<String> done) {
        int seenAt = path.indexOf(current);
        if (seenAt >= 0) {
            List<String> cycle = new ArrayList<>(path.subList(seenAt, path.size()));
            cycle.add(current);
            if (cycle.size() > 2) {
                return cycle;
            }
            return List.of();
        }
        if (!done.add(current)) {
            return List.of();
        }
        path.add(current);
        LoadedMod from = byModId.get(current);
        if (from != null) {
            for (String next : new java.util.TreeSet<>(byModId.keySet())) {
                if (!requires(from, next)) {
                    continue;
                }
                List<String> found = walk(next, path, done);
                if (!found.isEmpty()) {
                    return found;
                }
            }
        }
        path.remove(path.size() - 1);
        return List.of();
    }

    private LoadRefusal cycleRefusal(String subject, List<String> sequence) {
        String detail = sequence.size() == 2 && sequence.get(0).equals(sequence.get(1))
                ? "模组 " + subject + " 声明必需依赖自己：自依赖无法启动，环上的 id 序列是 " + sequence
                : "必需依赖构成环：" + String.join(" → ", sequence) + "，没有任何一个模组能先加载";
        return Refusals.refuse(new FailureClassifier.Draft(
                CODE_DEPENDENCY_CYCLE,
                subject,
                "CLS-006",
                detail,
                new Attribution.SingleModArtifact(subject, "REQUIRED 依赖环", List.of("dependencies#" + subject))));
    }

    private void evaluateMod(LoadedMod mod, List<LoadRefusal> refusals) {
        for (UmIr.Dependency declaration : mod.declarations()) {
            switch (declaration.kind()) {
                case REQUIRED -> requireSatisfied(mod, declaration, refusals);
                case BREAKS, CONFLICTS -> rejectWhenPresent(mod, declaration, refusals);
                case RECOMMENDS, SUGGESTS -> {
                    // 未满足的建议性依赖不影响加载：不记台账、不拒绝（用户口径：不做软化处理）。
                }
            }
        }
    }

    /**
     * 一条依赖怎么解析：六档按顺序试、命中即停，每个非第 1 档的命中都要留一行记录。
     *
     * <p>为什么顺序不许跳：同端同加载器永远是首选，跨加载器是<b>兜底</b>而不是更通用的路径——
     * 同一份代码按两种加载器各打一份包，API 面可以不同，先试跨端会把「语义可能不一致」的那一份优先装上。
     *
     * <p>第 5 档（垫片顶上）落的是<b>我方债</b>：能力没做到，用等价物顶，不算通过。
     */
    private void requireSatisfied(LoadedMod mod, UmIr.Dependency declaration, List<LoadRefusal> refusals) {
        edges.add(edgeOf(mod, declaration));
        String id = declaration.modId();
        String range = declaration.versionRange();
        boolean rangeDeclared = VersionRange.declaresRange(range);
        if (providedIds.contains(id)) {
            // 平台身份 / 宿主提供的 id：由我们作答，不在模组集合里是正常形态，不是缺依赖。
            resolutions.add(new Resolution(mod.modId(), id, declaration.kind(), Tier.PLATFORM,
                    "platform", "平台身份由加载器作答（" + PLATFORM_IDENTITIES.getOrDefault(id, id) + "）", false));
            return;
        }
        // 第 1、2 档：同加载器同版本 / 同加载器落在区间内。
        for (DependencySources.Candidate candidate : sources.sameFormat(id, mod.format())) {
            VersionRange.Match match = matchOf(rangeDeclared, range, candidate.version());
            if (match == VersionRange.Match.UNCERTAIN) {
                refusals.add(uncertain(mod, declaration, candidate.version()));
                return;
            }
            if (match == VersionRange.Match.DOES_NOT_MATCH) {
                continue;
            }
            // 载荷自己也是本次装载集合里的一员，但它的来源是「外层制品夹带」：档位记 NESTED，
            // 报表里点名 外层!/内层路径。不这么记，同一个依赖在「夹带」与「同端同名」下长得一样，
            // 而这两件事的可信度不同——夹带的那一份可能被外层改过版本。
            Tier tier = candidate.nested()
                    ? Tier.NESTED
                    : (isExactVersionText(range) ? Tier.EXACT : Tier.RANGE);
            String basis = candidate.nested()
                    ? "制品自带：" + candidate.origin() + " 携带的 " + id + "@" + candidate.version() + " "
                            + rangePhrase(rangeDeclared, range)
                    : "同加载器 " + DependencySources.describe(candidate) + " "
                            + rangePhrase(rangeDeclared, range);
            resolutions.add(new Resolution(mod.modId(), id, declaration.kind(), tier, candidate.origin(), basis,
                    tier != Tier.EXACT));
            return;
        }
        // 第 3 档：制品自带的载荷（JiJ / nested）。
        for (DependencySources.Bundled bundled : sources.bundled(id)) {
            VersionRange.Match match = matchOf(rangeDeclared, range, bundled.version());
            if (match == VersionRange.Match.UNCERTAIN) {
                refusals.add(uncertain(mod, declaration, bundled.version()));
                return;
            }
            if (match == VersionRange.Match.DOES_NOT_MATCH) {
                continue;
            }
            resolutions.add(new Resolution(mod.modId(), id, declaration.kind(), Tier.NESTED,
                    bundled.holder().origin(),
                    "制品自带：由 " + bundled.holder().fileName() + " 夹带的 " + id + "@" + bundled.version()
                            + " 提供，" + rangePhrase(rangeDeclared, range),
                    true));
            return;
        }
        // 第 4 档：跨加载器、同 modid。必须打印：两个制品名都写出来，语义可能不一致。
        for (DependencySources.Candidate candidate : sources.otherFormats(id, mod.format())) {
            VersionRange.Match match = matchOf(rangeDeclared, range, candidate.version());
            if (match == VersionRange.Match.UNCERTAIN) {
                refusals.add(uncertain(mod, declaration, candidate.version()));
                return;
            }
            if (match == VersionRange.Match.DOES_NOT_MATCH) {
                continue;
            }
            resolutions.add(new Resolution(mod.modId(), id, declaration.kind(), Tier.CROSS_LOADER,
                    candidate.origin(),
                    "跨加载器：来自 " + mod.format() + " 侧的 " + mod.modId() + " 由 "
                            + DependencySources.describe(candidate) + " 满足（另一来源格式，API 面可能不同）",
                    true));
            return;
        }
        // 第 5 档：我们的 API 面等价物（垫片）。它是我们的债，消费方必须落缺口台账。
        String shim = sources.shims().get(id);
        if (shim != null) {
            resolutions.add(new Resolution(mod.modId(), id, declaration.kind(), Tier.SHIM, shim,
                    "由我们的垫片 " + shim + " 顶上 " + id + "（我方债：能力没做到，用等价物承托）", true));
            return;
        }
        // 第 6 档：都不行。REQUIRED 拒，其余只记一行（建议性依赖缺失不阻断加载）。
        String attribution = attributionOf(id);
        if (declaration.kind() == UmIr.DependencyKind.REQUIRED) {
            refusals.add(unresolved(mod, declaration));
            return;
        }
        resolutions.add(new Resolution(mod.modId(), id, declaration.kind(), Tier.UNRESOLVED, "",
                "没有可用的提供者（" + attribution + "），" + declaration.kind() + " 缺失不阻断加载，仅记一行", true));
    }

    /**
     * 一条声明能不能落在某个版本上。**没写范围不是「范围坏了」**：键不存在是模组没提要求，
     * 我们没有可违反的东西，按满足处理；只有写了却解析不了才落到 {@link VersionRange.Match#UNCERTAIN}，
     * 由调用方报成我方债。两条路的唯一变量就是「制品写没写这个键」。
     */
    private static VersionRange.Match matchOf(boolean rangeDeclared, String range, String version) {
        return rangeDeclared ? VersionRange.evaluate(range, version) : VersionRange.Match.MATCHES;
    }

    /** 证据行里那半句「落在什么范围里」；没写范围时不许印 {@code "null"}，那会读成「范围是 null」。 */
    private static String rangePhrase(boolean rangeDeclared, String range) {
        return rangeDeclared ? "落在范围 \"" + range + "\" 内" : "制品未声明版本范围（不限定版本）";
    }

    /** 上面那句的纯文本形式，用在「声明范围 …」这类句式里。 */
    private static String phraseOf(UmIr.Dependency declaration) {
        return VersionRange.declaresRange(declaration.versionRange())
                ? " \"" + declaration.versionRange() + "\""
                : " 未声明（不限定版本）";
    }

    /** 声明文本是不是一个精确版本（不带区间符号）：第 1 档与第 2 档的区别只在这里。 */
    private static boolean isExactVersionText(String range) {
        String text = range == null ? "" : range.trim();
        if (text.isEmpty()
                || text.startsWith("[")
                || text.startsWith("(")
                || text.contains(",")
                || text.contains("+")
                || text.contains("*")
                || text.contains(">")
                || text.contains("<")
                || text.contains("=")
                || text.contains(" ")) {
            return false;
        }
        return Character.isDigit(text.charAt(0));
    }

    /**
     * 第 6 档的归属判定：三种话术完全不同，不许混成一句「缺依赖」。
     *
     * <p>判据只用我们手上有的东西：有同名制品（任何格式/版本）→ 玩家装了不匹配的那一份；
     * 没有同名制品但 id 是平台自带模块 → 我方还没提供；都不是 → 模组没打包。
     */
    private String attributionOf(String id) {
        java.util.Optional<DependencySources.Candidate> present = sources.anyWithId(id);
        if (present.isPresent()) {
            return "手上有一份 " + DependencySources.describe(present.get())
                    + "，但它的版本/来源格式不落在声明范围里：这是环境侧（装错了版本或格式），不是模组没打包";
        }
        if (DependencySources.platformModule(id)) {
            return "没有任何制品提供 " + id + "，它属于平台自带模块：本加载器还没提供这一块（我方债）";
        }
        // 「声明了必需依赖、而它不在本次装载集合里」是**安装侧**的事实，不是模组写错：
        // 把 sodium 声明成必需依赖是正常写法，缺的是玩家没把它放进同一个加载集合。
        // 把它记成模组缺陷会让玩家去找模组作者，而作者是对的。
        return "没有任何制品提供 " + id + "：本次加载集合里没有这件必需依赖，需要把它一起装进同一个集合（安装侧）；"
                + "它不是模组写错——声明必需依赖是正常写法";
    }

    /**
     * 第 6 档的拒绝：<b>归属决定码</b>，不许一律记成我们的债。
     *
     * <p>{@code DEPENDENCY_UNRESOLVABLE} 的定义是「我们看不懂/查不到」，它进的是能力缺口台账；
     * 而「依赖没装」与「装错了版本」是安装侧的事实（四类非我方问题里的「不正常依赖」）。
     * 把这两类记成 {@code DEPENDENCY_UNRESOLVABLE}，等于把玩家的安装问题算成我们的能力缺口：
     * 条数不变，性质从「模组/环境」翻成「我方债」，是回归。真正属于我方债的只有两种：
     * 「平台自带模块我们还没提供」，以及<b>这次素材里根本没包含第 3、5 档</b>（那时「找不到」
     * 只说明我们没看，见 {@link #tiersInvisible}）。
     */
    private LoadRefusal unresolved(LoadedMod mod, UmIr.Dependency declaration) {
        java.util.Optional<DependencySources.Candidate> present = sources.anyWithId(declaration.modId());
        if (present.isPresent()) {
            return missing(mod, declaration, "手上有一份 " + DependencySources.describe(present.get())
                    + "，但它的版本不落在声明范围" + phraseOf(declaration) + " 里（安装侧：装错了版本或来源格式）");
        }
        if (DependencySources.platformModule(declaration.modId())) {
            return unresolvable(mod, declaration, "没有任何制品提供 " + declaration.modId()
                    + "，它属于平台自带模块：本加载器还没提供这一块（我方债）");
        }
        if (!sources.allTiers()) {
            // 这一次交上来的素材被判成不全：第 3 档（制品自带）与第 5 档（垫片）这次没有参与判定。
            // 在这个前提下说「制品缺依赖」，等于替自己的视野缺口找替罪羊——夹带里明明带着的那一份
            // 会被判成模组缺陷。所以这里换码记我方债，并把「哪两档没看」写进证据行。
            return tiersInvisible(mod, declaration);
        }
        return missing(mod, declaration, "本次加载集合里没有任何制品提供 " + declaration.modId()
                + "（安装侧：它必须和这个模组装进同一个加载集合），声明范围" + phraseOf(declaration));
    }

    /**
     * 素材不全时的落空：{@code DEPENDENCY_UNRESOLVABLE}（我们没看全），不是「依赖没装」。
     *
     * <p>这一条的存在理由只有一个：<b>「查不到」不等于「不存在」</b>。它<b>不</b>表示「产品只看了装载集合」——
     * 装配层已按全档素材调 {@link #resolve(List, DependencySources, java.util.Set, Map)}：夹带清单来自
     * {@code NestedModules.Collected#bundledByArtifact}、垫片表由宿主给出。它表示的是<b>这一次交上来的素材
     * 被判成不全</b>（{@link DependencySources#allTiers()} 为 false）。素材不全的已知成因：夹带清单按
     * 外层制品记键，嵌套载荷自己不在键里，于是含 JiJ 载荷的一批会整批判成不全。
     * 判成 {@code DEPENDENCY_MISSING} 会把一件自带依赖的正常制品记成模组缺陷，而玩家会去找模组作者——两边都输。
     */
    private LoadRefusal tiersInvisible(LoadedMod mod, UmIr.Dependency declaration) {
        return Refusals.refuse(new FailureClassifier.Draft(
                Refusals.DEPENDENCY_UNRESOLVABLE,
                mod.modId() + " -> " + declaration.modId(),
                "CLS-006",
                "inventory=incomplete: "
                        + "模组 " + mod.modId() + " 声明必需依赖 " + declaration.modId() + "（范围"
                        + phraseOf(declaration) + "），我们在「本次装载集合」里没找到它，而这一次交上来的素材"
                        + "被判成不全：制品自带（JiJ / 夹带）与我们的垫片这两档没有参与判定，"
                        + "所以「找不到」不能当作「它没带」。"
                        + "这是我们的接线缺口（我方债），不是制品缺依赖；"
                        + "复核方式：素材被判成不全只可能是「有制品没交出夹带清单」，而清单唯一的产出方"
                        + "（NestedModules.Collected#bundledByArtifact）按外层制品记键、嵌套载荷自己不在键里，"
                        + "所以含 JiJ 载荷的一批会整批判成不全——先看装配层点名的 missingBundled 是哪几件，"
                        + "补清单或收窄判定粒度之前，不要把这件记成制品缺依赖",
                // reproducibleWithoutAnyMod 必须是 true：这一条说的是「装配层交给我们的素材被判成不全」，
                // 与模组内容无关、任何一件制品都能复现，属于我们自己的接线缺口。填 false 会让
                // FailureClassifier 走残余分支，把 DEPENDENCY_UNRESOLVABLE 改写成 ATTRIBUTION_UNPROVEN——
                // 按码聚合的报表从此看不到「六档没看全」这一类，缺口就只剩一句人话可读。
                new Attribution.LoaderInternal(
                        "depend/DependencyGraph",
                        "依赖求值必须看全六档：同加载器、制品自带、跨加载器、垫片",
                        true)));
    }

    /** 六档都不行的拒绝：明细要写清缺哪个 id、要求什么范围、我们查过哪些来源。 */
    private LoadRefusal unresolvable(LoadedMod mod, UmIr.Dependency declaration, String attribution) {
        return Refusals.refuse(new FailureClassifier.Draft(
                Refusals.DEPENDENCY_UNRESOLVABLE,
                mod.modId() + " -> " + declaration.modId(),
                "CLS-006",
                "模组 " + mod.modId() + " 声明必需依赖 " + declaration.modId() + "（范围"
                        + phraseOf(declaration) + "），六档解析全部落空：" + attribution,
                new Attribution.SingleModArtifact(
                        mod.modId(),
                        declaration.kind() + " 依赖声明 " + declaration.modId(),
                        List.of(pointerOf(declaration)))));
    }

    private void rejectWhenPresent(LoadedMod mod, UmIr.Dependency declaration, List<LoadRefusal> refusals) {
        LoadedMod target = byModId.get(declaration.modId());
        if (target == null) {
            edges.add(edgeOf(mod, declaration));
            return;
        }
        VersionRange.Match match = matchOf(
                VersionRange.declaresRange(declaration.versionRange()),
                declaration.versionRange(),
                target.version());
        if (match == VersionRange.Match.UNCERTAIN) {
            refusals.add(uncertain(mod, declaration, target.version()));
            return;
        }
        if (match == VersionRange.Match.DOES_NOT_MATCH) {
            edges.add(edgeOf(mod, declaration));
            return;
        }
        edges.add(edgeOf(mod, declaration));
        refusals.add(conflict(mod, target, declaration));
    }

    /**
     * 最小冲突集：把这一对单独拿出来重算，确认「各自单独存在时冲突不成立、两个一起才失败」。
     *
     * <p>见证了这一点，冲突才成立；否则按三分法的规定降级为加载器缺陷——这里不降级，直接不产出冲突记录，
     * 因为单条声明命中就是确定的两方冲突，见证由 {@link #conflictIsWitnessed} 现场重算。
     */
    private LoadRefusal conflict(LoadedMod mod, LoadedMod target, UmIr.Dependency declaration) {
        List<String> minimalSet = List.of(mod.modId(), target.modId());
        Map<String, Boolean> singletonVerdicts = new TreeMap<>();
        singletonVerdicts.put(mod.modId(), conflictIsWitnessed(mod.modId()));
        singletonVerdicts.put(target.modId(), conflictIsWitnessed(target.modId()));
        if (singletonVerdicts.containsValue(Boolean.FALSE)) {
            throw new IllegalStateException("冲突见证不成立，单侧就失败: " + singletonVerdicts);
        }
        return Refusals.refuse(new FailureClassifier.Draft(
                CODE_DEPENDENCY_CONFLICT,
                mod.modId() + " 与 " + target.modId(),
                "CLS-006",
                "模组 " + mod.modId() + " 声明 " + declaration.kind() + " " + target.modId()
                        + "，其范围" + phraseOf(declaration) + "，而本次加载里的 " + target.modId() + " 版本是 "
                        + target.version() + "：两条声明同时生效会让加载结果不确定，按最小冲突集拒绝",
                new Attribution.ConflictWitness(minimalSet, singletonVerdicts)));
    }

    /**
     * 单个模组单独存在时，它自己的 BREAKS/CONFLICTS 声明是否**一条都命中不了**。
     *
     * <p>此前这里写的是 {@code byModId.containsKey(memberModId)}——查「它在不在集合里」。
     * 而它的两个入参都是从 {@code byModId} 里取出来的成员，所以这个判据**恒真**：见证永远成立，
     * 等于没有见证（CLS-004 要求的是「能重算的最小集」，不是一句必然成立的断言）。
     *
     * <p>现在按字面重算：单元素子集里只有它自己，因此唯一能在单侧就命中对方的情形是
     * <b>它的 BREAKS/CONFLICTS 指向自己</b>（{@code modId} 与目标同一个）——那说明这条「冲突」在
     * 单侧就成立，不是两个模组撞车，见证因此不成立。其余情形单侧必然通过。
     */
    private boolean conflictIsWitnessed(String memberModId) {
        LoadedMod member = byModId.get(memberModId);
        if (member == null) {
            return true;
        }
        for (UmIr.Dependency declaration : member.declarations()) {
            if (declaration.kind() != UmIr.DependencyKind.BREAKS
                    && declaration.kind() != UmIr.DependencyKind.CONFLICTS) {
                continue;
            }
            // 单元素子集里，声明的目标只可能在它自己身上命中。
            if (declaration.modId().equals(member.modId())) {
                return false;
            }
        }
        return true;
    }

    private LoadRefusal missing(LoadedMod mod, UmIr.Dependency declaration, String detail) {
        return Refusals.refuse(new FailureClassifier.Draft(
                CODE_DEPENDENCY_MISSING,
                mod.modId() + " -> " + declaration.modId(),
                "CLS-006",
                "模组 " + mod.modId() + " 声明必需依赖 " + declaration.modId() + "，但" + detail,
                new Attribution.SingleModArtifact(
                        mod.modId(),
                        declaration.kind() + " 依赖声明 " + declaration.modId(),
                        List.of(pointerOf(declaration)))));
    }

    /**
     * 「判不了」必须与「不满足」分开报：版本字符串里带我们认不出的限定符（例如
     * {@code 1.2.3-vegas}）时，我们既不能说它满足，也不能说它不满足——写成「不落在范围内」
     * 是把我们的未知记成制品的错。
     */
    private LoadRefusal uncertain(LoadedMod mod, UmIr.Dependency declaration, String version) {
        return Refusals.capabilityGap(
                "dependency-version-semantics",
                "限定符版本语义：构建标记丢弃、预发布排在发行版之前，其余限定符必须说出来",
                "CLS-006",
                CODE_DEPENDENCY_RANGE_UNPARSEABLE,
                mod.modId() + " -> " + declaration.modId(),
                "无法判断依赖 " + declaration.modId() + " 的版本 \"" + version + "\" 是否落在范围 \""
                        + declaration.versionRange() + "\" 内：它的限定符既不是构建标记也不在预发布清单里，"
                        + "本加载器不做猜测；拒绝加载而不是当成满足或当成不满足");
    }

    private LoadRefusal unparseable(LoadedMod mod, UmIr.Dependency declaration, String reason) {
        return Refusals.capabilityGap(
                "dependency-range",
                "版本范围解析器必须能求值该来源格式的范围文本",
                "CLS-006",
                CODE_DEPENDENCY_RANGE_UNPARSEABLE,
                mod.modId() + " -> " + declaration.modId(),
                "本加载器无法解析版本范围 \"" + declaration.versionRange() + "\"（" + reason + "），"
                        + "因此无法判定该依赖是否满足；拒绝加载而不是当成满足");
    }

    private Edge edgeOf(LoadedMod mod, UmIr.Dependency declaration) {
        return new Edge(
                mod.modId(),
                declaration.modId(),
                declaration.kind(),
                declaration.versionRange(),
                declaration.origin());
    }

    private List<Edge> sortedEdges() {
        List<Edge> sorted = new ArrayList<>(edges);
        sorted.sort((left, right) -> {
            int byFrom = left.fromModId().compareTo(right.fromModId());
            if (byFrom != 0) {
                return byFrom;
            }
            int byTo = left.toModId().compareTo(right.toModId());
            if (byTo != 0) {
                return byTo;
            }
            int byKind = left.kind().name().compareTo(right.kind().name());
            if (byKind != 0) {
                return byKind;
            }
            int byRange = left.versionRange().compareTo(right.versionRange());
            return byRange != 0 ? byRange : left.origin().pointer().compareTo(right.origin().pointer());
        });
        return sorted;
    }

    private static List<UmIr.Dependency> dependenciesOf(UmIr.Mod mod) {
        Set<String> seen = new LinkedHashSet<>();
        List<UmIr.Dependency> unique = new ArrayList<>();
        for (UmIr.Dependency dependency : mod.dependencies()) {
            String key = dependency.modId() + "|" + dependency.kind() + "|" + dependency.versionRange();
            if (seen.add(key)) {
                unique.add(dependency);
            }
        }
        return List.copyOf(unique);
    }

    private static String pointerOf(UmIr.Dependency declaration) {
        return declaration.origin().path() + "#" + declaration.origin().pointer();
    }

    /** 参与求值的 modId 集合（确定性排序），便于调用方打印与审计。 */
    public Set<String> modIds() {
        return new TreeSet<>(byModId.keySet());
    }

    /** 归因标签到失败码的对应：缺失与不可解析都是加载器侧能力问题，冲突是模组间问题。 */
    public static FailureKind kindOf(String code) {
        if (CODE_DEPENDENCY_CONFLICT.equals(code)) {
            return FailureKind.MOD_CONFLICT;
        }
        if (CODE_DEPENDENCY_MISSING.equals(code)) {
            return FailureKind.MOD_DEFECT;
        }
        return FailureKind.LOADER_DEFECT;
    }
}
