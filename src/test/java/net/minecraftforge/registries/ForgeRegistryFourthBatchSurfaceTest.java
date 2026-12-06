package net.minecraftforge.registries;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 第四批垫片的字节判据：{@code IForgeRegistryInternal}、{@code IForgeRegistry$AddCallback}、
 * {@code NetworkRegistry$LoginPayload}，以及 {@code ForgeRegistry} 是否真的实现了内部接口那三条。
 *
 * <p>描述符取自 {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p -s}，类型按 intermediary 替换。
 */
class ForgeRegistryFourthBatchSurfaceTest {

    private static final String INTERNAL = "Lnet/minecraftforge/registries/IForgeRegistryInternal;";
    private static final String MANAGER = "Lnet/minecraftforge/registries/RegistryManager;";
    private static final String RESOURCE_KEY = "Lnet/minecraft/class_5321;";
    private static final String RESOURCE_LOCATION = "Lnet/minecraft/class_2960;";

    @Test
    void internalRegistryDeclaresUpstreamMembers() throws IOException {
        ClassBytes internal = ClassBytes.read("net/minecraftforge/registries/IForgeRegistryInternal");
        assertTrue(internal.isInterface(), "IForgeRegistryInternal 必须是接口");
        Set<String> expected = Set.of(
                "setSlaveMap(" + RESOURCE_LOCATION + "Ljava/lang/Object;)V",
                "register(IL" + RESOURCE_LOCATION.substring(1) + "Ljava/lang/Object;)V",
                "getValue(I)Ljava/lang/Object;");
        Set<String> missing = new TreeSet<>(expected);
        missing.removeAll(internal.methods());
        assertEquals(Set.of(), missing, "IForgeRegistryInternal 缺上游成员：" + missing);
    }

    /** 接口存在但没人实现等于没有：{@code ForgeRegistry} 必须真的把三条都实现出来。 */
    @Test
    void forgeRegistryImplementsTheInternalSurface() throws IOException {
        ClassBytes registry = ClassBytes.read("net/minecraftforge/registries/ForgeRegistry");
        Set<String> expected = Set.of(
                "setSlaveMap(" + RESOURCE_LOCATION + "Ljava/lang/Object;)V",
                "register(IL" + RESOURCE_LOCATION.substring(1) + "Ljava/lang/Object;)V",
                "getValue(I)Ljava/lang/Object;");
        Set<String> missing = new TreeSet<>(expected);
        missing.removeAll(registry.methods());
        assertEquals(Set.of(), missing, "ForgeRegistry 没有实现内部接口的成员：" + missing);
    }

    @Test
    void addCallbackMatchesUpstream() throws IOException {
        ClassBytes callback = ClassBytes.read("net/minecraftforge/registries/IForgeRegistry$AddCallback");
        assertTrue(callback.isInterface(), "AddCallback 必须是接口");
        assertTrue(callback.hasMethod("onAdd(" + INTERNAL + MANAGER + "I" + RESOURCE_KEY
                        + "Ljava/lang/Object;Ljava/lang/Object;)V"),
                "AddCallback#onAdd 的描述符与上游不一致（六个形参：internal/manager/id/key/新值/旧值）");
    }

    @Test
    void loginPayloadMatchesUpstream() throws IOException {
        ClassBytes payload = ClassBytes.read("net/minecraftforge/network/NetworkRegistry$LoginPayload");
        Set<String> expected = Set.of(
                "<init>(Lnet/minecraft/class_2540;" + RESOURCE_LOCATION + "Ljava/lang/String;)V",
                "<init>(Lnet/minecraft/class_2540;" + RESOURCE_LOCATION + "Ljava/lang/String;Z)V",
                "getData()Lnet/minecraft/class_2540;",
                "getChannelName()" + RESOURCE_LOCATION,
                "getMessageContext()Ljava/lang/String;",
                "needsResponse()Z");
        Set<String> missing = new TreeSet<>(expected);
        missing.removeAll(payload.methods());
        assertEquals(Set.of(), missing, "NetworkRegistry$LoginPayload 缺上游成员：" + missing);
    }
}
