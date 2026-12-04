package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.adapt.client.ClientBinder;
import dev.unimute.adapt.client.ClientHook;
import dev.unimute.adapt.client.ClientRegistration;
import dev.unimute.adapt.client.ClientScanResult;
import dev.unimute.adapt.event.EventBinder;
import dev.unimute.adapt.event.EventKind;
import dev.unimute.adapt.event.EventScanResult;
import dev.unimute.adapt.event.EventSubscription;
import dev.unimute.adapt.registry.RegistryBinder;
import dev.unimute.adapt.registry.RegistryCall;
import dev.unimute.adapt.registry.RegistryKind;
import dev.unimute.adapt.registry.RegistryScanResult;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 适配层把扫描结果接到宿主执行面的判据：注册真的落表、事件真的挂上、客户端钩子登记得住。
 *
 * <p>每条拒绝都断言「码 + 归因」，不断言「有异常」——运行期的拒绝必须落三分法（CLS-022），
 * 而能力缺口必须与模组缺陷分开，否则会把合法模组算成坏的。
 */
class HostAdapterBindingTest {

    private static RegistryScanResult itemScan(String identifier) {
        return new RegistryScanResult(
                List.of(new RegistryCall("minecraft:item", identifier, "Item", "ModItems.java:12")), List.of());
    }

    @Test
    void registrationReallyLandsInTheHostTable() {
        HostRegistry registry = new HostRegistry();
        RegistryBinder.Applied applied =
                RegistryBinder.bind(registry, Map.of("probemod", List.of(itemScan("probemod:ruby"))));

        assertTrue(applied.clean(), applied.failures().toString());
        assertEquals(1, registry.size());
        assertTrue(
                registry.find(RegistryKind.ITEM, "probemod:ruby").isPresent(),
                "注册必须真的落在宿主物品表里，而不是只出现在扫描结果里");
        assertEquals(List.of("minecraft:item|probemod:ruby <- Item @probemod"), describe(applied));
    }

    @Test
    void duplicateInsideOneModIsAModDefect() {
        HostRegistry registry = new HostRegistry();
        RegistryBinder.Applied applied = RegistryBinder.bind(
                registry, Map.of("probemod", List.of(itemScan("probemod:ruby"), itemScan("probemod:ruby"))));

        LoadRefusal refusal = single(applied.failures());
        assertEquals("REGISTRY_DUPLICATE", refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind(), "同一个模组自己撞自己，证据在制品内部");
    }

    @Test
    void duplicateAcrossTwoModsIsAConflictWithARealWitness() {
        HostRegistry registry = new HostRegistry();
        RegistryBinder.Applied applied = RegistryBinder.bind(
                registry,
                Map.of(
                        "alpha", List.of(itemScan("shared:ruby")),
                        "beta", List.of(itemScan("shared:ruby"))));

        LoadRefusal refusal = single(applied.failures());
        assertEquals("REGISTRY_DUPLICATE", refusal.code());
        assertEquals(FailureKind.MOD_CONFLICT, refusal.kind(),
                "两个模组单独加载都不冲突、同场才撞名，才能按冲突定责");
    }

    @Test
    void illegalIdentifierAndReservedNamespaceAreModDefects() {
        HostRegistry registry = new HostRegistry();
        HostRegistry.Result bad = registry.register("probemod", RegistryKind.BLOCK, "Not An Id", "Block");
        HostRegistry.Result reserved =
                registry.register("probemod", RegistryKind.ITEM, "minecraft:ruby", "Item");

        assertEquals("REGISTRY_IDENTIFIER_INVALID", assertInstanceOf(HostRegistry.Result.Rejected.class, bad)
                .failure()
                .code());
        assertEquals("REGISTRY_NAMESPACE_RESERVED", assertInstanceOf(HostRegistry.Result.Rejected.class, reserved)
                .failure()
                .code());
    }

    @Test
    void valueClassOutsideTheWhitelistIsACapabilityGap() {
        HostRegistry registry = new HostRegistry();
        HostRegistry.Result rejected =
                registry.register("probemod", RegistryKind.BLOCK, "probemod:fancy", "FancyBlock");

        LoadRefusal refusal = assertInstanceOf(HostRegistry.Result.Rejected.class, rejected)
                .failure()
                .asRefusal();
        assertEquals("REGISTRY_VALUE_CLASS_UNSUPPORTED", refusal.code());
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(), "白名单是我们划的能力边界，不是模组的错");
    }

    /**
     * 认不出的注册调用**不许静默跳过**：不拒绝、注册表零落项，但缺口台账里必须有一行点名它。
     *
     * <p>为什么不再是拒绝：能力缺口是我们的债，口径是「缺口放行 + 响亮」（`AdaptGapNotRefusalTest` 断的是
     * 另一面：不拒绝且模组仍然绑定）。当时没有缺口通道，拒绝是唯一响亮的结局；现在响亮的方式变了、意图没变——
     * **不许静默**。两条用例各断一面，谁都不许删：只剩「有缺口」那条会退化成「永远有缺口」。
     */
    @Test
    void unmappedRegistryCallIsRecordedAsAGapAndNothingIsRegistered() {
        HostRegistry registry = new HostRegistry();
        RegistryScanResult incomplete = new RegistryScanResult(
                List.of(),
                List.of(new dev.unimute.adapt.registry.UnmappedRegistryCall(
                        dev.unimute.adapt.registry.RegistryRule.IDENTIFIER,
                        "identifier",
                        "new Identifier(name)",
                        "标识符不是字符串字面量",
                        "ModItems.java:20")));

        RegistryBinder.Applied applied = RegistryBinder.bind(registry, Map.of("probemod", List.of(incomplete)));

        assertEquals(0, registry.size(), "有未映射声明时不得部分落表");
        assertTrue(applied.failures().isEmpty(), "能力缺口不是拒绝，写成拒绝等于把我的债算成模组的罪: "
                + applied.failures());
        assertEquals(1, applied.gaps().size(), "缺口必须逐条留痕: " + applied.gaps());
        assertEquals("REGISTRY_UNMAPPED", applied.gaps().get(0).code());
        assertTrue(applied.gaps().get(0).declaration().contains("ModItems.java:20"),
                "缺口行要点名是哪一个调用（来源位置），否则复查的人无从下手: " + applied.gaps().get(0).line());
    }

    @Test
    void eventSubscriptionIsWiredAndDispatchedToTheListener() {
        List<String> seen = new java.util.ArrayList<>();
        HostEvents events = new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Bound(event -> seen.add(modId + ":" + callbackMethod + ":" + event)));
        EventBinder.Applied applied = EventBinder.bind(
                events,
                Map.of(
                        "probemod",
                        List.of(new EventScanResult(
                                List.of(new EventSubscription("player:join", "Hooks", "onJoin", "ModHooks.java:9")),
                                List.of()))));

        assertTrue(applied.clean(), applied.failures().toString());
        HostEvents.Dispatch dispatch = events.fire(EventKind.PLAYER_JOIN, "player-1");
        assertEquals(List.of(), dispatch.failures());
        assertEquals(List.of(), dispatch.unresolved(), "监听器解析得出来就必须真的调用");
        assertEquals(List.of("probemod:onJoin:player-1"), seen);
    }

    @Test
    void listenerThatThrowsIsAModDefectWhileUnresolvedListenerIsAGap() {
        HostEvents throwing = new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Bound(event -> {
                    throw new IllegalStateException("listener-boom");
                }));
        EventBinder.bind(
                throwing,
                Map.of("probemod", List.of(new EventScanResult(
                        List.of(new EventSubscription("player:join", "Hooks", "onJoin", "ModHooks.java:9")),
                        List.of()))));
        HostEvents.Dispatch failed = throwing.fire(EventKind.PLAYER_JOIN, "p");
        assertEquals("EVENT_DISPATCH_FAILED", single(failed.failures()).code());
        assertEquals(FailureKind.MOD_DEFECT, single(failed.failures()).kind());

        HostEvents unresolvedBus = new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Unresolved("测试桩：宿主还没有这条订阅的可调用对象"));
        EventBinder.bind(
                unresolvedBus,
                Map.of("probemod", List.of(new EventScanResult(
                        List.of(new EventSubscription("player:join", "Hooks", "onJoin", "ModHooks.java:9")),
                        List.of()))));
        HostEvents.Dispatch unresolved = unresolvedBus.fire(EventKind.PLAYER_JOIN, "p");
        assertEquals(List.of(), unresolved.failures(), "宿主接不上监听器不是模组缺陷，不能据此拒绝加载");
        assertEquals(1, unresolved.unresolved().size(), "缺口必须记下来，不能静默丢弃");
    }

    @Test
    void clientHooksAllowAnEmptyImplementationAndBindTickHooks() {
        ClientHooks empty = ClientHooks.headless(
                (modId, listener) -> new HostEvents.Resolution.Unresolved("测试桩：没有客户端监听器"));
        ClientBinder.Applied none = ClientBinder.bind(empty, Map.of("probemod", List.of()));
        assertTrue(none.clean(), "没有客户端声明的模组是合法的");
        assertEquals(List.of(), empty.fireTick("END_CLIENT_TICK", 0).failures());

        List<String> ticks = new java.util.ArrayList<>();
        ClientHooks hooks = ClientHooks.headless(
                (modId, listener) -> new HostEvents.Resolution.Bound(event -> ticks.add(String.valueOf(event))));
        ClientBinder.Applied applied = ClientBinder.bind(
                hooks,
                Map.of("probemod", List.of(new ClientScanResult<>(
                        List.of(new ClientRegistration(ClientHook.TICK, "END_CLIENT_TICK", "Hooks::onTick", "Client.java:5")),
                        List.of()))));

        assertTrue(applied.clean(), applied.failures().toString());
        ClientHooks.TickDispatch dispatch = hooks.fireTick("END_CLIENT_TICK", 7);
        assertEquals(1, dispatch.delivered().size());
        assertEquals(List.of("7"), toStrings(ticks));
        assertEquals(List.of(), dispatch.failures());
    }

    @Test
    void unknownClientHookPointIsACapabilityGap() {
        ClientHooks hooks = ClientHooks.headless(
                (modId, listener) -> new HostEvents.Resolution.Unresolved("测试桩：没有客户端监听器"));
        ClientHooks.Result recorded = hooks.bind("probemod", ClientHook.TICK, "MIDDLE_OF_TICK", "Hooks::onTick");

        // 用例名就是判据：不认识的锚点是**能力缺口**（我方债、放行、留痕），不是拒绝。
        // 断言曾经写成 Rejected + CLIENT_HOOK_UNSUPPORTED，那是缺口通道出现之前的形态，产品已改成 Gap。
        HostRunner.Gap gap = assertInstanceOf(ClientHooks.Result.Gap.class, recorded).gap();
        assertEquals("CLIENT_HOOK_UNSUPPORTED", gap.code());
        assertTrue(gap.declaration().contains("MIDDLE_OF_TICK"),
                "缺口行要点名是哪个锚点，否则读的人只知道「有个钩子没接上」: " + gap.line());
    }

    private static List<String> describe(RegistryBinder.Applied applied) {
        List<String> lines = new java.util.ArrayList<>();
        applied.registered()
                .forEach(registration -> lines.add(registration.kind().key() + "|" + registration.identifier()
                        + " <- " + registration.valueClass() + " @" + registration.modId()));
        return lines;
    }

    private static List<String> toStrings(List<String> values) {
        return List.copyOf(values);
    }

    private static LoadRefusal single(List<dev.unimute.host.HostFailure> failures) {
        assertEquals(1, failures.size(), "本用例只应产生一条失败记录: " + failures);
        return failures.get(0).asRefusal();
    }
}
