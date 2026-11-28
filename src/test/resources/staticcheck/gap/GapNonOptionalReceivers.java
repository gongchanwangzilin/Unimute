package fixtures;

/**
 * 范围边界样本：接收者的空判定与 Optional 无关（String / List）。SC006 只认语法上可判定为 Optional 的
 * 接收者，因此这些静默退出不产生发现——这是 docs/static-check-rules.md 里写明的限制，不是漏判被隐藏。
 */
public class GapNonOptionalReceivers {

    public String emptyStringReturnDefault(String label) {
        if (label.isEmpty()) {
            return "";
        }
        return label.trim();
    }

    public int emptyListReturnZero(java.util.List<String> entries) {
        if (entries.isEmpty()) {
            return 0;
        }
        return entries.size();
    }
}
