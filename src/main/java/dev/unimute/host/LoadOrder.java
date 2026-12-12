package dev.unimute.host;

import dev.unimute.depend.DependencyGraph;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 五档装载顺序：机制修改 → 依赖 → 普通 → 附属 → 改别的模组。
 *
 * <h2>五档的证据从哪来</h2>
 *
 * <p>五档里只有中间两档有元数据可直接读，两头都必须从证据推：
 *
 * <table>
 *   <caption>档位与证据</caption>
 *   <tr><th>档</th><th>判据</th><th>可靠性</th></tr>
 *   <tr><td>1 机制修改</td><td>mixin 目标落在原版类 / 注册进原版注册表 / 带 {@code data/minecraft/**} 覆盖</td>
 *       <td>中，必有假阴性</td></tr>
 *   <tr><td>2 依赖</td><td>被本组别的单元以 {@code REQUIRED} 引用</td><td>高（{@link DependencyGraph} 的边表）</td></tr>
 *   <tr><td>3 普通</td><td>以上都不是</td><td>高</td></tr>
 *   <tr><td>4 附属</td><td>自己 {@code REQUIRED} 了本组别的单元，且没改它的字节</td><td>中高</td></tr>
 *   <tr><td>5 改别的模组</td><td>mixin 目标落在「非原版、非自己」的类上</td><td>高（目标可解析）</td></tr>
 * </table>
 *
 * <p><b>第 1 档允许假阴性，但不许猜</b>：三条间接证据都没有正面结论时按第 3 档放行，
 * 并在 {@link Plan#notes()} 里留一行「证据不足，按普通档」。把「没取到」当成「没有」会让证据源
 * 一断流，整个第 1 档静默消失而没有任何痕迹——那是假绿里最贵的一种。
 *
 * <h2>依赖图只有一张</h2>
 *
 * <p>第 2/4 档只吃 {@link DependencyGraph} 的边表（{@link DependencyGraph.Edge}），本类不另建依赖图、
 * 也不自己去读 {@link UmIr.Mod#dependencies()}：一张图两份判据，迟早会分叉。边表里只有 {@code REQUIRED}
 * 参与装载顺序——{@code BREAKS}/{@code CONFLICTS} 说的是「不许一起装」，不是「谁先装」。
 *
 * <h2>确定性</h2>
 *
 * <p>排序键是（档位，依赖层深，制品文件名，mod id），四项全序，全部来自入参内容：不含时间戳、绝对路径、
 * 无序集合的遍历顺序，也不依赖入参列表的顺序（内部先按 mod id 收进 {@link TreeMap}）。同一输入两次必然
 * 给出同一顺序——顺序本身是确定性的一部分，不是实现细节。
 */
public final class LoadOrder {

    private LoadOrder() {}

    /** 五个档位。枚举顺序就是装载顺序：{@link #rank()} 是排序主键。 */
    public enum Tier {
        MECHANISM_MODIFICATION(1, "机制修改"),
        DEPENDENCY(2, "依赖"),
        ORDINARY(3, "普通"),
        ADDON(4, "附属"),
        MODIFIES_OTHER_MOD(5, "改别的模组");

        private final int rank;
        private final String label;

        Tier(int rank, String label) {
            this.rank = rank;
            this.label = label;
        }

        /** 装载顺序的主键：小的先装。 */
        public int rank() {
            return rank;
        }

        /** 人话名字，进启动摘要与拒绝/留痕行。 */
        public String label() {
            return label;
        }
    }

    /**
     * 一条机制证据的三态。
     *
     * <p>第三态 {@link #UNKNOWN} 是这条设计的地基：证据源没接进来、或制品读不开时，答案不是
     * 「没有」，而是「我们没取到」。两者折成一个布尔，第 1 档就会在证据源断流时静默归零。
     */
    public enum Signal {
        PRESENT,
        ABSENT,
        UNKNOWN
    }

    /**
     * 一个目标类的归属。{@link #UNKNOWN} 同样不是「原版」也不是「别人的」：它是「判不出来」。
     */
    public enum Owner {
        /** 原版（客户端/服务端 jar）里的类。 */
        VANILLA,
        /** 本制品自己的类。 */
        OWN,
        /** 本次加载里**别的**制品的类——改它属于第 5 档。 */
        OTHER_MOD,
        /** 判不出来（不属于任何已加载制品，或索引覆盖不到）。 */
        UNKNOWN
    }

    /**
     * 排序所需的证据端口。三态、无 IO：谁来回答由装配层决定，本类只做判决。
     *
     * <p>为什么不给默认实现：一个「默认全 false」的端口会让「证据源没接」与「证据源说没有」在代码里
     * 长得一模一样。实现方必须显式表态，表态不了就答 {@link Signal#UNKNOWN}。
     */
    public interface Evidence {

        /**
         * 目标类归属谁。
         *
         * @param targetClass 注入目标类名（IR 里的写法，可能是点分或内部名）
         * @param ownArtifact 发问的那件制品的文件名（判 {@link Owner#OWN} 用）
         */
        Owner ownerOf(String targetClass, String ownArtifact);

        /** 该制品是否在原版注册表登记注册项。 */
        Signal registersIntoVanillaRegistry(String artifact);

        /** 该制品是否带 {@code data/minecraft/**} 覆盖。 */
        Signal overridesVanillaData(String artifact);
    }

    /** 一次排序里的一件制品落位：档位 + 判据原文（启动摘要与报表都读这一行）。 */
    public record Placement(String artifact, String modId, Tier tier, String reason) {

        public Placement {
            Objects.requireNonNull(artifact, "placement.artifact");
            Objects.requireNonNull(modId, "placement.modId");
            Objects.requireNonNull(tier, "placement.tier");
            Objects.requireNonNull(reason, "placement.reason");
        }

        /** 报表行：档位、制品、mod id、判据。 */
        public String line() {
            return "tier=" + tier.rank() + " " + tier.label() + " artifact=" + artifact + " mod=" + modId
                    + " —— " + reason;
        }
    }

    /**
     * 一次排序的完整结果。
     *
     * @param mods       装载顺序（依赖方在依赖之后）
     * @param placements 每件制品的档位与判据，顺序与 {@code mods} 一致
     * @param notes      必须留痕的例外：「证据不足，按普通档」、依赖环、重复 mod id 的输入
     */
    public record Plan(List<UmIr.Mod> mods, List<Placement> placements, List<String> notes) {

        public Plan {
            mods = List.copyOf(Objects.requireNonNull(mods, "plan.mods"));
            placements = List.copyOf(Objects.requireNonNull(placements, "plan.placements"));
            notes = List.copyOf(Objects.requireNonNull(notes, "plan.notes"));
        }

        /** 某件制品落在哪一档。 */
        public Tier tierOf(String artifact) {
            Objects.requireNonNull(artifact, "artifact");
            for (Placement placement : placements) {
                if (placement.artifact().equals(artifact)) {
                    return placement.tier();
                }
            }
            throw new IllegalArgumentException("这次排序里没有这件制品: " + artifact);
        }

        /** 逐件判据行 + 例外行：调用方原样打印即可，顺序固定。 */
        public List<String> report() {
            List<String> lines = new ArrayList<>();
            for (Placement placement : placements) {
                lines.add(placement.line());
            }
            lines.addAll(notes);
            return List.copyOf(lines);
        }
    }

    /**
     * 给出五档装载顺序。
     *
     * @param mods    本次要装载的全部单元（同一 mod id 只许出现一次：重复 id 由转换阶段的
     *                {@code duplicateModId} 拒绝，走到这里说明输入是手工构造的）
     * @param edges   {@link DependencyGraph} 的边表；只有 {@code REQUIRED} 且两端都在本组内的边参与排序
     * @param evidence 三条机制证据与类归属的查询口
     */
    public static Plan order(List<UmIr.Mod> mods, List<DependencyGraph.Edge> edges, Evidence evidence) {
        Objects.requireNonNull(mods, "mods");
        Objects.requireNonNull(edges, "edges");
        Objects.requireNonNull(evidence, "evidence");
        Map<String, UmIr.Mod> byId = new TreeMap<>();
        for (UmIr.Mod mod : mods) {
            String id = mod.mod().id();
            if (byId.containsKey(id)) {
                throw new IllegalStateException("同一 mod id 出现两件制品，装载顺序无法给出唯一位置: " + id
                        + "（" + byId.get(id).artifact().fileName() + " / " + mod.artifact().fileName() + "）");
            }
            byId.put(id, mod);
        }
        Map<String, Set<String>> dependsOn = new TreeMap<>();
        Map<String, Set<String>> dependedOnBy = new TreeMap<>();
        for (String id : byId.keySet()) {
            dependsOn.put(id, new TreeSet<>());
            dependedOnBy.put(id, new TreeSet<>());
        }
        for (DependencyGraph.Edge edge : edges) {
            if (edge.kind() != UmIr.DependencyKind.REQUIRED || edge.fromModId().equals(edge.toModId())) {
                continue;
            }
            if (!byId.containsKey(edge.fromModId()) || !byId.containsKey(edge.toModId())) {
                continue;
            }
            dependsOn.get(edge.fromModId()).add(edge.toModId());
            dependedOnBy.get(edge.toModId()).add(edge.fromModId());
        }
        List<String> notes = new ArrayList<>();
        Map<String, Integer> depth = dependencyDepth(byId.keySet(), dependsOn, notes);
        Map<String, Tier> tierById = new TreeMap<>();
        Map<String, String> reasonById = new TreeMap<>();
        for (String id : byId.keySet()) {
            UmIr.Mod mod = byId.get(id);
            String artifact = mod.artifact().fileName();
            Map<Owner, String> targets = targetOwners(mod, evidence);
            String otherModTarget = targets.getOrDefault(Owner.OTHER_MOD, "");
            String vanillaTarget = targets.getOrDefault(Owner.VANILLA, "");
            Signal registry = evidence.registersIntoVanillaRegistry(artifact);
            Signal data = evidence.overridesVanillaData(artifact);
            Tier tier;
            String reason;
            if (!otherModTarget.isEmpty()) {
                tier = Tier.MODIFIES_OTHER_MOD;
                reason = "mixin 目标 " + otherModTarget + " 属于本次加载的另一件制品，必须排在它之后";
            } else if (!vanillaTarget.isEmpty()) {
                tier = Tier.MECHANISM_MODIFICATION;
                reason = "mixin 目标 " + vanillaTarget + " 属于原版类";
            } else if (registry == Signal.PRESENT) {
                tier = Tier.MECHANISM_MODIFICATION;
                reason = "注册进原版注册表";
            } else if (data == Signal.PRESENT) {
                tier = Tier.MECHANISM_MODIFICATION;
                reason = "带 data/minecraft/** 覆盖";
            } else if (!dependedOnBy.get(id).isEmpty()) {
                tier = Tier.DEPENDENCY;
                reason = "被 " + String.join(",", dependedOnBy.get(id)) + " 的必需依赖引用";
            } else if (!dependsOn.get(id).isEmpty()) {
                tier = Tier.ADDON;
                reason = "必需依赖 " + String.join(",", dependsOn.get(id)) + "，且没有改它的字节";
            } else {
                tier = Tier.ORDINARY;
                reason = "五档证据都不成立";
            }
            if (tier == Tier.ORDINARY
                    && (targets.containsKey(Owner.UNKNOWN) || registry == Signal.UNKNOWN
                            || data == Signal.UNKNOWN)) {
                notes.add("证据不足，按普通档: " + artifact + "（" + id
                        + "）：原版目标类 / 原版注册 / data 覆盖三项里至少一项我们没取到");
            }
            tierById.put(id, tier);
            reasonById.put(id, reason);
        }
        List<String> loadOrder = new ArrayList<>(byId.keySet());
        loadOrder.sort(Comparator
                .comparingInt((String id) -> tierById.get(id).rank())
                .thenComparingInt(id -> depth.get(id))
                .thenComparing(id -> byId.get(id).artifact().fileName())
                .thenComparing(id -> id));
        List<UmIr.Mod> ordered = new ArrayList<>();
        List<Placement> placements = new ArrayList<>();
        for (String id : loadOrder) {
            UmIr.Mod mod = byId.get(id);
            ordered.add(mod);
            placements.add(new Placement(mod.artifact().fileName(), id, tierById.get(id), reasonById.get(id)));
        }
        return new Plan(ordered, placements, notes);
    }

    /**
     * 每件单元在依赖链上的层深：依赖层深 → 同档内「依赖早于依赖方」。
     *
     * <p>迭代式不动点，按 mod id 的字典序遍历、轮数上界 {@code 单元数 + 1}：结果与循环顺序无关。
     * 成环时上界先到，剩下的单元统一记一个不大于上界的层深并留一行——**依赖环的拒绝归
     * {@link DependencyGraph}**，这里只保证不死循环、顺序仍然确定。
     */
    private static Map<String, Integer> dependencyDepth(
            Set<String> ids, Map<String, Set<String>> dependsOn, List<String> notes) {
        Map<String, Integer> depth = new TreeMap<>();
        for (String id : ids) {
            depth.put(id, 0);
        }
        boolean changed = true;
        int rounds = 0;
        while (changed && rounds <= ids.size()) {
            rounds++;
            changed = false;
            Map<String, Integer> next = new TreeMap<>(depth);
            for (String id : ids) {
                int candidate = 0;
                for (String dependency : dependsOn.get(id)) {
                    candidate = Math.max(candidate, depth.get(dependency) + 1);
                }
                if (candidate != depth.get(id)) {
                    next.put(id, candidate);
                    changed = true;
                }
            }
            depth = next;
        }
        if (changed) {
            List<String> cyclic = new ArrayList<>();
            for (String id : ids) {
                if (!dependsOn.get(id).isEmpty()) {
                    depth.put(id, ids.size());
                    cyclic.add(id);
                }
            }
            notes.add("依赖环：必需依赖在本组内成环，同档按文件名（该环应由依赖校验拒绝）: " + cyclic);
        }
        return depth;
    }

    /**
     * 每个归属下字典序最小的一个注入目标类名（只为把判据写成一行可复核的话，不参与排序）。
     *
     * <p>取「最小」而不是「第一个」：IR 里目标清单的顺序是转换器给的，换个遍历顺序就换一行判据，
     * 那会让同一输入两次输出不同的说明文字。
     */
    private static Map<Owner, String> targetOwners(UmIr.Mod mod, Evidence evidence) {
        Map<Owner, String> first = new EnumMap<>(Owner.class);
        for (UmIr.MixinConfig config : mod.mixins()) {
            for (UmIr.MixinClass mixin : config.mixins()) {
                for (UmIr.InjectionTarget target : mixin.injectionTargets()) {
                    String name = target.targetClass();
                    if (name.isEmpty()) {
                        continue;
                    }
                    Owner owner = evidence.ownerOf(name, mod.artifact().fileName());
                    first.merge(owner, name, (left, right) -> left.compareTo(right) <= 0 ? left : right);
                }
            }
        }
        return first;
    }
}
