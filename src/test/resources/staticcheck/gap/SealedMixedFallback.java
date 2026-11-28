package fixtures;

/**
 * SC007 的混合兜底命中样本（round6 缺陷 2 与缺陷 3）：同一 switch 里既有分支用自己的绑定变量，
 * 又有分支只产出一个常量 —— 这时常量分支才是用兜底顶替失败分支，字段访问与无参方法调用都算。
 *
 * <p>本文件只被解析、不被编译。期望标记是测试的唯一事实来源。
 */
public class SealedMixedFallback {

    sealed interface Attempt permits Complete, Refused, Aborted {}

    record Complete(int value) implements Attempt {}

    record Refused(String reason) implements Attempt {}

    record Aborted(String cause) implements Attempt {}

    /** 常量字段用成员选择形式（{@code X.Y}）访问：裸名与局部变量在语法层无法区分，不判定。 */
    static final class Codes {
        static final String FALLBACK = "unavailable";
    }

    /** 混合形态：Complete 分支读自己的绑定变量，后两个分支分别产常量字段与无参方法调用。 */
    public String mixedFallback(Attempt result) {
        return switch (result) {
            case Complete ok -> Integer.toString(ok.value());
            case Refused rejected -> Codes.FALLBACK; // expect: SC007
            case Aborted failed -> fallbackText(); // expect: SC007
        };
    }

    /** 语句式同样判定：return 一个常量字段 / 无参方法调用，且开关的值也没被读取。 */
    public String mixedFallbackInStatements(Attempt result) {
        switch (result) {
            case Complete ok:
                return Integer.toString(ok.value());
            case Refused rejected: // expect: SC007
                return Codes.FALLBACK;
            case Aborted failed: // expect: SC007
                return fallbackText();
        }
    }

    /** 明确不判定：带参数的方法调用、三元、字符串拼接无法静态定值，即使处于混合形态。 */
    public String notJudgedExpressions(Attempt result) {
        return switch (result) {
            case Complete ok -> Integer.toString(ok.value());
            case Refused rejected -> describe(rejected.reason());
            case Aborted failed -> failed.cause() == null ? "a" : "b";
        };
    }

    /** 读绑定变量的字段不算常量产出：{@code rejected.reason} 用的是绑定变量本身。 */
    public String bindingFieldIsNotAConstant(Attempt result) {
        return switch (result) {
            case Complete ok -> Integer.toString(ok.value());
            case Refused rejected -> rejected.reason;
            case Aborted failed -> String.valueOf(failed.cause());
        };
    }

    private String fallbackText() {
        return Codes.FALLBACK;
    }

    private String describe(String reason) {
        return "rejected: " + reason;
    }
}
