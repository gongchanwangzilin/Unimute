package dev.unimute.adapt.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 客户端资源适配层的可执行边界：入口点、客户端侧注册、简单模型声明各一条最小正面用例，
 * 每类解析不了的形态各一条反例。断言落在字段、规则编号、字段名与规范化描述上，
 * 而不是「没有抛异常」。
 */
class ClientAdapterTest {

    // ---------------------------------------------------------------- 入口点

    @Test
    void clientInitializerBecomesClientInitEntrypoint() {
        ClientScanResult<ClientEntrypoint> result = ClientEntrypointParser.scan(
                "ExampleClient.java",
                """
                package com.example.client;

                import net.fabricmc.api.ClientModInitializer;

                public final class ExampleClient implements ClientModInitializer {
                    @Override
                    public void onInitializeClient() {
                        ClientTickEvents.END_CLIENT_TICK.register(client -> {});
                    }
                }
                """);

        ClientEntrypoint entrypoint = onlyMapped(result);
        assertEquals("com.example.client.ExampleClient", entrypoint.className());
        assertEquals("onInitializeClient", entrypoint.methodName());
        assertEquals("()V", entrypoint.descriptor());
        assertEquals("net.fabricmc.api.ClientModInitializer", entrypoint.sourceInterface());
        assertEquals(
                "CLIENT_INIT com.example.client.ExampleClient.onInitializeClient()V", entrypoint.description());
        assertTrue(entrypoint.sourceRef().startsWith("ExampleClient.java:"), entrypoint.sourceRef());
    }

    @Test
    void entrypointWithoutClientInitMethodIsUnmapped() {
        UnmappedClientDeclaration unmapped = onlyUnmapped(ClientEntrypointParser.scan(
                "BrokenClient.java",
                """
                public final class BrokenClient implements net.fabricmc.api.ClientModInitializer {
                    public void onInitializeClient(int mode) {}
                }
                """));

        assertEquals(ClientRule.ENTRYPOINT, unmapped.rule());
        assertEquals("entrypoint", unmapped.field());
        assertTrue(unmapped.shape().contains("class BrokenClient"), unmapped.shape());
        assertTrue(unmapped.reason().contains("onInitializeClient"), unmapped.reason());
        assertTrue(unmapped.message().contains("CR001"), unmapped.message());
    }

    @Test
    void nestedClientInitializerIsUnmapped() {
        UnmappedClientDeclaration unmapped = onlyUnmapped(ClientEntrypointParser.scan(
                "Outer.java",
                """
                public final class Outer {
                    static final class NestedClient implements net.fabricmc.api.ClientModInitializer {
                        @Override
                        public void onInitializeClient() {}
                    }
                }
                """));

        assertEquals(ClientRule.ENTRYPOINT, unmapped.rule());
        assertTrue(unmapped.reason().contains("顶层类"), unmapped.reason());
    }

    // ---------------------------------------------------------------- 客户端侧注册

    @Test
    void clientResourceReloadListenerIsNormalized() {
        ClientScanResult<ClientRegistration> result = ClientRegistrationParser.scan(
                "ExampleClient.java",
                """
                import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
                import net.minecraft.resource.ResourceType;

                public final class ExampleClient {
                    static void bootstrap() {
                        ResourceManagerHelper.get(ResourceType.CLIENT_RESOURCES)
                                .registerReloadListener(new RubyReloadListener());
                    }
                }
                """);

        ClientRegistration registration = onlyMapped(result);
        assertEquals(ClientHook.RESOURCE_RELOAD, registration.hook());
        assertEquals("CLIENT_RESOURCES", registration.point());
        assertEquals("RubyReloadListener", registration.listener());
        assertEquals("resource_reload CLIENT_RESOURCES <- RubyReloadListener", registration.description());
        assertTrue(registration.sourceRef().startsWith("ExampleClient.java:"), registration.sourceRef());
    }

    @Test
    void clientTickEventRegistrationIsNormalized() {
        ClientScanResult<ClientRegistration> result = ClientRegistrationParser.scan(
                "ExampleClient.java",
                """
                import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

                public final class ExampleClient {
                    static void bootstrap() {
                        ClientTickEvents.END_CLIENT_TICK.register(client -> client.world.tick());
                    }
                }
                """);

        ClientRegistration registration = onlyMapped(result);
        assertEquals(ClientHook.TICK, registration.hook());
        assertEquals("END_CLIENT_TICK", registration.point());
        assertEquals("lambda/1", registration.listener());
        assertEquals("tick END_CLIENT_TICK <- lambda/1", registration.description());
    }

    @Test
    void serverResourceTypeIsUnmapped() {
        UnmappedClientDeclaration unmapped = onlyUnmapped(ClientRegistrationParser.scan(
                "ExampleClient.java",
                """
                public final class ExampleClient {
                    static void bootstrap() {
                        ResourceManagerHelper.get(ResourceType.SERVER_DATA).registerReloadListener(new DataListener());
                    }
                }
                """));

        assertEquals(ClientRule.POINT, unmapped.rule());
        assertEquals("point", unmapped.field());
        assertTrue(unmapped.shape().contains("ResourceType.SERVER_DATA"), unmapped.shape());
        assertTrue(unmapped.reason().contains("SERVER_DATA"), unmapped.reason());
        assertTrue(unmapped.reason().contains("CLIENT_RESOURCES"), unmapped.reason());
    }

    @Test
    void unknownTickPhaseIsUnmapped() {
        UnmappedClientDeclaration unmapped = onlyUnmapped(ClientRegistrationParser.scan(
                "ExampleClient.java",
                """
                public final class ExampleClient {
                    static void bootstrap() {
                        ClientTickEvents.CLIENT_STARTED.register(client -> {});
                    }
                }
                """));

        assertEquals(ClientRule.POINT, unmapped.rule());
        assertTrue(unmapped.reason().contains("CLIENT_STARTED"), unmapped.reason());
        assertTrue(unmapped.message().contains("CR003"), unmapped.message());
    }

    @Test
    void listenerThatIsNotStaticallyDescribableIsUnmapped() {
        UnmappedClientDeclaration unmapped = onlyUnmapped(ClientRegistrationParser.scan(
                "ExampleClient.java",
                """
                public final class ExampleClient {
                    static void bootstrap() {
                        ClientTickEvents.END_CLIENT_TICK.register(createListener());
                    }
                }
                """));

        assertEquals(ClientRule.LISTENER, unmapped.rule());
        assertEquals("listener", unmapped.field());
        assertTrue(unmapped.shape().contains("createListener()"), unmapped.shape());
        assertTrue(unmapped.reason().contains("lambda"), unmapped.reason());
    }

    @Test
    void unrelatedRegisterCallsAreNotClientRegistrations() {
        ClientScanResult<ClientRegistration> result = ClientRegistrationParser.scan(
                "ExampleClient.java",
                """
                public final class ExampleClient {
                    static void bootstrap() {
                        MyEvents.END_CLIENT_TICK.register(client -> {});
                        helper.registerReloadListener(new RubyReloadListener());
                    }
                }
                """);

        assertTrue(result.complete(), () -> "unmapped: " + result.unmapped());
        assertTrue(result.mapped().isEmpty());
    }

    // ---------------------------------------------------------------- 简单模型

    @Test
    void simpleModelDeclarationIsNormalized() {
        ClientScanResult<ModelDeclaration> result = SimpleModelParser.scan(
                "assets/example/models/item/ruby.json",
                "assets/example/models/item/ruby.json",
                """
                {
                  "parent": "block/cube_all",
                  "textures": {
                    "0": "example:block/ruby",
                    "particle": "#0"
                  }
                }
                """);

        ModelDeclaration model = onlyMapped(result);
        assertEquals("example:item/ruby", model.identifier());
        assertEquals("minecraft:block/cube_all", model.parent());
        assertEquals(Map.of("0", "example:block/ruby", "particle", "#0"), model.textures());
        assertEquals(
                "model example:item/ruby parent=minecraft:block/cube_all textures={0=example:block/ruby,particle=#0}",
                model.description());
    }

    @Test
    void modelWithElementsIsUnmapped() {
        UnmappedClientDeclaration unmapped = onlyUnmapped(SimpleModelParser.scan(
                "assets/example/models/block/ruby.json",
                "assets/example/models/block/ruby.json",
                """
                {
                  "parent": "block/cube_all",
                  "elements": []
                }
                """));

        assertEquals(ClientRule.MODEL, unmapped.rule());
        assertEquals("model", unmapped.field());
        assertTrue(unmapped.reason().contains("elements"), unmapped.reason());
        assertTrue(unmapped.message().contains("CR005"), unmapped.message());
    }

    @Test
    void modelWithoutParentIsUnmapped() {
        UnmappedClientDeclaration unmapped = onlyUnmapped(SimpleModelParser.scan(
                "assets/example/models/item/ruby.json",
                "assets/example/models/item/ruby.json",
                """
                {"textures": {"0": "example:block/ruby"}}
                """));

        assertEquals(ClientRule.MODEL, unmapped.rule());
        assertEquals("parent", unmapped.field());
        assertTrue(unmapped.reason().contains("parent"), unmapped.reason());
    }

    @Test
    void modelOutsideAssetsModelsPathIsUnmapped() {
        UnmappedClientDeclaration unmapped = onlyUnmapped(SimpleModelParser.scan(
                "example/models/ruby.json",
                "example/models/ruby.json",
                """
                {"parent": "minecraft:block/cube_all"}
                """));

        assertEquals(ClientRule.MODEL, unmapped.rule());
        assertEquals("identifier", unmapped.field());
        assertTrue(unmapped.reason().contains("assets/<namespace>/models/<path>.json"), unmapped.reason());
    }

    @Test
    void unparsableModelJsonIsUnmappedInsteadOfThrown() {
        ClientScanResult<ModelDeclaration> result = SimpleModelParser.scan(
                "assets/example/models/item/ruby.json",
                "assets/example/models/item/ruby.json",
                "{\"parent\": ");

        UnmappedClientDeclaration unmapped = onlyUnmapped(result);
        assertEquals(ClientRule.SOURCE_UNPARSABLE, unmapped.rule());
        assertEquals("source", unmapped.field());
        assertTrue(unmapped.reason().contains("无法解析"), unmapped.reason());
    }

    @Test
    void unparsableSourceIsUnmappedInsteadOfThrown() {
        ClientScanResult<ClientEntrypoint> result =
                ClientEntrypointParser.scan("Broken.java", "public final class Broken { void x( { } }");

        UnmappedClientDeclaration unmapped = onlyUnmapped(result);
        assertEquals(ClientRule.SOURCE_UNPARSABLE, unmapped.rule());
        assertEquals("<source>", unmapped.shape());
        assertTrue(unmapped.reason().contains("无法解析"), unmapped.reason());
    }

    // ---------------------------------------------------------------- 记录约束

    @Test
    void registrationRejectsPointFromAnotherHook() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new ClientRegistration(
                        ClientHook.RESOURCE_RELOAD, "END_CLIENT_TICK", "lambda/1", "ExampleClient.java:1"));
    }

    @Test
    void entrypointRejectsUnnormalizedMethodName() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new ClientEntrypoint(
                        "com.example.Client",
                        "initialize",
                        "()V",
                        ClientEntrypoint.SOURCE_INTERFACE,
                        "Client.java:1"));
    }

    private static <T> T onlyMapped(ClientScanResult<T> result) {
        assertTrue(result.complete(), () -> "unexpected unmapped: " + result.unmapped());
        assertEquals(1, result.mapped().size());
        return result.mapped().get(0);
    }

    private static <T> UnmappedClientDeclaration onlyUnmapped(ClientScanResult<T> result) {
        assertFalse(result.complete());
        assertTrue(result.mapped().isEmpty());
        assertEquals(1, result.unmapped().size(), () -> "unmapped: " + result.unmapped());
        return result.unmapped().get(0);
    }

    @Test
    void hookWhitelistIsExactlyResourceReloadAndTick() {
        assertEquals(List.of("resource_reload", "tick"), List.copyOf(ClientHook.byKey().keySet()));
        assertEquals(List.of("CLIENT_RESOURCES"), ClientHook.RESOURCE_RELOAD.points());
        assertEquals(List.of("END_CLIENT_TICK", "START_CLIENT_TICK"), ClientHook.TICK.points());
    }
}
