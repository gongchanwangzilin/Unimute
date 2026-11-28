package dev.unimute.adapt.event;

import java.util.List;
import java.util.Objects;

/**
 * 一次事件订阅扫描的结果：已规范化的订阅与未映射的订阅分开列出。
 *
 * <p>{@link #complete()} 为真当且仅当没有未映射订阅。调用方沿用仓库的「要么完整、要么拒绝」口径：
 * 未映射列表非空时不得部分采用 {@link #subscriptions()}。
 */
public record EventScanResult(List<EventSubscription> subscriptions, List<UnmappedEventSubscription> unmapped) {

    public EventScanResult {
        subscriptions = List.copyOf(Objects.requireNonNull(subscriptions, "scan.subscriptions"));
        unmapped = List.copyOf(Objects.requireNonNull(unmapped, "scan.unmapped"));
    }

    public boolean complete() {
        return unmapped.isEmpty();
    }
}
