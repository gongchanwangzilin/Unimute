package dev.unimute.adapt.registry;

import java.util.List;
import java.util.Objects;

/**
 * 一次注册调用扫描的结果：已规范化的调用与未映射的调用分开列出。
 *
 * <p>{@link #complete()} 为真当且仅当没有未映射调用。调用方沿用仓库的「要么完整、要么拒绝」口径：
 * 未映射列表非空时不得部分采用 {@link #calls()}。
 */
public record RegistryScanResult(List<RegistryCall> calls, List<UnmappedRegistryCall> unmapped) {

    public RegistryScanResult {
        calls = List.copyOf(Objects.requireNonNull(calls, "scan.calls"));
        unmapped = List.copyOf(Objects.requireNonNull(unmapped, "scan.unmapped"));
    }

    public boolean complete() {
        return unmapped.isEmpty();
    }
}
