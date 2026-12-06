package net.minecraftforge.registries;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 垫片公开面的<b>字节判据</b>：{@code IForgeRegistry} 的编解码/Holder 面、{@code ForgeRegistries} 的七张
 * Forge 自建表、{@code RegistryObject#getHolder} 与 {@code PacketDistributor} 的两参构造器，
 * 逐条与 {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p -s} 原文对齐。
 *
 * <p>为什么读字节：见 {@link ClassBytes}。上游描述符里的类型按本仓的 intermediary 命名替换：
 * {@code ResourceKey} → {@code class_5321}、{@code ResourceLocation} → {@code class_2960}、
 * {@code Holder$Reference} → {@code class_6880$class_6883}、{@code Packet} → {@code class_2596}。
 */
class ForgeRegistryNetworkSurfaceTest {

    private static final String OPTIONAL = "Ljava/util/Optional;";
    private static final String REFERENCE = "Lnet/minecraft/class_6880$class_6883;";
    private static final String RESOURCE_KEY = "Lnet/minecraft/class_5321;";
    private static final String RESOURCE_LOCATION = "Lnet/minecraft/class_2960;";

    /** 上游 {@code IForgeRegistry} 的 11 个新成员描述符（{@code javap -p -s} 原样，只换命名空间）。 */
    private static final Set<String> UPSTREAM_MEMBERS = Set.of(
            "getCodec()Lcom/mojang/serialization/Codec;",
            "getHolder(" + RESOURCE_KEY + ")" + OPTIONAL,
            "getHolder(" + RESOURCE_LOCATION + ")" + OPTIONAL,
            "getHolder(Ljava/lang/Object;)" + OPTIONAL,
            "getDelegate(" + RESOURCE_KEY + ")" + OPTIONAL,
            "getDelegateOrThrow(" + RESOURCE_KEY + ")" + REFERENCE,
            "getDelegate(" + RESOURCE_LOCATION + ")" + OPTIONAL,
            "getDelegateOrThrow(" + RESOURCE_LOCATION + ")" + REFERENCE,
            "getDelegate(Ljava/lang/Object;)" + OPTIONAL,
            "getDelegateOrThrow(Ljava/lang/Object;)" + REFERENCE,
            "getSlaveMap(" + RESOURCE_LOCATION + "Ljava/lang/Class;)Ljava/lang/Object;");

    @Test
    void iforgeRegistryDeclaresUpstreamCodecAndHolderFamily() throws IOException {
        ClassBytes registry = ClassBytes.read("net/minecraftforge/registries/IForgeRegistry");
        assertTrue(registry.isInterface(), "IForgeRegistry 必须是接口");

        Set<String> missing = new TreeSet<>(UPSTREAM_MEMBERS);
        missing.removeAll(registry.methods());
        assertEquals(Set.of(), missing,
                "IForgeRegistry 缺上游成员（键为「名字+描述符」）：" + missing
                        + "。模组按上游描述符链接，缺一个就是 NoSuchMethodError。");
    }

    /** 两个实现类都必须真的实现这些成员：接口上是抽象方法，漏一个就编不过，但这条同时钉住「谁实现了」。 */
    @Test
    void bothImplementationsDeclareTheSameMembers() throws IOException {
        for (String owner : List.of(
                "net/minecraftforge/registries/ForgeRegistry",
                "net/minecraftforge/registries/StandaloneForgeRegistry")) {
            ClassBytes implementation = ClassBytes.read(owner);
            Set<String> missing = new TreeSet<>(UPSTREAM_MEMBERS);
            missing.removeAll(implementation.methods());
            assertEquals(Set.of(), missing, owner + " 缺实现：" + missing);
        }
    }

    /** 编解码逻辑只有一份：{@link ForgeRegistryCodec}。两个实现类都不许各写一份。 */
    @Test
    void codecLivesInOneSharedClass() throws IOException {
        ClassBytes codec = ClassBytes.read("net/minecraftforge/registries/ForgeRegistryCodec");
        assertTrue(codec.hasMethod("decode(Lcom/mojang/serialization/DynamicOps;Ljava/lang/Object;)"
                + "Lcom/mojang/serialization/DataResult;"), "ForgeRegistryCodec 必须实现 Codec#decode");
        assertTrue(codec.hasMethod("encode(Ljava/lang/Object;Lcom/mojang/serialization/DynamicOps;"
                + "Ljava/lang/Object;)Lcom/mojang/serialization/DataResult;"), "ForgeRegistryCodec 必须实现 Codec#encode");

        ClassBytes forge = ClassBytes.read("net/minecraftforge/registries/ForgeRegistry");
        assertTrue(forge.methodRefs("net/minecraftforge/registries/ForgeRegistryCodec", "<init>",
                        "(Ljava/lang/String;Lnet/minecraftforge/registries/IForgeRegistry;"
                                + "Ljava/util/function/IntFunction;Ljava/util/function/ToIntFunction;)V"),
                "ForgeRegistry 必须真的把判据交给 ForgeRegistryCodec（而不是自己编一份）");
    }

    /** 上游七个 {@code Supplier<IForgeRegistry<...>>} 字段：名字 + 擦除后的类型 + 修饰符三者都要对。 */
    @Test
    void forgeOwnedRegistryFieldsAreSuppliers() throws IOException {
        ClassBytes forgeRegistries = ClassBytes.read("net/minecraftforge/registries/ForgeRegistries");
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("ENTITY_DATA_SERIALIZERS", "forge:entity_data_serializers");
        expected.put("GLOBAL_LOOT_MODIFIER_SERIALIZERS", "forge:global_loot_modifier_serializers");
        expected.put("BIOME_MODIFIER_SERIALIZERS", "forge:biome_modifier_serializers");
        expected.put("STRUCTURE_MODIFIER_SERIALIZERS", "forge:structure_modifier_serializers");
        expected.put("FLUID_TYPES", "forge:fluid_type");
        expected.put("HOLDER_SET_TYPES", "forge:holder_set_type");
        expected.put("DISPLAY_CONTEXTS", "forge:display_contexts");

        for (Map.Entry<String, String> field : expected.entrySet()) {
            assertEquals("Ljava/util/function/Supplier;", forgeRegistries.fieldDescriptor(field.getKey()),
                    field.getKey() + " 必须是 Supplier（上游就是 {@code Supplier<IForgeRegistry<...>>}）");
            assertEquals(0x0019, forgeRegistries.fieldAccess(field.getKey()) & 0x0019,
                    field.getKey() + " 必须是 public static final：模组字节码用 GETSTATIC 取它");
        }

        Set<String> keys = new TreeSet<>(expected.values());
        Set<String> seen = new TreeSet<>(forgeRegistries.stringConstants());
        seen.retainAll(keys);
        assertEquals(keys, seen, "ForgeRegistries 的常量池里必须出现这七个注册表名（表名的唯一来源）");

        assertTrue(forgeRegistries.methodRefs("net/minecraftforge/registries/StandaloneForgeRegistry", "of",
                        "(Ljava/lang/String;)Lnet/minecraftforge/registries/StandaloneForgeRegistry;"),
                "七张 Forge 自建表必须由 StandaloneForgeRegistry.of 发出（同名同实例）");
    }

    /** 上游 {@code PacketDistributor(BiFunction, NetworkDirection)}：Steam_Rails 这类制品直接 new 它。 */
    @Test
    void packetDistributorHasBiFunctionConstructor() throws IOException {
        ClassBytes distributor = ClassBytes.read("net/minecraftforge/network/PacketDistributor");
        assertTrue(distributor.hasMethod("<init>(Ljava/util/function/BiFunction;"
                        + "Lnet/minecraftforge/network/NetworkDirection;)V"),
                "缺上游两参构造器时，自建分发目标的模组在 <init> 处拿 NoSuchMethodError");

        ClassBytes target = ClassBytes.read("net/minecraftforge/network/PacketDistributor$PacketTarget");
        assertTrue(target.hasMethod("send(Lnet/minecraft/class_2596;)V"),
                "PacketTarget#send 的描述符必须是上游那个（Packet 擦除成 class_2596）");
    }

    /** 由 {@code DeferredRegister} 登记的句柄现在带注册表名，{@code getHolder()} 才有了可问的表。 */
    @Test
    void deferredHandlesCarryRegistryIdentity() throws IOException {
        ClassBytes object = ClassBytes.read("net/minecraftforge/registries/RegistryObject");
        assertTrue(object.hasMethod("getHolder()" + OPTIONAL), "RegistryObject 必须声明 getHolder()");
        assertTrue(object.hasMethod("<init>(Ljava/lang/String;Ljava/lang/String;JLjava/lang/String;)V"),
                "DeferredRegister 建句柄时必须把注册表名一起带进来");

        ClassBytes deferred = ClassBytes.read("net/minecraftforge/registries/DeferredRegister");
        assertTrue(deferred.methodRefs("net/minecraftforge/registries/RegistryObject", "<init>",
                        "(Ljava/lang/String;Ljava/lang/String;JLjava/lang/String;)V"),
                "DeferredRegister#register 必须走带注册表名的那条构造");
    }
}
