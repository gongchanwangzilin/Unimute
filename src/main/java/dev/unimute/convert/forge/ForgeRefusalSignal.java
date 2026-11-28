package dev.unimute.convert.forge;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.util.Optional;

/**
 * 转换过程中“已判定必须拒绝”的内部信号，由 {@link ForgeConverter} 在顶层捕获并转成
 * {@link ForgeConverter.Outcome.Refused}。它只用于跳出深层嵌套，不会被吞掉：捕获点必定产出拒绝记录。
 *
 * <p>它与 {@link dev.unimute.convert.ModDefectSignal} 同形，但那个类型是 {@code dev.unimute.convert} 的包内类型，
 * 转换器的 Forge 分支在自己的包里，不能借用——信号类型属于各转换器的实现细节。
 */
final class ForgeRefusalSignal extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient LoadRefusal refusal;
    private final transient Optional<UmIr.Mod> auditIr;

    ForgeRefusalSignal(LoadRefusal refusal, Optional<UmIr.Mod> auditIr) {
        super(refusal.toString(), null, false, false);
        this.refusal = refusal;
        this.auditIr = auditIr;
    }

    LoadRefusal refusal() {
        return refusal;
    }

    Optional<UmIr.Mod> auditIr() {
        return auditIr;
    }
}
