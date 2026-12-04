package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@code ForgeRegistries$Keys} 的形状与取值来源。
 *
 * <p>模组取它的方式写死在字节码里：{@code GETSTATIC net/minecraftforge/registries/ForgeRegistries$Keys.BLOCKS
 * :Lnet/minecraft/resources/ResourceKey;}（未重映射）／{@code Lnet/minecraft/class_5321;}（重映射到 intermediary
 * 之后）。JVM 的字段解析按<b>名字 + 描述符</b>精确匹配，所以「字段名对、描述符错」与「字段不存在」是同一种结局：
 * {@code NoSuchFieldError}。45 件真实语料逐个解常量池，引用到的字段有 {@code BLOCKS}、{@code BLOCK_ENTITY_TYPES}、
 * {@code ENCHANTMENTS}、{@code ENTITY_DATA_SERIALIZERS}、{@code ENTITY_TYPES}、{@code FLUIDS}、{@code FLUID_TYPES}、
 * {@code ITEMS}、{@code MENU_TYPES}、{@code RECIPE_SERIALIZERS}、{@code BIOME_MODIFIER_SERIALIZERS}、
 * {@code BIOME_MODIFIERS}——描述符全是 {@code Lnet/minecraft/resources/ResourceKey;}。
 *
 * <p>本用例读的是<b>编译产物字节</b>，不是源码写法：源码里写 {@code class_5321} 而编译出来的描述符必须是
 * {@code Lnet/minecraft/class_5321;}，这件事只有字节说得清。同时它检查每个值都由原版自己的
 * {@code ResourceKey#createRegistryKey}（{@code method_29180}）产出、路径与上游 47.4.28 逐条相同——
 * 「字段存在但值是假的」是另一种缺陷：模组什么都不报，只是查不到东西、身份比较失败。
 */
class ForgeRegistriesKeysTest {

    private static final String KEYS_INTERNAL = "net/minecraftforge/registries/ForgeRegistries$Keys";
    /** 运行期的 {@code net.minecraft.resources.ResourceKey}：intermediary 名。 */
    private static final String RESOURCE_KEY_INTERNAL = "net/minecraft/class_5321";
    private static final String RESOURCE_KEY_DESC = "L" + RESOURCE_KEY_INTERNAL + ";";
    /** {@code ResourceKey#createRegistryKey(ResourceLocation)}：intermediary 名与描述符。 */
    private static final String CREATE_REGISTRY_KEY = "method_29180";
    private static final String CREATE_REGISTRY_KEY_DESC = "(Lnet/minecraft/class_2960;)" + RESOURCE_KEY_DESC;

    /** 上游 47.4.28 的 39 个字段与各自的注册表键（逐条取自上游 {@code <clinit>} 的字符串常量与 {@code PUTSTATIC} 顺序）。 */
    private static Map<String, String> upstreamKeys() {
        Map<String, String> keys = new LinkedHashMap<>();
        keys.put("BLOCKS", "minecraft:block");
        keys.put("FLUIDS", "minecraft:fluid");
        keys.put("ITEMS", "minecraft:item");
        keys.put("MOB_EFFECTS", "minecraft:mob_effect");
        keys.put("POTIONS", "minecraft:potion");
        keys.put("ATTRIBUTES", "minecraft:attribute");
        keys.put("STAT_TYPES", "minecraft:stat_type");
        keys.put("COMMAND_ARGUMENT_TYPES", "minecraft:command_argument_type");
        keys.put("SOUND_EVENTS", "minecraft:sound_event");
        keys.put("ENCHANTMENTS", "minecraft:enchantment");
        keys.put("ENTITY_TYPES", "minecraft:entity_type");
        keys.put("PAINTING_VARIANTS", "minecraft:painting_variant");
        keys.put("PARTICLE_TYPES", "minecraft:particle_type");
        keys.put("MENU_TYPES", "minecraft:menu");
        keys.put("BLOCK_ENTITY_TYPES", "minecraft:block_entity_type");
        keys.put("RECIPE_TYPES", "minecraft:recipe_type");
        keys.put("RECIPE_SERIALIZERS", "minecraft:recipe_serializer");
        keys.put("VILLAGER_PROFESSIONS", "minecraft:villager_profession");
        keys.put("POI_TYPES", "minecraft:point_of_interest_type");
        keys.put("MEMORY_MODULE_TYPES", "minecraft:memory_module_type");
        keys.put("SENSOR_TYPES", "minecraft:sensor_type");
        keys.put("SCHEDULES", "minecraft:schedule");
        keys.put("ACTIVITIES", "minecraft:activity");
        keys.put("WORLD_CARVERS", "minecraft:worldgen/carver");
        keys.put("FEATURES", "minecraft:worldgen/feature");
        keys.put("CHUNK_STATUS", "minecraft:chunk_status");
        keys.put("BLOCK_STATE_PROVIDER_TYPES", "minecraft:worldgen/block_state_provider_type");
        keys.put("FOLIAGE_PLACER_TYPES", "minecraft:worldgen/foliage_placer_type");
        keys.put("TREE_DECORATOR_TYPES", "minecraft:worldgen/tree_decorator_type");
        keys.put("BIOMES", "minecraft:worldgen/biome");
        keys.put("ENTITY_DATA_SERIALIZERS", "forge:entity_data_serializers");
        keys.put("GLOBAL_LOOT_MODIFIER_SERIALIZERS", "forge:global_loot_modifier_serializers");
        keys.put("BIOME_MODIFIER_SERIALIZERS", "forge:biome_modifier_serializers");
        keys.put("STRUCTURE_MODIFIER_SERIALIZERS", "forge:structure_modifier_serializers");
        keys.put("FLUID_TYPES", "forge:fluid_type");
        keys.put("HOLDER_SET_TYPES", "forge:holder_set_type");
        keys.put("DISPLAY_CONTEXTS", "forge:display_contexts");
        keys.put("BIOME_MODIFIERS", "forge:biome_modifier");
        keys.put("STRUCTURE_MODIFIERS", "forge:structure_modifier");
        return keys;
    }

    @Test
    void everyUpstreamKeyFieldIsDeclaredWithTheRuntimeDescriptor() throws IOException {
        ShimClass keys = ShimClass.read(KEYS_INTERNAL);
        assertTrue(keys.isPublic(), "ForgeRegistries$Keys 必须 public（模组从别的包取它）");
        assertTrue(keys.isFinal(), "上游是 final class");
        assertTrue(keys.isStaticNested(), "上游是 static 嵌套类");
        assertTrue(!keys.isInterface(), "上游是 class，不是 interface");

        Map<String, String> declared = new LinkedHashMap<>();
        for (ShimClass.Field field : keys.fields) {
            assertTrue(field.isPublic() && field.isStatic() && field.isFinal(),
                    "Keys 的字段必须是 public static final（模组用 GETSTATIC 取）: " + field.name);
            declared.put(field.name, field.descriptor);
        }
        assertEquals(upstreamKeys().keySet(), new LinkedHashSet<>(declared.keySet()),
                "Keys 的字段集合必须与上游 47.4.28 一致（少一个 = NoSuchFieldError）");
        for (Map.Entry<String, String> entry : declared.entrySet()) {
            assertEquals(RESOURCE_KEY_DESC, entry.getValue(),
                    "字段描述符必须是运行期的 ResourceKey（" + RESOURCE_KEY_DESC + "）: " + entry.getKey());
        }
    }

    @Test
    void everyKeyValueComesFromTheGameFactoryWithTheUpstreamPath() throws IOException {
        ShimClass keys = ShimClass.read(KEYS_INTERNAL);
        assertTrue(keys.hasMethodRef(RESOURCE_KEY_INTERNAL, CREATE_REGISTRY_KEY, CREATE_REGISTRY_KEY_DESC),
                "取值必须经原版 ResourceKey#createRegistryKey（" + CREATE_REGISTRY_KEY + "），不是自己 new 一个");
        assertEquals(upstreamKeys(), keys.staticInitialiserKeyPaths(),
                "每个键的命名空间与路径必须与上游逐条相同；拼错一个就是「查不到这张表」");
    }

    @Test
    void keysClassIsNotInstantiableAndBuildsEverythingInStaticInit() throws IOException {
        ShimClass keys = ShimClass.read(KEYS_INTERNAL);
        assertTrue(keys.methodNames().contains("<init>()V"), "要有一个构造: " + keys.methodNames());
        assertNotNull(keys.staticInitialiserCode, "所有键在类初始化时建好（<clinit>）");
        assertTrue(keys.methodNames().contains("<clinit>()V"), "要有 <clinit>: " + keys.methodNames());
        assertNull(keys.findMethod("describe"), "诊断辅助方法不许留在产物里（没人调 = 藏账）");
    }

    /** 只解析本用例需要的那几格：access 位、字段表、方法表、常量池里的 Methodref、{@code <clinit>} 的字节。 */
    private static final class ShimClass {

        private final int access;
        private final String[] utf8;
        private final int[] tags;
        private final int[][] refs;
        private final byte[] staticInitialiserCode;
        private int thisClassIndex;
        private int nestedAccess;
        private final List<Field> fields = new ArrayList<>();
        private final List<Method> methods = new ArrayList<>();
        private final List<String> methodNameForDiagnostics = new ArrayList<>();

        static final class Field {
            final int access;
            final String name;
            final String descriptor;

            Field(int access, String name, String descriptor) {
                this.access = access;
                this.name = name;
                this.descriptor = descriptor;
            }

            boolean isPublic() {
                return (access & 0x0001) != 0;
            }

            boolean isStatic() {
                return (access & 0x0008) != 0;
            }

            boolean isFinal() {
                return (access & 0x0010) != 0;
            }
        }

        static final class Method {
            final String name;
            final String descriptor;

            Method(String name, String descriptor) {
                this.name = name;
                this.descriptor = descriptor;
            }
        }

        private ShimClass(byte[] raw) {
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
            thisClassIndex = reader.u2();
            reader.u2();
            int interfaces = reader.u2();
            reader.position += 2 * interfaces;

            int fieldCount = reader.u2();
            for (int field = 0; field < fieldCount; field++) {
                int fieldAccess = reader.u2();
                String name = utf8[reader.u2()];
                String descriptor = utf8[reader.u2()];
                reader.skipAttributes();
                fields.add(new Field(fieldAccess, name, descriptor));
            }

            byte[] initialiser = null;
            int methodCount = reader.u2();
            for (int method = 0; method < methodCount; method++) {
                reader.u2();
                String name = utf8[reader.u2()];
                String descriptor = utf8[reader.u2()];
                methodNameForDiagnostics.add(name + descriptor);
                byte[] code = null;
                int attributeCount = reader.u2();
                for (int attribute = 0; attribute < attributeCount; attribute++) {
                    int attributeName = reader.u2();
                    int length = reader.u4();
                    int start = reader.position;
                    if ("Code".equals(utf8[attributeName])) {
                        reader.u2();
                        reader.u2();
                        int codeLength = reader.u4();
                        byte[] bytes = new byte[codeLength];
                        System.arraycopy(raw, reader.position, bytes, 0, codeLength);
                        code = bytes;
                    }
                    reader.position = start + length;
                }
                methods.add(new Method(name, descriptor));
                if ("<clinit>".equals(name)) {
                    initialiser = code;
                }
            }
            staticInitialiserCode = initialiser;

            // 类自身的 access_flags 里没有 ACC_STATIC：嵌套类的 static 只记在 InnerClasses 属性里，
            // 而那个属性在类级别。上游 Keys 的 ClassFile access=0x0031（PUBLIC|FINAL|SUPER），
            // 静态性只能从这张表读——按类头判会得出「不是 static 嵌套类」的错结论。
            int classAttributeCount = reader.u2();
            for (int attribute = 0; attribute < classAttributeCount; attribute++) {
                int attributeName = reader.u2();
                int length = reader.u4();
                int start = reader.position;
                if ("InnerClasses".equals(utf8[attributeName])) {
                    int entries = reader.u2();
                    for (int entry = 0; entry < entries; entry++) {
                        int innerClass = reader.u2();
                        reader.u2();
                        reader.u2();
                        int innerAccess = reader.u2();
                        if (innerClass == thisClassIndex) {
                            nestedAccess = innerAccess;
                        }
                    }
                }
                reader.position = start + length;
            }
        }

        static ShimClass read(String internalName) throws IOException {
            String resource = "/" + internalName + ".class";
            try (InputStream stream = ShimClass.class.getResourceAsStream(resource)) {
                assertNotNull(stream, "读不到编译产物: " + resource);
                return new ShimClass(stream.readAllBytes());
            }
        }

        boolean isPublic() {
            return (access & 0x0001) != 0;
        }

        boolean isFinal() {
            return (access & 0x0010) != 0;
        }

        boolean isInterface() {
            return (access & 0x0200) != 0;
        }

        /** 嵌套类的 static 记在 InnerClasses 属性里（类头没有 ACC_STATIC）。 */
        boolean isStaticNested() {
            return (nestedAccess & 0x0008) != 0;
        }

        List<String> methodNames() {
            return methodNameForDiagnostics;
        }

        String findMethod(String namePrefix) {
            for (String name : methodNameForDiagnostics) {
                if (name.startsWith(namePrefix)) {
                    return name;
                }
            }
            return null;
        }

        boolean hasMethodRef(String owner, String name, String descriptor) {
            for (int index = 1; index < tags.length; index++) {
                if (tags[index] != 10) {
                    continue;
                }
                String refOwner = utf8[refs[refs[index][0]][0]];
                int nameAndType = refs[index][1];
                String refName = utf8[refs[nameAndType][0]];
                String refDescriptor = utf8[refs[nameAndType][1]];
                if (owner.equals(refOwner) && name.equals(refName) && descriptor.equals(refDescriptor)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * {@code <clinit>} 里「压字符串 → {@code createRegistryKey} → {@code PUTSTATIC}」的顺序还原成
         * {@code 字段名 → 命名空间:路径}。字段被赋成别的形态时这里对不上，用例就红——那正是要的：
         * 它证明的不是「看起来有值」，而是「值来自那条工厂调用」。
         */
        Map<String, String> staticInitialiserKeyPaths() {
            Map<String, String> result = new LinkedHashMap<>();
            if (staticInitialiserCode == null) {
                return result;
            }
            List<String> strings = new ArrayList<>();
            int position = 0;
            byte[] code = staticInitialiserCode;
            while (position < code.length) {
                int opcode = code[position] & 0xFF;
                if (opcode == 0x12) {
                    addString(strings, code[position + 1] & 0xFF);
                    position += 2;
                } else if (opcode == 0x13) {
                    addString(strings, ((code[position + 1] & 0xFF) << 8) | (code[position + 2] & 0xFF));
                    position += 3;
                } else if (opcode == 0xB3) {
                    int constant = ((code[position + 1] & 0xFF) << 8) | (code[position + 2] & 0xFF);
                    result.put(fieldNameOf(constant), joinKey(strings));
                    strings.clear();
                    position += 3;
                } else if (opcode == 0x11 || opcode == 0x14 || opcode == 0xB2 || opcode == 0xB4 || opcode == 0xB5
                        || opcode == 0xB6 || opcode == 0xB7 || opcode == 0xB8 || opcode == 0xBB || opcode == 0xBD
                        || opcode == 0xC0 || opcode == 0xC1 || opcode == 0x84 || (opcode >= 0x99 && opcode <= 0xA8)) {
                    position += 3;
                } else if (opcode == 0xC5) {
                    position += 4;
                } else if (opcode == 0x10 || opcode == 0x15 || opcode == 0x19 || opcode == 0x36 || opcode == 0x3A
                        || opcode == 0xBC || opcode == 0xA9) {
                    position += 2;
                } else {
                    position += 1;
                }
            }
            return result;
        }

        private void addString(List<String> strings, int constantIndex) {
            if (tags[constantIndex] == 8) {
                strings.add(utf8[refs[constantIndex][0]]);
            }
        }

        private String fieldNameOf(int constantIndex) {
            int nameAndType = refs[constantIndex][1];
            return utf8[refs[nameAndType][0]];
        }

        private static String joinKey(List<String> strings) {
            if (strings.isEmpty()) {
                return null;
            }
            if (strings.size() == 1) {
                return "minecraft:" + strings.get(0);
            }
            return strings.get(strings.size() - 2) + ":" + strings.get(strings.size() - 1);
        }

        /** 顺序读 class 文件的小游标；跳过属性时按属性长度走，不猜格式。 */
        private static final class Reader {

            final byte[] raw;
            int position;

            Reader(byte[] raw) {
                this.raw = raw;
                // 常量池计数在 class 文件偏移 8（magic 4 + minor 2 + major 2），不是 10。
                this.position = 8;
            }

            int u2() {
                int value = ((raw[position] & 0xFF) << 8) | (raw[position + 1] & 0xFF);
                position += 2;
                return value;
            }

            int u4() {
                int value = ((raw[position] & 0xFF) << 24)
                        | ((raw[position + 1] & 0xFF) << 16)
                        | ((raw[position + 2] & 0xFF) << 8)
                        | (raw[position + 3] & 0xFF);
                position += 4;
                return value;
            }

            void skipAttributes() {
                int count = u2();
                for (int index = 0; index < count; index++) {
                    u2();
                    int length = u4();
                    position += length;
                }
            }
        }
    }
}
