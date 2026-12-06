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
 * <h2>未映射的订阅去哪：能力缺口，不是拒绝（判据写在下面，别改代码不改这里）</h2>
 *
 * <p>一条订阅认不出来，落到 {@link Applied#gaps()}，带码 {@code EVENT_UNMAPPED}（已登记的能力缺口码，
 * 归 {@code LOADER_DEBT}），默认继续加载，{@code --strict} 下才中止。判据是模组与加载器谁缺东西：
 *
 * <ul>
 *   <li><b>模组写错了</b>——它自己的声明互相矛盾，或者它违反了上游的写法要求（例如同一条订阅登记了两次）。
 *       这类<b>必须显式拒绝</b>：它要么是模组缺陷，要么是冲突，两者都在「显式拒绝 + 停止 + 显示」那一栏；</li>
 *   <li><b>我们没承载</b>——模组按上游写法声明了一条真实存在的事件订阅，而宿主的规范事件身份表里没有这个类型。
 *       模组没有写错任何东西，欠缺在我们这边。这类是<b>能力缺口（我们的债）</b>，按项目口径默认继续加载，
 *       但必须逐条出现在启动摘要里——玩家有权知道「这个模组装了，但它的这块功能没生效」。</li>
 * </ul>
 *
 * <p>判据不是「我们认不认识」，而是「模组有没有写错」。同一个模组订阅了一个我们不派发的事件类型，
 * 它在真正的 Forge 上完全正常——把它判成拒绝，等于把我们的债务记成模组的缺陷，玩家会去找模组作者，
 * 作者会说不是他的问题。</p>
 *
 * <p>同一个模组重复登记同一条订阅是模组自身声明的重复（{@code MOD_DEFECT}，{@code EVENT_DUPLICATE_SUBSCRIPTION}），
 * 那一栏是<b>拒绝</b>，不是覆盖：覆盖会让「它声明了两次」这个事实消失，也会让玩家少看一条错误。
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
        java.util.Set<String> claimedGaps = new java.util.LinkedHashSet<>();
        for (String modId : mods) {
            for (EventScanResult scan : scansByMod.get(modId)) {
                // 没扫过的结果不许当成「扫了、里面没有订阅」：空输入永远给得出一个合法结论。
                if (!scan.scanned()) {
                    throw new IllegalStateException("把没扫过的事件扫描结果交给了绑定: modId=" + modId);
                }
                // 同一份扫描结果被绑第二次时，它的缺口在第一次就已经记过账：第二次只该留下「重复登记」这条拒绝。
                // 否则同一处声明在台账上记两遍——缺口数虚增，而报表按码聚合时看不出来。
                boolean repeatedScan = false;
                for (EventSubscription subscription : scan.subscriptions()) {
                    EventKind kind = EventKind.byKey().get(subscription.eventType());
                    HostEvents.Result result = events.subscribe(
                            modId, kind, subscription.callbackClass(), subscription.callbackMethod());
                    if (result instanceof HostEvents.Result.Subscribed done) {
                        subscribed.add(done.subscription());
                        continue;
                    }
                    if (result instanceof HostEvents.Result.Duplicate duplicate) {
                        repeatedScan = true;
                        failures.add(HostFailure.refuseModDefect(
                                modId,
                                dev.unimute.failure.Refusals.EVENT_DUPLICATE_SUBSCRIPTION,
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
                if (repeatedScan) {
                    continue;
                }
                for (UnmappedEventSubscription unmapped : scan.unmapped()) {
                    // 每一条的理由由产出点写全（是哪条规则、哪个事件类型、为什么不承载），这里不再加一句概括：
                    // 加过的「事件订阅形态认不出」在「形态认得、只是我们没承载这个事件类型」的情形下是错的。
                    // 同一处声明在一次绑定里出现两次（两份交叠的扫描结果）也只记一条，不许虚增台账。
                    String key = unmapped.code() + "|" + modId + "|" + unmapped.message();
                    if (claimedGaps.add(key)) {
                        gaps.add(new HostRunner.Gap(unmapped.code(), modId, unmapped.message()));
                    }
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
