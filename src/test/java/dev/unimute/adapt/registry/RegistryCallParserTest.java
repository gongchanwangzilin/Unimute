package dev.unimute.adapt.registry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 注册类 API 能力白名单的可执行边界：每条支持形态一条正面用例，每个不支持形态一条反例。
 * 断言落在字段、规则编号、字段名与原始形态上，而不是「没有抛异常」。
 */
class RegistryCallParserTest {

    private static final String FILE = "Fixture.java";

    // ---------------------------------------------------------------- 正面形态

    @Test
    void itemRegistrationWithFabricItemSettings() {
        RegistryScanResult result = RegistryCallParser.scan(
                FILE,
                """
                package com.example;

                import net.fabricmc.fabric.api.item.v1.FabricItemSettings;
                import net.minecraft.item.Item;
                import net.minecraft.registry.Registries;
                import net.minecraft.registry.Registry;
                import net.minecraft.util.Identifier;

                public final class ModItems {
                    public static final Item RUBY = Registry.register(
                            Registries.ITEM,
                            new Identifier("example", "ruby"),
                            new Item(new FabricItemSettings()));
                }
                """);

        RegistryCall call = onlyCall(result);
        assertEquals("minecraft:item", call.registryKey());
        assertEquals("example:ruby", call.identifier());
        assertEquals("Item", call.className());
        assertTrue(call.sourceRef().startsWith(FILE + ":"), call.sourceRef());
    }

    @Test
    void blockItemRegistrationStaysInItemRegistry() {
        RegistryScanResult result = RegistryCallParser.scan(
                FILE,
                """
                public final class ModItems {
                    public static final Item RUBY_BLOCK_ITEM =
                            Registry.register(Registries.ITEM, new Identifier("example", "ruby_block"), new BlockItem(RUBY_BLOCK, new FabricItemSettings()));
                }
                """);

        RegistryCall call = onlyCall(result);
        assertEquals("minecraft:item", call.registryKey());
        assertEquals("BlockItem", call.className());
    }

    @Test
    void blockRegistrationWithFabricBlockSettings() {
        RegistryScanResult result = RegistryCallParser.scan(
                FILE,
                """
                public final class ModBlocks {
                    public static final Block RUBY_BLOCK = Registry.register(
                            Registries.BLOCK,
                            new Identifier("example", "ruby_block"),
                            new Block(FabricBlockSettings.create().strength(4.0f)));
                }
                """);

        RegistryCall call = onlyCall(result);
        assertEquals("minecraft:block", call.registryKey());
        assertEquals("example:ruby_block", call.identifier());
        assertEquals("Block", call.className());
    }

    @Test
    void entityTypeRegistrationWithGenericConstructor() {
        RegistryScanResult result = RegistryCallParser.scan(
                FILE,
                """
                public final class ModEntities {
                    public static final EntityType<RubyEntity> RUBY =
                            Registry.register(Registries.ENTITY_TYPE, new Identifier("example", "ruby_entity"),
                                    new EntityType<>(RubyEntity::new, SpawnGroup.CREATURE, new FabricEntityTypeSettings()));
                }
                """);

        RegistryCall call = onlyCall(result);
        assertEquals("minecraft:entity_type", call.registryKey());
        assertEquals("example:ruby_entity", call.identifier());
        assertEquals("EntityType", call.className());
    }

    @Test
    void registrationInsideStaticInitializerBlock() {
        RegistryScanResult result = RegistryCallParser.scan(
                FILE,
                """
                public final class ModItems {
                    static {
                        Registry.register(
                                Registries.ITEM,
                                new Identifier("example", "static_item"),
                                new Item(new FabricItemSettings()));
                    }
                }
                """);

        RegistryCall call = onlyCall(result);
        assertEquals("example:static_item", call.identifier());
        assertEquals("Item", call.className());
    }

    @Test
    void fullyQualifiedNamesAndSingleArgumentIdentifierOfAreNormalized() {
        RegistryScanResult result = RegistryCallParser.scan(
                FILE,
                """
                public final class ModItems {
                    static {
                        Registry.register(net.minecraft.registry.Registries.ITEM,
                                net.minecraft.util.Identifier.of("example:qualified_item"),
                                new net.minecraft.item.Item(new FabricItemSettings()));
                    }
                }
                """);

        RegistryCall call = onlyCall(result);
        assertEquals("minecraft:item", call.registryKey());
        assertEquals("example:qualified_item", call.identifier());
        assertEquals("Item", call.className());
    }

    @Test
    void staticallyImportedRegisterIsStillARegistryCall() {
        RegistryScanResult result = RegistryCallParser.scan(
                FILE,
                """
                import static net.minecraft.registry.Registry.register;

                public final class ModItems {
                    static {
                        register(Registries.ITEM, new Identifier("example", "imported_item"), new Item(new FabricItemSettings()));
                    }
                }
                """);

        RegistryCall call = onlyCall(result);
        assertEquals("example:imported_item", call.identifier());
    }

    @Test
    void registerOnOtherReceiversIsNotAFabricRegistryCall() {
        RegistryScanResult result = RegistryCallParser.scan(
                FILE,
                """
                public final class ModItems {
                    static {
                        customRegistry.register(new Identifier("example", "not_fabric"), new Item(new FabricItemSettings()));
                        register("unrelated");
                    }
                }
                """);

        assertTrue(result.complete(), () -> "unmapped: " + result.unmapped());
        assertTrue(result.calls().isEmpty());
    }

    // ---------------------------------------------------------------- 反例形态

    @Test
    void unsupportedRegistryKeyIsUnmapped() {
        UnmappedRegistryCall unmapped = onlyUnmapped(RegistryCallParser.scan(
                FILE,
                """
                public final class ModSounds {
                    static {
                        Registry.register(Registries.SOUND_EVENT, new Identifier("example", "ruby_sound"), new Item(new FabricItemSettings()));
                    }
                }
                """));

        assertEquals(RegistryRule.REGISTRY_KEY, unmapped.rule());
        assertEquals("registryKey", unmapped.field());
        assertTrue(unmapped.shape().contains("Registries.SOUND_EVENT"), unmapped.shape());
        assertTrue(unmapped.reason().contains("不在能力白名单内"), unmapped.reason());
    }

    @Test
    void registryArgumentThatIsNotAConstantIsUnmapped() {
        UnmappedRegistryCall unmapped = onlyUnmapped(RegistryCallParser.scan(
                FILE,
                """
                public final class ModItems {
                    static void bootstrap(Registry<Item> registry) {
                        Registry.register(registry, new Identifier("example", "ruby"), new Item(new FabricItemSettings()));
                    }
                }
                """));

        assertEquals(RegistryRule.REGISTRY_KEY, unmapped.rule());
        assertTrue(unmapped.shape().contains("registry"), unmapped.shape());
        assertTrue(unmapped.reason().contains("Registries.<CONSTANT>"), unmapped.reason());
    }

    @Test
    void identifierWithVariableArgumentIsUnmapped() {
        UnmappedRegistryCall unmapped = onlyUnmapped(RegistryCallParser.scan(
                FILE,
                """
                public final class ModItems {
                    static void bootstrap(String name) {
                        Registry.register(Registries.ITEM, new Identifier("example", name), new Item(new FabricItemSettings()));
                    }
                }
                """));

        assertEquals(RegistryRule.IDENTIFIER, unmapped.rule());
        assertEquals("identifier", unmapped.field());
        assertTrue(unmapped.shape().contains("new Identifier"), unmapped.shape());
        assertTrue(unmapped.reason().contains("字符串字面量"), unmapped.reason());
    }

    @Test
    void identifierWithoutNamespaceIsUnmapped() {
        UnmappedRegistryCall unmapped = onlyUnmapped(RegistryCallParser.scan(
                FILE,
                """
                public final class ModItems {
                    static {
                        Registry.register(Registries.ITEM, new Identifier("ruby"), new Item(new FabricItemSettings()));
                    }
                }
                """));

        assertEquals(RegistryRule.IDENTIFIER, unmapped.rule());
        assertTrue(unmapped.reason().contains("namespace:path"), unmapped.reason());
    }

    @Test
    void uppercaseIdentifierIsUnmapped() {
        UnmappedRegistryCall unmapped = onlyUnmapped(RegistryCallParser.scan(
                FILE,
                """
                public final class ModItems {
                    static {
                        Registry.register(Registries.ITEM, new Identifier("Example", "Ruby"), new Item(new FabricItemSettings()));
                    }
                }
                """));

        assertEquals(RegistryRule.IDENTIFIER, unmapped.rule());
        assertTrue(unmapped.reason().contains("小写"), unmapped.reason());
    }

    @Test
    void valueClassOutsideWhitelistIsUnmapped() {
        UnmappedRegistryCall unmapped = onlyUnmapped(RegistryCallParser.scan(
                FILE,
                """
                public final class ModItems {
                    static {
                        Registry.register(Registries.ITEM, new Identifier("example", "ruby_helmet"), new ArmorItem(ArmorMaterials.IRON, ArmorItem.Type.HELMET, new FabricItemSettings()));
                    }
                }
                """));

        assertEquals(RegistryRule.VALUE, unmapped.rule());
        assertEquals("value", unmapped.field());
        assertTrue(unmapped.shape().contains("new ArmorItem"), unmapped.shape());
        assertTrue(unmapped.reason().contains("ArmorItem"), unmapped.reason());
        assertTrue(unmapped.reason().contains("minecraft:item"), unmapped.reason());
    }

    @Test
    void valueNotConstructedInlineIsUnmapped() {
        UnmappedRegistryCall unmapped = onlyUnmapped(RegistryCallParser.scan(
                FILE,
                """
                public final class ModItems {
                    static final Item RUBY_ITEM = new Item(new FabricItemSettings());

                    static {
                        Registry.register(Registries.ITEM, new Identifier("example", "ruby"), RUBY_ITEM);
                    }
                }
                """));

        assertEquals(RegistryRule.VALUE, unmapped.rule());
        assertTrue(unmapped.shape().contains("RUBY_ITEM"), unmapped.shape());
        assertTrue(unmapped.reason().contains("内联 new 构造"), unmapped.reason());
    }

    @Test
    void anonymousValueClassIsUnmapped() {
        UnmappedRegistryCall unmapped = onlyUnmapped(RegistryCallParser.scan(
                FILE,
                """
                public final class ModItems {
                    static {
                        Registry.register(Registries.ITEM, new Identifier("example", "ruby"), new Item(new FabricItemSettings()) {});
                    }
                }
                """));

        assertEquals(RegistryRule.VALUE, unmapped.rule());
        assertTrue(unmapped.reason().contains("匿名类"), unmapped.reason());
    }

    @Test
    void wrongArgumentCountIsUnmapped() {
        UnmappedRegistryCall unmapped = onlyUnmapped(RegistryCallParser.scan(
                FILE,
                """
                public final class ModItems {
                    static {
                        Registry.register(Registries.ITEM, new Identifier("example", "ruby"));
                    }
                }
                """));

        assertEquals(RegistryRule.CALL_SHAPE, unmapped.rule());
        assertEquals("call", unmapped.field());
        assertTrue(unmapped.reason().contains("3 个实参"), unmapped.reason());
        assertTrue(unmapped.message().contains("RC004"), unmapped.message());
    }

    @Test
    void unparsableSourceIsUnmappedInsteadOfThrown() {
        RegistryScanResult result = RegistryCallParser.scan(FILE, "public final class Broken { void x( { } }");

        UnmappedRegistryCall unmapped = onlyUnmapped(result);
        assertEquals(RegistryRule.SOURCE_UNPARSABLE, unmapped.rule());
        assertEquals("source", unmapped.field());
        assertEquals("<source>", unmapped.shape());
        assertEquals(FILE, unmapped.sourceRef());
        assertTrue(unmapped.reason().contains("无法解析"), unmapped.reason());
    }

    // ---------------------------------------------------------------- 白名单与记录约束

    @Test
    void whitelistCoversExactlyItemsBlocksAndEntityTypes() {
        assertEquals(
                List.of("Registries.BLOCK", "Registries.ENTITY_TYPE", "Registries.ITEM"),
                List.copyOf(RegistryKind.whitelist().keySet()));
        assertEquals(Set.of("BlockItem", "Item"), RegistryKind.ITEM.valueClasses());
        assertEquals(Set.of("Block"), RegistryKind.BLOCK.valueClasses());
        assertEquals(Set.of("EntityType"), RegistryKind.ENTITY_TYPE.valueClasses());
        assertEquals(
                "minecraft:item", RegistryKind.whitelist().get("Registries.ITEM").key());
    }

    @Test
    void registryCallRejectsKeyOutsideWhitelist() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new RegistryCall("minecraft:sound_event", "example:ruby", "Item", "Fixture.java:1"));
    }

    private static RegistryCall onlyCall(RegistryScanResult result) {
        assertTrue(result.complete(), () -> "unexpected unmapped: " + result.unmapped());
        assertEquals(1, result.calls().size());
        return result.calls().get(0);
    }

    private static UnmappedRegistryCall onlyUnmapped(RegistryScanResult result) {
        assertFalse(result.complete());
        assertTrue(result.calls().isEmpty());
        assertEquals(1, result.unmapped().size(), () -> "unmapped: " + result.unmapped());
        return result.unmapped().get(0);
    }
}
