package dev.unimute.convert;

import dev.unimute.failure.LoadRefusal;

/**
 * 转换过程中“已判定为 MOD_DEFECT”的内部信号，由 {@link FabricConverter} 在顶层捕获并转成
 * {@link FabricConverter.Outcome.Refused}。它只用于跳出深层嵌套，不会被吞掉：捕获点必定产出拒绝记录。
 */
final class ModDefectSignal extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient LoadRefusal refusal;

    ModDefectSignal(LoadRefusal refusal) {
        super(refusal.toString(), null, false, false);
        this.refusal = refusal;
    }

    LoadRefusal refusal() {
        return refusal;
    }
}
