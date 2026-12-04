package dev.unimute.adapt.event;

import java.util.List;
import java.util.Objects;

/**
 * 一次事件订阅扫描的结果：已规范化的订阅与未映射的订阅分开列出。
 *
 * <p>{@link #complete()} 为真当且仅当**真的扫过**且没有未映射订阅，也就是「这一份没有留下任何认不出的形态」。
 *
 * <p><b>两栏各自去该去的地方，不是「要么全要、要么全丢」</b>：认出来的订阅照常登记并派发；认不出的那条
 * 带码 {@code EVENT_UNMAPPED} 进缺口台账，默认继续加载、{@code --strict} 下才中止。
 * 判据写在 {@code dev.unimute.adapt.event.EventBinder} 的类头上——一条认不出的订阅是「我们没承载」的债，
 * 不是模组写错了；把整份扫描（连同认出来的那几条）一起丢掉，等于让玩家为一个我们自己的缺口少掉可用功能，
 * 而且日志里只会看到一条缺口，看不出「本来能生效的那几条也一起没了」。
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
