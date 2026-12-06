package net.minecraftforge.registries;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
 * <p>为什么读字节而不 new 一个对象：这些垫片的方法签名里带着 {@code net.minecraft.class_5321} 一类**运行期才有**
 * 的原版类型（编译期来自 {@code libs/minecraft-1.20.1-intermediary.jar}，测试运行期没有），
 * {@code getDeclaredMethods()} 会在解析字段/参数类型时抛 {@code NoClassDefFoundError}。而模组的链接恰恰按
 * <b>名字 + 描述符</b>精确匹配——字节就是唯一的判据对象。
 *
 * <p>上游描述符里的类型按本仓的 intermediary 命名替换：{@code ResourceKey} → {@code class_5321}、
 * {@code ResourceLocation} → {@code class_2960}、{@code Holder$Reference} → {@code class_6880$class_6883}、
 * {@code Packet} → {@code class_2596}。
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
        ClassFile registry = ClassFile.read("net/minecraftforge/registries/IForgeRegistry");
        assertTrue(registry.access.isInterface(), "IForgeRegistry 必须是接口");

        Set<String> missing = new TreeSet<>(UPSTREAM_MEMBERS);
        missing.removeAll(registry.methods);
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
            ClassFile implementation = ClassFile.read(owner);
            Set<String> missing = new TreeSet<>(UPSTREAM_MEMBERS);
            missing.removeAll(implementation.methods);
            assertEquals(Set.of(), missing, owner + " 缺实现：" + missing);
        }
    }

    /** 编解码逻辑只有一份：{@link ForgeRegistryCodec}。两个实现类都不许各写一份。 */
    @Test
    void codecLivesInOneSharedClass() throws IOException {
        ClassFile codec = ClassFile.read("net/minecraftforge/registries/ForgeRegistryCodec");
        assertTrue(codec.methods.contains("decode(Lcom/mojang/serialization/DynamicOps;Ljava/lang/Object;)"
                + "Lcom/mojang/serialization/DataResult;"), "ForgeRegistryCodec 必须实现 Codec#decode");
        assertTrue(codec.methods.contains("encode(Ljava/lang/Object;Lcom/mojang/serialization/DynamicOps;"
                + "Ljava/lang/Object;)Lcom/mojang/serialization/DataResult;"), "ForgeRegistryCodec 必须实现 Codec#encode");

        ClassFile forge = ClassFile.read("net/minecraftforge/registries/ForgeRegistry");
        assertTrue(forge.methodRefs("net/minecraftforge/registries/ForgeRegistryCodec", "<init>",
                        "(Ljava/lang/String;Lnet/minecraftforge/registries/IForgeRegistry;"
                                + "Ljava/util/function/IntFunction;Ljava/util/function/ToIntFunction;)V"),
                "ForgeRegistry 必须真的把判据交给 ForgeRegistryCodec（而不是自己编一份）");
    }

    /** 上游七个 {@code Supplier<IForgeRegistry<...>>} 字段：名字 + 擦除后的类型 + 修饰符三者都要对。 */
    @Test
    void forgeOwnedRegistryFieldsAreSuppliers() throws IOException {
        ClassFile forgeRegistries = ClassFile.read("net/minecraftforge/registries/ForgeRegistries");
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("ENTITY_DATA_SERIALIZERS", "forge:entity_data_serializers");
        expected.put("GLOBAL_LOOT_MODIFIER_SERIALIZERS", "forge:global_loot_modifier_serializers");
        expected.put("BIOME_MODIFIER_SERIALIZERS", "forge:biome_modifier_serializers");
        expected.put("STRUCTURE_MODIFIER_SERIALIZERS", "forge:structure_modifier_serializers");
        expected.put("FLUID_TYPES", "forge:fluid_type");
        expected.put("HOLDER_SET_TYPES", "forge:holder_set_type");
        expected.put("DISPLAY_CONTEXTS", "forge:display_contexts");

        for (Map.Entry<String, String> field : expected.entrySet()) {
            String descriptor = forgeRegistries.fieldDescriptors.get(field.getKey());
            assertEquals("Ljava/util/function/Supplier;", descriptor,
                    field.getKey() + " 必须是 Supplier（上游就是 {@code Supplier<IForgeRegistry<...>>}）");
            int access = forgeRegistries.fieldAccess.get(field.getKey());
            assertEquals(0x0019, access & 0x0019,
                    field.getKey() + " 必须是 public static final：模组字节码用 GETSTATIC 取它");
        }

        // 七张表的键就是上面那些字符串；它们必须由 standalone(String) 造出来的供应者给出，
        // 而不是在 <clinit> 里 new 一个（类初始化期落地会造出「同名两个实例」）。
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
        ClassFile distributor = ClassFile.read("net/minecraftforge/network/PacketDistributor");
        assertTrue(distributor.methods.contains("<init>(Ljava/util/function/BiFunction;"
                        + "Lnet/minecraftforge/network/NetworkDirection;)V"),
                "缺上游两参构造器时，自建分发目标的模组在 <init> 处拿 NoSuchMethodError");
        ClassFile target = ClassFile.read("net/minecraftforge/network/PacketDistributor$PacketTarget");
        assertTrue(target.methods.contains("send(Lnet/minecraft/class_2596;)V"),
                "PacketTarget#send 的描述符必须是上游那个（Packet 擦除成 class_2596）");
    }

    /** 由 {@code DeferredRegister} 登记的句柄现在带注册表名，{@code getHolder()} 才有了可问的表。 */
    @Test
    void deferredHandlesCarryRegistryIdentity() throws IOException {
        ClassFile object = ClassFile.read("net/minecraftforge/registries/RegistryObject");
        assertTrue(object.methods.contains("getHolder()" + OPTIONAL), "RegistryObject 必须声明 getHolder()");
        assertTrue(object.methods.contains("<init>(Ljava/lang/String;Ljava/lang/String;JLjava/lang/String;)V"),
                "DeferredRegister 建句柄时必须把注册表名一起带进来");

        ClassFile deferred = ClassFile.read("net/minecraftforge/registries/DeferredRegister");
        assertTrue(deferred.methodRefs("net/minecraftforge/registries/RegistryObject", "<init>",
                        "(Ljava/lang/String;Ljava/lang/String;JLjava/lang/String;)V"),
                "DeferredRegister#register 必须走带注册表名的那条构造");
    }

    // ---- 最小 class 文件读取器（常量池 + 字段表 + 方法表；属性整段跳过） ----

    private static final class ClassFile {

        private final int access;
        private final String[] utf8;
        private final int[] tags;
        private final int[][] refs;
        private final Map<String, String> fieldDescriptors = new LinkedHashMap<>();
        private final Map<String, Integer> fieldAccess = new LinkedHashMap<>();
        private final Set<String> methods = new LinkedHashSet<>();

        private ClassFile(byte[] raw) {
            Reader reader = new Reader(raw);
            int poolCount = reader.u2();
            utf8 = new String[poolCount];
            tags = new int[poolCount];
            refs = new int[poolCount][];
            int index = 1;
            while (index < poolCount) {
                int tag = raw[reader.position] & 0xFF;
                reader.position++;
                tags[index] = tag;
                switch (tag) {
                    case 1 -> {
                        int length = reader.u2();
                        utf8[index] = new String(raw, reader.position, length, StandardCharsets.UTF_8);
                        reader.position += length;
                    }
                    case 7, 8, 16, 19, 20 -> refs[index] = new int[] {reader.u2()};
                    case 15 -> reader.position += 3;
                    case 3, 4 -> reader.position += 4;
                    case 9, 10, 11, 12, 17, 18 -> refs[index] = new int[] {reader.u2(), reader.u2()};
                    case 5, 6 -> {
                        reader.position += 8;
                        index++;
                    }
                    default -> throw new IllegalStateException("未知常量池 tag " + tag + " @" + index);
                }
                index++;
            }
            access = reader.u2();
            reader.u2();
            reader.u2();
            int interfaces = reader.u2();
            reader.position += interfaces * 2;

            int fieldCount = reader.u2();
            for (int field = 0; field < fieldCount; field++) {
                int fieldAccessFlags = reader.u2();
                String name = utf8[reader.u2()];
                String descriptor = utf8[reader.u2()];
                fieldAccess.put(name, fieldAccessFlags);
                fieldDescriptors.put(name, descriptor);
                skipAttributes(reader);
            }

            int methodCount = reader.u2();
            for (int method = 0; method < methodCount; method++) {
                reader.u2();
                String name = utf8[reader.u2()];
                String descriptor = utf8[reader.u2()];
                methods.add(name + descriptor);
                skipAttributes(reader);
            }
        }

        private static void skipAttributes(Reader reader) {
            int count = reader.u2();
            for (int attribute = 0; attribute < count; attribute++) {
                reader.u2();
                int length = reader.u4();
                reader.position += length;
            }
        }

        static ClassFile read(String internalName) throws IOException {
            String resource = "/" + internalName + ".class";
            try (InputStream stream = ClassFile.class.getResourceAsStream(resource)) {
                assertNotNull(stream, "读不到编译产物: " + resource);
                return new ClassFile(stream.readAllBytes());
            }
        }

        boolean isInterface() {
            return (access & 0x0200) != 0;
        }

        /** 常量池里所有 {@code CONSTANT_String} 的字面值。 */
        Set<String> stringConstants() {
            Set<String> strings = new TreeSet<>();
            for (int index = 1; index < tags.length; index++) {
                if (tags[index] == 8) {
                    strings.add(utf8[refs[index][0]]);
                }
            }
            return strings;
        }

        /** 常量池里有没有指向 {@code owner.name+descriptor} 的方法引用（含 {@code invokestatic} 那条）。 */
        boolean methodRefs(String owner, String name, String descriptor) {
            for (int index = 1; index < tags.length; index++) {
                if (tags[index] != 10) {
                    continue;
                }
                int nameAndType = refs[index][1];
                if (owner.equals(utf8[refs[refs[index][0]][0]])
                        && name.equals(utf8[refs[nameAndType][0]])
                        && descriptor.equals(utf8[refs[nameAndType][1]])) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final class Reader {

        private int position;

        private final byte[] raw;

        private Reader(byte[] raw) {
            this.raw = raw;
        }

        int u2() {
            int value = ((this.raw[this.position] & 0xFF) << 8) | (this.raw[this.position + 1] & 0xFF);
            this.position += 2;
            return value;
        }

        int u4() {
            int value = ((this.raw[this.position] & 0xFF) << 24)
                    | ((this.raw[this.position + 1] & 0xFF) << 16)
                    | ((this.raw[this.position + 2] & 0xFF) << 8)
                    | (this.raw[this.position + 3] & 0xFF);
            this.position += 4;
            return value;
        }
    }
}
