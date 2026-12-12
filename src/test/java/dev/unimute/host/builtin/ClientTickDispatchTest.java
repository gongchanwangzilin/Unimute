package dev.unimute.host.builtin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.adapt.client.ClientHook;
import dev.unimute.host.ClientHooks;
import dev.unimute.host.HostBridge;
import dev.unimute.host.HostEvents;
import dev.unimute.host.HostRegistry;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 产品路径上真的派发客户端 tick，并且每次派发都留一行可核对的自证。
 *
 * <h2>修的是什么</h2>
 *
 * <p>{@code ClientHooks#fireTick} 一度只在无游戏的命令行路径里被调用：产品接缝
 * {@code HostLauncher#bindInGame} 把钩子表装上了，模组的 {@code ClientTickEvents.START_CLIENT_TICK}
 * 也登记成功了，但<b>没有任何一行代码在游戏里派发</b>。模组的 tick 回调在真游戏里永不触发，
 * 日志里也没有一行说明——「注册成功了、永远不会被调用」是最贵的一类静默。
 *
 * <h2>两条用例</h2>
 *
 * <ol>
 *   <li>正例：派发真的调到了登记过的监听器，上下文原样传过去，自证行写出
 *       {@code client-tick … dispatched=1 hooks=1}，宿主台账里也落了派发证据；</li>
 *   <li>反例：派发 {@code START_CLIENT_TICK} 不许碰到 {@code END_CLIENT_TICK} 的监听器——
 *       锚点混在一起就等于替模组改了「哪一刻算开始」，而症状是它按错的前提走分支。</li>
 * </ol>
 */
class ClientTickDispatchTest {

    @AfterEach
    void clearBridge() {
        HostBridge.reset();
        ClientTickDispatch.resetEvidence();
    }

    @Test
    void dispatchCallsTheRegisteredTickListenerAndPrintsItsOwnEvidence() {
        List<Object> seen = new ArrayList<>();
        ClientHooks hooks = ClientHooks.headless(
                (modId, listener) -> new HostEvents.Resolution.Bound(seen::add));
        List<String> tickLines = new ArrayList<>();
        HostBridge.install(
                new HostRegistry(),
                new HostEvents((modId, callbackClass, callbackMethod) ->
                        new HostEvents.Resolution.Unresolved("测试桩：这次不涉及事件订阅")),
                hooks,
                new ArrayList<>(),
                new ArrayList<>(),
                tickLines);
        assertInstanceOf(
                ClientHooks.Result.Bound.class,
                hooks.bind("probemod", ClientHook.TICK, ClientTickDispatch.START, "Probe::onStartTick"),
                "前置事实：钩子先得登记上，否则派发 0 条说明不了任何事");

        String printed = capture(() -> ClientTickDispatch.dispatch(ClientTickDispatch.START, "tick-context"));

        assertEquals(List.of("tick-context"), seen, "监听器必须真的被调用，且上下文原样传过去");
        assertTrue(printed.contains("client-tick point=START_CLIENT_TICK dispatched=1 hooks=1"),
                "首次派发必须打一行可核对的自证: " + printed);
        assertTrue(tickLines.stream().anyMatch(line -> line.startsWith("tick fired point=START_CLIENT_TICK")),
                "宿主台账里也要有派发证据（报告与 Mods 屏读的是它）: " + tickLines);
    }

    @Test
    void startTickDoesNotFireTheEndTickListener() {
        List<Object> started = new ArrayList<>();
        List<Object> ended = new ArrayList<>();
        ClientHooks hooks = ClientHooks.headless((modId, listener) -> new HostEvents.Resolution.Bound(
                event -> ("Probe::onStartTick".equals(listener) ? started : ended).add(event)));
        HostBridge.install(
                new HostRegistry(),
                new HostEvents((modId, callbackClass, callbackMethod) ->
                        new HostEvents.Resolution.Unresolved("测试桩：这次不涉及事件订阅")),
                hooks,
                new ArrayList<>(),
                new ArrayList<>(),
                new ArrayList<>());
        hooks.bind("probemod", ClientHook.TICK, ClientTickDispatch.START, "Probe::onStartTick");
        hooks.bind("probemod", ClientHook.TICK, ClientTickDispatch.END, "Probe::onEndTick");

        capture(() -> ClientTickDispatch.dispatch(ClientTickDispatch.START, "tick-context"));

        assertEquals(1, started.size(), "开始钩子被调到一次");
        assertEquals(List.of(), ended, "开始那一刻不许调结束钩子——两个锚点混用等于替模组改了时序");
    }

    /** 把这一段的 stdout 收下来（自证行就在里面），跑完原样还原。 */
    private static String capture(Runnable action) {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
            action.run();
        } finally {
            System.setOut(original);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }
}
