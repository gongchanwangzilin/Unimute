package dev.unimute.adapt.client;

import java.util.List;
import java.util.Objects;

/**
 * 一次客户端声明扫描的结果：已规范化的声明与未映射的声明分开列出。
 *
 * <p>{@link #complete()} 为真当且仅当没有未映射声明。调用方沿用仓库的「要么完整、要么拒绝」口径：
 * 未映射列表非空时不得部分采用 {@link #mapped()}。
 *
 * @param <T> 规范化后的声明类型，例如 {@link ClientEntrypoint} / {@link ClientRegistration} / {@link ModelDeclaration}
 */
public record ClientScanResult<T>(List<T> mapped, List<UnmappedClientDeclaration> unmapped) {

    public ClientScanResult {
        mapped = List.copyOf(Objects.requireNonNull(mapped, "scan.mapped"));
        unmapped = List.copyOf(Objects.requireNonNull(unmapped, "scan.unmapped"));
    }

    public boolean complete() {
        return unmapped.isEmpty();
    }
}
