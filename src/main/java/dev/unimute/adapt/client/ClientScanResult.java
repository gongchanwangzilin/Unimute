package dev.unimute.adapt.client;

import java.util.List;
import java.util.Objects;

/**
 * 一次客户端声明扫描的结果：已规范化的声明与未映射的声明分开列出。
 *
 * <p>{@link #complete()} 为真当且仅当**真的扫过**且没有未映射声明。调用方沿用仓库的「要么完整、要么拒绝」口径：
 * 未映射列表非空时不得部分采用 {@link #mapped()}。
 *
 * <p>{@link #scanned()} 与注册扫描同形：两个空列表既可能是「扫过、没有声明」，也可能是「没扫」。
 *
 * @param <T> 规范化后的声明类型，例如 {@link ClientEntrypoint} / {@link ClientRegistration} / {@link ModelDeclaration}
 */
public record ClientScanResult<T>(List<T> mapped, List<UnmappedClientDeclaration> unmapped, boolean scanned) {

    public ClientScanResult {
        mapped = List.copyOf(Objects.requireNonNull(mapped, "scan.mapped"));
        unmapped = List.copyOf(Objects.requireNonNull(unmapped, "scan.unmapped"));
    }

    /** 真的扫过的那一份（全部真实扫描的调用点）。 */
    public ClientScanResult(List<T> mapped, List<UnmappedClientDeclaration> unmapped) {
        this(mapped, unmapped, true);
    }

    /** 没扫过的结果：两栏都空，但这份空不是结论。 */
    public static <T> ClientScanResult<T> notScanned() {
        return new ClientScanResult<>(List.of(), List.of(), false);
    }

    public boolean complete() {
        return scanned && unmapped.isEmpty();
    }
}
