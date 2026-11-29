package dev.unimute.adapt.registry;

import java.util.List;
import java.util.Objects;

/**
 * 一次注册调用扫描的结果：已规范化的调用与未映射的调用分开列出。
 *
 * <p>{@link #complete()} 为真当且仅当**真的扫过**且没有未映射调用。调用方沿用仓库的「要么完整、要么拒绝」口径：
 * 未映射列表非空时不得部分采用 {@link #calls()}。
 *
 * <p>为什么要有 {@link #scanned()} 这一栏：两个空列表既可能是「扫过了，里面没有注册调用」，也可能是
 * 「根本没扫」——两者的 {@code calls.size()==0} 一模一样，而后者被当成前者就是一条假绿。
 * 没扫过的结果用 {@link #notScanned()} 构造，它不会被误认为「完整」。
 */
public record RegistryScanResult(List<RegistryCall> calls, List<UnmappedRegistryCall> unmapped, boolean scanned) {

    public RegistryScanResult {
        calls = List.copyOf(Objects.requireNonNull(calls, "scan.calls"));
        unmapped = List.copyOf(Objects.requireNonNull(unmapped, "scan.unmapped"));
    }

    /** 真的扫过的那一份（全部真实扫描的调用点）。 */
    public RegistryScanResult(List<RegistryCall> calls, List<UnmappedRegistryCall> unmapped) {
        this(calls, unmapped, true);
    }

    /**
     * 没扫过的结果：调用与未映射都空，但这份空不是结论。
     *
     * <p>它存在是为了让「装配点还没接线」这件事在类型上看得见，而不是靠一个注释或者一次口头解释。
     */
    public static RegistryScanResult notScanned() {
        return new RegistryScanResult(List.of(), List.of(), false);
    }

    public boolean complete() {
        return scanned && unmapped.isEmpty();
    }
}
