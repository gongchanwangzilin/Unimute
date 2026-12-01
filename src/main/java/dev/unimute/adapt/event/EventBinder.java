package dev.unimute.adapt.event;

import dev.unimute.host.HostEvents;
import dev.unimute.host.HostFailure;
import dev.unimute.host.HostRunner;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 把事件订阅扫描结果挂到宿主派发器上：扫描器只描述「谁订阅了什么」，这里让订阅真的在表上。
 *
 * <p>未映射的订阅逐条变成 {@code EVENT_UNMAPPED} 拒绝记录（CLS-006），不静默丢弃——
 * 宿主必须知道自己漏掉了哪条订阅。同一个模组重复登记同一条订阅是模组自身声明的重复（MOD_DEFECT），
 * 不是覆盖：覆盖会让「它声明了两次」这个事实消失。
 */
public final class EventBinder {

    private EventBinder() {}

    /** 一次绑定结果：订阅、真的拒绝、以及能力缺口（认不出的订阅形态）。三者含义不同，不许互相折。 */
    public record Applied(
            List<HostEvents.Subscription> subscribed,
            List<HostFailure> failures,
            List<HostRunner.Gap> gaps) {

        public Applied {
            subscribed = List.copyOf(subscribed);
            failures = List.copyOf(failures);
            gaps = List.copyOf(gaps);
        }

        /** 只关心订阅与拒绝的老调用点：缺口按空处理。 */
        public Applied(List<HostEvents.Subscription> subscribed, List<HostFailure> failures) {
            this(subscribed, failures, List.of());
        }

        public boolean clean() {
            return failures.isEmpty();
        }
    }

    /**
     * @param events     宿主派发器（调用方持有；本方法只往里挂订阅）
     * @param scansByMod 模组标识 → 该模组的全部订阅扫描结果
     */
    public static Applied bind(HostEvents events, Map<String, List<EventScanResult>> scansByMod) {
        Objects.requireNonNull(events, "events");
        Objects.requireNonNull(scansByMod, "scansByMod");
        List<String> mods = new ArrayList<>(scansByMod.keySet());
        mods.sort(Comparator.naturalOrder());
        List<HostEvents.Subscription> subscribed = new ArrayList<>();
        List<HostFailure> failures = new ArrayList<>();
        List<HostRunner.Gap> gaps = new ArrayList<>();
        for (String modId : mods) {
            for (EventScanResult scan : scansByMod.get(modId)) {
                // 没扫过的结果不许当成「扫了、里面没有订阅」：空输入永远给得出一个合法结论。
                if (!scan.scanned()) {
                    throw new IllegalStateException("把没扫过的事件扫描结果交给了绑定: modId=" + modId);
                }
                for (UnmappedEventSubscription unmapped : scan.unmapped()) {
                    // 认不出的订阅形态是适配面不全（我方债），记缺口继续加载；--strict 下才中止。
                    gaps.add(new HostRunner.Gap(
                            unmapped.code(),
                            modId,
                            (UnmappedEventSubscription.DEFAULT_CODE.equals(unmapped.code())
                                    ? "事件订阅形态认不出（适配面缺口）: "
                                    : "")
                                    + unmapped.message()));
                }
                for (EventSubscription subscription : scan.subscriptions()) {
                    EventKind kind = EventKind.byKey().get(subscription.eventType());
                    HostEvents.Result result = events.subscribe(
                            modId, kind, subscription.callbackClass(), subscription.callbackMethod());
                    if (result instanceof HostEvents.Result.Subscribed done) {
                        subscribed.add(done.subscription());
                        continue;
                    }
                    if (result instanceof HostEvents.Result.Duplicate duplicate) {
                        failures.add(HostFailure.refuseModDefect(
                                modId,
                                "EVENT_DUPLICATE_SUBSCRIPTION",
                                "CLS-022",
                                "模组 " + modId + " 重复登记了同一条订阅：" + duplicate.existing().kind().key()
                                        + " <- " + duplicate.existing().callbackClass() + "#"
                                        + duplicate.existing().callbackMethod() + "（" + subscription.sourceRef() + "）",
                                List.of(subscription.sourceRef())));
                        continue;
                    }
                    HostEvents.Result.Rejected rejected = (HostEvents.Result.Rejected) result;
                    failures.add(rejected.failure());
                }
            }
        }
        subscribed.sort(Comparator.comparing((HostEvents.Subscription subscription) -> subscription.kind().key())
                .thenComparing(HostEvents.Subscription::modId)
                .thenComparing(HostEvents.Subscription::callbackClass)
                .thenComparing(HostEvents.Subscription::callbackMethod));
        return new Applied(subscribed, failures, gaps);
    }
}
