package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6862;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.IForgeRegistry;
import org.junit.jupiter.api.Test;

/**
 * 垫片 {@code net.minecraftforge.registries.DeferredRegister} 的公开面与上游 47.4.28 逐条对齐。
 *
 * <p>为什么这条用例值得单独存在：真机上女仆那件报的是 {@code MOD_SHIM_MEMBER_ABSENT}，缺的正是
 * {@code create(ResourceKey, String)} 这一条——垫片编得过、跑不进，因为模组是拿<b>描述符</b>找成员的。
 * 所以这里断言的是<b>反射取到的成员与描述符</b>，不是「类在不在」。
 *
 * <p>上游签名来源：{@code javap -p -s forge-1.20.1-47.4.28-universal.jar} 的
 * {@code net/minecraftforge/registries/DeferredRegister.class}。
 */
class DeferredRegisterSurfaceTest {

    @Test
    void theMembersTheModsActuallyLinkAgainstExistWithUpstreamDescriptors() throws Exception {
        Class<?> type = DeferredRegister.class;

        assertEquals(
                DeferredRegister.class,
                type.getMethod("create", class_5321.class, String.class).getReturnType(),
                "create(ResourceKey, String) 就是女仆那件缺的那一条；返回值类型必须同为 DeferredRegister");
        type.getMethod("createOptional", class_5321.class, String.class);
        type.getMethod("create", IForgeRegistry.class, String.class);
        type.getMethod("create", class_2960.class, String.class);
        type.getMethod("createOptional", class_2960.class, String.class);
        assertEquals(
                "net.minecraftforge.registries.RegistryObject",
                type.getMethod("register", String.class, Supplier.class).getReturnType().getName(),
                "register 的擦除返回类型必须原样是 RegistryObject");
        assertEquals(
                void.class,
                type.getMethod("register", IEventBus.class).getReturnType(),
                "register(IEventBus) 是落地时刻，返回 void");
        assertEquals(
                class_5321.class, type.getMethod("getRegistryKey").getReturnType(), "getRegistryKey 的返回类型");
        assertEquals(
                class_2960.class, type.getMethod("getRegistryName").getReturnType(), "getRegistryName 的返回类型");
        assertEquals(
                java.util.Collection.class, type.getMethod("getEntries").getReturnType(), "getEntries 的返回类型");
        assertEquals(
                class_6862.class, type.getMethod("createTagKey", String.class).getReturnType(),
                "createTagKey(String) 的返回类型");
        assertEquals(
                class_6862.class, type.getMethod("createTagKey", class_2960.class).getReturnType(),
                "createTagKey(ResourceLocation) 的返回类型");
        type.getMethod("createOptionalTagKey", String.class, Set.class);
        type.getMethod("createOptionalTagKey", class_2960.class, Set.class);
        type.getMethod("addOptionalTagDefaults", class_6862.class, Set.class);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void aRegisterBuiltFromAKeyAnswersThatKeyBack() {
        // Keys 的字段声明成 class_5321<?>（上游是带泛型参数的 ResourceKey<Registry<T>>）；[T] 在字节里不存在，
        // 这里按擦除后的形态转一次，验的是「同一个键原样交回」这件事，不是泛型。
        DeferredRegister<Object> register = DeferredRegister.create(
                (class_5321) ForgeRegistries.Keys.ENTITY_DATA_SERIALIZERS, "surfaceprobe");

        assertEquals(
                ForgeRegistries.Keys.ENTITY_DATA_SERIALIZERS,
                register.getRegistryKey(),
                "按键建的注册器必须把同一个键交回来——上游也是这么回答的，编一个新键会让模组的判等走错");
        assertEquals(
                0,
                register.getEntries().size(),
                "没登记任何东西时条目数为 0（不伪造条目）");
    }

    @Test
    void creatingANewRegistryRefusesLoudlyBecauseWeCannotCreateOne() {
        UnsupportedOperationException refused = assertThrows(
                UnsupportedOperationException.class,
                () -> DeferredRegister.create(new class_2960("probe", "dynamic"), "surfaceprobe"),
                "上游这条重载要新建一张注册表；我们没有动态建表能力，必须抛而不是返回假句柄");

        assertTrue(
                refused.getMessage().contains("RegistryBuilder"),
                "拒绝理由要点名缺的是哪一块能力（RegistryBuilder），否则读日志的人只看到一条 UOE：" + refused.getMessage());
    }

    /** {@code Keys} 里的键本身就是 {@code ResourceKey<? extends Registry<…>>}，这条断言顺带钉住它的类型。 */
    @Test
    void theKeysConstantsHandOutResourceKeys() {
        class_5321<?> key = ForgeRegistries.Keys.ENTITY_DATA_SERIALIZERS;

        assertTrue(
                key != null,
                "Keys.ENTITY_DATA_SERIALIZERS 必须非空；真机上的 NoSuchFieldError 就是因为这一格曾缺失");
    }
}
