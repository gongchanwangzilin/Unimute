package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.adapt.client.ClientBinder;
import dev.unimute.adapt.client.ClientScanResult;
import dev.unimute.adapt.event.EventKind;
import dev.unimute.adapt.registry.RegistryKind;
import dev.unimute.failure.CapabilityGapCodes;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 产出点必须引用登记表里的常量，而不是自己写一份同值的字面量。
 *
 * <p>为什么这条要紧：同一个码两处各写一份字符串，改了一处漏了另一处，报表按码聚合就会把它算成两个码，
 * 一条真实的缺口或拒绝从统计里消失。断言的形式是「真的走一遍产品路径，拿到的码 == 常量名」——
 * 常量改了、或者产出点又退回裸串，这里当场红。
 *
 * <p>{@code MIXIN_CLASS_BYTES_ABSENT} 那一处（{@code InjectionWiring}）没有放断言：它要一份真 jar
 * （配置里声明了混合类、jar 内没有那个 .class）才能在 {@code InjectionWiring#apply} 上触发，
 * 而现成的构件用例里没有这份素材。那一处的改动是纯引用替换，产出字符串一个字节没变。
 */
class RefusalCodesComeFromTheRegistryTest {

    @Test
    void dispatchGapCodeIsTheRegisteredConstant() {
        HostEvents events = new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Bound(event -> {}));
        events.subscribe("demo", EventKind.PLAYER_JOIN, "demo.JoinListener", "onJoin");

        List<HostRunner.Gap> gaps = HostRunner.subscriptionsWithoutDispatch(events);

        assertEquals(1, gaps.size(), "玩家进出的订阅没有派发点，必须落一行缺口");
        assertEquals(CapabilityGapCodes.Code.EVENT_DISPATCH_INCOMPLETE.code(), gaps.get(0).code());
        assertEquals(CapabilityGapCodes.Code.EVENT_DISPATCH_INCOMPLETE.code(), HostEvents.GAP_DISPATCH_INCOMPLETE,
                "台账那一侧的共享常量也必须是登记表的那个值，不许另写一份同值字面量");
    }

    @Test
    void unknownEventTypeCodeIsTheRegisteredConstant() {
        HostEvents events = new HostEvents((modId, callbackClass, callbackMethod) ->
                new HostEvents.Resolution.Bound(event -> {}));

        HostEvents.Result rejected = events.subscribe("demo", null, "demo.Hook", "onJoin");

        HostEvents.Result.Rejected refusal = assertInstanceOf(HostEvents.Result.Rejected.class, rejected,
                "订阅一个不存在的事件类型必须被拒: " + rejected);
        assertEquals(CapabilityGapCodes.Code.EVENT_TYPE_UNSUPPORTED.code(),
                refusal.failure().asRefusal().code());
    }

    @Test
    void registryValueClassOutsideTheWhitelistIsTheRegisteredConstant() {
        HostRegistry registry = new HostRegistry();

        HostRegistry.Result rejected =
                registry.register("probemod", RegistryKind.BLOCK, "probemod:fancy", "FancyBlock");

        HostRegistry.Result.Rejected refusal = assertInstanceOf(HostRegistry.Result.Rejected.class, rejected,
                "值类不在白名单内必须被拒: " + rejected);
        assertEquals(CapabilityGapCodes.Code.REGISTRY_VALUE_CLASS_UNSUPPORTED.code(),
                refusal.failure().asRefusal().code());
    }

    @Test
    void clientUnmappedIsTheRegisteredConstant() {
        ClientHooks hooks = ClientHooks.headless(
                (modId, listener) -> new HostEvents.Resolution.Bound(event -> {}));
        ClientScanResult<dev.unimute.adapt.client.ClientRegistration> scan = new ClientScanResult<>(
                List.of(),
                List.of(new dev.unimute.adapt.client.UnmappedClientDeclaration(
                        dev.unimute.adapt.client.ClientRule.POINT,
                        "point",
                        "ResourceManagerHelper.registerBuiltinResourcePack(id, () -> pack)",
                        "资源类型不在白名单内",
                        "ClientHooks.java:11")));

        ClientBinder.Applied applied = ClientBinder.bind(hooks, Map.of("probemod", List.of(scan)));

        assertTrue(applied.failures().isEmpty(),
                "认不出的客户端声明是适配面缺口（我方债），不是模组的错: " + applied.failures());
        assertEquals(1, applied.gaps().size(), "缺口必须留痕: " + applied.gaps());
        assertEquals(CapabilityGapCodes.Code.CLIENT_UNMAPPED.code(), applied.gaps().get(0).code());
    }
}
