package net.minecraftforge.registries;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 第三批垫片的字节判据：{@code GameData}、{@code ForgeRegistry#addAlias}、{@code ObjectHolderRegistry}、
 * {@code DataPackRegistryEvent}（含 {@code $NewRegistry}）、{@code NetworkEvent} 的两个自定义包子类。
 *
 * <p>每条描述符都取自 {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p -s}，
 * 类型按本仓 intermediary 命名替换。读取方式见 {@link ClassBytes}。
 */
class ForgeRegistryThirdBatchSurfaceTest {

    private static final String RESOURCE_KEY = "Lnet/minecraft/class_5321;";
    private static final String RESOURCE_LOCATION = "Lnet/minecraft/class_2960;";
    private static final String CODEC = "Lcom/mojang/serialization/Codec;";

    /**
     * 上游 {@code getBlockStateIDMap()} 的实现是 {@code getSlaveMap(BLOCKSTATE_TO_ID, IdMapper.class)}，
     * 而那个槽里装的就是原版 {@code Block.BLOCK_STATE_REGISTRY}（intermediary {@code class_2248.field_10651}）。
     * 我们直接返回同一个字段——这条判据钉住「读的是那个字段」，而不是另造一份映射。
     */
    @Test
    void gameDataReturnsTheVanillaBlockStateIdMap() throws IOException {
        ClassBytes gameData = ClassBytes.read("net/minecraftforge/registries/GameData");
        assertTrue(gameData.hasMethod("getBlockStateIDMap()Lnet/minecraft/class_2361;"),
                "GameData#getBlockStateIDMap 的返回类型必须是 IdMapper（擦除后 class_2361）");
        assertTrue(gameData.fieldRefs("net/minecraft/class_2248", "field_10651",
                        "Lnet/minecraft/class_2361;"),
                "必须读原版 Block.BLOCK_STATE_REGISTRY（class_2248.field_10651），而不是自己造一份映射");
    }

    @Test
    void forgeRegistryHasAddAlias() throws IOException {
        ClassBytes registry = ClassBytes.read("net/minecraftforge/registries/ForgeRegistry");
        assertTrue(registry.hasMethod("addAlias(" + RESOURCE_LOCATION + RESOURCE_LOCATION + ")V"),
                "ForgeRegistry#addAlias 的形参是两个 ResourceLocation（javap -p -s 原文）");
    }

    @Test
    void objectHolderRegistryMatchesUpstream() throws IOException {
        ClassBytes holders = ClassBytes.read("net/minecraftforge/registries/ObjectHolderRegistry");
        Set<String> expected = Set.of(
                "<init>()V",
                "addHandler(Ljava/util/function/Consumer;)V",
                "addHandler(" + RESOURCE_LOCATION + "Ljava/lang/Runnable;)V",
                "removeHandler(Ljava/util/function/Consumer;)Z",
                "removeHandler(" + RESOURCE_LOCATION + "Ljava/lang/Runnable;)Z",
                "addValidator(Ljava/lang/Runnable;)V",
                "findObjectHolders()V",
                "applyObjectHolders()V",
                "applyObjectHolders(Ljava/util/function/Predicate;)V",
                "applyObjectHolders(" + RESOURCE_LOCATION + ")V");
        Set<String> missing = new TreeSet<>(expected);
        missing.removeAll(holders.methods());
        assertEquals(Set.of(), missing, "ObjectHolderRegistry 缺上游成员：" + missing);

        assertTrue(holders.methodRefs("dev/unimute/host/RegistryBridge", "shimMemberUnimplemented",
                        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V"),
                "findObjectHolders 扫不了注解，必须经 RegistryBridge 记一条能力缺口（不许静默）");
    }

    @Test
    void dataPackRegistryEventMatchesUpstream() throws IOException {
        ClassBytes event = ClassBytes.read("net/minecraftforge/registries/DataPackRegistryEvent");
        assertTrue(event.hasMethod("<init>()V"), "DataPackRegistryEvent 必须有公开无参构造器");

        ClassBytes newRegistry = ClassBytes.read("net/minecraftforge/registries/DataPackRegistryEvent$NewRegistry");
        Set<String> expected = Set.of(
                "<init>()V",
                "dataPackRegistry(" + RESOURCE_KEY + CODEC + ")V",
                "dataPackRegistry(" + RESOURCE_KEY + CODEC + CODEC + ")V");
        Set<String> missing = new TreeSet<>(expected);
        missing.removeAll(newRegistry.methods());
        assertEquals(Set.of(), missing, "DataPackRegistryEvent$NewRegistry 缺上游成员：" + missing);

        assertTrue(newRegistry.methodRefs("dev/unimute/host/RegistryBridge", "shimMemberUnimplemented",
                        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V"),
                "dataPackRegistry 我们不建表，必须记一条能力缺口（不许让模组以为注册成功）");
    }

    /** 模组把这两个类名写进处理器泛型：类型缺一个就是链接失败。 */
    @Test
    void customPayloadEventsExist() throws IOException {
        for (String owner : Set.of(
                "net/minecraftforge/network/NetworkEvent$ClientCustomPayloadEvent",
                "net/minecraftforge/network/NetworkEvent$ServerCustomPayloadEvent")) {
            ClassBytes event = ClassBytes.read(owner);
            assertTrue(event.hasMethod("<init>(Lnet/minecraftforge/network/ICustomPacket;"
                            + "Ljava/util/function/Supplier;)V"),
                    owner + " 缺上游构造器 (ICustomPacket<?>, Supplier<Context>)");
        }

        ClassBytes event = ClassBytes.read("net/minecraftforge/network/NetworkEvent");
        assertTrue(event.hasMethod("<init>(Lnet/minecraftforge/network/ICustomPacket;"
                        + "Ljava/util/function/Supplier;)V"),
                "NetworkEvent 必须有一条从包构造的路径（包体与登录序号都从包里取）");
    }
}
