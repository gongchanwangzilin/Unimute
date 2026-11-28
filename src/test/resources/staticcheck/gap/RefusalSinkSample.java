package fixtures;

import dev.unimute.failure.Refusals;

/**
 * SC002 的拒绝汇边界样本（round6 缺陷 4）：提出路的判定分两层 ——
 * 对 {@code Refusals} 的调用总是合法出路；名为拒绝汇的方法调用，同编译单元内声明全是空体时不放行。
 *
 * <p>本文件只被解析、不被编译。期望标记是测试的唯一事实来源。
 */
public class RefusalSinkSample {

    /** 空方法的拒绝汇名不再算合法出路：{@code refuseEverything()} 什么都没做，异常被静默吞掉。 */
    public String emptySinkEscape(String input) {
        try {
            return input.trim();
        } catch (RuntimeException e) { // expect: SC002
            refuseEverything();
        }
        return "";
    }

    /** 同单元的拒绝汇名方法只要有实体就仍按名字放行（跨单元的同样的名字也是，见 docs 的能力边界）。 */
    public String declaredSinkPasses(String input) {
        try {
            return input.trim();
        } catch (RuntimeException e) {
            refuseWith(e);
        }
        return "";
    }

    /** 直接调用 Refusals 的汇聚方法：不依赖调用点命名，合法出路。 */
    public String refusalsCallPasses(String input) {
        try {
            return input.trim();
        } catch (RuntimeException e) {
            Refusals.capabilityGap("fixtures", "trim 失败即不变量被破坏", "CLS-002", "SINK_SAMPLE", input, "boom");
        }
        return "";
    }

    private void refuseEverything() {}

    private void refuseWith(RuntimeException e) {
        throw new IllegalStateException("trim failed", e);
    }
}
