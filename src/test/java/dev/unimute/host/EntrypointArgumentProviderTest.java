package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 运行时提供方契约的形状：声明源唯一、实参按描述符顺序、清单外的类型与缺失的来源都必须是响亮的失败。
 */
class EntrypointArgumentProviderTest {

    private static final String DIST = "net/neoforged/api/distmarker/Dist";
    private static final String TWO_ARGS = "(Lnet/neoforged/bus/api/IEventBus;Lnet/neoforged/fml/ModContainer;)V";

    @Test
    void declarationSourceIsTheSingleSuppliedTypesTable() {
        NeoForgeEntrypointArguments provider = NeoForgeEntrypointArguments.declared();

        assertEquals(Set.of(NeoForgeEntrypointArguments.EVENT_BUS, NeoForgeEntrypointArguments.MOD_CONTAINER),
                provider.suppliedTypes());
        assertEquals(provider.suppliedTypes(), NeoForgeEntrypointArguments.SUPPLIED_TYPES,
                "实例的声明必须就是常量表本身，不能是它的副本之外的第三份清单");
        assertTrue(provider.supplies(NeoForgeEntrypointArguments.EVENT_BUS));
        assertFalse(provider.supplies(DIST));
        assertFalse(provider.supplies(null));
    }

    @Test
    void argumentsFollowTheDescriptorOrderAndStayScopedToTheirModClass() {
        NeoForgeEntrypointArguments provider = NeoForgeEntrypointArguments.declared()
                .with(NeoForgeEntrypointArguments.EVENT_BUS, owner -> "bus:" + owner)
                .with(NeoForgeEntrypointArguments.MOD_CONTAINER, owner -> "container:" + owner);

        assertArrayEquals(
                new Object[] {"bus:com.example.neoforge.NeoExampleMod", "container:com.example.neoforge.NeoExampleMod"},
                provider.argumentsFor("com.example.neoforge.NeoExampleMod", TWO_ARGS),
                "第 i 个实参必须是描述符的第 i 个参数，且对象属于该模组类");
    }

    @Test
    void unlistedTypeIsRejectedInsteadOfGettingAPlaceholder() {
        NeoForgeEntrypointArguments provider = NeoForgeEntrypointArguments.declared();

        IllegalArgumentException refused = assertThrows(
                IllegalArgumentException.class,
                () -> provider.argumentsFor("com.example.neoforge.NeoExampleMod", "(Lnet/neoforged/api/distmarker/Dist;)V"));

        assertTrue(refused.getMessage().contains(DIST), refused.getMessage());
        assertTrue(refused.getMessage().contains(NeoForgeEntrypointArguments.EVENT_BUS),
                "失败信息必须写出宿主能提供哪些类型: " + refused.getMessage());
    }

    @Test
    void declaredTypeWithoutAnInstalledSourceFailsLoudly() {
        NeoForgeEntrypointArguments provider = NeoForgeEntrypointArguments.declared();

        IllegalStateException missing = assertThrows(
                IllegalStateException.class,
                () -> provider.argumentsFor("com.example.neoforge.NeoExampleMod", TWO_ARGS),
                "声明了却没有来源时必须抛出，不得返回占位对象");

        assertTrue(missing.getMessage().contains(NeoForgeEntrypointArguments.EVENT_BUS), missing.getMessage());
    }

    @Test
    void installingASourceForAnUndeclaredTypeIsRefused() {
        NeoForgeEntrypointArguments provider = NeoForgeEntrypointArguments.declared();

        IllegalArgumentException refused =
                assertThrows(IllegalArgumentException.class, () -> provider.with(DIST, owner -> new Object()));

        assertTrue(refused.getMessage().contains(DIST), refused.getMessage());
        assertEquals(Set.of(NeoForgeEntrypointArguments.EVENT_BUS, NeoForgeEntrypointArguments.MOD_CONTAINER),
                provider.suppliedTypes(),
                "被拒绝的安装不得改变声明清单");
    }

    @Test
    void typeNameIsTheSameOnBothSidesOfTheContract() {
        assertEquals(
                NeoForgeEntrypointArguments.EVENT_BUS,
                EntrypointArgumentProvider.typeName(org.objectweb.asm.Type.getObjectType("net/neoforged/bus/api/IEventBus")));
        assertEquals("I", EntrypointArgumentProvider.typeName(org.objectweb.asm.Type.INT_TYPE));
        assertEquals("[Ljava/lang/String;", EntrypointArgumentProvider.typeName(
                org.objectweb.asm.Type.getType("[Ljava/lang/String;")));
    }
}
