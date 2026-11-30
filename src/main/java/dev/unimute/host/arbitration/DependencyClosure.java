package dev.unimute.host.arbitration;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 反向依赖闭包：给定要被移出的一组模组，算出「谁会因此一起走」。
 *
 * <h2>玩家口径（用户 2026-11-30）</h2>
 *
 * <p>「依赖它的模组也可能被依赖，就像套娃一样，这些也要显示出来。」所以闭包是<b>两个方向</b>的：
 * 一列出本组提供了什么实现，二列出依赖它的模组，以及依赖那些模组的模组，一直递归到顶，
 * 每层标 {@code L1/L2/L3…}。
 *
 * <h2>三条硬约束</h2>
 *
 * <ol>
 *   <li><b>环路保护</b>：依赖图本身可能带环（加载期会拒 {@code DEPENDENCY_CYCLE}，但仲裁发生在拒绝之前，
 *       玩家要能看见环长什么样）。节点按 modId 去重，走不到第二次；</li>
 *   <li><b>深度上限</b>：{@link #DEFAULT_DEPTH_CAP} 层封顶，超出记 {@code truncated} 并写一行说明，
 *       <b>不许静默截断</b>——「面板上只有 6 层」与「实际只有 6 层」是两件事；</li>
 *   <li><b>确定性</b>：同一份输入两次运行给出同一份排序，否则指纹与选择会飘。</li>
 * </ol>
 */
public final class DependencyClosure {

    /** 默认递归深度：套娃四层已经覆盖真实生态里的绝大多数依赖链，六层留给「库 + 核心 + 附属」。 */
    public static final int DEFAULT_DEPTH_CAP = 6;

    /** 节点总数上限：防止恶意制品用一张巨大依赖图把启动前界面卡死。 */
    public static final int DEFAULT_NODE_CAP = 512;

    private DependencyClosure() {}

    /**
     * 闭包里的一个节点。
     *
     * @param level    距离根的距离：被移出的那件自己是 0，直接依赖它的是 1
     * @param modId    模组 id
     * @param artifact 它所在的制品文件名——玩家要移的是文件，不是 id
     * @param children 依赖它的上一层
     */
    public record Node(int level, String modId, String artifact, List<Node> children) {
        public Node {
            children = List.copyOf(children);
        }
    }

    /**
     * 一次闭包计算的结果。
     *
     * @param roots     根：被选中要移出的模组
     * @param trees     每个根一棵树（顺序与 roots 一致）
     * @param levels    扁平视图：层号 → 该层全部 modId
     * @param truncated 是否因为深度/节点上限被截断
     * @param notes     截断、环路、缺路径等事实，每条一句话；空列表就是「一条都没有」，由调用方印出来
     */
    public record Closure(
            List<String> roots, List<Node> trees, Map<Integer, List<String>> levels, boolean truncated, List<String> notes) {
        public Closure {
            roots = List.copyOf(roots);
            trees = List.copyOf(trees);
            Map<Integer, List<String>> copy = new TreeMap<>();
            levels.forEach((level, ids) -> copy.put(level, List.copyOf(ids)));
            levels = Map.copyOf(copy);
            notes = List.copyOf(notes);
        }

        /** 受影响件数：闭包里除根以外的模组数。 */
        public int affected() {
            Set<String> all = new LinkedHashSet<>();
            levels.values().forEach(all::addAll);
            all.removeAll(roots);
            return all.size();
        }

        /** 闭包覆盖的全部模组（含根），确定性排序。 */
        public List<String> allModIds() {
            Set<String> all = new TreeSet<>();
            levels.values().forEach(all::addAll);
            all.addAll(roots);
            return List.copyOf(all);
        }
    }

    /** 按默认上限算闭包。 */
    public static Closure dependents(Collection<String> roots, List<ArbitrationArtifact> artifacts) {
        return dependents(roots, artifacts, DEFAULT_DEPTH_CAP, DEFAULT_NODE_CAP);
    }

    /**
     * 反向闭包：{@code roots} 被移出时，谁跟着走。
     *
     * @param depthCap 递归深度上限，≥ 1
     * @param nodeCap  节点总数上限，≥ 1
     */
    public static Closure dependents(
            Collection<String> roots, List<ArbitrationArtifact> artifacts, int depthCap, int nodeCap) {
        if (depthCap < 1) {
            throw new IllegalArgumentException("depthCap 必须 ≥ 1，实际 " + depthCap);
        }
        if (nodeCap < 1) {
            throw new IllegalArgumentException("nodeCap 必须 ≥ 1，实际 " + nodeCap);
        }
        // 反向邻接：被依赖的 modId → 依赖它的模组（连同所在制品）
        Map<String, List<ArbitrationArtifact.Member>> neededBy = new TreeMap<>();
        Map<String, String> artifactOf = new TreeMap<>();
        for (ArbitrationArtifact artifact : artifacts) {
            for (ArbitrationArtifact.Member member : artifact.members()) {
                artifactOf.putIfAbsent(member.modId(), artifact.fileName());
                for (String target : member.requires()) {
                    neededBy.computeIfAbsent(target, key -> new ArrayList<>()).add(member);
                }
            }
        }
        List<String> sortedRoots = new ArrayList<>(new TreeSet<>(roots));
        Set<String> visited = new LinkedHashSet<>(sortedRoots);
        List<String> notes = new ArrayList<>();
        boolean[] truncated = {false};
        int[] budget = {nodeCap};
        List<Node> trees = new ArrayList<>();
        for (String root : sortedRoots) {
            Node tree = build(root, 0, depthCap, neededBy, artifactOf, visited, budget, nodeCap, truncated, notes);
            if (tree != null) {
                trees.add(tree);
            }
        }
        Map<Integer, List<String>> levels = new TreeMap<>();
        for (Node tree : trees) {
            collectLevels(tree, levels);
        }
        return new Closure(sortedRoots, trees, levels, truncated[0], notes);
    }

    private static Node build(
            String modId,
            int level,
            int depthCap,
            Map<String, List<ArbitrationArtifact.Member>> neededBy,
            Map<String, String> artifactOf,
            Set<String> visited,
            int[] budget,
            int nodeCap,
            boolean[] truncated,
            List<String> notes) {
        List<Node> children = new ArrayList<>();
        if (level > depthCap) {
            // 只在「还能再深」的位置记一层截断，且不返回节点：返回会让超限的那一层出现在层表里，
            // 读的人会以为「这一层也在闭包里」。
            truncated[0] = true;
            notes.add("闭包深度上限 " + depthCap + " 层已到：" + modId + " 的更远依赖者未列出");
            return null;
        }
        List<ArbitrationArtifact.Member> dependents = neededBy.getOrDefault(modId, List.of());
        List<ArbitrationArtifact.Member> sorted = new ArrayList<>(dependents);
        sorted.sort(Comparator.comparing(ArbitrationArtifact.Member::modId));
        for (ArbitrationArtifact.Member dependent : sorted) {
            if (budget[0] <= 0) {
                truncated[0] = true;
                notes.add("闭包节点上限 " + nodeCap + " 已到：剩余依赖者未列出");
                break;
            }
            if (!visited.add(dependent.modId())) {
                notes.add("环路：依赖者 " + dependent.modId() + " 已在闭包里出现过，不再展开（加载期会按 DEPENDENCY_CYCLE 判）");
                continue;
            }
            budget[0]--;
            Node child = build(
                    dependent.modId(), level + 1, depthCap, neededBy, artifactOf, visited, budget, nodeCap, truncated, notes);
            if (child != null) {
                children.add(child);
            }
        }
        return new Node(level, modId, artifactOf.getOrDefault(modId, "?"), children);
    }

    /** 层表只收依赖者：层 0 是「要被移出的那件」自己，不是「受影响的一件」。 */
    private static void collectLevels(Node node, Map<Integer, List<String>> levels) {
        if (node.level() > 0) {
            levels.computeIfAbsent(node.level(), key -> new ArrayList<>()).add(node.modId());
        }
        for (Node child : node.children()) {
            collectLevels(child, levels);
        }
    }

    /** 扁平化后的确定性别表：{@code L1: a, b} 这类，供日志与界面共用一个来源。 */
    public static List<String> levelLines(Closure closure) {
        List<String> lines = new ArrayList<>();
        new TreeMap<>(closure.levels()).forEach((level, ids) -> {
            List<String> sorted = new ArrayList<>(ids);
            sorted.sort(Comparator.naturalOrder());
            lines.add("L" + level + ": " + String.join(", ", sorted));
        });
        return List.copyOf(lines);
    }
}
