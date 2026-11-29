package dev.unimute.adapt.event;

import java.util.List;
import java.util.Objects;

/**
 * 一次事件订阅扫描的结果：已规范化的订阅与未映射的订阅分开列出。
 *
 * <p>{@link #complete()} 为真当且仅当**真的扫过**且没有未映射订阅。调用方沿用仓库的「要么完整、要么拒绝」口径：
 * 未映射列表非空时不得部分采用 {@link #subscriptions()}。
 *
 * <p>{@link #scanned()} 与注册扫描同形：两个空列表既可能是「扫过、没有订阅」，也可能是「没扫」，
 * 后者被当成前者就是一条假绿。
 */
public record EventScanResult(
        List<EventSubscription> subscriptions, List<UnmappedEventSubscription> unmapped, boolean scanned) {

    public EventScanResult {
        subscriptions = List.copyOf(Objects.requireNonNull(subscriptions, "scan.subscriptions"));
        unmapped = List.copyOf(Objects.requireNonNull(unmapped, "scan.unmapped"));
    }

    /** 真的扫过的那一份（全部真实扫描的调用点）。 */
    public EventScanResult(List<EventSubscription> subscriptions, List<UnmappedEventSubscription> unmapped) {
        this(subscriptions, unmapped, true);
    }

    /** 没扫过的结果：两栏都空，但这份空不是结论。 */
    public static EventScanResult notScanned() {
        return new EventScanResult(List.of(), List.of(), false);
    }

    public boolean complete() {
        return scanned && unmapped.isEmpty();
    }
}
