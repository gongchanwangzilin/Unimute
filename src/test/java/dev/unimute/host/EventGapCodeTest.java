package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.adapt.event.EventKind;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 派发台账里的缺口行必须带码，而且那个码与缺口台账是同一个常量。
 *
 * <p>为什么这条要有用例：同一个事实在两条通道各记一次时，只要有一处把可聚合的那半（码）丢掉，
 * 报表按码汇总就对不上；读者只能去 {@code detail} 里抠字符串，而抠字符串等于把行文变成契约。
 *
 * <p>两个方向都判——只有「该有码的时候有码」会漏掉「不该有缺口的时候冒出一条」：
 * <ul>
 *   <li>荷载构造不出、整场派发被跳过 → {@code incomplete()} 每条都带 {@link HostEvents#GAP_DISPATCH_INCOMPLETE}，
 *       且 {@code delivered()} 为空（我们一个监听器都没调）；</li>
 *   <li>荷载完整 → {@code incomplete()} 为空（解析不到监听器只进 {@code unresolved}）。</li>
 * </ul>
 */
class EventGapCodeTest {

    /** 夹具与 {@code EventWiringTest} 同一形状：解析器由用例自己给，不另造第二套。 */
    private static HostEvents events() {
        return new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Unresolved("本用例不需要真监听器"));
    }

    @Test
    void skippedDispatchCarriesTheLedgerCodeAndDeliversNothing() {
        HostEvents events = events();
        events.subscribe("probemod", EventKind.SERVER_STARTING, "com.example.Hooks", "onStarting");

        HostEvents.Dispatch dispatch = events.skip(EventKind.SERVER_STARTING, "荷载构造不出（测试）");

        assertEquals(List.of(), dispatch.delivered(), "构造不出事件对象时不许把标记串递给监听器");
        assertEquals(1, dispatch.incomplete().size(), "被跳过的那个订阅要记一条缺口");
        assertEquals(HostEvents.GAP_DISPATCH_INCOMPLETE, dispatch.incomplete().get(0).code(),
                "缺口行的码必须与台账同一个常量，不许在产出点写字面量");
        assertTrue(dispatch.incomplete().get(0).detail().contains("荷载构造不出"),
                "人读的原文要保留：" + dispatch.incomplete().get(0).detail());
    }

    @Test
    void completeDispatchProducesNoIncompleteRows() {
        HostEvents events = events();
        events.subscribe("probemod", EventKind.SERVER_STARTING, "com.example.Hooks", "onStarting");

        HostEvents.Dispatch dispatch = events.fire(EventKind.SERVER_STARTING, new Object());

        assertEquals(List.of(), dispatch.incomplete(),
                "荷载完整时 listener 解析不到只会进 unresolved，不该冒出缺口行");
    }
}
