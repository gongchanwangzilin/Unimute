package dev.unimute.adapt.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 事件类 API 能力白名单的可执行边界：ServerLifecycleEvents / PlayerEvents 两个类族、lambda 与匿名类
 * 两种回调写法、静态初始化块里的订阅各一条正面用例，每个不支持形态一条反例。断言落在字段、规则编号、
 * 字段名与原始形态上，而不是「没有抛异常」。
 */
class EventSubscriptionParserTest {

    private static final String FILE = "Fixture.java";

    // ---------------------------------------------------------------- 正面形态

    @Test
    void serverStartingLambdaInStaticFieldInitializer() {
        EventScanResult result = EventSubscriptionParser.scan(
                FILE,
                """
                package com.example;

                import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

                public final class ModLifecycle {
                    private static final ServerLifecycleEvents.ServerStarting STARTING =
                            ServerLifecycleEvents.SERVER_STARTING.register(server -> {});
                }
                """);

        EventSubscription subscription = onlySubscription(result);
        assertEquals("server_lifecycle:server_starting", subscription.eventType());
        assertEquals("ModLifecycle", subscription.callbackClass());
        assertEquals("<clinit>", subscription.callbackMethod());
        assertTrue(subscription.sourceRef().startsWith(FILE + ":"), subscription.sourceRef());
    }

    @Test
    void playerJoinLambdaInsideOnInitialize() {
        EventScanResult result = EventSubscriptionParser.scan(
                FILE,
                """
                package com.example;

                import net.fabricmc.fabric.api.event.player.PlayerEvents;

                public final class ExampleMod {
                    public void onInitialize() {
                        PlayerEvents.JOIN.register(player -> System.out.println(player.getUuid()));
                    }
                }
                """);

        EventSubscription subscription = onlySubscription(result);
        assertEquals("player:join", subscription.eventType());
        assertEquals("ExampleMod", subscription.callbackClass());
        assertEquals("onInitialize", subscription.callbackMethod());
    }

    @Test
    void registrationInsideStaticInitializerBlock() {
        EventScanResult result = EventSubscriptionParser.scan(
                FILE,
                """
                public final class ModLifecycle {
                    static {
                        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {});
                    }
                }
                """);

        EventSubscription subscription = onlySubscription(result);
        assertEquals("server_lifecycle:server_stopped", subscription.eventType());
        assertEquals("ModLifecycle", subscription.callbackClass());
        assertEquals("<clinit>", subscription.callbackMethod());
    }

    @Test
    void anonymousClassCallback() {
        EventScanResult result = EventSubscriptionParser.scan(
                FILE,
                """
                public final class ModLifecycle {
                    static {
                        ServerLifecycleEvents.SERVER_STARTED.register(new ServerLifecycleEvents.ServerStarted() {
                            @Override
                            public void onServerStarted(MinecraftServer server) {
                            }
                        });
                    }
                }
                """);

        EventSubscription subscription = onlySubscription(result);
        assertEquals("server_lifecycle:server_started", subscription.eventType());
        assertEquals("ServerStarted", subscription.callbackClass());
        assertEquals("onServerStarted", subscription.callbackMethod());
    }

    @Test
    void staticallyImportedConstantIsStillASubscription() {
        EventScanResult result = EventSubscriptionParser.scan(
                FILE,
                """
                import static net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTING;

                public final class ModLifecycle {
                    void bootstrap() {
                        SERVER_STARTING.register(server -> {});
                    }
                }
                """);

        EventSubscription subscription = onlySubscription(result);
        assertEquals("server_lifecycle:server_starting", subscription.eventType());
        assertEquals("ModLifecycle", subscription.callbackClass());
        assertEquals("bootstrap", subscription.callbackMethod());
    }

    @Test
    void wildcardStaticImportResolvesListenerConstant() {
        EventScanResult result = EventSubscriptionParser.scan(
                FILE,
                """
                import static net.fabricmc.fabric.api.event.player.PlayerEvents.*;

                public final class ModLifecycle {
                    void bootstrap() {
                        LEAVE.register(player -> {});
                    }
                }
                """);

        EventSubscription subscription = onlySubscription(result);
        assertEquals("player:leave", subscription.eventType());
        assertEquals("bootstrap", subscription.callbackMethod());
    }

    @Test
    void fullyQualifiedConstantAndInterfaceAreNormalized() {
        EventScanResult result = EventSubscriptionParser.scan(
                FILE,
                """
                public final class ModLifecycle {
                    void bootstrap() {
                        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING
                                .register(new net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.ServerStopping() {
                                    @Override
                                    public void onServerStopping(MinecraftServer server) {
                                    }
                                });
                    }
                }
                """);

        EventSubscription subscription = onlySubscription(result);
        assertEquals("server_lifecycle:server_stopping", subscription.eventType());
        assertEquals("ServerStopping", subscription.callbackClass());
        assertEquals("onServerStopping", subscription.callbackMethod());
    }

    @Test
    void registerOnOtherReceiversIsNotAnEventSubscription() {
        EventScanResult result = EventSubscriptionParser.scan(
                FILE,
                """
                public final class ModLifecycle {
                    void bootstrap(Object listener) {
                        customRegistry.register(listener);
                        builder.register(listener);
                        register("unrelated");
                    }
                }
                """);

        assertTrue(result.complete(), () -> "unmapped: " + result.unmapped());
        assertTrue(result.subscriptions().isEmpty());
    }

    // ---------------------------------------------------------------- 反例形态

    @Test
    void unsupportedEventClassIsUnmapped() {
        UnmappedEventSubscription unmapped = onlyUnmapped(EventSubscriptionParser.scan(
                FILE,
                """
                public final class ModLifecycle {
                    void bootstrap() {
                        ServerTickEvents.END_SERVER_TICK.register(server -> {});
                    }
                }
                """));

        assertEquals(EventRule.EVENT_TYPE, unmapped.rule());
        assertEquals("eventType", unmapped.field());
        assertTrue(unmapped.shape().contains("ServerTickEvents.END_SERVER_TICK"), unmapped.shape());
        assertTrue(unmapped.reason().contains("不在能力白名单内"), unmapped.reason());
    }

    @Test
    void unlistedConstantOfCoveredClassIsUnmapped() {
        UnmappedEventSubscription unmapped = onlyUnmapped(EventSubscriptionParser.scan(
                FILE,
                """
                public final class ModLifecycle {
                    void bootstrap() {
                        PlayerEvents.RESPAWN.register(player -> {});
                    }
                }
                """));

        assertEquals(EventRule.EVENT_TYPE, unmapped.rule());
        assertTrue(unmapped.reason().contains("PlayerEvents.RESPAWN"), unmapped.reason());
        assertTrue(unmapped.reason().contains("PlayerEvents.JOIN"), unmapped.reason());
    }

    @Test
    void methodReferenceCallbackIsUnmapped() {
        UnmappedEventSubscription unmapped = onlyUnmapped(EventSubscriptionParser.scan(
                FILE,
                """
                public final class ModLifecycle {
                    void onStarting(MinecraftServer server) {
                    }

                    void bootstrap() {
                        ServerLifecycleEvents.SERVER_STARTING.register(this::onStarting);
                    }
                }
                """));

        assertEquals(EventRule.CALLBACK, unmapped.rule());
        assertEquals("callback", unmapped.field());
        assertTrue(unmapped.shape().contains("this::onStarting"), unmapped.shape());
        assertTrue(unmapped.reason().contains("lambda 或不带构造实参的匿名类"), unmapped.reason());
    }

    @Test
    void wrongArgumentCountIsUnmapped() {
        UnmappedEventSubscription unmapped = onlyUnmapped(EventSubscriptionParser.scan(
                FILE,
                """
                public final class ModLifecycle {
                    void bootstrap() {
                        ServerLifecycleEvents.SERVER_STARTING.register();
                    }
                }
                """));

        assertEquals(EventRule.CALL_SHAPE, unmapped.rule());
        assertEquals("call", unmapped.field());
        assertTrue(unmapped.reason().contains("1 个回调实参"), unmapped.reason());
        assertTrue(unmapped.message().contains("EV002"), unmapped.message());
    }

    @Test
    void anonymousClassWithWrongMethodIsUnmapped() {
        UnmappedEventSubscription unmapped = onlyUnmapped(EventSubscriptionParser.scan(
                FILE,
                """
                public final class ModLifecycle {
                    void bootstrap() {
                        ServerLifecycleEvents.SERVER_STARTED.register(new ServerLifecycleEvents.ServerStarted() {
                            public void onTick(MinecraftServer server) {
                            }
                        });
                    }
                }
                """));

        assertEquals(EventRule.CALLBACK_METHOD, unmapped.rule());
        assertEquals("callbackMethod", unmapped.field());
        assertTrue(unmapped.reason().contains("onTick"), unmapped.reason());
        assertTrue(unmapped.reason().contains("onServerStarted"), unmapped.reason());
    }

    @Test
    void anonymousClassWithConstructorArgumentsIsUnmapped() {
        UnmappedEventSubscription unmapped = onlyUnmapped(EventSubscriptionParser.scan(
                FILE,
                """
                public final class ModLifecycle {
                    void bootstrap(boolean enabled) {
                        ServerLifecycleEvents.SERVER_STARTED.register(new ServerLifecycleEvents.ServerStarted(enabled) {
                            public void onServerStarted(MinecraftServer server) {
                            }
                        });
                    }
                }
                """));

        assertEquals(EventRule.CALLBACK, unmapped.rule());
        assertTrue(unmapped.shape().contains("new ServerLifecycleEvents.ServerStarted(enabled)"), unmapped.shape());
        assertTrue(unmapped.reason().contains("构造实参"), unmapped.reason());
    }

    @Test
    void lambdaWithWrongParameterCountIsUnmapped() {
        UnmappedEventSubscription unmapped = onlyUnmapped(EventSubscriptionParser.scan(
                FILE,
                """
                public final class ModLifecycle {
                    void bootstrap() {
                        ServerLifecycleEvents.SERVER_STARTING.register(() -> {});
                    }
                }
                """));

        assertEquals(EventRule.CALLBACK_METHOD, unmapped.rule());
        assertTrue(unmapped.reason().contains("1 个形参"), unmapped.reason());
        assertTrue(unmapped.reason().contains("实际为 0 个"), unmapped.reason());
    }

    @Test
    void unparsableSourceIsUnmappedInsteadOfThrown() {
        EventScanResult result = EventSubscriptionParser.scan(FILE, "public final class Broken { void x( { } }");

        UnmappedEventSubscription unmapped = onlyUnmapped(result);
        assertEquals(EventRule.SOURCE_UNPARSABLE, unmapped.rule());
        assertEquals("source", unmapped.field());
        assertEquals("<source>", unmapped.shape());
        assertEquals(FILE, unmapped.sourceRef());
        assertTrue(unmapped.reason().contains("无法解析"), unmapped.reason());
    }

    // ---------------------------------------------------------------- 白名单与记录约束

    @Test
    void whitelistCoversServerLifecycleAndPlayerEvents() {
        assertEquals(
                List.of(
                        "PlayerEvents.JOIN",
                        "PlayerEvents.LEAVE",
                        "ServerLifecycleEvents.SERVER_STARTED",
                        "ServerLifecycleEvents.SERVER_STARTING",
                        "ServerLifecycleEvents.SERVER_STOPPED",
                        "ServerLifecycleEvents.SERVER_STOPPING"),
                List.copyOf(EventKind.whitelist().keySet()));
        assertEquals(
                "server_lifecycle:server_starting",
                EventKind.whitelist().get("ServerLifecycleEvents.SERVER_STARTING").key());
        assertEquals("onServerStarting", EventKind.whitelist().get("ServerLifecycleEvents.SERVER_STARTING").callbackMethod());
        assertEquals("player:join", EventKind.PLAYER_JOIN.key());
    }

    @Test
    void eventSubscriptionRejectsTypeOutsideWhitelist() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new EventSubscription("server_lifecycle:unknown", "ModLifecycle", "bootstrap", "Fixture.java:1"));
    }

    private static EventSubscription onlySubscription(EventScanResult result) {
        assertTrue(result.complete(), () -> "unexpected unmapped: " + result.unmapped());
        assertEquals(1, result.subscriptions().size());
        return result.subscriptions().get(0);
    }

    private static UnmappedEventSubscription onlyUnmapped(EventScanResult result) {
        assertFalse(result.complete());
        assertTrue(result.subscriptions().isEmpty());
        assertEquals(1, result.unmapped().size(), () -> "unmapped: " + result.unmapped());
        return result.unmapped().get(0);
    }
}
