package fixtures;

/**
 * SC007 的嵌套 sealed 缺失样本（round6 缺陷 1）：覆盖不全时缺失集合按叶子报出，而不是中间节点。
 *
 * <p>本文件只被解析、不被编译。期望标记是测试的唯一事实来源。
 */
public class SealedNestedLeafGaps {

    sealed interface Root permits Stub, Branch {}

    record Stub(String name) implements Root {}

    sealed interface Branch extends Root permits Left, Right {}

    record Left(String left, String right) implements Branch {}

    record Right(String only) implements Branch {}

    /** 只处理根下的一个叶子：缺失集合必须是 Left / Right（叶子），不能是中间节点 Branch。 */
    public void partialLeaves(Root tree) {
        switch (tree) { // expect: SC007
            case Stub leaf -> consume(leaf);
        }
    }

    /** 处理了中间节点的一半叶子：仍缺另一个叶子，指向 switch 行。 */
    public String halfBranch(Branch group) {
        return switch (group) { // expect: SC007
            case Left pair -> pair.left();
        };
    }
}
