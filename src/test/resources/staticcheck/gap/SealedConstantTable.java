package fixtures;

/**
 * SC007 的整表常量合规样本（round6 缺陷 2）：每个分支都产常量是该类型的正常取值，0 命中。
 *
 * <p>「常量顶替」只在混合形态下成立 —— 同一 switch 里既有分支使用了自己的绑定变量，又有分支只产
 * 一个字面量/常量字段/无参方法调用。整表都产常量时不存在被顶替的失败原因。
 */
public class SealedConstantTable {

    sealed interface Severity permits Fine, Broken {}

    record Fine(int value) implements Severity {}

    record Broken(String reason) implements Severity {}

    /** 整表字面量：两个分支都是该 sealed 类型的正常取值范围，不是兜底顶替。 */
    public int numericCodes(Severity status) {
        return switch (status) {
            case Fine ok -> 1;
            case Broken failed -> 2;
        };
    }

    /** 整表常量字段：同样不判定。 */
    public String fieldCodes(Severity status) {
        switch (status) {
            case Fine ok:
                return OK_TEXT;
            case Broken failed:
                return FAILED_TEXT;
        }
    }

    private static final String OK_TEXT = "ok";

    private static final String FAILED_TEXT = "failed";
}
