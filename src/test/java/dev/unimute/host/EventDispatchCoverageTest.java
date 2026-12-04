package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.adapt.event.EventKind;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 「记下了」与「派发过」必须是两件事：六个事件身份里只有四个在本路径上有派发点，
 * 剩下两种（玩家进出）凡是有人订阅，都要在报告里落一行写明缺协作对象的缺口。
 *
 * <p>两条方向都测：该落的落了（玩家那一档），该不落的没落（服务端那一档）——
 * 只有一条断言时，判据通常是「从没触发过的那个方向」。
 */
class EventDispatchCoverageTest {

    private static HostEvents events() {
        return new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Bound(event -> {}));
    }

    @Test
    void playerSubscriptionIsReportedAsUndispatchable() {
        HostEvents events = events();
        events.subscribe("demo", EventKind.PLAYER_JOIN, "demo.JoinListener", "onJoin");

        List<HostRunner.Gap> gaps = HostRunner.subscriptionsWithoutDispatch(events);

        assertEquals(1, gaps.size(), "玩家进出的订阅没有派发点，必须落一行缺口");
        HostRunner.Gap gap = gaps.get(0);
        assertEquals("EVENT_DISPATCH_INCOMPLETE", gap.code());
        assertEquals("demo", gap.modId());
        assertTrue(gap.declaration().contains("player:join"), "缺口行要点名是哪一个身份: " + gap.declaration());
        assertTrue(gap.declaration().contains("demo.JoinListener#onJoin"),
                "缺口行要点名是哪一条订阅: " + gap.declaration());
        assertTrue(gap.declaration().contains("玩家实例"), "缺口行要写出缺的是协作对象: " + gap.declaration());
    }

    @Test
    void serverSubscriptionIsNotReportedBecauseThisPathDispatchesIt() {
        HostEvents events = events();
        events.subscribe("demo", EventKind.SERVER_STARTED, "demo.StartedListener", "onServerStarted");

        assertTrue(HostRunner.subscriptionsWithoutDispatch(events).isEmpty(),
                "服务端生命周期在这一路径上有派发点，不许记成没派发");
    }

    @Test
    void noSubscriptionMeansNoGap() {
        assertTrue(HostRunner.subscriptionsWithoutDispatch(events()).isEmpty());
    }
}
