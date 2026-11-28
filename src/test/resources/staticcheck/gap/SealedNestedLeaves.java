package fixtures;

/**
 * SC007 的嵌套 sealed 合规样本（round6 缺陷 1）：完整性按叶子计，逐叶子列出即穷尽，0 命中。
 *
 * <p>中间节点 {@code Bundle} 不是「已覆盖」的计量单位：覆盖判定与缺失判定都只看叶子
 * {@code Tip / Pair / Single}，所以逐叶子 case 不得被报成「缺失分支: ...Bundle」。
 */
public class SealedNestedLeaves {

    sealed interface Node permits Tip, Bundle {}

    record Tip(String name) implements Node {}

    sealed interface Bundle extends Node permits Pair, Single {}

    record Pair(String left, String right) implements Bundle {}

    record Single(String only) implements Bundle {}

    /** 选择子是中间 sealed 类型 Bundle：两个叶子各一条 case 即穷尽。 */
    public String leavesOfBundle(Bundle group) {
        return switch (group) {
            case Pair pair -> pair.left();
            case Single single -> single.only();
        };
    }

    /** 选择子是根类型 Node：根下的叶子各一条 case 即穷尽，中间节点 Bundle 不单独报缺失。 */
    public String leavesOfNode(Node tree) {
        return switch (tree) {
            case Tip leaf -> leaf.name();
            case Pair pair -> pair.left();
            case Single single -> single.only();
        };
    }

    /** 先处理一个叶子、再整组处理中间节点：Bundle 展开到 Pair / Single，同样算穷尽。 */
    public void leafThenWholeBundle(Node tree) {
        switch (tree) {
            case Tip leaf:
                consume(leaf);
                break;
            case Bundle group:
                consume(group);
                break;
        }
    }

    /** 父类型兜底跨两层：分支体显式传播，覆盖 Node 的全部叶子。 */
    public void wholeNodeFallbackThrows(Node tree) {
        switch (tree) {
            case Pair pair -> consume(pair);
            case Node other -> throw new IllegalStateException("未处理的节点: " + other);
        }
    }
}
