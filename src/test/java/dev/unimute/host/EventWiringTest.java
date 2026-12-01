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
    void dispatchHandsTheListenerItsOwnForgeEventClass() {
        DELIVERED.clear();
        HostEvents events = new HostEvents((modId, callbackClass, callbackMethod) ->
                typedListener(ServerStartingEvent.class));
        assertInstanceOf(
                HostEvents.Result.Subscribed.class,
                events.subscribe("probemod", EventKind.SERVER_STARTING, "probe.Mod", "onStarting"));

        HostEvents.Dispatch dispatch = HostRunner.fire(
                events, EventWiringTest.class.getClassLoader(), EventKind.SERVER_STARTING, "starting");

        assertEquals(1, dispatch.delivered().size(), "监听器必须真的被调用到一次");
        assertEquals(1, DELIVERED.size(), "监听器手里必须真的有事件对象");
        assertInstanceOf(ServerStartingEvent.class, DELIVERED.get(0));
        // 这条路径上没有服务端实例（构造事件时只能传 null），所以这次派发的荷载是不完整的——
        // 监听器因此抛异常时归我方缺口，见下一条用例。
        assertEquals(0, dispatch.incomplete().size(), "监听器没抛异常，就不该有「荷载不全」记录");
    }

    @Test
    void listenerFailureUnderIncompletePayloadIsOurGapNotTheModsDefect() {
        HostEvents events = new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Bound(event -> {
                    throw new NullPointerException("监听器读了服务端，但这条路径上没有服务端");
                }));
        events.subscribe("probemod", EventKind.SERVER_STARTED, "probe.Mod", "onStarted");

        HostEvents.Dispatch incomplete = HostRunner.fire(
                events, EventWiringTest.class.getClassLoader(), EventKind.SERVER_STARTED, "started");

        assertEquals(0, incomplete.failures().size(), "荷载不全时不许把异常记成模组缺陷——那是误杀");
        assertEquals(1, incomplete.incomplete().size(), "荷载不全时必须记一条我方缺口");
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
