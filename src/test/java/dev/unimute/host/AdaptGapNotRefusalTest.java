package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.adapt.client.ClientBinder;
import dev.unimute.adapt.client.ClientRegistration;
import dev.unimute.adapt.client.ClientScanResult;
import dev.unimute.adapt.event.EventBinder;
import dev.unimute.adapt.event.EventScanResult;
import dev.unimute.adapt.event.EventSubscription;
import dev.unimute.adapt.event.UnmappedEventSubscription;
import dev.unimute.adapt.registry.RegistryBinder;
import dev.unimute.adapt.registry.RegistryRule;
import dev.unimute.adapt.registry.RegistryScanResult;
import dev.unimute.adapt.registry.UnmappedRegistryCall;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 适配层认不出的形态是**缺口**，不是拒绝。
 *
 * <p>为什么这是通用路径上最贵的一条：任何一个用了我们没认出的注册/订阅/钩子写法的模组，
 * 都会被整件拒绝，而码表里明明登记着对应的缺口码（{@code REGISTRY_UNMAPPED} / {@code EVENT_UNMAPPED} /
 * {@code CLIENT_UNMAPPED} / {@code CLIENT_HOOK_UNSUPPORTED}）。同一件事有两个结局时，适配层选了硬拒那个，
 * 报表于是归 {@code LOADER_DEFECT}，玩家以为是模组坏了。
 *
 * <p>每个适配面两条：认得出的 → 无缺口；认不出的 → 有缺口、**没有拒绝**（制品照常进计划）。
 * 只有前一条会让判据退化成「永远有缺口」，只有后一条会退化成「永远拒绝」。
 */
class AdaptGapNotRefusalTest {

    @Test
    void recognizedRegistryCallProducesNoGap() {
        HostRegistry registry = new HostRegistry();
        RegistryScanResult scan = new RegistryScanResult(
                List.of(new dev.unimute.adapt.registry.RegistryCall(
                        "minecraft:item", "probemod:probe_item", "Item", "ModItems.java:12")),
                List.of());

        RegistryBinder.Applied applied = RegistryBinder.bind(registry, Map.of("probemod", List.of(scan)));

        assertTrue(applied.gaps().isEmpty(), "认得出的注册调用不该产缺口: " + applied.gaps());
        assertTrue(applied.failures().isEmpty(), "认得出的注册调用更不该被拒: " + applied.failures());
        assertEquals(1, registry.size(), "登记必须真的落表: " + registry.size());
    }

    @Test
    void unrecognizedRegistryCallIsAGapAndTheModStillBinds() {
        HostRegistry registry = new HostRegistry();
        RegistryScanResult scan = new RegistryScanResult(
                List.of(),
                List.of(new UnmappedRegistryCall(RegistryRule.IDENTIFIER, "identifier",
                        "new Identifier(name)", "标识符不是字符串字面量", "ModItems.java:20")));

        RegistryBinder.Applied applied = RegistryBinder.bind(registry, Map.of("probemod", List.of(scan)));

        assertTrue(applied.failures().isEmpty(),
                "认不出的注册调用是适配面缺口（我方债），不许写成拒绝: " + applied.failures());
        assertEquals(1, applied.gaps().size(), "缺口必须逐条留痕: " + applied.gaps());
        HostRunner.Gap gap = applied.gaps().get(0);
        assertEquals("REGISTRY_UNMAPPED", gap.code(), "用码表里已有的缺口码: " + gap.line());
        assertEquals("probemod", gap.modId(), "缺口要归到具体制品: " + gap.line());
        assertTrue(gap.declaration().contains("ModItems.java:20"),
                "缺口要带声明原文的位置，否则复查者无从下手: " + gap.line());
    }

    @Test
    void recognizedEventSubscriptionProducesNoGap() {
        HostEvents events = new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Bound(event -> { }));
        EventScanResult scan = new EventScanResult(
                List.of(new EventSubscription("player:join", "Hooks", "onJoin", "ModHooks.java:9")),
                List.of());

        EventBinder.Applied applied = EventBinder.bind(events, Map.of("probemod", List.of(scan)));

        assertTrue(applied.gaps().isEmpty(), "认得出的订阅不该产缺口: " + applied.gaps());
        assertTrue(applied.failures().isEmpty(), "认得出的订阅更不该被拒: " + applied.failures());
        assertEquals(1, applied.subscribed().size(), "订阅必须真的挂上: " + applied.subscribed());
    }

    @Test
    void unrecognizedEventSubscriptionIsAGapNotARefusal() {
        HostEvents events = new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Bound(event -> { }));
        EventScanResult scan = new EventScanResult(
                List.of(),
                List.of(new UnmappedEventSubscription(
                        dev.unimute.adapt.event.EventRule.CALLBACK,
                        "callback",
                        "ModHooks::onJoin",
                        "回调既不是 lambda 也不是无构造实参的匿名类",
                        "ModHooks.java:14")));

        EventBinder.Applied applied = EventBinder.bind(events, Map.of("probemod", List.of(scan)));

        assertTrue(applied.failures().isEmpty(), "认不出的订阅不许被写成拒绝: " + applied.failures());
        assertEquals(1, applied.gaps().size(), "缺口必须逐条留痕: " + applied.gaps());
        assertEquals("EVENT_UNMAPPED", applied.gaps().get(0).code(), applied.gaps().get(0).line());
    }

    @Test
    void clientHookWithAKnownAnchorProducesNoGap() {
        ClientHooks hooks = ClientHooks.headless(
                (modId, listener) -> new HostEvents.Resolution.Bound(event -> { }));
        ClientScanResult<ClientRegistration> scan = new ClientScanResult<>(
                List.of(new ClientRegistration(
                        dev.unimute.adapt.client.ClientHook.TICK, "END_CLIENT_TICK", "OnTick", "ClientHooks.java:7")),
                List.of());

        ClientBinder.Applied applied = ClientBinder.bind(hooks, Map.of("probemod", List.of(scan)));

        assertTrue(applied.gaps().isEmpty(), "宿主有这个锚点就不该产缺口: " + applied.gaps());
        assertTrue(applied.failures().isEmpty(), applied.failures().toString());
        assertEquals(1, applied.bound().size(), "钩子必须真的挂上: " + applied.bound());
    }

    @Test
    void unrecognizedClientDeclarationIsAGapNotARefusal() {
        ClientHooks hooks = ClientHooks.headless(
                (modId, listener) -> new HostEvents.Resolution.Bound(event -> { }));
        ClientScanResult<ClientRegistration> scan = new ClientScanResult<>(
                List.of(),
                List.of(new dev.unimute.adapt.client.UnmappedClientDeclaration(
                        dev.unimute.adapt.client.ClientRule.POINT,
                        "point",
                        "ResourceManagerHelper.registerBuiltinResourcePack(id, () -> pack)",
                        "资源类型不在白名单内",
                        "ClientHooks.java:11")));

        ClientBinder.Applied applied = ClientBinder.bind(hooks, Map.of("probemod", List.of(scan)));

        assertTrue(applied.failures().isEmpty(),
                "认不出的客户端声明是适配面缺口，不是模组的错: " + applied.failures());
        assertEquals(1, applied.gaps().size(), "缺口必须留痕: " + applied.gaps());
        assertEquals("CLIENT_UNMAPPED", applied.gaps().get(0).code(), applied.gaps().get(0).line());
        assertTrue(applied.gaps().get(0).declaration().contains("ClientHooks.java:11"),
                "缺口要带声明原文的位置: " + applied.gaps().get(0).line());
    }
}
