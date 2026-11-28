package fixtures;

/**
 * SC007 的范围边界样本：这些 switch 与 sealed 判定无关，必须 0 命中。
 *
 * <p>证明「不判定」是显式写进规则的边界，而不是漏判：选择子不是标识符、或标识符的声明类型
 * 不是索引里的 sealed 类型，规则就完全不参与。
 */
public class SealedOutOfScope {

    sealed interface Signal permits Ready, Failed {}

    record Ready() implements Signal {}

    record Failed(String cause) implements Signal {}

    /** 选择子是 String：不是 sealed 类型，即使没有 default 也不判定。 */
    public void stringSelector(String name) {
        switch (name) {
            case "a" -> consume(name);
        }
    }

    /** 选择子是方法调用：类型归属需要类型镜像，语法层不判定。 */
    public void methodCallSelector(String key) {
        switch (find(key)) {
            case Ready ready -> consume(ready);
        }
    }

    /** 选择子是强制转型：同上，不判定。 */
    public void castSelector(Object payload) {
        switch ((Signal) payload) {
            case Ready ready -> consume(ready);
        }
    }

    /** 声明类型不是 sealed 类型（普通接口）时，default 不抛也不判定。 */
    public void nonSealedInterfaceSelector(Handler handler) {
        switch (handler) {
            default -> consume(handler);
        }
    }

    /** 选择子不是 sealed 类型：分支产出字面量也不判定，常量兜底形态只在 sealed 判定内生效。 */
    public String literalBranchesOnStringSelector(String name) {
        return switch (name) {
            case "a" -> "handled";
            default -> "fallback";
        };
    }

    private interface Handler {}
}
