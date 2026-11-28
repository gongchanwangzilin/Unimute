package fixtures;

/**
 * SC007 的合规样本：每一个失败分支要么被匹配后处理，要么被显式传播（throw）。0 命中。
 *
 * <p>sealed 结果类型声明在本文件内，因此「覆盖全集」是可静态判定的。
 */
public class SealedCleanSample {

    sealed interface Verdict permits Accept, Reject {}

    record Accept(String plan) implements Verdict {}

    record Reject(String reason) implements Verdict {}

    /** default -> throw：未匹配分支被显式传播。 */
    public String defaultThrows(Verdict verdict) {
        return switch (verdict) {
            case Accept accept -> accept.plan();
            default -> throw new IllegalStateException("未匹配的判定结果: " + verdict);
        };
    }

    /** 全量覆盖、无 default：每个 permitted 子类型都有处理分支。 */
    public String exhaustiveNoDefault(Verdict verdict) {
        return switch (verdict) {
            case Accept accept -> accept.plan();
            case Reject reject -> throw new IllegalStateException(reject.reason());
        };
    }

    /** 语句式 default 块内的 throw 同样是显式传播。 */
    public void defaultBlockThrows(Verdict verdict) {
        switch (verdict) {
            case Accept accept:
                consume(accept);
                break;
            default:
                throw new IllegalArgumentException("未匹配的判定结果");
        }
    }

    /** 一条 case 标签同时列出多个 permitted 子类型（case Accept a, Reject r）也算覆盖全集。 */
    public void multipleLabelsInOneCase(Verdict verdict) {
        switch (verdict) {
            case Accept accept, Reject reject -> consume(verdict);
        }
    }

    /** 规则式 default 块内的 throw 同样是显式传播（块首还有一条日志调用）。 */
    public void defaultRuleBlockThrows(Verdict verdict) {
        switch (verdict) {
            case Accept accept -> consume(accept);
            default -> {
                consume(verdict);
                throw new IllegalStateException("未匹配的判定结果");
            }
        }
    }

    /** 语句式落穿分组：空标签组由下一个 case 处理，不是丢弃分支。 */
    public void fallThroughGrouping(Verdict verdict) {
        switch (verdict) {
            case Accept accept:
            case Reject reject:
                consume(verdict);
                break;
        }
    }

    /** 处理完再 break：break 出现在真实处理语句之后，不算「仅 break」。 */
    public void handledThenBreak(Verdict verdict) {
        switch (verdict) {
            case Accept accept:
                consume(accept);
                break;
            case Reject reject:
                consume(reject);
                break;
        }
    }

    /** 父类型兜底：标签是 sealed 类型自身，覆盖它的全部 permitted 子类型；体内 throw 即合规。 */
    public String parentTypeFallbackThrows(Verdict verdict) {
        return switch (verdict) {
            case Accept accept -> accept.plan();
            case Verdict other -> throw new IllegalStateException("未处理的判定结果: " + other);
        };
    }

    /** 父类型兜底也可以是唯一的处理分支（体内调用拒绝汇，而不是产出常量）。 */
    public void parentTypeFallbackHandles(Verdict verdict) {
        switch (verdict) {
            case Verdict other -> refuseUnexpected(other);
        }
    }

    sealed interface Tree permits Leaf, Group {}

    record Leaf(String name) implements Tree {}

    sealed interface Group extends Tree permits PairGroup, SingleGroup {}

    record PairGroup(String left, String right) implements Group {}

    record SingleGroup(String only) implements Group {}

    /** 父类型兜底 + 传递展开：Tree 的 permitted 里有一个本身就是 sealed 的 Group。 */
    public void parentTypeFallbackOverNestedSealed(Tree tree) {
        switch (tree) {
            case Group group -> consume(group);
            case Tree other -> throw new IllegalStateException("未处理的节点: " + other);
        }
    }

    /** 传递展开两层：switch 的 sealed 类型是 Group，标签是它的上层 Tree，覆盖到孙类型 PairGroup / SingleGroup。 */
    public void upperTypeCoversGrandchildren(Group group) {
        switch (group) {
            case PairGroup pair -> consume(pair);
            case Tree tree -> throw new IllegalStateException("未处理的分组: " + tree);
        }
    }
}
