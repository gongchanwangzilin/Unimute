package net.minecraftforge.registries;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 第二批垫片的字节判据：{@code MissingMappingsEvent}（含 {@code Mapping}）、{@code RegistryBuilder}、
 * {@code NewRegistryEvent}、{@code NetworkConstants}、{@code NetworkDirection#buildPacket}。
 *
 * <p>每条描述符都取自 {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p -s}，
 * 类型按本仓 intermediary 命名替换（{@code ResourceKey}→{@code class_5321}、
 * {@code ResourceLocation}→{@code class_2960}、{@code Packet}→{@code class_2596}）。读取方式见 {@link ClassBytes}。
 */
class ForgeRegistryEventsSurfaceTest {

    private static final String BUILDER = "Lnet/minecraftforge/registries/RegistryBuilder;";
    private static final String SUPPLIER = "Ljava/util/function/Supplier;";
    private static final String RESOURCE_KEY = "Lnet/minecraft/class_5321;";
    private static final String RESOURCE_LOCATION = "Lnet/minecraft/class_2960;";

    @Test
    void missingMappingsEventMatchesUpstream() throws IOException {
        ClassBytes event = ClassBytes.read("net/minecraftforge/registries/MissingMappingsEvent");
        Set<String> expected = Set.of(
                "<init>(" + RESOURCE_KEY + "Lnet/minecraftforge/registries/IForgeRegistry;"
                        + "Ljava/util/Collection;)V",
                "getKey()" + RESOURCE_KEY,
                "getRegistry()Lnet/minecraftforge/registries/IForgeRegistry;",
                "getMappings(" + RESOURCE_KEY + "Ljava/lang/String;)Ljava/util/List;",
                "getAllMappings(" + RESOURCE_KEY + ")Ljava/util/List;");
        Set<String> missing = new TreeSet<>(expected);
        missing.removeAll(event.methods());
        assertEquals(Set.of(), missing, "MissingMappingsEvent 缺上游成员：" + missing);

        ClassBytes mapping = ClassBytes.read("net/minecraftforge/registries/MissingMappingsEvent$Mapping");
        Set<String> mappingExpected = Set.of(
                "<init>(Lnet/minecraftforge/registries/IForgeRegistry;Lnet/minecraftforge/registries/IForgeRegistry;"
                        + RESOURCE_LOCATION + "I)V",
                "ignore()V",
                "warn()V",
                "fail()V",
                "remap(Ljava/lang/Object;)V",
                "getRegistry()Lnet/minecraftforge/registries/IForgeRegistry;",
                "getKey()" + RESOURCE_LOCATION,
                "getId()I",
                "compareTo(Lnet/minecraftforge/registries/MissingMappingsEvent$Mapping;)I");
        Set<String> mappingMissing = new TreeSet<>(mappingExpected);
        mappingMissing.removeAll(mapping.methods());
        assertEquals(Set.of(), mappingMissing, "MissingMappingsEvent$Mapping 缺上游成员：" + mappingMissing);
    }

    @Test
    void registryBuilderMatchesUpstream() throws IOException {
        ClassBytes builder = ClassBytes.read("net/minecraftforge/registries/RegistryBuilder");
        Set<String> expected = Set.of(
                "<init>()V",
                "of()" + BUILDER,
                "of(Ljava/lang/String;)" + BUILDER,
                "of(" + RESOURCE_LOCATION + ")" + BUILDER,
                "setName(" + RESOURCE_LOCATION + ")" + BUILDER,
                "setIDRange(II)" + BUILDER,
                "setMaxID(I)" + BUILDER,
                "setDefaultKey(" + RESOURCE_LOCATION + ")" + BUILDER,
                "disableSaving()" + BUILDER,
                "disableSync()" + BUILDER,
                "disableOverrides()" + BUILDER,
                "allowModification()" + BUILDER,
                "legacyName(Ljava/lang/String;)" + BUILDER,
                "legacyName(" + RESOURCE_LOCATION + ")" + BUILDER,
                "hasTags()" + BUILDER,
                "getDefault()" + RESOURCE_LOCATION,
                "getMinId()I",
                "getMaxId()I",
                "getAllowOverrides()Z",
                "getAllowModifications()Z",
                "getSaveToDisc()Z",
                "getSync()Z",
                "getLegacyNames()Ljava/util/Set;");
        Set<String> missing = new TreeSet<>(expected);
        missing.removeAll(builder.methods());
        assertEquals(Set.of(), missing, "RegistryBuilder 缺上游成员：" + missing);
    }

    @Test
    void newRegistryEventMatchesUpstream() throws IOException {
        ClassBytes event = ClassBytes.read("net/minecraftforge/registries/NewRegistryEvent");
        Set<String> expected = Set.of(
                "<init>()V",
                "create(" + BUILDER + ")" + SUPPLIER,
                "create(" + BUILDER + "Ljava/util/function/Consumer;)" + SUPPLIER);
        Set<String> missing = new TreeSet<>(expected);
        missing.removeAll(event.methods());
        assertEquals(Set.of(), missing, "NewRegistryEvent 缺上游成员：" + missing);

        assertTrue(event.methodRefs("net/minecraftforge/registries/StandaloneForgeRegistry", "of",
                        "(Ljava/lang/String;)Lnet/minecraftforge/registries/StandaloneForgeRegistry;"),
                "create 必须真的造出一张表（StandaloneForgeRegistry.of），而不是返回一个永远 null 的供应者");
    }

    /** 上游四个常量与 {@code init()} 的返回值（{@code javap -p -constants} / {@code javap -c} 原文）。 */
    @Test
    void networkConstantsCarryUpstreamValues() throws IOException {
        ClassBytes constants = ClassBytes.read("net/minecraftforge/network/NetworkConstants");
        assertEquals("Ljava/lang/String;", constants.fieldDescriptor("FMLNETMARKER"));
        assertEquals("I", constants.fieldDescriptor("FMLNETVERSION"));
        assertEquals("Ljava/lang/String;", constants.fieldDescriptor("NETVERSION"));
        assertEquals("Ljava/lang/String;", constants.fieldDescriptor("NOVERSION"));
        assertTrue(constants.hasMethod("init()Ljava/lang/String;"), "NetworkConstants 必须有 init()");

        Set<String> values = new TreeSet<>(constants.stringConstants());
        assertTrue(values.containsAll(Set.of("FML", "FML3", "NONE")),
                "常量值必须是上游那三个字面量（FML / FML3 / NONE），实际常量池里有：" + values);
    }

    /**
     * {@code buildPacket} 的描述符必须与上游一致——它是 B 栏（带码拒绝）的实现，
     * 「能链接、但调用时给出可读的码」正是它存在的意义。
     */
    @Test
    void networkDirectionBuildPacketMatchesUpstream() throws IOException {
        ClassBytes direction = ClassBytes.read("net/minecraftforge/network/NetworkDirection");
        assertTrue(direction.hasMethod("buildPacket(Lorg/apache/commons/lang3/tuple/Pair;"
                        + RESOURCE_LOCATION + ")Lnet/minecraftforge/network/ICustomPacket;"),
                "NetworkDirection#buildPacket 的描述符与上游不一致（Pair / ResourceLocation / ICustomPacket）");
    }
}
