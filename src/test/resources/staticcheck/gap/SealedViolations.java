package fixtures;

/**
 * SC007 的命中样本。本文件只被解析、不被编译，因此可以引用不存在的类型。
 *
 * <p>四种违规形态各至少一条，行尾的期望标记（{@code expect} 注释）是测试的唯一事实来源：
 * {@code SealedFailureBranchTest} 用标记推出期望的（行号, 规则）集合，与实际发现集合逐项比较，
 * 少报、多报、指错行都会失败。
 *
 * <p>sealed 结果类型声明在本文件内，因此索引与命中都在同一个可执行样本里闭环。
 */
public class SealedViolations {

    sealed interface Outcome permits Ok, Bad {}

    record Ok(int value) implements Outcome {}

    record Bad(String reason) implements Outcome {}

    /** 形态一：有 default，但 default 只是返回默认值，未匹配到的失败分支被静默丢弃。 */
    public int defaultSwallowsFailure(Outcome outcome) {
        return switch (outcome) {
            case Ok ok -> ok.value();
            default -> 0; // expect: SC007
        };
    }

    /** 形态一（语句式）：default 体内既无 throw 也无拒绝汇。 */
    public void defaultSwallowsFailureInStatement(Outcome outcome) {
        switch (outcome) {
            case Ok ok:
                consume(ok);
                break;
            default: // expect: SC007
                consume(outcome);
                break;
        }
    }

    /** 形态二：没有 default，且只覆盖了 permitted 子类型的一部分。 */
    public void missingFailureBranch(Outcome outcome) {
        switch (outcome) { // expect: SC007
            case Ok ok -> consume(ok);
        }
    }

    /** 形态三：case 体只有 break，匹配了却不处理。 */
    public void dropsMatchedBranch(Outcome outcome) {
        switch (outcome) {
            case Ok ok:
                consume(ok);
                break;
            case Bad bad: // expect: SC007
                break;
        }
    }

    /** 形态三（规则式空体）：分支体为空块。 */
    public void emptyRuleBody(Outcome outcome) {
        switch (outcome) {
            case Ok ok -> consume(ok);
            case Bad bad -> {} // expect: SC007
        }
    }

    /** 形态四：失败分支被一个兜底常量顶替，绑定变量 failed 从未被使用，失败原因被静默丢弃。 */
    public String constantReplacesFailure(Outcome outcome) {
        return switch (outcome) {
            case Ok ok -> Integer.toString(ok.value());
            case Bad bad -> "fallback"; // expect: SC007
        };
    }

    /** 形态四（语句式）：失败分支直接 return 一个字面量。 */
    public String statementConstantReplacesFailure(Outcome outcome) {
        switch (outcome) {
            case Ok ok:
                return Integer.toString(ok.value());
            case Bad bad: // expect: SC007
                return "fallback";
        }
    }

    /** 形态四（null 兜底）：失败分支产出一个 null 常量。 */
    public String nullReplacesFailure(Outcome outcome) {
        return switch (outcome) {
            case Ok ok -> Integer.toString(ok.value());
            case Bad bad -> null; // expect: SC007
        };
    }
}
