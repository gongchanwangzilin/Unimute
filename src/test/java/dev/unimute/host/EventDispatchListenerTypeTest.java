package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 派发机只按类型放行，绝不把事件 checkcast 成监听器声明的类去「试一试」。
 *
 * <p>真机 A 组（车万女仆 + 附属）实测：{@code ForgeEventFactory.onPreClientTick} 投一个
 * {@code TickEvent$ClientTickEvent}，总线上有一条声明收 {@code ModConfigEvent$Loading} 的监听器，
 * 旧的探测式判据把它 checkcast 了一下，于是
 * {@code ClassCastException: TickEvent$ClientTickEvent cannot be cast to ModConfigEvent$Loading}
 * 打断客户端 tick，游戏崩溃退出（退出码 3）。上游语义里「不是我的类型」是**正常路径**：不发就是了。
 *
 * <p>两条方向都测：该跳过的跳过（且不抛）、是它声明的那个类型照常收到——只有一条断言时，
 * 判据通常是「从没触发过的那个方向」。
 */
class EventDispatchListenerTypeTest {

    /**
     * 真机的形态：同一个类里两条兄弟 lambda，一条收 {@code Loading}、一条收 {@code Reloading}。
     *
     * <p>反射读不出手上这个 lambda 实例对应其中哪一条，所以这类登记项按缺口处理（不派发、不抛）。
     * SolMaid 的 {@code com.mastermarisa.solmaid.config.Settings} 正是这两条。
     */
    static final class SiblingLambdas {

        static Consumer<ModConfigEvent.Loading> configLoading() {
            return event -> event.getConfig();
        }

        static Consumer<ModConfigEvent.Reloading> configReloading() {
            return event -> event.getConfig();
        }
    }

    /** 类自己声明了事件类型（泛型父接口写着 {@code Consumer<Loading>}）：派发照常。 */
    static final class LoadingOnly implements Consumer<ModConfigEvent.Loading> {

        private int seen;

        @Override
        public void accept(ModConfigEvent.Loading event) {
            seen++;
        }
    }

    /** 抛一次就完事的监听器：故障隔离要证明「它抛了，别人照样收到」。 */
    static final class Boom implements Consumer<TickEvent.ClientTickEvent> {

        @Override
        public void accept(TickEvent.ClientTickEvent event) {
            throw new IllegalStateException("boom");
        }
    }

    /** 排在后面那个：它必须还收到事件。 */
    static final class Ticker implements Consumer<TickEvent.ClientTickEvent> {

        private int seen;

        @Override
        public void accept(TickEvent.ClientTickEvent event) {
            seen++;
        }
    }

    @AfterEach
    void clearBus() {
        EventDispatch.strict(false);
        EventDispatch.reset();
    }

    @Test
    void aClientTickNeverReachesAConfigLoadingListener() {
        EventDispatch.registerConsumer(SiblingLambdas.configLoading(), "NORMAL");

        assertDoesNotThrow(() -> EventDispatch.post(new TickEvent.ClientTickEvent(TickEvent.Phase.START)),
                "类型不符的事件不许把 ClassCastException 抛出来——真机上它打断的是客户端 tick");
        assertEquals(0, EventDispatch.deliveredCount(), "一个监听器也不该收到这个事件");
    }

    @Test
    void aTypeThatCannotBeReadIsReportedAsAGapInsteadOfProbing() {
        java.util.List<EventDispatch.Subscriber> created =
                EventDispatch.registerConsumer(SiblingLambdas.configLoading(), "NORMAL");

        assertEquals(1, created.size());
        EventDispatch.Subscriber entry = created.get(0);
        assertTrue(entry.typeUnreadable(), "事件类型读不出的登记项要能自己说出来: " + entry.line());
        assertFalse(entry.reason().isEmpty(), "读不出类型必须落一行缺口理由，不许静默: " + entry.line());
    }

    @Test
    void theEventItDeclaresIsStillDispatched() {
        LoadingOnly listener = new LoadingOnly();
        EventDispatch.registerConsumer(listener, "NORMAL");

        EventDispatch.post(new ModConfigEvent.Loading(null));

        assertEquals(1, listener.seen, "它声明的那个类型必须照常收到");
        assertEquals(1, EventDispatch.deliveredCount());
    }

    @Test
    void aDifferentSubtypeOfTheSameFamilyIsNotDispatched() {
        LoadingOnly listener = new LoadingOnly();
        EventDispatch.registerConsumer(listener, "NORMAL");

        assertDoesNotThrow(() -> EventDispatch.post(new ModConfigEvent.Reloading(null)));
        assertEquals(0, listener.seen, "Reloading 不是 Loading，不许交给它");
        assertEquals(0, EventDispatch.deliveredCount());
    }

    @Test
    void oneListenerThrowingDoesNotStopTheNext() {
        List<String> lines = new ArrayList<>();
        EventDispatch.failureSink(lines::add);
        Ticker second = new Ticker();
        EventDispatch.registerConsumer(new Boom(), "NORMAL");
        EventDispatch.registerConsumer(second, "NORMAL");

        EventDispatch.post(new TickEvent.ClientTickEvent(TickEvent.Phase.START));

        assertEquals(1, second.seen, "前一个监听器抛了，后面的仍要收到——否则一次真机只能暴露一个缺陷");
        assertEquals(1, EventDispatch.deliveredCount());
        assertEquals(1, EventDispatch.listenerFailures().size());
        assertTrue(lines.stream().anyMatch(line -> line.contains("LISTENER_FAILED") && line.contains("boom")),
                "失败行要带码与根因，不许静默: " + lines);
        assertTrue(EventDispatch.listenerFailures().get(0).line().contains("boom"));
        assertTrue(EventDispatch.failureSummaryLine().contains("listeners=1"), EventDispatch.failureSummaryLine());
    }

    @Test
    void theSameRootCauseIsFoldedIntoOneFamily() {
        List<String> lines = new ArrayList<>();
        EventDispatch.failureSink(lines::add);
        EventDispatch.registerConsumer(new Boom(), "NORMAL");

        EventDispatch.post(new TickEvent.ClientTickEvent(TickEvent.Phase.START));
        EventDispatch.post(new TickEvent.ClientTickEvent(TickEvent.Phase.START));

        assertEquals(2, lines.size(), "每次失败一行，但第二行要写「同 #N」: " + lines);
        assertTrue(lines.get(1).contains("同 #1"), lines.get(1));
        assertEquals(1, EventDispatch.listenerFailures().size(), "同根因归一族");
        assertEquals(2, EventDispatch.listenerFailures().get(0).occurrences());
    }

    @Test
    void strictModeStopsAtTheFirstFailure() {
        EventDispatch.strict(true);
        EventDispatch.failureSink(line -> { });
        EventDispatch.registerConsumer(new Boom(), "NORMAL");

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> EventDispatch.post(new TickEvent.ClientTickEvent(TickEvent.Phase.START)));

        assertTrue(thrown.getMessage().contains("LISTENER_FAILED"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("--strict"), thrown.getMessage());
    }
}
