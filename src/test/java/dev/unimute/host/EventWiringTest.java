package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.adapt.event.EventBinder;
import dev.unimute.adapt.event.EventKind;
import dev.unimute.adapt.event.EventScanResult;
import dev.unimute.adapt.event.EventSubscription;
import dev.unimute.adapt.event.EventRule;
import dev.unimute.adapt.event.UnmappedEventSubscription;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraftforge.event.server.ServerStartingEvent;
import org.junit.jupiter.api.Test;

/**
 * 事件订阅从「扫到的声明」到「真的被派发」这一条线的判据。
 *
 * <p>为什么这些用例必须存在：这一条线此前断在两处而没有任何东西报错——扫描结果恒返回空订阅表，
 * 于是日志上印着 {@code callbacks=N} 却一条订阅都没挂上；而派发时又把一个字符串当事件对象交给监听器，
 * 形参是 Forge 事件类的监听器必然收不到。两种形态都不会崩，只会静默少功能。
 *
 * <p>三条不变量：
 * <ul>
 *   <li>规范身份 → Forge 事件对象这一段，必须交到监听器手里的是**它声明的那个类**的实例；</li>
 *   <li>荷载不全（协作对象缺席）时监听器抛异常记<b>我方缺口</b>，荷载完整时才记模组缺陷；</li>
 *   <li>认不出的订阅进缺口、重复订阅进拒绝——两者不许互相折。</li>
 * </ul>
 */
class EventWiringTest {

    /** 记下真的事件对象，证明监听器拿到的是 Forge 类而不是标记串。 */
    private static final List<Object> DELIVERED = new ArrayList<>();

    /** 监听器按自己的形参类型接收事件：类型不对就抛，宿主会把它记成失败或缺口。 */
    private static HostEvents.Resolution typedListener(Class<?> parameter) {
        DELIVERED.clear();
        return new HostEvents.Resolution.Bound(event -> {
            assertInstanceOf(parameter, event, "监听器形参是 " + parameter.getName()
                    + "，派发的却是 " + (event == null ? "null" : event.getClass().getName()));
            DELIVERED.add(event);
        });
    }

    @Test
    void dispatchRefusesToHandTheListenerASubstituteWhenThePayloadCannotBeBuilt() {
        DELIVERED.clear();
        HostEvents events = new HostEvents((modId, callbackClass, callbackMethod) ->
                typedListener(ServerStartingEvent.class));
        assertInstanceOf(
                HostEvents.Result.Subscribed.class,
                events.subscribe("probemod", EventKind.SERVER_STARTING, "probe.Mod", "onStarting"));

        HostEvents.Dispatch dispatch = HostRunner.fire(
                events, EventWiringTest.class.getClassLoader(), EventKind.SERVER_STARTING, "starting");

        // 单元测试的运行期 classpath 上没有 MinecraftServer（它是 compileOnly），事件对象造不出来。
        // 产品在这里的结局必须是「一个监听器都不调 + 一条带码的我方缺口」，不许递标记串或占位对象：
        // 递过去，模组第一行 event.getServer() 就崩，而崩溃栈会把这一帧指着我们。
        assertEquals(0, dispatch.delivered().size(), "荷载造不出时不许假装派发成功");
        assertEquals(0, DELIVERED.size(), "监听器一次都不许被调用——递进去的任何东西都不是它声明的那个类");
        assertEquals(0, dispatch.failures().size(), "荷载缺失不是模组缺陷");
        assertEquals(1, dispatch.incomplete().size(), "荷载造不出时必须记一条我方缺口");

        HostEvents.Incomplete gap = dispatch.incomplete().get(0);
        assertEquals(HostEvents.GAP_DISPATCH_INCOMPLETE, gap.code(),
                "缺口必须带可聚合的码，否则报表只能去 detail 里抠字符串");
        assertEquals("probemod", gap.subscription().modId());
        assertEquals(EventKind.SERVER_STARTING, gap.subscription().kind(), "缺口要指向是那一派没做到");
        assertTrue(
                gap.detail().contains("net/minecraftforge/event/server/ServerStartingEvent"),
                "缺口要说清哪一类事件造不出来，否则读的人无从下手: " + gap.detail());
        // 这条用例**不证**「监听器拿到了它声明的 Forge 类」：那需要真有服务端实例，只有实机启动能证。
        // 凭据是真实运行里的 `event dispatch kind=… payload=net.minecraftforge.event.server.…` 与
        // `event delivered … <- probe.Mod#onStarting`。
    }

    @Test
    void completeDispatchCallsTheListenerWithTheExactObjectItWasGiven() {
        DELIVERED.clear();
        Object payload = new Object();
        HostEvents events = new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Bound(DELIVERED::add));
        events.subscribe("probemod", EventKind.SERVER_STARTED, "probe.Mod", "onStarted");

        HostEvents.Dispatch dispatch = events.fire(EventKind.SERVER_STARTED, payload, true);

        assertEquals(1, dispatch.delivered().size(), "荷载完整时监听器必须真的被调用到一次");
        assertEquals(List.of(payload), DELIVERED, "监听器收到的必须是宿主原样递过去的那个对象，不是包装或副本");
        assertEquals(0, dispatch.incomplete().size(), "监听器没抛异常，就不该有「荷载不全」记录");
    }

    @Test
    void listenerFailureUnderIncompletePayloadIsOurGapNotTheModsDefect() {
        HostEvents events = new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Bound(event -> {
                    throw new NullPointerException("监听器读了服务端，但这条路径上没有服务端");
                }));
        events.subscribe("probemod", EventKind.SERVER_STARTED, "probe.Mod", "onStarted");

        // 调用方自己声明「这一派荷载不全」的那条契约：产品默认路径造不出荷载时直接 skip、不调监听器，
        // 所以「监听器在荷载不全时抛了」这一形态只能从这条重载进（今天仓内没有产品调用方，
        // 它是 HostEvents 的公开契约；是否还需要这个入参由 host/** 的归属方定，用例这边不替它删）。
        HostEvents.Dispatch incomplete = events.fire(EventKind.SERVER_STARTED, "started", false);

        assertEquals(0, incomplete.failures().size(), "荷载不全时不许把异常记成模组缺陷——那是误杀");
        assertEquals(1, incomplete.incomplete().size(), "荷载不全时必须记一条我方缺口");
        assertEquals(HostEvents.GAP_DISPATCH_INCOMPLETE, incomplete.incomplete().get(0).code(),
                "缺口必须带可聚合的码，否则报表只能去 detail 里抠字符串");
        assertEquals("probemod", incomplete.incomplete().get(0).subscription().modId());
        assertTrue(incomplete.incomplete().get(0).detail().contains("NullPointerException"),
                "缺口里必须带异常原文，便于复核是它自己炸的还是我们没给东西");
    }

    @Test
    void listenerFailureUnderCompletePayloadIsAModDefect() {
        HostEvents events = new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Bound(event -> {
                    throw new IllegalStateException("模组自己的监听器写坏了");
                }));
        events.subscribe("probemod", EventKind.SERVER_STARTED, "probe.Mod", "onStarted");

        // 荷载完整的那一次：事件对象是不是 Forge 类在这里无关紧要，这条用例判的是**归因**。
        HostEvents.Dispatch dispatch = events.fire(EventKind.SERVER_STARTED, "complete-payload", true);

        assertEquals(1, dispatch.failures().size(), "荷载完整时监听器抛异常就是模组缺陷");
        assertEquals("EVENT_DISPATCH_FAILED", dispatch.failures().get(0).code());
        assertEquals(0, dispatch.incomplete().size());
    }

    @Test
    void subscribingAParentEventSaysSoInsteadOfClaimingWeDoNotKnowIt() {
        // 订阅父类型（上游合法写法）与「我们不认识这个类型」是两种缺口，理由必须分开：
        // 前者我们认识它的每个子类，缺的是「按父类型派发」；后者我们连类型都没有。
        String parent = HostRunner.parentEventReason("net/minecraftforge/event/server/ServerLifecycleEvent")
                .orElseThrow();
        assertTrue(parent.contains("父事件类型"), "父类型的理由必须点名它是父类型：" + parent);
        assertTrue(parent.contains("不是模组写错了"), "归因必须写清是我方债：" + parent);
        assertFalse(
                parent.contains("不在宿主的规范事件身份表里"),
                "父类型不是「不在表里」——它的四个子类都在表里：" + parent);

        String unknown = HostRunner.parentEventReason("net/minecraftforge/event/level/LevelEvent$Load")
                .map(reason -> "unexpected: " + reason)
                .orElse("不在宿主的规范事件身份表里");
        assertEquals("不在宿主的规范事件身份表里", unknown, "非父类型不许借用父类型的理由");
    }

    @Test
    void unknownEventTypeIsAGapAndDuplicateIsARefusal() {
        HostEvents events = new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Unresolved("测试用：不解监听器"));

        EventScanResult scan = new EventScanResult(
                List.of(new EventSubscription(
                        EventKind.SERVER_STARTED.key(), "probe.Mod", "onStarted", "probe/Mod#onStarted()V")),
                List.of(new UnmappedEventSubscription(
                        EventRule.EVENT_TYPE,
                        EventRule.EVENT_TYPE.field(),
                        "tick(Lnet/minecraftforge/event/TickEvent$ServerTickEvent;)V",
                        "订阅的 Forge 事件类型不在宿主的规范事件身份表里",
                        "probe/Ticker")),
                true);
        EventBinder.Applied first = EventBinder.bind(events, Map.of("probemod", List.of(scan)));

        assertEquals(1, first.subscribed().size(), "认出来的那条必须真的挂上");
        assertEquals(1, first.gaps().size(), "认不出的那条必须进缺口");
        assertEquals("EVENT_UNMAPPED", first.gaps().get(0).code(), "缺口的码是已登记的能力缺口码");
        assertFalse(first.gaps().get(0).declaration().startsWith("事件订阅形态认不出"),
                "理由不许用「认不出形态」概括：形态认得，是我们没承载这个事件类型");

        EventBinder.Applied repeated = EventBinder.bind(events, Map.of("probemod", List.of(scan)));

        assertEquals(1, repeated.failures().size(), "同一模组重复登记同一条订阅是模组缺陷");
        assertEquals("EVENT_DUPLICATE_SUBSCRIPTION", repeated.failures().get(0).code());
        assertTrue(repeated.gaps().isEmpty(), "重复登记不是缺口，两栏不许混");
    }
}
